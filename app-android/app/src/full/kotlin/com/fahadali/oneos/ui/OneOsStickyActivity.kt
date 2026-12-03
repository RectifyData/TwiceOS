package com.fahadali.oneos.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.fahadali.oneos.R
import com.fahadali.oneos.core.model.OneOsStickyPolicy
import com.fahadali.oneos.session.OneOsStickyStore
import com.fahadali.oneos.session.StageCheck
import dev.oneuiproject.oneui.R as OuiIcons
import kotlin.concurrent.thread

/** TwiceOS Auto-Boot — DSU-style one-shot / persistent guest launch on boot with safeguards. */
class OneOsStickyActivity : ToolbarActivity() {
    override val screenTitle: CharSequence get() = "Auto-Boot"
    override val preferenceInsets = true
    override val layoutRes: Int get() = R.layout.activity_systems
    override fun createFragment(): Fragment = OneOsStickyFragment()
}

class OneOsStickyFragment : InsetPreferenceFragment() {
    private var busy = false
    private var stagedImageId: String? = null
    private var stagedImageName: String? = null
    private var stageReady = false
    private var statusMessage = "Checking staged guest…"

    override fun onCreatePreferences(state: Bundle?, rootKey: String?) {
        val ctx = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(ctx)
        val guard = OneOsStickyStore.load(ctx)

        fun group(title: String) = PreferenceCategory(ctx).apply { this.title = title; screen.addPreference(this) }
        fun info(g: PreferenceCategory, k: String, t: String, s: String, icon: Int = 0) {
            g.addPreference(Preference(ctx).apply {
                key = k; title = t; summary = s; isSelectable = false
                isIconSpaceReserved = icon != 0
                if (icon != 0) setIcon(icon)
            })
        }
        fun action(g: PreferenceCategory, k: String, t: String, s: String, icon: Int, enabled: Boolean, onClick: () -> Unit) {
            g.addPreference(Preference(ctx).apply {
                key = k; title = t; summary = s; isEnabled = enabled && !busy
                setIcon(icon)
                setOnPreferenceClickListener { onClick(); true }
            })
        }

        val status = group("Status")
        val modeLabel = when (guard.mode) {
            OneOsStickyPolicy.Mode.OFF -> "Off — normal One UI boot"
            OneOsStickyPolicy.Mode.ONE_SHOT -> "One-Shot — launches guest once on next reboot"
            OneOsStickyPolicy.Mode.STICKY -> "Sticky — launches guest after every One UI boot"
        }
        info(status, "mode", "Current mode", modeLabel, OuiIcons.drawable.ic_oui_lock)
        info(
            status,
            "stage",
            "Staged guest",
            stagedImageName?.let { "$it ($statusMessage)" } ?: statusMessage,
        )
        info(
            status,
            "guard",
            "Boot-loop circuit breaker",
            if (OneOsStickyPolicy.isBootLoopTripped(guard)) {
                "Tripped (${guard.consecutiveFailures}/${OneOsStickyPolicy.MAX_CONSECUTIVE_FAILURES} failed launches). Auto-launch paused; One UI kept."
            } else {
                "Armed (${guard.consecutiveFailures}/${OneOsStickyPolicy.MAX_CONSECUTIVE_FAILURES} consecutive failures). Grace period: ${guard.cooldownSeconds}s."
            },
        )
        if (!stageReady && !busy) {
            action(
                status,
                "open_super",
                "Open Super Sticky",
                "Scan and activate a guest image stored in super if you already provisioned one.",
                OuiIcons.drawable.ic_oui_manage_storage_outline,
                true,
            ) {
                startActivity(Intent(ctx, SuperStickyActivity::class.java))
            }
        }

        val controls = group("Boot behavior")
        val canConfigure = OneOsStickyPolicy.canEnable(
            guestStaged = stageReady,
            sessionVerifiedCompleted = guard.lastVerifiedCompletedEpochMs > 0L || stageReady,
            targetImageId = stagedImageId,
        )
        action(
            controls,
            "one_shot",
            "Enable One-Shot next boot",
            if (guard.mode == OneOsStickyPolicy.Mode.ONE_SHOT) {
                "Active — will auto-switch once on next reboot, then return to Off."
            } else {
                "Auto-switch into the guest once on next reboot, then return to Off."
            },
            OuiIcons.drawable.ic_oui_refresh,
            canConfigure && guard.mode != OneOsStickyPolicy.Mode.ONE_SHOT,
        ) {
            val target = stagedImageId ?: return@action
            OneOsStickyStore.save(
                ctx,
                guard.copy(
                    mode = OneOsStickyPolicy.Mode.ONE_SHOT,
                    targetImageId = target,
                    consecutiveFailures = 0,
                ),
            )
            toast("One-Shot enabled for next reboot")
            onCreatePreferences(null, null)
        }
        action(
            controls,
            "sticky",
            "Enable OneOS Sticky",
            if (guard.mode == OneOsStickyPolicy.Mode.STICKY) {
                "Active — auto-switches after every One UI boot (${guard.cooldownSeconds}s grace period)."
            } else {
                "Auto-switch into the guest after every One UI boot (${guard.cooldownSeconds}s cancelable grace period)."
            },
            OuiIcons.drawable.ic_oui_lock,
            canConfigure && guard.mode != OneOsStickyPolicy.Mode.STICKY,
        ) {
            confirmEnableSticky(guard)
        }
        action(
            controls,
            "disable",
            "Disable OneOS Sticky",
            "Return to normal One UI startup.",
            OuiIcons.drawable.ic_oui_folder_open,
            guard.enabled,
        ) {
            OneOsStickyStore.disable(ctx)
            toast("OneOS Sticky disabled")
            onCreatePreferences(null, null)
        }

        val safety = group("Safeguards")
        action(
            safety,
            "cooldown",
            "Boot grace period",
            "${guard.cooldownSeconds} seconds to tap Cancel and stay in One UI",
            OuiIcons.drawable.ic_oui_refresh,
            true,
        ) {
            pickCooldown(guard)
        }
        if (guard.consecutiveFailures > 0) {
            action(
                safety,
                "reset_guard",
                "Reset boot-loop guard",
                "Clear the ${guard.consecutiveFailures} recorded failed launch(es).",
                OuiIcons.drawable.ic_oui_refresh,
                true,
            ) {
                OneOsStickyStore.resetBootLoopGuard(ctx)
                toast("Boot-loop guard reset")
                onCreatePreferences(null, null)
            }
        }
        action(
            safety,
            "refresh",
            if (busy) "Refreshing…" else "Refresh stage status",
            "Re-check the staged guest image.",
            OuiIcons.drawable.ic_oui_refresh,
            true,
        ) {
            refreshStage()
        }

        screen.addBottomInset()
        preferenceScreen = screen
    }

    override fun onStart() {
        super.onStart()
        refreshStage()
    }

    private fun refreshStage() {
        if (busy) return
        val app = requireContext().applicationContext
        val host = requireActivity()
        busy = true
        onCreatePreferences(null, null)
        thread(name = "twiceos-sticky-stage") {
            val checked = runCatching { StageCheck.runBlocking(app, StageCheck.Mode.STAGE_ONLY) }.getOrNull()
            host.runOnUiThread {
                busy = false
                val unsupported = checked?.let {
                    OneOsStickyPolicy.unsupportedHostReason(it.facts.sdk, it.facts.oneUi)
                }
                if (unsupported != null) {
                    stageReady = false
                    stagedImageId = null
                    stagedImageName = null
                    statusMessage = unsupported
                } else if (checked != null && checked.status.complete) {
                    stageReady = !checked.status.sessionActive
                    stagedImageId = checked.status.image?.id
                    stagedImageName = checked.status.image?.name ?: "Staged guest"
                    statusMessage = if (stageReady) "Ready" else "Guest session active"
                } else {
                    stageReady = false
                    stagedImageId = null
                    stagedImageName = null
                    statusMessage = "No staged guest ready. Stage a guest or activate Super Sticky first."
                }
                if (isAdded && !host.isDestroyed) onCreatePreferences(null, null)
            }
        }
    }

    private fun confirmEnableSticky(guard: OneOsStickyPolicy.GuardState) {
        val target = stagedImageId ?: return
        val items = arrayOf(
            "I have already booted and tested this guest system",
            "I know I can tap Cancel during the ${guard.cooldownSeconds}s boot countdown to stay in One UI",
            "Auto-launch pauses automatically after ${OneOsStickyPolicy.MAX_CONSECUTIVE_FAILURES} consecutive failures",
        )
        val checked = BooleanArray(items.size)
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle("Enable OneOS Sticky")
            .setMultiChoiceItems(items, checked) { dlg, which, isChecked ->
                checked[which] = isChecked
                (dlg as? AlertDialog)?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = checked.all { it }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Enable Sticky") { _, _ ->
                if (checked.all { it }) {
                    OneOsStickyStore.save(
                        requireContext(),
                        guard.copy(
                            mode = OneOsStickyPolicy.Mode.STICKY,
                            targetImageId = target,
                            consecutiveFailures = 0,
                        ),
                    )
                    toast("OneOS Sticky enabled")
                    onCreatePreferences(null, null)
                }
            }
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
    }

    private fun pickCooldown(guard: OneOsStickyPolicy.GuardState) {
        val options = intArrayOf(5, 15, 30, 60)
        val labels = options.map { "$it seconds" }.toTypedArray()
        val selected = options.indexOf(guard.cooldownSeconds).coerceAtLeast(1)
        AlertDialog.Builder(requireContext())
            .setTitle("Boot grace period")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                val chosen = OneOsStickyPolicy.sanitizeCooldown(options[which])
                OneOsStickyStore.save(
                    requireContext(),
                    guard.copy(cooldownSeconds = chosen),
                )
                dialog.dismiss()
                toast("Grace period set to ${chosen}s")
                onCreatePreferences(null, null)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun toast(text: String) {
        context?.let { Toast.makeText(it, text, Toast.LENGTH_SHORT).show() }
    }
}
