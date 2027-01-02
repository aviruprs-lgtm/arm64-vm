package io.github.jherobred.pane

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.Locale

/**
 * Read-only Windows installation media inspector.
 * Supports ISO9660 primary descriptors and Joliet supplementary descriptors.
 * It deliberately does not infer guest architecture from the ISO filename.
 */
object WindowsIsoInspector {
    data class Report(
        val architecture: String,
        val hasSetup: Boolean,
        val hasBootWim: Boolean,
        val installImage: String,
        val hasArm64Bootloader: Boolean,
        val hasX64Bootloader: Boolean,
        val isLegacyBiosMedia: Boolean
    ) {
        fun summary() = buildString {
            append("Architecture: ").append(architecture)
            append("\nWindows Setup: ").append(if (hasSetup) "present" else "missing")
            append("\nWinPE boot.wim: ").append(if (hasBootWim) "present" else "missing")
            append("\nLegacy BIOS installer: ").append(if (isLegacyBiosMedia) "present" else "missing")
            append("\nInstall image: ").append(installImage.ifEmpty { "missing" })
            append("\nUEFI ARM64 loader: ").append(if (hasArm64Bootloader) "present" else "missing")
            append("\nUEFI x64 loader: ").append(if (hasX64Bootloader) "present" else "missing")
        }
    }

    private data class Entry(val name: String, val extent: Long, val size: Long, val directory: Boolean)
    private data class VolumeRoot(val root: Entry, val joliet: Boolean)

    private const val SECTOR = 2048
    private const val MAX_DIRECTORY_BYTES = 64 * 1024 * 1024
    private const val MAX_ENTRIES = 300_000
    private const val MAX_DEPTH = 24

    fun inspect(file: File): Report {
        require(file.isFile && file.length() >= 40L * SECTOR) {
            "The selected file is too small to be a valid Windows installation image."
        }
        RandomAccessFile(file, "r").use { iso ->
            val volume = findVolumeRoot(iso)
            val files = LinkedHashMap<String, Entry>()
            val visited = HashSet<Pair<Long, Boolean>>()
            var count = 0

            fun walk(dir: Entry, prefix: String, depth: Int) {
                require(depth <= MAX_DEPTH) { "ISO directory nesting exceeds the safe inspection limit." }
                if (!visited.add(dir.extent to volume.joliet)) return
                require(dir.size in 1..MAX_DIRECTORY_BYTES.toLong()) {
                    "ISO directory is too large for safe inspection."
                }
                val offset = Math.multiplyExact(dir.extent, SECTOR.toLong())
                require(offset >= 0 && offset + dir.size <= iso.length()) {
                    "ISO directory points outside the selected image."
                }
                val bytes = ByteArray(dir.size.toInt())
                iso.seek(offset)
                iso.readFully(bytes)
                var pos = 0
                while (pos < bytes.size) {
                    val length = bytes[pos].toInt() and 0xff
                    if (length == 0) {
                        pos = ((pos / SECTOR) + 1) * SECTOR
                        continue
                    }
                    require(length >= 34 && pos + length <= bytes.size) {
                        "The ISO contains a malformed directory record."
                    }
                    val entry = parseRecord(bytes, pos, length, volume.joliet)
                    pos += length
                    if (entry.name == "." || entry.name == "..") continue
                    val path = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                    if (!entry.directory) files[path.uppercase(Locale.ROOT)] = entry
                    count++
                    require(count <= MAX_ENTRIES) { "ISO contains too many directory entries to inspect safely." }
                    if (entry.directory) walk(entry, path, depth + 1)
                }
            }

            walk(volume.root, "", 0)
            fun find(vararg paths: String): Entry? =
                paths.firstNotNullOfOrNull { files[it.uppercase(Locale.ROOT)] }

            val setupEntry = files.entries.firstOrNull { (path, _) ->
                path == "SETUP.EXE" || path.endsWith("/SETUP.EXE")
            }?.value
            val setup = setupEntry != null
            val bootWim = find("SOURCES/BOOT.WIM") != null
            val installEntry = find("SOURCES/INSTALL.WIM", "SOURCES/INSTALL.ESD")
                ?: files.entries.firstOrNull { (path, _) ->
                    path.startsWith("SOURCES/INSTALL") && path.endsWith(".SWM")
                }?.value
            val install = when {
                find("SOURCES/INSTALL.WIM") != null -> "sources/install.wim"
                find("SOURCES/INSTALL.ESD") != null -> "sources/install.esd"
                installEntry != null -> "sources/install*.swm"
                else -> ""
            }

            val armEntry = find("EFI/BOOT/BOOTAA64.EFI")
            val x64Entry = find("EFI/BOOT/BOOTX64.EFI")
            val x86Entry = find("EFI/BOOT/BOOTIA32.EFI")
            val arm = armEntry?.let { peMachine(iso, it) == 0xAA64 } == true
            val x64 = x64Entry?.let { peMachine(iso, it) == 0x8664 } == true
            val x86 = x86Entry?.let { peMachine(iso, it) == 0x014c } == true

            val legacyBios = find("I386/SETUPLDR.BIN") != null &&
                find("I386/NTDETECT.COM") != null && find("I386/TXTSETUP.SIF") != null

            require(setup || legacyBios) {
                "No Windows Setup executable or complete legacy I386 text-mode setup loader was found. " +
                    "The ISO may use an unsupported filesystem layout or may not be Windows installation media."
            }
            require(legacyBios || (bootWim && install.isNotEmpty())) {
                "Windows installation media is incomplete: expected SOURCES/BOOT.WIM and INSTALL.WIM, INSTALL.ESD, or INSTALL*.SWM."
            }

            val setupMachine = setupEntry?.let { peMachine(iso, it) }
            val architecture = when {
                arm -> "ARM64"
                x64 -> "X64"
                x86 -> "X86"
                legacyBios -> "X86"
                setupMachine == 0xAA64 -> "ARM64"
                setupMachine == 0x8664 -> "X64"
                setupMachine == 0x014c -> "X86"
                else -> throw IllegalArgumentException(
                    "Windows Setup was found, but its guest architecture could not be identified. " +
                        "The Setup executable alone may be architecture-neutral; a matching EFI bootloader is required."
                )
            }
            return Report(architecture, setup, bootWim, install, arm, x64, legacyBios)
        }
    }

    private fun findVolumeRoot(iso: RandomAccessFile): VolumeRoot {
        val sector = ByteArray(SECTOR)
        var primary: VolumeRoot? = null
        var joliet: VolumeRoot? = null
        var udfAnchor = false
        for (lba in 16L..255L) {
            val offset = lba * SECTOR
            if (offset + SECTOR > iso.length()) break
            iso.seek(offset)
            iso.readFully(sector)
            val type = sector[0].toInt() and 0xff
            if (String(sector, 1, 5, Charsets.US_ASCII) == "CD001" &&
                (sector[6].toInt() and 0xff) == 1) {
                when (type) {
                    1 -> if (primary == null) primary = rootFromDescriptor(sector, false)
                    2 -> {
                        // Joliet escape sequences: %/@, %/C or %/E.
                        if (sector[88] == '%'.code.toByte() && sector[89] == '/'.code.toByte() &&
                            sector[90].toInt().toChar() in charArrayOf('@', 'C', 'E')) {
                            joliet = rootFromDescriptor(sector, true)
                        }
                    }
                    255 -> break
                }
            }
            // UDF Volume Recognition Sequence identifiers are BEA01, NSR02/NSR03, TEA01.
            val id = String(sector, 1, 5, Charsets.US_ASCII)
            if (id == "BEA01" || id == "NSR02" || id == "NSR03") udfAnchor = true
        }
        return joliet ?: primary ?: throw IllegalArgumentException(
            if (udfAnchor)
                "This image uses UDF without a readable ISO9660/Joliet directory. UDF-only media needs the UDF reader; this build cannot safely inspect it yet."
            else "No ISO9660 primary or Joliet volume descriptor was found. The selected file may not be an ISO image."
        )
    }

    private fun rootFromDescriptor(sector: ByteArray, joliet: Boolean): VolumeRoot {
        val length = sector[156].toInt() and 0xff
        require(length >= 34) { "ISO volume descriptor has no valid root directory." }
        return VolumeRoot(parseRecord(sector, 156, length, joliet), joliet)
    }

    private fun parseRecord(bytes: ByteArray, start: Int, length: Int, joliet: Boolean): Entry {
        require(length >= 34 && start + length <= bytes.size) { "Invalid ISO directory record." }
        val extent = u32le(bytes, start + 2)
        val size = u32le(bytes, start + 10)
        val flags = bytes[start + 25].toInt() and 0xff
        val idLength = bytes[start + 32].toInt() and 0xff
        require(idLength > 0 && 33 + idLength <= length) { "Invalid ISO file identifier." }
        val raw = bytes.copyOfRange(start + 33, start + 33 + idLength)
        val name = when {
            idLength == 1 && raw[0].toInt() == 0 -> "."
            idLength == 1 && raw[0].toInt() == 1 -> ".."
            joliet -> String(raw, Charset.forName("UTF-16BE")).substringBefore(';').trimEnd('.')
            else -> String(raw, Charsets.US_ASCII).substringBefore(';').trimEnd('.')
        }
        return Entry(name, extent, size, (flags and 0x02) != 0)
    }

    private fun u32le(b: ByteArray, p: Int): Long =
        (b[p].toLong() and 0xff) or
            ((b[p + 1].toLong() and 0xff) shl 8) or
            ((b[p + 2].toLong() and 0xff) shl 16) or
            ((b[p + 3].toLong() and 0xff) shl 24)

    private fun peMachine(iso: RandomAccessFile, entry: Entry): Int? {
        if (entry.size < 256) return null
        val base = entry.extent * SECTOR
        if (base + 256 > iso.length()) return null
        val header = ByteArray(64)
        iso.seek(base)
        iso.readFully(header)
        if (header[0] != 'M'.code.toByte() || header[1] != 'Z'.code.toByte()) return null
        val peOffset = u32le(header, 0x3c)
        if (peOffset > entry.size - 6 || base + peOffset + 6 > iso.length()) return null
        val pe = ByteArray(6)
        iso.seek(base + peOffset)
        iso.readFully(pe)
        if (pe[0] != 'P'.code.toByte() || pe[1] != 'E'.code.toByte() ||
            pe[2] != 0.toByte() || pe[3] != 0.toByte()) return null
        return (pe[4].toInt() and 0xff) or ((pe[5].toInt() and 0xff) shl 8)
    }
}
