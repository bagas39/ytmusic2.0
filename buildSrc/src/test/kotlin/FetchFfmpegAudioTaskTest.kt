import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.gradle.api.GradleException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FetchFfmpegAudioTaskTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createSyntheticBundle(
        abis: List<String> = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64"),
        libs: List<String> = listOf(
            "libffmpeg.so",
            "libffprobe.so",
            "libavcodec.so",
            "libavformat.so",
            "libavutil.so",
            "libswresample.so"
        )
    ): File {
        val zipFile = tempFolder.newFile("ffmpeg-test-bundle.zip")
        ZipOutputStream(zipFile.outputStream()).use { out ->
            for (abi in abis) {
                for (lib in libs) {
                    out.putNextEntry(ZipEntry("jni/$abi/$lib"))
                    out.write("elf-$abi-$lib".toByteArray())
                    out.closeEntry()
                }
            }
        }
        return zipFile
    }

    @Test
    fun verifySha256AndExtractAllRequiredAbis() {
        val bundle = createSyntheticBundle()
        val sha = FfmpegAudioBundleExtractor.sha256Hex(bundle)
        val cacheDir = tempFolder.newFolder("cache")

        val resolved = FfmpegAudioBundleExtractor.resolveBundleZip(
            bundleUrl = "https://example.invalid/unused.zip",
            expectedSha256 = sha,
            localBundlePath = bundle.absolutePath,
            cacheDir = cacheDir
        )
        assertEquals(bundle.absolutePath, resolved.absolutePath)

        val outDir = tempFolder.newFolder("jni-out")
        FfmpegAudioBundleExtractor.extractJniLibs(resolved, outDir)

        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
            assertTrue(File(outDir, "$abi/libffmpeg.so").isFile)
            assertTrue(File(outDir, "$abi/libffprobe.so").isFile)
            assertTrue(File(outDir, "$abi/libavcodec.so").isFile)
            assertTrue(File(outDir, "$abi/libavformat.so").isFile)
            assertTrue(File(outDir, "$abi/libavutil.so").isFile)
            assertTrue(File(outDir, "$abi/libswresample.so").isFile)
        }
    }

    @Test
    fun zipSlipEntriesOutsideJniAbiDirAreIgnored() {
        val zipFile = tempFolder.newFile("ffmpeg-zipslip.zip")
        ZipOutputStream(zipFile.outputStream()).use { out ->
            for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
                for (lib in listOf(
                    "libffmpeg.so",
                    "libffprobe.so",
                    "libavcodec.so",
                    "libavformat.so",
                    "libavutil.so",
                    "libswresample.so"
                )) {
                    out.putNextEntry(ZipEntry("jni/$abi/$lib"))
                    out.write("elf-$abi-$lib".toByteArray())
                    out.closeEntry()
                }
            }
            out.putNextEntry(ZipEntry("jni/../evil.so"))
            out.write("evil".toByteArray())
            out.closeEntry()
        }

        val parentDir = tempFolder.newFolder("zipslip-parent")
        val outDir = File(parentDir, "jni-out")
        FfmpegAudioBundleExtractor.extractJniLibs(zipFile, outDir)

        assertFalse(File(parentDir, "evil.so").exists())
        assertFalse(File(outDir, "evil.so").exists())
        assertTrue(File(outDir, "arm64-v8a/libffmpeg.so").isFile)
    }

    @Test(expected = GradleException::class)
    fun failsWhenSha256DoesNotMatch() {
        val bundle = createSyntheticBundle()
        val cacheDir = tempFolder.newFolder("cache-mismatch")

        FfmpegAudioBundleExtractor.resolveBundleZip(
            bundleUrl = "https://example.invalid/unused.zip",
            expectedSha256 = "0".repeat(64),
            localBundlePath = bundle.absolutePath,
            cacheDir = cacheDir
        )
    }

    @Test(expected = GradleException::class)
    fun failsWhenRequiredAbiIsMissing() {
        val incomplete = createSyntheticBundle(abis = listOf("arm64-v8a"))
        val outDir = tempFolder.newFolder("jni-incomplete")
        FfmpegAudioBundleExtractor.extractJniLibs(incomplete, outDir)
    }
}
