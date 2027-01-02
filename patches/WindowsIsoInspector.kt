package io.github.jherobred.pane

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.Locale

/**
 * Read-only ISO9660 inspection for local Windows installation media.
 *
 * This intentionally does not mount, modify, or extract the image. It validates the
 * El Torito/UEFI boot files and required Windows setup payload before any future
 * servicing stage is allowed to run.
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
        fun summary(): String = buildString {
            append("Architecture: ").append(architecture)
            append("\nWindows Setup: ").append(if (hasSetup) "present" else "missing")
            append("\nWinPE boot.wim: ").append(if (hasBootWim) "present" else "missing")
            append("\nLegacy BIOS installer: ").append(if (isLegacyBiosMedia) "present" else "missing")
            append("\nInstall image: ").append(installImage)
            append("\nUEFI ARM64 loader: ").append(if (hasArm64Bootloader) "present" else "missing")
            if (hasX64Bootloader) append("\nUEFI x64 loader: present")
        }
    }

    private data class Entry(val name: String, val extent: Long, val size: Long, val directory: Boolean)

    private const val SECTOR = 2048
    private const val MAX_DIRECTORY_BYTES = 32 * 1024 * 1024
    private const val MAX_ENTRIES = 200_000
    private const val MAX_DEPTH = 16

    fun inspect(file: File): Report {
        require(file.isFile && file.length() >= 40L * SECTOR) { "The selected file is too small to be a Windows ISO." }
        RandomAccessFile(file, "r").use { iso ->
            val root = findPrimaryVolumeRoot(iso)
            val files = LinkedHashMap<String, Entry>()
            val visited = HashSet<Long>()
            var count = 0

            fun walk(dir: Entry, prefix: String, depth: Int) {
                require(depth <= MAX_DEPTH) { "ISO directory nesting is unexpectedly deep." }
                val key = dir.extent
                if (!visited.add(key)) return
                require(dir.size in 1..MAX_DIRECTORY_BYTES.toLong()) {
                    "ISO directory is too large for safe inspection."
                }
                val offset = Math.multiplyExact(dir.extent, SECTOR.toLong())
                require(offset >= 0 && offset + dir.size <= iso.length()) { "ISO directory points outside the image." }
                val bytes = ByteArray(dir.size.toInt())
                iso.seek(offset)
                iso.readFully(bytes)
                var pos = 0
                while (pos < bytes.size) {
                    val recordLength = bytes[pos].toInt() and 0xff
                    if (recordLength == 0) {
                        pos = ((pos / SECTOR) + 1) * SECTOR
                        continue
                    }
                    if (recordLength < 34 || pos + recordLength > bytes.size) {
                        throw IllegalArgumentException("The ISO contains a malformed directory record.")
                    }
                    val record = parseRecord(bytes, pos, recordLength)
                    pos += recordLength
                    if (record.name == "." || record.name == "..") continue
                    val path = if (prefix.isEmpty()) record.name else "$prefix/${record.name}"
                    if (!record.directory) files[path.uppercase(Locale.ROOT)] = record
                    count++
                    require(count <= MAX_ENTRIES) { "ISO contains too many directory entries to inspect safely." }
                    if (record.directory) walk(record, path, depth + 1)
                }
            }

            walk(root, "", 0)
            fun has(path: String) = files.containsKey(path.uppercase(Locale.ROOT))
            // Tiny/custom Windows media may place setup.exe below SOURCES or another\n            // directory. Match the executable by basename as well as conventional paths.\n            val setupEntry = files.entries.firstOrNull { (path, _) ->\n                path == "SETUP.EXE" || path.endsWith("/SETUP.EXE")\n            }?.value\n            val setup = setupEntry != null || has("I386/SETUP.EXE") || has("AMD64/SETUP.EXE")
            val bootWim = has("SOURCES/BOOT.WIM")
            // Windows 2000/XP/Server 2003 and other pre-WinPE media use the
            // text-mode BIOS loader instead of boot.wim + install.wim.
            val legacyBios = has("I386/SETUPLDR.BIN") &&
                has("I386/NTDETECT.COM") && has("I386/TXTSETUP.SIF")
            val install = when {
                has("SOURCES/INSTALL.WIM") -> "sources/install.wim"
                has("SOURCES/INSTALL.ESD") -> "sources/install.esd"
                else -> ""
            }
            val armPath = "EFI/BOOT/BOOTAA64.EFI"
            val x64Path = "EFI/BOOT/BOOTX64.EFI"
            val x86Path = "EFI/BOOT/BOOTIA32.EFI"
            val arm = files[armPath]?.let { isArm64Pe(iso, it) } == true
            val x64 = files[x64Path]?.let { isX64Pe(iso, it) } == true
            val x86 = files[x86Path]?.let { peMachine(iso, it) == 0x014c } == true
            val setupMachine = setupEntry?.let { peMachine(iso, it) }

            require(setup || legacyBios) { "No Windows Setup executable or legacy I386 text-mode setup loader was found." }
            require(legacyBios || bootWim) { "This ISO has no sources/boot.wim and no supported legacy BIOS loader." }
            require(legacyBios || install.isNotEmpty()) { "This ISO has neither sources/install.wim nor sources/install.esd." }
            val architecture = when {
                arm || setupMachine == 0xAA64 -> "ARM64"
                x64 || setupMachine == 0x8664 -> "X64"
                x86 || setupMachine == 0x014c || legacyBios -> "X86"
                else -> throw IllegalArgumentException("Could not identify the Windows setup architecture from its PE headers or UEFI boot files.")
            }
            return Report(architecture, setup, bootWim, install, arm, x64, legacyBios)
        }
    }

    private fun findPrimaryVolumeRoot(iso: RandomAccessFile): Entry {
        val sector = ByteArray(SECTOR)
        for (lba in 16L..63L) {
            val offset = lba * SECTOR
            if (offset + SECTOR > iso.length()) break
            iso.seek(offset)
            iso.readFully(sector)
            if (String(sector, 1, 5, Charsets.US_ASCII) != "CD001" || (sector[6].toInt() and 0xff) != 1) continue
            when (sector[0].toInt() and 0xff) {
                1 -> {
                    val length = sector[156].toInt() and 0xff
                    require(length >= 34) { "ISO primary volume descriptor has no valid root directory." }
                    return parseRecord(sector, 156, length)
                }
                255 -> break
            }
        }
        throw IllegalArgumentException("No ISO9660 primary volume descriptor was found. UDF-only images are not supported by this inspector.")
    }

    private fun parseRecord(bytes: ByteArray, start: Int, length: Int): Entry {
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
            else -> String(raw, Charset.forName("US-ASCII")).substringBefore(';').trimEnd('.')
        }
        return Entry(name, extent, size, (flags and 0x02) != 0)
    }

    private fun u32le(b: ByteArray, p: Int): Long =
        (b[p].toLong() and 0xff) or
        ((b[p + 1].toLong() and 0xff) shl 8) or
        ((b[p + 2].toLong() and 0xff) shl 16) or
        ((b[p + 3].toLong() and 0xff) shl 24)

    private fun isArm64Pe(iso: RandomAccessFile, entry: Entry) = peMachine(iso, entry) == 0xAA64
    private fun isX64Pe(iso: RandomAccessFile, entry: Entry) = peMachine(iso, entry) == 0x8664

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
        if (pe[0] != 'P'.code.toByte() || pe[1] != 'E'.code.toByte() || pe[2] != 0.toByte() || pe[3] != 0.toByte()) return null
        return (pe[4].toInt() and 0xff) or ((pe[5].toInt() and 0xff) shl 8)
    }
}
