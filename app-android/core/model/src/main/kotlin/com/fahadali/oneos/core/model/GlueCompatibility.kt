package com.fahadali.oneos.core.model

/**
 * Read-only route selection. A route is a requirement for a future native installer,
 * NOT authorization to flash. The inherited catalog ships no validated native installer.
 */
object GlueCompatibility {
    enum class Route(val label: String) {
        UNKNOWN_DEVICE("Unrecognized device — no native installation"),
        UNKNOWN_BOOT("Unverified boot state — no native installation"),
        OEM_SIGNED("OEM-authorized signed package only"),
        CUSTOM_TRUST("Existing custom trust — verify exact signing chain"),
        VIRTUAL_AB("Virtual A/B — device-specific snapshot-aware installer"),
        AB_DYNAMIC("A/B dynamic — device-specific slot-aware installer"),
        SINGLE_DYNAMIC("Single-slot dynamic — device-specific recovery installer"),
        RETROFIT_DYNAMIC("Retrofitted dynamic — exact device recovery installer"),
        STATIC("Static partitions — exact device recovery installer"),
        UNKNOWN_LAYOUT("Unknown partition layout — no native installation"),
    }

    data class Facts(
        val model: String,
        val device: String,
        val vendorModel: String,
        val bootloader: String,
        val soc: String,
        val lock: String,
        val verifiedBoot: String,
        val dynamic: String,
        val retrofit: String,
        val ab: String,
        val virtualAb: String,
        val superPresent: Boolean?,
        val systemPresent: Boolean?,
        val dsuAvailable: Boolean,
    )

    data class Plan(val profile: PhoneProfile?, val route: Route, val fallback: String) {
        // Intentionally invariant until there is an independently validated native payload registry.
        val canOverride: Boolean get() = false
        fun describe(): String = buildString {
            append(profile?.label ?: "Unrecognized phone")
            append("\nStrategy: ").append(route.label)
            append("\nFallback: ").append(fallback)
            append("\nGlue Mode is blocked until an exact firmware/ROM installer, signing and recovery path are validated.")
        }
    }

    private fun flag(s: String): Boolean? = when (s.trim().lowercase()) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
    }

    fun select(f: Facts): Plan {
        val fallback = if (f.dsuAvailable)
            "Test native DSU; use Sticky Mode only after a successful guest boot."
        else "Native DSU not confirmed; retain One UI and use the supported legacy guest backend if available."
        val profile = Profiles.resolve(f.model, f.device, f.soc).profile
        val code = CustomRomRule.family(CustomRomRule.code(f.model))
        val vendorCode = CustomRomRule.family(CustomRomRule.code(f.vendorModel))
        val bl = f.bootloader.trim().uppercase()
        val sameBoot = code.isNotBlank() && (bl.startsWith(code) ||
            (code.endsWith("U") && bl.startsWith(code.dropLast(1) + "W")))
        if (profile == null || !profile.enabled || code.isBlank() || code != vendorCode ||
            !CustomRomRule.samsungBootloader(bl) || !sameBoot) {
            return Plan(null, Route.UNKNOWN_DEVICE, "Keep the host; no verified device-specific path.")
        }
        fun plan(route: Route) = Plan(profile, route, fallback)
        val locked = flag(f.lock)
        val vb = f.verifiedBoot.trim().lowercase()
        if (locked == true && vb == "green") return plan(Route.OEM_SIGNED)
        if (locked == true && vb == "yellow") return plan(Route.CUSTOM_TRUST)
        if (locked != false || vb != "orange") return plan(Route.UNKNOWN_BOOT)
        val dynamic = flag(f.dynamic)
        val retrofit = flag(f.retrofit)
        val ab = flag(f.ab)
        val virtual = flag(f.virtualAb)
        if (virtual == true && (ab != true || dynamic != true)) return plan(Route.UNKNOWN_LAYOUT)
        if (retrofit == true) return plan(if (dynamic == true && ab != null) Route.RETROFIT_DYNAMIC else Route.UNKNOWN_LAYOUT)
        if (dynamic == true && f.superPresent == true) {
            return plan(when {
                virtual == true -> Route.VIRTUAL_AB
                ab == true -> Route.AB_DYNAMIC
                ab == false -> Route.SINGLE_DYNAMIC
                else -> Route.UNKNOWN_LAYOUT
            })
        }
        if (dynamic == false && f.superPresent == false && f.systemPresent == true &&
            virtual != true && retrofit != true) return plan(Route.STATIC)
        return plan(Route.UNKNOWN_LAYOUT)
    }

    /** Strict fixed-key probe parser. Never interpret output as shell arguments. */
    fun fromProbe(output: String): Facts {
        val values = output.lineSequence().mapNotNull { line ->
            val i = line.indexOf('=')
            if (i <= 0) null else line.substring(0, i) to line.substring(i + 1).trim()
        }.groupBy({ it.first }, { it.second })
        fun v(k: String): String = values[k]?.singleOrNull().orEmpty()
        val soc = SocRules.resolve(SocProps(model = v("soc"), platform = v("platform"))).model
        return Facts(v("model"), v("device"), v("vendor_model"), v("bootloader"), soc,
            v("locked"), v("verified"), v("dynamic"), v("retrofit"), v("ab"), v("virtual"),
            flag(v("super")), flag(v("system")), flag(v("dsu")) == true)
    }
}
