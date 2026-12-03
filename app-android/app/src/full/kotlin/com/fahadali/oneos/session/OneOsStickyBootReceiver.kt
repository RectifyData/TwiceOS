package com.fahadali.oneos.session

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.fahadali.oneos.core.model.OneOsStickyPolicy
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Triggers OneOS Sticky Mode after One UI finishes booting, with a cancelable
 * grace-period notification and a boot-loop circuit breaker so One UI always
 * remains reachable.
 */
class OneOsStickyBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext
        if (action == ACTION_CANCEL) {
            cancelled.set(true)
            clearNotification(app)
            return
        }
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        val stored = OneOsStickyStore.load(app)
        val superMapperPresent = listOf(
            "/dev/block/mapper/twiceos_guest",
            "/dev/block/mapper/twiceos_guest_a",
            "/dev/block/mapper/twiceos_guest_b",
        ).any { java.io.File(it).exists() }
        val autoBootRetainedSuper = OneOsStickyPolicy.shouldAutoBootRetainedSuperGuest(
            state = stored,
            superGuestMapped = superMapperPresent,
            explicitlyDisabledByUser = OneOsStickyStore.isExplicitlyDisabled(app),
        )
        if (!stored.enabled && !autoBootRetainedSuper) return

        val pending = goAsync()
        cancelled.set(false)
        thread(name = "twiceos-sticky-boot") {
            try {
                val checked = runCatching {
                    StageCheck.runBlocking(app, StageCheck.Mode.STAGE_ONLY)
                }.getOrNull()
                val hostSupported = checked != null &&
                    OneOsStickyPolicy.isHostSupported(checked.facts.sdk, checked.facts.oneUi)
                val stageReady = hostSupported && checked != null &&
                    checked.status.complete && !checked.status.sessionActive
                val currentImageId = checked?.status?.image?.id
                val superStorageActive = superMapperPresent || java.io.File("/data/local/tmp/oneos/super_guest.id").exists()
                val decision = if (!stored.enabled && autoBootRetainedSuper && hostSupported && stageReady) {
                    OneOsStickyPolicy.Decision.LAUNCH
                } else {
                    OneOsStickyPolicy.shouldAutoLaunchOnBoot(
                        stored,
                        currentImageId,
                        stageReady,
                        superStorageActive = superStorageActive,
                    )
                }
                when (decision) {
                    OneOsStickyPolicy.Decision.SKIP_BOOTLOOP_GUARD -> {
                        OneOsStickyStore.disable(app)
                        if (!superStorageActive) {
                            OneOsStickyStore.setPendingFailureLogs(app, true)
                        }
                        notifyStatus(
                            app,
                            "TwiceOS Auto-Boot paused",
                            if (superStorageActive) {
                                "Kept One UI after ${stored.consecutiveFailures} failed guest launches."
                            } else {
                                "First guest boot failed. Fell back to One UI — open TwiceOS to view the logs."
                            },
                        )
                    }
                    OneOsStickyPolicy.Decision.LAUNCH -> {
                        val cooldown = OneOsStickyPolicy.sanitizeCooldown(stored.cooldownSeconds)
                        val start = SystemClock.elapsedRealtime()
                        val deadline = start + cooldown * 1000L
                        var lastShown = -1
                        while (SystemClock.elapsedRealtime() < deadline) {
                            if (cancelled.get()) {
                                clearNotification(app)
                                return@thread
                            }
                            val remaining = (((deadline - SystemClock.elapsedRealtime()) + 999L) / 1000L).toInt()
                                .coerceIn(1, cooldown)
                            if (remaining != lastShown) {
                                lastShown = remaining
                                notifyCountdown(app, remaining, cooldown)
                            }
                            SystemClock.sleep(250L)
                        }
                        if (cancelled.get()) {
                            clearNotification(app)
                            return@thread
                        }
                        // Record the attempt before switching so any crash/reboot counts toward the guard.
                        OneOsStickyStore.recordLaunchAttempt(app)
                        clearNotification(app)
                        LaunchJob.start(app, dryRun = false, ticked = emptySet(), hideGms = false)
                    }
                    else -> Unit
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "TwiceOS Auto-Boot",
                NotificationManager.IMPORTANCE_HIGH,
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun notifyCountdown(app: Context, remainingSeconds: Int, totalSeconds: Int) {
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(nm)
        val cancelIntent = Intent(app, OneOsStickyBootReceiver::class.java).setAction(ACTION_CANCEL)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val cancelPi = PendingIntent.getBroadcast(app, 0, cancelIntent, flags)
        val elapsed = (totalSeconds - remainingSeconds).coerceIn(0, totalSeconds)
        val notif = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_power_off)
            .setContentTitle("TwiceOS Auto-Boot starting guest in ${remainingSeconds}s")
            .setContentText("Tap Cancel to stay in One UI.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(totalSeconds, elapsed, false)
            .addAction(0, "Cancel — stay in One UI", cancelPi)
            .build()
        runCatching { nm.notify(NOTIF_ID, notif) }
    }

    private fun notifyStatus(app: Context, title: String, text: String) {
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(nm)
        val notif = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIF_ID, notif) }
    }

    private fun clearNotification(app: Context) {
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NOTIF_ID) }
    }

    companion object {
        const val ACTION_CANCEL = "com.fahadali.oneos.action.CANCEL_STICKY_BOOT"
        private const val CHANNEL_ID = "oneos_sticky_boot"
        private const val NOTIF_ID = 4109
        private val cancelled = AtomicBoolean(false)
    }
}
