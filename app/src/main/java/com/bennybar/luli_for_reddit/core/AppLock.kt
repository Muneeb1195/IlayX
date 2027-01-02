package com.bennybar.luli_for_reddit.core

import android.app.KeyguardManager
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.bennybar.luli_for_reddit.app

/**
 * Settings › App lock: Ilay asks for the phone's fingerprint, face or PIN when it starts and
 * when it comes back after a minute away (a link opened in the browser and back doesn't ask).
 * [com.bennybar.luli_for_reddit.LockActivity] does the asking.
 */
object AppLock {
    const val AWAY_MS = 60_000L

    private val stateLock = Any()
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

    fun start() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            // After the activity's own onStart, which asks [locked] itself.
            override fun onStart(owner: LifecycleOwner) {
                synchronized(stateLock) {
                    relockIfAwayLocked(SystemClock.elapsedRealtime())
                    leftAt = null
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                synchronized(stateLock) {
                    leftAt = SystemClock.elapsedRealtime()
                }
            }
        })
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
    }

    /** Test-only helper to inspect or reset internal state deterministically. */
    internal fun resetForTest(isUnlocked: Boolean = false, leftAtMs: Long? = null) {
        synchronized(stateLock) {
            unlocked = isUnlocked
            leftAt = leftAtMs
        }
    }

    internal fun snapshotStateForTest(): Pair<Boolean, Long?> = synchronized(stateLock) {
        unlocked to leftAt
    }
}
