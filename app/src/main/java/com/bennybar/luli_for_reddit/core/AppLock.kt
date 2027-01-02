package com.bennybar.luli_for_reddit.core

import android.app.KeyguardManager
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.bennybar.luli_for_reddit.app
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Settings › App lock: Ilay asks for the phone's fingerprint, face or PIN when it starts and
 * when it comes back after a minute away (a link opened in the browser and back doesn't ask).
 * [com.bennybar.luli_for_reddit.LockActivity] does the asking.
 */
object AppLock {
    const val AWAY_MS = 60_000L

    private val stateLock = Any()
    private val started = AtomicBoolean(false)
    private val _unlockEvents = MutableStateFlow(0)
    val unlockEvents: StateFlow<Int> = _unlockEvents.asStateFlow()

    @Volatile
    private var unlocked = false
    @Volatile
    private var leftAt: Long? = null

    /** Whether being away since [leftAt] is long enough to lock again. */
    fun expired(leftAt: Long?, now: Long): Boolean = leftAt != null && now - leftAt >= AWAY_MS

    /** Pure evaluation of whether the app should present the lock gate at [now]. */
    internal fun shouldLock(
        appLockEnabled: Boolean,
        isUnlocked: Boolean,
        deviceSecure: Boolean,
        leftAt: Long?,
        now: Long,
    ): Boolean {
        if (!appLockEnabled || !deviceSecure) return false
        val stillUnlocked = isUnlocked && !expired(leftAt, now)
        return !stillUnlocked
    }

    /** Registers the process lifecycle observer once per process (idempotent). */
    fun start(): Boolean {
        if (!started.compareAndSet(false, true)) return false
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            // After the activity's own onStart, which asks [locked] itself.
            override fun onStart(owner: LifecycleOwner) = onProcessForeground(SystemClock.elapsedRealtime())

            override fun onStop(owner: LifecycleOwner) = onProcessBackground(SystemClock.elapsedRealtime())
        })
        return true
    }

    internal fun onProcessForeground(now: Long) {
        synchronized(stateLock) {
            relockIfAwayLocked(now)
            leftAt = null
        }
    }

    internal fun onProcessBackground(now: Long) {
        synchronized(stateLock) {
            leftAt = now
        }
    }

    private fun relockIfAwayLocked(now: Long) {
        if (expired(leftAt, now)) unlocked = false
    }

    /** A phone without a screen lock has nothing to ask for: Ilay stays open. */
    val available: Boolean get() = app.context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    val locked: Boolean
        get() {
            val now = SystemClock.elapsedRealtime()
            val currentlyUnlocked = synchronized(stateLock) {
                relockIfAwayLocked(now)
                unlocked
            }
            return app.settings.value.appLock && !currentlyUnlocked && available
        }

    /** Unlocked, or just turned on by someone who unlocked for it. */
    fun unlock() {
        synchronized(stateLock) {
            unlocked = true
            leftAt = null
        }
        _unlockEvents.value = _unlockEvents.value + 1
    }

    /** Test-only helper to inspect or reset internal state deterministically. */
    internal fun resetForTest(isUnlocked: Boolean = false, leftAtMs: Long? = null, startedFlag: Boolean? = null) {
        synchronized(stateLock) {
            unlocked = isUnlocked
            leftAt = leftAtMs
        }
        if (startedFlag != null) started.set(startedFlag)
    }

    internal fun snapshotStateForTest(): Pair<Boolean, Long?> = synchronized(stateLock) {
        unlocked to leftAt
    }
}
