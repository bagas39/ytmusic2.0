import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel

object YtdlpRuntimeSlimmer {

    private val PYTHON_LIB_EXCLUDE_PREFIXES = listOf(
        "usr/lib/libncurses",
        "usr/lib/libcurses",
        "usr/lib/libtermcap",
        "usr/lib/libtinfo",
        "usr/lib/libtic",
        "usr/lib/libmenu",
        "usr/lib/libform",
        "usr/lib/libpanel",
        "usr/lib/libreadline",
        "usr/lib/libc++_shared.so",
        "usr/lib/libsqlite3",
        "usr/lib/liblzma",
        "usr/lib/libbz2",
        "usr/lib/libgdbm",
        "usr/lib/libhistory",
        "usr/lib/libcrypt.so",
        "usr/lib/ossl-modules",
        "usr/lib/engines-3",
        "usr/lib/python3.12/lib-dynload/_curses",
        "usr/lib/python3.12/lib-dynload/readline",
        "usr/lib/python3.12/lib-dynload/_test",
        "usr/lib/python3.12/lib-dynload/_codecs_cn",
        "usr/lib/python3.12/lib-dynload/_codecs_jp",
        "usr/lib/python3.12/lib-dynload/_codecs_kr",
        "usr/lib/python3.12/lib-dynload/_codecs_tw",
        "usr/lib/python3.12/lib-dynload/_codecs_hk",
        "usr/lib/python3.12/lib-dynload/_codecs_iso2022",
        "usr/lib/python3.12/lib-dynload/_sqlite3",
        "usr/lib/python3.12/lib-dynload/_lzma",
        "usr/lib/python3.12/lib-dynload/_bz2",
        "usr/lib/python3.12/lib-dynload/_gdbm",
        "usr/lib/python3.12/lib-dynload/_dbm",
        "usr/lib/python3.12/lib-dynload/_crypt",
        "usr/lib/python3.12/lib-dynload/_decimal",
        "usr/lib/python3.12/lib-dynload/_multiprocessing",
        "usr/lib/python3.12/lib-dynload/_posixshmem",
        "usr/lib/python3.12/lib-dynload/_multibytecodec",
        "usr/lib/python3.12/lib-dynload/_ctypes_test",
        "usr/lib/python3.12/lib-dynload/_xxtestfuzz",
        "usr/lib/python3.12/lib-dynload/_xxinterpchannels",
        "usr/lib/python3.12/lib-dynload/_xxsubinterpreters",
        "usr/lib/python3.12/lib-dynload/xxlimited",
        "usr/lib/python3.12/lib-dynload/xxsubtype",
        "usr/lib/python3.12/lib-dynload/_lsprof",
        "usr/lib/python3.12/lib-dynload/audioop",
        "usr/lib/python3.12/lib-dynload/ossaudiodev",
        "usr/lib/python3.12/lib-dynload/syslog"
    )

    private val PYTHON_STDLIB_EXCLUDE_DIRS = listOf(
        "usr/lib/python3.12/lib2to3",
        "usr/lib/python3.12/pydoc_data",
        "usr/lib/python3.12/unittest",
        "usr/lib/python3.12/ensurepip",
        "usr/lib/python3.12/idlelib",
        "usr/lib/python3.12/tkinter",
        "usr/lib/python3.12/turtledemo",
        "usr/lib/python3.12/venv",
        "usr/lib/python3.12/site-packages/Cryptodome",
        "usr/lib/python3.12/sqlite3",
        "usr/lib/python3.12/multiprocessing",
        "usr/lib/python3.12/xmlrpc",
        "usr/lib/python3.12/wsgiref",
        "usr/lib/python3.12/curses",
        "usr/lib/python3.12/dbm",
        "usr/lib/python3.12/tomllib",
        "usr/lib/python3.12/__phello__"
    )

    private val PYTHON_EXACT_EXCLUDE_FILES = setOf(
        "usr/lib/python3.12/pydoc.py",
        "usr/lib/python3.12/tempfile.py.orig",
        "usr/lib/python3.12/concurrent/futures/process.py",
        "usr/lib/python3.12/lzma.py",
        "usr/lib/python3.12/bz2.py",
        "usr/lib/python3.12/crypt.py",
        "usr/lib/python3.12/doctest.py",
        "usr/lib/python3.12/pdb.py",
        "usr/lib/python3.12/bdb.py",
        "usr/lib/python3.12/cmd.py",
        "usr/lib/python3.12/tarfile.py",
        "usr/lib/python3.12/pickletools.py",
        "usr/lib/python3.12/imaplib.py",
        "usr/lib/python3.12/mailbox.py",
        "usr/lib/python3.12/smtplib.py",
        "usr/lib/python3.12/nntplib.py",
        "usr/lib/python3.12/poplib.py",
        "usr/lib/python3.12/ftplib.py",
        "usr/lib/python3.12/telnetlib.py",
        "usr/lib/python3.12/cgi.py",
        "usr/lib/python3.12/cgitb.py",
        "usr/lib/python3.12/turtle.py",
        "usr/lib/python3.12/profile.py",
        "usr/lib/python3.12/cProfile.py",
        "usr/lib/python3.12/pstats.py",
        "usr/lib/python3.12/trace.py",
        "usr/lib/python3.12/tracemalloc.py",
        "usr/lib/python3.12/plistlib.py",
        "usr/lib/python3.12/wave.py",
        "usr/lib/python3.12/sunau.py",
        "usr/lib/python3.12/aifc.py",
        "usr/lib/python3.12/sndhdr.py",
        "usr/lib/python3.12/imghdr.py",
        "usr/lib/python3.12/chunk.py",
        "usr/lib/python3.12/xdrlib.py",
        "usr/lib/python3.12/antigravity.py",
        "usr/lib/python3.12/this.py",
        "usr/lib/python3.12/_pydatetime.py",
        "usr/lib/python3.12/_pyio.py",
        "usr/etc/inputrc"
    )

    private val PYTHON_KEEP_ENCODINGS = setOf(
        "__init__.py",
        "aliases.py",
        "ascii.py",
        "utf_8.py",
        "utf_8_sig.py",
        "utf_16.py",
        "utf_16_be.py",
        "utf_16_le.py",
        "utf_32.py",
        "utf_32_be.py",
        "utf_32_le.py",
        "latin_1.py",
        "cp1252.py",
        "cp437.py",
        "iso8859_1.py",
        "iso8859_15.py",
        "raw_unicode_escape.py",
        "unicode_escape.py",
        "idna.py",
        "punycode.py",
        "hex_codec.py",
        "base64_codec.py",
        "quopri_codec.py",
        "zlib_codec.py",
        "mbcs.py",
        "oem.py",
        "undefined.py",
        "charmap.py",
        "rot_13.py"
    )

    private val KEEP_EXTRACTOR_FILES = setOf(
        "yt_dlp/extractor/__init__.py",
        "yt_dlp/extractor/extractors.py",
        "yt_dlp/extractor/_extractors.py",
        "yt_dlp/extractor/common.py",
        "yt_dlp/extractor/commonmistakes.py",
        "yt_dlp/extractor/commonprotocols.py",
        "yt_dlp/extractor/generic.py",
        "yt_dlp/extractor/adobepass.py",
        "yt_dlp/extractor/openload.py"
    )

    private val YOUTUBE_IMPORT_REGEX = Regex("""from\s+\.youtube\s+import\s*\([^)]+\)""")
    private val PK_HEADER = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)

    fun shouldExcludePythonEntry(rawName: String): Boolean {
        val name = rawName.replace('\\', '/').trimStart('/').trimEnd('/')
        if (name.startsWith("usr/lib/") && name.endsWith(".a")) {
            return true
        }
        if (name in PYTHON_EXACT_EXCLUDE_FILES) {
            return true
        }
        if (name.startsWith("usr/lib/python3.12/encodings/")) {
            val leaf = name.removePrefix("usr/lib/python3.12/encodings/")
            if (leaf.isNotEmpty() && leaf !in PYTHON_KEEP_ENCODINGS) {
                return true
            }
        }
        if (PYTHON_LIB_EXCLUDE_PREFIXES.any { name.startsWith(it) }) {
            return true
        }
        return PYTHON_STDLIB_EXCLUDE_DIRS.any { dir ->
            name == dir || name.startsWith("$dir/")
        }
    }

    fun shouldKeepYtdlpEntry(rawName: String): Boolean {
        val name = rawName.replace('\\', '/').trimStart('/')
        if (!name.startsWith("yt_dlp/extractor/")) {
            return true
        }
        if (name == "yt_dlp/extractor/lazy_extractors.py") {
            return false
        }
        if (name.startsWith("yt_dlp/extractor/youtube/")) {
            return true
        }
        return name in KEEP_EXTRACTOR_FILES
    }

    fun rewriteExtractorsIndex(originalSource: String): String {
        val match = YOUTUBE_IMPORT_REGEX.find(originalSource)
            ?: throw IllegalStateException(
                "Could not locate `from .youtube import (...)` block in yt_dlp/extractor/_extractors.py"
            )
        return buildString {
            appendLine("# Trimmed for YouTube Music & Generic fallback (full extractors restored on runtime updateYoutubeDL)")
            appendLine(match.value)
            appendLine("from .generic import GenericIE")
        }
    }

    fun slimPythonZip(inputBytes: ByteArray, outputFile: File) {
        outputFile.parentFile?.mkdirs()
        var inputSymlinks = 0
        var keptSymlinks = 0
        var excludedCount = 0

        ZipFile.builder()
            .setSeekableByteChannel(SeekableInMemoryByteChannel(inputBytes))
            .get()
            .use { zipIn ->
                ZipArchiveOutputStream(outputFile).use { zipOut ->
                    zipOut.setLevel(Deflater.BEST_COMPRESSION)
                    val entries = zipIn.entries
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isUnixSymlink) {
                            inputSymlinks++
                        }
                        if (shouldExcludePythonEntry(entry.name)) {
                            excludedCount++
                            continue
                        }
                        if (entry.isUnixSymlink) {
                            keptSymlinks++
                        }

                        val outEntry = ZipArchiveEntry(entry.name).apply {
                            time = entry.time
                            if (entry.unixMode != 0) {
                                unixMode = entry.unixMode
                            }
                            if (entry.externalAttributes != 0L) {
                                externalAttributes = entry.externalAttributes
                            }
                            method = ZipArchiveEntry.DEFLATED
                        }
                        zipOut.putArchiveEntry(outEntry)
                        if (!entry.isDirectory) {
                            zipIn.getInputStream(entry).use { stream ->
                                stream.copyTo(zipOut)
                            }
                        }
                        zipOut.closeArchiveEntry()
                    }
                }
            }

        check(excludedCount > 0) {
            "Expected at least one excluded entry while slimming ${outputFile.name}"
        }
        check(inputSymlinks == 0 || keptSymlinks > 0) {
            "Unix symlinks were lost while slimming ${outputFile.name}"
        }
    }

    fun slimYtdlpZipApp(inputBytes: ByteArray, outputFile: File) {
        val pkOffset = findSignatureOffset(inputBytes, PK_HEADER)
        require(pkOffset >= 0) {
            "Invalid yt-dlp zipapp: PK header signature not found"
        }
        val shebang = inputBytes.copyOfRange(0, pkOffset)
        var rewroteIndex = false

        val repackedZipBytes = ByteArrayOutputStream()
        ZipFile.builder()
            .setSeekableByteChannel(SeekableInMemoryByteChannel(inputBytes))
            .get()
            .use { zipIn ->
                ZipOutputStream(repackedZipBytes).use { zipOut ->
                    zipOut.setLevel(Deflater.BEST_COMPRESSION)
                    val entries = zipIn.entries
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val normalized = entry.name.replace('\\', '/').trimStart('/')
                        if (!shouldKeepYtdlpEntry(normalized)) {
                            continue
                        }

                        val payload = if (normalized == "yt_dlp/extractor/_extractors.py") {
                            val original = zipIn.getInputStream(entry).use {
                                it.readBytes().toString(StandardCharsets.UTF_8)
                            }
                            rewroteIndex = true
                            rewriteExtractorsIndex(original).toByteArray(StandardCharsets.UTF_8)
                        } else if (entry.isDirectory) {
                            null
                        } else {
                            zipIn.getInputStream(entry).use { it.readBytes() }
                        }

                        val outEntry = ZipEntry(entry.name).apply {
                            time = entry.time
                        }
                        zipOut.putNextEntry(outEntry)
                        if (payload != null) {
                            zipOut.write(payload)
                        }
                        zipOut.closeEntry()
                    }
                }
            }

        check(rewroteIndex) {
            "yt_dlp/extractor/_extractors.py was not found inside yt-dlp zipapp"
        }

        outputFile.parentFile?.mkdirs()
        outputFile.outputStream().use { out ->
            out.write(shebang)
            out.write(repackedZipBytes.toByteArray())
        }
    }

    private fun findSignatureOffset(data: ByteArray, sig: ByteArray): Int {
        outer@ for (i in 0..(data.size - sig.size)) {
            for (j in sig.indices) {
                if (data[i + j] != sig[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
