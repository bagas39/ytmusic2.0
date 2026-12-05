import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class YtdlpRuntimeSlimmerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun slimPythonZipPreservesSymlinksAndDropsNonRuntimeEntries() {
        val rawZip = tempFolder.newFile("python-in.zip")
        ZipArchiveOutputStream(rawZip).use { out ->
            fun addEntry(name: String, content: ByteArray, mode: Int) {
                val entry = ZipArchiveEntry(name).apply {
                    unixMode = mode
                }
                out.putArchiveEntry(entry)
                out.write(content)
                out.closeArchiveEntry()
            }

            addEntry("usr/lib/libpython3.12.so.1.0", byteArrayOf(1, 2, 3), 0b1_000_000_111_101_101)
            addEntry(
                "usr/lib/libpython3.12.so",
                "libpython3.12.so.1.0".toByteArray(StandardCharsets.UTF_8),
                0b1_010_000_111_111_111
            )
            addEntry("usr/lib/quickjs/libquickjs.a", ByteArray(64) { 7 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/libncursesw.so.6.5", ByteArray(32) { 5 }, 0b1_000_000_111_101_101)
            addEntry(
                "usr/lib/libform.so",
                "libformw.so.6.5".toByteArray(StandardCharsets.UTF_8),
                0b1_010_000_111_111_111
            )
            addEntry(
                "usr/lib/python3.12/lib-dynload/_testcapi.cpython-312.so",
                ByteArray(16) { 9 },
                0b1_000_000_111_101_101
            )
            addEntry(
                "usr/lib/python3.12/lib-dynload/_codecs_cn.cpython-312.so",
                ByteArray(16) { 4 },
                0b1_000_000_111_101_101
            )
            addEntry("usr/lib/libc++_shared.so", ByteArray(8) { 1 }, 0b1_000_000_111_101_101)
            addEntry("usr/lib/libsqlite3.so.3.50.4", ByteArray(8) { 1 }, 0b1_000_000_111_101_101)
            addEntry(
                "usr/lib/libsqlite3.so",
                "libsqlite3.so.3.50.4".toByteArray(StandardCharsets.UTF_8),
                0b1_010_000_111_111_111
            )
            addEntry("usr/lib/ossl-modules/legacy.so", ByteArray(8) { 1 }, 0b1_000_000_111_101_101)
            addEntry("usr/lib/python3.12/site-packages/Cryptodome/Cipher/AES.py", ByteArray(8) { 1 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/lib-dynload/_decimal.cpython-312.so", ByteArray(8) { 1 }, 0b1_000_000_111_101_101)
            addEntry("usr/lib/python3.12/multiprocessing/pool.py", ByteArray(8) { 1 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/concurrent/futures/process.py", ByteArray(8) { 1 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/encodings/cp037.py", ByteArray(8) { 1 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/tempfile.py.orig", ByteArray(8) { 1 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/libcrypto.so.3", ByteArray(8) { 2 }, 0b1_000_000_111_101_101)
            addEntry("usr/lib/libssl.so.3", ByteArray(8) { 2 }, 0b1_000_000_111_101_101)
            addEntry("usr/lib/python3.12/site-packages/mutagen/mp3.py", ByteArray(8) { 2 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/asyncio/tasks.py", ByteArray(8) { 2 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/lib-dynload/_asyncio.cpython-312.so", ByteArray(8) { 2 }, 0b1_000_000_111_101_101)
            addEntry("usr/lib/python3.12/lib-dynload/unicodedata.cpython-312.so", ByteArray(8) { 2 }, 0b1_000_000_111_101_101)
            addEntry("usr/lib/python3.12/dis.py", ByteArray(8) { 2 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/_pydecimal.py", ByteArray(8) { 2 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/encodings/utf_8.py", ByteArray(8) { 2 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/encodings/idna.py", ByteArray(8) { 2 }, 0b1_000_000_110_100_100)
            addEntry("usr/lib/python3.12/concurrent/futures/thread.py", ByteArray(8) { 2 }, 0b1_000_000_110_100_100)
        }

        val slimZip = tempFolder.newFile("python-out.zip")
        YtdlpRuntimeSlimmer.slimPythonZip(rawZip.readBytes(), slimZip)

        ZipFile.builder().setFile(slimZip).get().use { zf ->
            val keptSo = zf.getEntry("usr/lib/libpython3.12.so.1.0")
            assertNotNull(keptSo)
            assertEquals(0b1_000_000_111_101_101, keptSo.unixMode and 0xFFFF)

            val keptSymlink = zf.getEntry("usr/lib/libpython3.12.so")
            assertNotNull(keptSymlink)
            assertTrue(keptSymlink.isUnixSymlink)
            assertEquals("libpython3.12.so.1.0", zf.getInputStream(keptSymlink).readBytes().decodeToString())

            assertNull(zf.getEntry("usr/lib/quickjs/libquickjs.a"))
            assertNull(zf.getEntry("usr/lib/libncursesw.so.6.5"))
            assertNull(zf.getEntry("usr/lib/libform.so"))
            assertNull(zf.getEntry("usr/lib/python3.12/lib-dynload/_testcapi.cpython-312.so"))
            assertNull(zf.getEntry("usr/lib/python3.12/lib-dynload/_codecs_cn.cpython-312.so"))

            assertNull(zf.getEntry("usr/lib/libc++_shared.so"))
            assertNull(zf.getEntry("usr/lib/libsqlite3.so.3.50.4"))
            assertNull(zf.getEntry("usr/lib/libsqlite3.so"))
            assertNull(zf.getEntry("usr/lib/ossl-modules/legacy.so"))
            assertNull(zf.getEntry("usr/lib/python3.12/site-packages/Cryptodome/Cipher/AES.py"))
            assertNull(zf.getEntry("usr/lib/python3.12/lib-dynload/_decimal.cpython-312.so"))
            assertNull(zf.getEntry("usr/lib/python3.12/multiprocessing/pool.py"))
            assertNull(zf.getEntry("usr/lib/python3.12/concurrent/futures/process.py"))
            assertNull(zf.getEntry("usr/lib/python3.12/encodings/cp037.py"))
            assertNull(zf.getEntry("usr/lib/python3.12/tempfile.py.orig"))

            assertNotNull(zf.getEntry("usr/lib/libcrypto.so.3"))
            assertNotNull(zf.getEntry("usr/lib/libssl.so.3"))
            assertNotNull(zf.getEntry("usr/lib/python3.12/site-packages/mutagen/mp3.py"))
            assertNotNull(zf.getEntry("usr/lib/python3.12/asyncio/tasks.py"))
            assertNotNull(zf.getEntry("usr/lib/python3.12/lib-dynload/_asyncio.cpython-312.so"))
            assertNotNull(zf.getEntry("usr/lib/python3.12/lib-dynload/unicodedata.cpython-312.so"))
            assertNotNull(zf.getEntry("usr/lib/python3.12/dis.py"))
            assertNotNull(zf.getEntry("usr/lib/python3.12/_pydecimal.py"))
            assertNotNull(zf.getEntry("usr/lib/python3.12/encodings/utf_8.py"))
            assertNotNull(zf.getEntry("usr/lib/python3.12/encodings/idna.py"))
            assertNotNull(zf.getEntry("usr/lib/python3.12/concurrent/futures/thread.py"))
        }
    }

    @Test
    fun slimYtdlpZipAppPreservesShebangRewritesExtractorsAndKeepsYoutubeSupport() {
        val shebang = "#!/usr/bin/env python3\n".toByteArray(StandardCharsets.UTF_8)
        val zipBytes = ByteArrayOutputStream()
        ZipOutputStream(zipBytes).use { out ->
            fun addText(name: String, text: String) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray(StandardCharsets.UTF_8))
                out.closeEntry()
            }

            addText("yt_dlp/__init__.py", "VERSION = 'test'")
            addText("yt_dlp/extractor/__init__.py", "pass")
            addText("yt_dlp/extractor/extractors.py", "pass")
            addText(
                "yt_dlp/extractor/_extractors.py",
                """
                from .youtube import (
                    YoutubeIE,
                    YoutubePlaylistIE,
                )
                from .tiktok import TikTokIE
                """.trimIndent()
            )
            addText("yt_dlp/extractor/lazy_extractors.py", "LAZY = {}")
            addText("yt_dlp/extractor/common.py", "class InfoExtractor: pass")
            addText("yt_dlp/extractor/commonmistakes.py", "pass")
            addText("yt_dlp/extractor/commonprotocols.py", "pass")
            addText("yt_dlp/extractor/generic.py", "class GenericIE: pass")
            addText("yt_dlp/extractor/adobepass.py", "MSO_INFO = {}")
            addText("yt_dlp/extractor/openload.py", "class PhantomJSwrapper: pass")
            addText("yt_dlp/extractor/youtube/_video.py", "class YoutubeIE: pass")
            addText("yt_dlp/extractor/tiktok.py", "class TikTokIE: pass")
        }

        val inputZipApp = ByteArray(shebang.size + zipBytes.size()).also { combined ->
            System.arraycopy(shebang, 0, combined, 0, shebang.size)
            System.arraycopy(zipBytes.toByteArray(), 0, combined, shebang.size, zipBytes.size())
        }

        val slimFile = File(tempFolder.root, "ytdlp")
        YtdlpRuntimeSlimmer.slimYtdlpZipApp(inputZipApp, slimFile)

        val outBytes = slimFile.readBytes()
        assertTrue(outBytes.decodeToString(0, shebang.size) == "#!/usr/bin/env python3\n")

        ZipFile.builder().setFile(slimFile).get().use { zf ->
            assertNotNull(zf.getEntry("yt_dlp/__init__.py"))
            assertNotNull(zf.getEntry("yt_dlp/extractor/youtube/_video.py"))
            assertNotNull(zf.getEntry("yt_dlp/extractor/adobepass.py"))
            assertNotNull(zf.getEntry("yt_dlp/extractor/openload.py"))
            assertNotNull(zf.getEntry("yt_dlp/extractor/generic.py"))

            assertNull(zf.getEntry("yt_dlp/extractor/lazy_extractors.py"))
            assertNull(zf.getEntry("yt_dlp/extractor/tiktok.py"))

            val rewrittenIndex = zf.getInputStream(zf.getEntry("yt_dlp/extractor/_extractors.py"))
                .readBytes()
                .decodeToString()
            assertTrue(rewrittenIndex.contains("from .youtube import"))
            assertTrue(rewrittenIndex.contains("from .generic import GenericIE"))
            assertFalse(rewrittenIndex.contains("tiktok"))
        }
    }
}
