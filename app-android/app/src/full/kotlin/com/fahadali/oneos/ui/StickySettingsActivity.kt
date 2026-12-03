package com.fahadali.oneos.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.fahadali.oneos.R
import com.fahadali.oneos.core.device.PropReader
import com.fahadali.oneos.core.model.OneOsStickyPolicy
import com.fahadali.oneos.core.model.OneUiVersion
import com.fahadali.oneos.core.model.SuperStickyPolicy
import com.fahadali.oneos.core.root.RootShell
import com.fahadali.oneos.session.OneOsStickyStore
import dev.oneuiproject.oneui.R as OuiIcons
import kotlin.concurrent.thread

/** Sticky options use the same Samsung SESL9 preference surface as Settings. */
class StickySettingsActivity : ToolbarActivity() {
    override val screenTitle: CharSequence get() = "Sticky Mode"
    override val preferenceInsets = true
    override val layoutRes: Int get() = R.layout.activity_systems
    override fun createFragment(): Fragment = StickySettingsFragment()
}

class StickySettingsFragment : InsetPreferenceFragment() {
    override fun onCreatePreferences(state: Bundle?, rootKey: String?) {
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val ctx = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(ctx)
        val props = PropReader()
        val inGuest = SuperStickyPolicy.isRunningInGuest(props.get(SuperStickyPolicy.GUEST_PROP))

        fun row(
            group: PreferenceCategory,
            id: String,
            name: String,
            detail: String,
            icon: Int,
            enabled: Boolean = true,
            action: (() -> Unit)? = null,
        ) {
            group.addDescribedPreference(Preference(ctx).apply {
                key = id; title = name; summary = detail
                isIconSpaceReserved = icon != 0
                if (icon != 0) setIcon(icon)
                isEnabled = enabled
                isSelectable = action != null
                if (action != null) setOnPreferenceClickListener { action(); true }
            })
        }

        if (inGuest) {
            val guest = PreferenceCategory(ctx).apply { title = "Guest session (ro.twiceos.guest=1)"; screen.addPreference(this) }
            row(
                guest,
                "guest_addons",
                "Guest addons & runtime",
                "Manage guest-only modules and runtime options for this system.",
                OuiIcons.drawable.ic_oui_folder_open,
            ) {
                startActivity(Intent(ctx, GuestRuntimeActivity::class.java))
            }
            row(
                guest,
                "back_to_oneui",
                "Back to One UI",
                "Leave the guest session and return to Samsung One UI.",
                OuiIcons.drawable.ic_oui_refresh,
            ) {
                confirmReturnToOneUi()
            }
            val blocked = PreferenceCategory(ctx).apply { title = "Guest installation"; screen.addPreference(this) }
            row(
                blocked,
                "guest_install_blocked",
                "Installing another guest is unavailable here",
                "You cannot install another guest to override the current one while booted inside the guest. Return to One UI first.",
                OuiIcons.drawable.ic_oui_lock,
                enabled = false,
            )
            screen.addBottomInset()
            preferenceScreen = screen
            return
        }

        val guard = OneOsStickyStore.load(ctx)
        val oneUi = OneUiVersion.parse(props.get("ro.build.version.oneui"))
        val unsupportedReason = OneOsStickyPolicy.unsupportedHostReason(Build.VERSION.SDK_INT, oneUi)
        val hostSupported = unsupportedReason == null

        if (unsupportedReason != null) {
            val req = PreferenceCategory(ctx).apply { title = "Requirements"; screen.addPreference(this) }
            row(
                req,
                "sticky_unsupported_host",
                "One UI 8.0+ (API 36) required",
                unsupportedReason,
                OuiIcons.drawable.ic_oui_lock,
            )
        }

        val boot = PreferenceCategory(ctx).apply { title = "Boot mode • Auto-Boot vs DSU"; screen.addPreference(this) }
        val oneOsSummary = when {
            !hostSupported -> "Unavailable • Requires One UI 8.0+ (API 36)"
            OneOsStickyPolicy.isBootLoopTripped(guard) ->
                "Paused • Boot-loop guard tripped (${guard.consecutiveFailures} failed launches)"
            guard.mode == OneOsStickyPolicy.Mode.STICKY ->
                "Active • Persists every reboot (${guard.cooldownSeconds}s cancelable grace period)"
            guard.mode == OneOsStickyPolicy.Mode.ONE_SHOT ->
                "Armed • Boots guest once on next reboot (${guard.cooldownSeconds}s grace period)"
            else ->
                "Off • Automatically boots your guest on every reboot (separate from Super Storage)"
        }

        row(boot, "oneos", "Auto-Boot", oneOsSummary, OuiIcons.drawable.ic_oui_lock, hostSupported) {
            startActivity(Intent(ctx, OneOsStickyActivity::class.java))
        }
        row(boot, "dsu", "DSU Sticky", "Native AOSP DSU • Persistent DSU boot", OuiIcons.drawable.ic_oui_folder_open) {
            startActivity(Intent(ctx, NativeDsuActivity::class.java))
        }

        val storage = PreferenceCategory(ctx).apply { title = "Persistent storage • Super Storage"; screen.addPreference(this) }
        row(
            storage,
            "super",
            "Super Storage",
            if (hostSupported) {
                "Installs the guest system in leftover super space so it survives /data factory resets. Installing a new guest replaces the previous one and resets ${SuperStickyPolicy.GUEST_DATA_DIR}."
            } else {
                "Unavailable • Requires One UI 8.0+ (API 36)"
            },
            OuiIcons.drawable.ic_oui_manage_storage_outline,
            hostSupported,
        ) {
            startActivity(Intent(ctx, SuperStickyActivity::class.java))
        }

        val info = PreferenceCategory(ctx).apply { title = "How it works"; screen.addPreference(this) }
        row(
            info,
            "sticky_how_it_works",
            "Reboot persistence & recovery",
            "Auto-Boot persists every reboot as the first system that boots. If you run into a bootloop or issue, restore your stock firmware via Odin3/Odin4 while keeping HOME_CSC to preserve your data. Note: restoring stock firmware will delete the guest stored in leftover super space.",
            0,
        )
        row(
            info,
            "sticky_user_manual",
            "Open User manual",
            "Full TwiceOS guide for Auto-Boot, Super Storage, guest mode, and recovery.",
            OuiIcons.drawable.ic_oui_folder_open,
        ) {
            startActivity(Intent(ctx, UserManualActivity::class.java))
        }
        screen.addBottomInset()
        preferenceScreen = screen
    }

    private fun confirmReturnToOneUi() {
        AlertDialog.Builder(requireContext())
            .setTitle("Back to One UI")
            .setMessage("Return to Samsung One UI now?")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Return") { _, _ ->
                Toast.makeText(requireContext(), "Returning to One UI…", Toast.LENGTH_SHORT).show()
                thread(name = "twiceos-return-oneui") {
                    RootShell("/system/bin/sh /data/local/tmp/oneos/return_to_oneui.sh")
                        .run(null, {}, { 30_000L }, 60_000L)
                }
            }
            .show()
    }
}
