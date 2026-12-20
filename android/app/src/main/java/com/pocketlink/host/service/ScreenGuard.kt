package com.pocketlink.host.service

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference

/** Only the Android system can decide if a lock may be dismissed. No credentials cross this API. */
internal object ScreenGuard {
    // Accessed only on the main thread, including callbacks from the system keyguard.
    private var activity = WeakReference<Activity>(null)
    private val main = Handler(Looper.getMainLooper())

    fun attach(host: Activity) { activity = WeakReference(host) }
    fun detach(host: Activity) {
        if (activity.get() === host) activity.clear()
    }

    private fun manager(context: Context) =
        context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

    fun state(context: Context): LockState = runCatching {
        val gate = manager(context)
        LockState.read(gate.isDeviceLocked, gate.isKeyguardLocked)
    }.getOrDefault(LockState.UNKNOWN)

    fun request(context: Context, active: () -> Boolean, eligible: () -> Boolean, reply: (String) -> Unit) {
        main.post {
            if (!active()) return@post
            when (state(context)) {
                LockState.AUTH_REQUIRED -> return@post reply("local")
                LockState.OPEN -> return@post reply("open")
                LockState.UNKNOWN -> return@post reply("unknown")
                LockState.SHOWING -> Unit
            }
            val host = activity.get()?.takeUnless { it.isFinishing || it.isDestroyed }
                ?: return@post reply("not_visible")
            // No launching activities from the background, no UI automation. Android also
            // checks visibility and performs its own up-to-date authentication check.
            val callback = object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    if (active()) reply(if (state(context) == LockState.OPEN) "open" else "check")
                }
                override fun onDismissCancelled() { if (active()) reply("cancelled") }
                override fun onDismissError() { if (active()) reply("not_visible") }
            }
            if (!eligible()) return@post reply("check")
            runCatching { manager(host).requestDismissKeyguard(host, callback) }
                .onFailure { if (active()) reply("not_visible") }
        }
    }
}
