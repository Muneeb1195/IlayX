package com.bennybar.luli_for_reddit.core.storage

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.net.WebSessionCookies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Stored authenticated X account credentials.
 * Contains the full browser cookie bundle (including `auth_token`, `ct0`, `twid`, `kdt`, `guest_id`,
 * `__cf_bm`, etc.) so Cloudflare/browser trust cookies survive across app launches.
 */
@Serializable
data class XAccountSession(
    val userId: String,
    val handle: String,
    val displayName: String,
    val avatarUrl: String = "",
    val cookieHeader: String,
    val authToken: String,
    val ct0: String,
)

/**
 * Android Keystore-backed AES256-SIV/GCM encrypted storage for X session cookies,
 * multi-account credentials, and user-provided AI/translation API keys.
 */
class SecureStore(private val context: Context) {
    private val mutex = Mutex()
    @Volatile private var prefs: SharedPreferences? = null

    private fun open(): SharedPreferences {
        prefs?.let { return it }
        val key = MasterKey.Builder(context)
            .setKeyGenParameterSpec(
                KeyGenParameterSpec.Builder(
                    MasterKey.DEFAULT_MASTER_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setKeySize(256)
                    .build(),
            )
            .build()
        return EncryptedSharedPreferences.create(
            context,
            FILE,
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        ).also { prefs = it }
    }

    /** Retries transient Keystore read failures right after boot or cold start. */
    private suspend fun <T> withPrefs(block: (SharedPreferences) -> T): T = withContext(Dispatchers.IO) {
        var last: Exception? = null
        repeat(3) {
            try {
                return@withContext block(open())
            } catch (e: Exception) {
                last = e
                prefs = null
                delay(150)
            }
        }
        Log.e(TAG, "Secure storage unavailable", last)
        throw last!!
    }

    suspend fun read(key: String): String? = withPrefs { it.getString(KEY_PREFIX + key, null) }

    suspend fun readOrNull(key: String): String? = runCatching { read(key) }.getOrNull()

    private suspend fun write(key: String, value: String?) = mutex.withLock {
        withPrefs {
            val e = it.edit()
            if (value == null) e.remove(KEY_PREFIX + key) else e.putString(KEY_PREFIX + key, value)
            e.commit()
        }
    }

    private suspend fun delete(vararg keys: String) = mutex.withLock {
        withPrefs { p ->
            val e = p.edit()
            keys.forEach { e.remove(KEY_PREFIX + it) }
            e.commit()
        }
    }

    suspend fun hasActiveAccount(): Boolean = withPrefs { it.contains(KEY_PREFIX + K_ACTIVE_HANDLE) }

    // --- User-provided AI / Translation API keys (account-independent) ---
    suspend fun openaiKey(): String? = readOrNull(K_OPENAI_KEY)
    suspend fun saveOpenaiKey(value: String?) = write(K_OPENAI_KEY, value?.ifEmpty { null })
    suspend fun getOpenAiApiKey(): String? = openaiKey()
    suspend fun saveOpenAiApiKey(value: String?) = saveOpenaiKey(value)

    suspend fun azureTranslatorKey(): String? = readOrNull(K_AZURE_TRANSLATOR_KEY)
    suspend fun saveAzureTranslatorKey(value: String?) = write(K_AZURE_TRANSLATOR_KEY, value?.ifEmpty { null })

    suspend fun deeplKey(): String? = readOrNull(K_DEEPL_KEY)
    suspend fun saveDeeplKey(value: String?) = write(K_DEEPL_KEY, value?.ifEmpty { null })

    // --- Active X session & multi-account map ---
    suspend fun activeHandle(): String? = readOrNull(K_ACTIVE_HANDLE)

    suspend fun activeAccount(): XAccountSession? {
        val handle = activeHandle() ?: return null
        return accountsMap()[handle.lowercase()]
            ?: accountsMap().values.firstOrNull { it.handle.equals(handle, ignoreCase = true) }
    }

    private suspend fun accountsMap(): MutableMap<String, XAccountSession> {
        val raw = readOrNull(K_X_ACCOUNTS)
        if (raw.isNullOrEmpty()) return linkedMapOf()
        return runCatching {
            val obj = AppJson.parseToJsonElement(raw).jsonObject
            val out = LinkedHashMap<String, XAccountSession>()
            for ((k, v) in obj) {
                val parsed = runCatching { AppJson.decodeFromJsonElement(XAccountSession.serializer(), v) }.getOrNull()
                if (parsed != null) out[k.lowercase()] = parsed
            }
            out
        }.getOrElse { linkedMapOf() }
    }

    private suspend fun saveAccountsMap(map: Map<String, XAccountSession>) {
        val json = JsonObject(
            map.mapValues { (_, v) ->
                AppJson.parseToJsonElement(AppJson.encodeToString(v))
            },
        )
        write(K_X_ACCOUNTS, json.toString())
    }

    suspend fun accounts(): List<XAccountSession> = accountsMap().values.toList()

    suspend fun accountHandles(): List<String> = accountsMap().values.map { it.handle }

    suspend fun saveActiveAccount(account: XAccountSession) {
        val m = accountsMap()
        m[account.handle.lowercase()] = account
        saveAccountsMap(m)
        write(K_ACTIVE_HANDLE, account.handle)
    }

    /**
     * Atomically updates the stored cookie header (and parsed `auth_token` / `ct0`) for [accountHandle].
     * Safe under account switching: updates that account's entry without overwriting another account's active slot.
     */
    suspend fun updateAccountCookie(accountHandle: String, newCookieHeader: String) {
        val key = accountHandle.lowercase()
        val m = accountsMap()
        val existing = m[key] ?: return
        val auth = WebSessionCookies.cookieValue(newCookieHeader, "auth_token").orEmpty().ifBlank { existing.authToken }
        val ct0 = WebSessionCookies.cookieValue(newCookieHeader, "ct0").orEmpty().ifBlank { existing.ct0 }
        m[key] = existing.copy(
            cookieHeader = newCookieHeader,
            authToken = auth,
            ct0 = ct0,
        )
        saveAccountsMap(m)
    }

    suspend fun updateAccountProfile(
        accountHandle: String,
        userId: String,
        displayName: String,
        avatarUrl: String,
    ) {
        val key = accountHandle.lowercase()
        val m = accountsMap()
        val existing = m[key] ?: return
        m[key] = existing.copy(
            userId = userId.ifBlank { existing.userId },
            displayName = displayName.ifBlank { existing.displayName },
            avatarUrl = avatarUrl.ifBlank { existing.avatarUrl },
        )
        saveAccountsMap(m)
    }

    suspend fun activateAccount(handle: String): XAccountSession? {
        val acct = accountsMap()[handle.lowercase()] ?: return null
        write(K_ACTIVE_HANDLE, acct.handle)
        return acct
    }

    suspend fun removeAccountEntry(handle: String) {
        val m = accountsMap()
        m.remove(handle.lowercase())
        saveAccountsMap(m)
    }

    suspend fun clearActiveHandle() = delete(K_ACTIVE_HANDLE)

    suspend fun clearAccounts() = delete(K_X_ACCOUNTS, K_ACTIVE_HANDLE)

    suspend fun clearAll() = mutex.withLock { withPrefs { it.edit().clear().commit() } }

    companion object {
        private const val TAG = "SecureStore"
        const val FILE = "ilay_x_secure_storage"
        const val KEY_PREFIX = "ilay_x_"

        private const val K_OPENAI_KEY = "openai_api_key"
        private const val K_AZURE_TRANSLATOR_KEY = "azure_translator_key"
        private const val K_DEEPL_KEY = "deepl_key"
        private const val K_ACTIVE_HANDLE = "x_active_handle"
        private const val K_X_ACCOUNTS = "x_accounts_json"
    }
}
