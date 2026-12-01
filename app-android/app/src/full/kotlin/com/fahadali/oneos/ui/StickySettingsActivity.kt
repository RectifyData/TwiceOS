package com.fahadali.oneos.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.fahadali.oneos.R
import dev.oneuiproject.oneui.R as OuiIcons

/** Sticky options use the same Samsung preference surface as Advanced. */
class StickySettingsActivity : ToolbarActivity() {
    override val screenTitle: CharSequence get() = "Sticky Mode"
    override val preferenceInsets = true
    override val layoutRes: Int get() = R.layout.activity_systems
    override fun createFragment(): Fragment = StickySettingsFragment()
}

class StickySettingsFragment : InsetPreferenceFragment() {
    override fun onCreatePreferences(state: Bundle?, rootKey: String?) {
        val ctx = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(ctx)
        val boot = PreferenceCategory(ctx).apply { title = "Boot options"; screen.addPreference(this) }
        fun row(group: PreferenceCategory, id: String, name: String, detail: String, icon: Int, action: () -> Unit) {
            group.addDescribedPreference(Preference(ctx).apply {
                key = id; title = name; summary = detail; setIcon(icon)
                setOnPreferenceClickListener { action(); true }
            })
        }
        row(boot, "dsu", "DSU Sticky", "Experimental • Native persistent DSU boot", OuiIcons.drawable.ic_oui_folder_open) {
            startActivity(Intent(ctx, NativeDsuActivity::class.java))
        }
        row(boot, "oneos", "OneOS Sticky", "Risky • Planned • Automatic guest startup is not available", OuiIcons.drawable.ic_oui_lock) {
            AlertDialog.Builder(requireContext())
                .setTitle("OneOS Sticky — risky")
                .setMessage("Automatic framework switching can fail and leave the device unusable. This option remains unavailable until recovery safeguards are implemented and tested.")
                .setPositiveButton(android.R.string.ok, null).show()
        }
        val storage = PreferenceCategory(ctx).apply { title = "Storage options"; screen.addPreference(this) }
        row(storage, "super", "Super Sticky", "High risk • Read-only ROM fit and capacity scanner", OuiIcons.drawable.ic_oui_manage_storage_outline) {
            startActivity(Intent(ctx, SuperStickyActivity::class.java))
        }
        screen.addBottomInset()
        preferenceScreen = screen
    }
}
