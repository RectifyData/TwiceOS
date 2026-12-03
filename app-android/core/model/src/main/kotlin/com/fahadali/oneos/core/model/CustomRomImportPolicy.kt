package com.fahadali.oneos.core.model

/**
 * On-device custom ROM archive inspection and pure-Kotlin sdat2img transfer-list
 * parsing for TwiceOS's "Import custom ROM" flow.
 */
object CustomRomImportPolicy {
    enum class ArchiveFormat {
        PAYLOAD_BIN,
        BROTLI_DAT,
        RAW_DAT,
        RAW_IMAGE,
        UNSUPPORTED,
    }

    const val BLOCK_SIZE = 4096L

    /** Partitions TwiceOS extracts from a device-specific custom ROM archive. */
    val TARGET_PARTITIONS = listOf("system", "system_ext", "product")

    data class ArchiveInspection(
        val format: ArchiveFormat,
        val partitions: List<String>,
        val error: String? = null,
    ) {
        val targetPartitions: List<String>
            get() = TARGET_PARTITIONS.filter { it in partitions }
    }

    fun payloadDumperArgs(partitions: List<String> = TARGET_PARTITIONS): String =
        partitions.joinToString(",")

    fun superStorageCommand(imageName: String, sha256: String, group: String = "main", reserveMib: Int = 1024): String {
        val safeName = imageName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "system.raw" }
        val safeGroup = if (group.matches(Regex("[A-Za-z0-9._-]+"))) group else "main"
        val safeReserve = reserveMib.coerceAtLeast(256)
        return "python3 scripts/super-sticky-offline.py --super super.img " +
            "--guest $safeName --group $safeGroup --reserve-mib $safeReserve " +
            "--build --output super-with-guest.img --guest-sha256 ${sha256.lowercase()}"
    }

    data class TransferCommand(val op: String, val ranges: List<LongRange>)

    data class TransferPlan(
        val version: Int,
        val totalBlocks: Long,
        val commands: List<TransferCommand>,
    ) {
        val outputBytes: Long get() = totalBlocks * BLOCK_SIZE
    }

    fun inspectZipEntries(entryNames: Set<String>): ArchiveInspection {
        if ("payload.bin" in entryNames) {
            return ArchiveInspection(ArchiveFormat.PAYLOAD_BIN, listOf("payload.bin"))
        }
        val datBr = entryNames.filter { it.endsWith(".new.dat.br") }.sorted()
        if (datBr.isNotEmpty()) {
            val parts = datBr.map { it.removeSuffix(".new.dat.br") }
            val missing = parts.filter { "$it.transfer.list" !in entryNames }
            if (missing.isNotEmpty()) {
                return ArchiveInspection(
                    ArchiveFormat.UNSUPPORTED,
                    emptyList(),
                    "Missing transfer.list for: ${missing.joinToString(", ")}",
                )
            }
            return ArchiveInspection(ArchiveFormat.BROTLI_DAT, parts)
        }
        val datRaw = entryNames.filter { it.endsWith(".new.dat") }.sorted()
        if (datRaw.isNotEmpty()) {
            val parts = datRaw.map { it.removeSuffix(".new.dat") }
            val missing = parts.filter { "$it.transfer.list" !in entryNames }
            if (missing.isNotEmpty()) {
                return ArchiveInspection(
                    ArchiveFormat.UNSUPPORTED,
                    emptyList(),
                    "Missing transfer.list for: ${missing.joinToString(", ")}",
                )
            }
            return ArchiveInspection(ArchiveFormat.RAW_DAT, parts)
        }
        return ArchiveInspection(
            ArchiveFormat.UNSUPPORTED,
            emptyList(),
            "Unsupported ROM zip: expected payload.bin or *.new.dat.br + *.transfer.list.",
        )
    }

    fun parseRangeSet(spec: String): List<LongRange>? {
        val nums = spec.trim().split(',').map { it.toLongOrNull() ?: return null }
        if (nums.isEmpty()) return null
        val count = nums[0].toInt()
        if (count != nums.size - 1 || count % 2 != 0) return null
        val out = ArrayList<LongRange>(count / 2)
        var i = 1
        while (i < nums.size) {
            val start = nums[i]
            val end = nums[i + 1]
            if (start < 0 || end < start) return null
            out.add(start until end)
            i += 2
        }
        return out
    }

    fun parseTransferList(text: String): TransferPlan? {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size < 4) return null
        val version = lines[0].toIntOrNull() ?: return null
        if (version !in 1..4) return null
        val startIdx = if (version >= 2) 4 else 2
        var maxBlock = 0L
        val commands = mutableListOf<TransferCommand>()
        for (line in lines.drop(startIdx)) {
            val space = line.indexOf(' ')
            if (space <= 0) continue
            val op = line.substring(0, space)
            if (op !in setOf("new", "erase", "zero")) continue
            val ranges = parseRangeSet(line.substring(space + 1)) ?: return null
            for (r in ranges) {
                val endExclusive = r.last + 1L
                if (endExclusive > maxBlock) maxBlock = endExclusive
            }
            commands.add(TransferCommand(op, ranges))
        }
        return TransferPlan(version, maxBlock, commands)
    }

    fun hasEnoughTempSpace(freeBytes: Long, estimatedOutputBytes: Long): Boolean =
        freeBytes > 0 && estimatedOutputBytes > 0 && freeBytes >= estimatedOutputBytes + (2L shl 30)

    data class AutoPatchPlan(
        val family: String,
        val packageSetId: String,
        val sdk: Int?,
        val displayId: String,
    )

    /**
     * Inspect a custom ROM's build.prop text to auto-detect its OS family and
     * pick the matching TwiceOS guard/overlay PackageSet for auto-patching.
     */
    fun buildAutoPatchPlan(buildPropText: String): AutoPatchPlan {
        val props = buildPropText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && '=' in it }
            .associate { line ->
                val i = line.indexOf('=')
                line.substring(0, i).trim() to line.substring(i + 1).trim()
            }
        val family = when {
            props.keys.any { it.startsWith("ro.infinity.") } -> "infinityx"
            props.keys.any { it.startsWith("ro.lineage.") } -> "lineage"
            props.keys.any { it.startsWith("ro.miui.") } -> "hyperos"
            props.keys.any { it.startsWith("ro.oplus.") } -> "coloros"
            props["ro.product.system.brand"].equals("nothing", ignoreCase = true) -> "nothing"
            else -> "pixelos"
        }
        val packageSetId = when (family) {
            "infinityx" -> PackageSets.ID_INFINITYX
            "lineage" -> PackageSets.ID_LINEAGE
            "hyperos" -> PackageSets.ID_HYPER_F8U
            "coloros" -> PackageSets.ID_X9U_IN_1105_SULTRA
            "nothing" -> PackageSets.ID_NOTHING_A
            else -> PackageSets.ID_PIXELOS
        }
        val sdk = props["ro.build.version.sdk"]?.toIntOrNull()
        val displayId = props["ro.build.display.id"]
            ?: props["ro.system.build.id"]
            ?: "custom-rom"
        return AutoPatchPlan(family, packageSetId, sdk, displayId)
    }
}
