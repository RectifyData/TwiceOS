package com.fahadali.oneos.ui

import android.os.Bundle
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.fahadali.oneos.R
import com.fahadali.oneos.core.model.SuperStickyPolicy
import dev.oneuiproject.oneui.R as OuiIcons

/** Built-in TwiceOS user manual using Samsung's SESL9 preference layout. */
class UserManualActivity : ToolbarActivity() {
    override val screenTitle: CharSequence get() = "User manual"
    override val preferenceInsets = true
    override val layoutRes: Int get() = R.layout.activity_systems
    override fun createFragment(): Fragment = UserManualFragment()
}

class UserManualFragment : InsetPreferenceFragment() {
    override fun onCreatePreferences(state: Bundle?, rootKey: String?) {
        val ctx = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(ctx)

        fun section(title: String) = PreferenceCategory(ctx).apply {
            this.title = title
            screen.addPreference(this)
        }

        fun entry(group: PreferenceCategory, key: String, title: String, body: String, icon: Int = 0) {
            group.addDescribedPreference(Preference(ctx).apply {
                this.key = key
                this.title = title
                this.summary = body
                isSelectable = false
                isIconSpaceReserved = icon != 0
                if (icon != 0) setIcon(icon)
            })
        }

        val overview = section("Getting started")
        entry(
            overview,
            "manual_requirements",
            "Requirements",
            "TwiceOS Sticky Mode requires a rooted Samsung Galaxy running One UI 8.0 or newer (Android API 36+).",
            OuiIcons.drawable.ic_oui_lock,
        )
        entry(
            overview,
            "manual_where",
            "Where to find Sticky Mode",
            "Open Settings > More > Sticky Mode to configure Auto-Boot, Super Storage, or DSU Sticky.",
            OuiIcons.drawable.ic_oui_folder_open,
        )

        val modes = section("Sticky Mode options")
        entry(
            modes,
            "manual_autoboot",
            "Auto-Boot",
            "Persists every reboot as the first system that boots. Includes a cancelable countdown notification to stay in One UI and a boot-loop circuit breaker that pauses Auto-Boot after repeated failures.",
            OuiIcons.drawable.ic_oui_refresh,
        )
        entry(
            modes,
            "manual_super",
            "Super Storage",
            "Stores the guest system image in leftover super partition space (twiceos_guest) so a /data-only factory reset does not erase the guest system. Installing a new guest replaces any previous guest in super and resets guest data stored at ${SuperStickyPolicy.GUEST_DATA_DIR}.",
            OuiIcons.drawable.ic_oui_manage_storage_outline,
        )

        val guest = section("Inside the guest system")
        entry(
            guest,
            "manual_guest_prop",
            "Guest mode (ro.twiceos.guest=1)",
            "When booted into the guest, TwiceOS declares ro.twiceos.guest=1 and shows guest-specific options such as addons and Back to One UI. Installing another guest from inside the guest is blocked — return to One UI first.",
        )

        val recovery = section("Recovery & firmware")
        entry(
            recovery,
            "manual_odin",
            "Bootloop recovery (Odin3 / Odin4)",
            "If you run into a bootloop or issue, restore your stock firmware via Odin3/Odin4 while keeping HOME_CSC to preserve your personal data.",
            OuiIcons.drawable.ic_oui_lock,
        )
        entry(
            recovery,
            "manual_stock_fw",
            "Important: Stock firmware deletes Super Storage guest",
            "Restoring stock firmware (or flashing a full super image / OEM OTA that rewrites super) will delete the guest system stored in leftover super space.",
        )

        screen.addBottomInset()
        preferenceScreen = screen
    }
}
