import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/**
 * Resolves, SHA-256 verifies, and extracts the 4-ABI custom audio-only FFmpeg bundle
 * into Gradle-managed variant `jniLibs` without committing large native binaries on `main`.
 */
object FfmpegAudioBundleExtractor {

    private val REQUIRED_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
    private val REQUIRED_LIBS = listOf(
        "libffmpeg.so",
        "libffprobe.so",
        "libavcodec.so",
        "libavformat.so",
        "libavutil.so"
    )

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun resolveBundleZip(
        bundleUrl: String,
        expectedSha256: String,
        localBundlePath: String?,
        cacheDir: File
    ): File {
        val expected = expectedSha256.trim().lowercase()
        if (!localBundlePath.isNullOrBlank()) {
            val localFile = File(localBundlePath)
            if (!localFile.isFile) {
                throw GradleException("Local FFmpeg bundle not found: ${localFile.absolutePath}")
            }
            val actual = sha256Hex(localFile)
            if (actual != expected) {
                throw GradleException(
                    "Local FFmpeg bundle SHA-256 mismatch for ${localFile.name}: expected $expected, got $actual"
                )
            }
            return localFile
        }

        cacheDir.mkdirs()
        val cachedZip = File(cacheDir, "$expected.zip")
        if (cachedZip.isFile && sha256Hex(cachedZip) == expected) {
            return cachedZip
        }

        val tmpZip = File(cacheDir, "$expected.zip.tmp")
        tmpZip.delete()
        val conn = (URL(bundleUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 120_000
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw GradleException("Failed to download FFmpeg bundle ($code) from $bundleUrl")
            }
            conn.inputStream.use { input: InputStream ->
                tmpZip.outputStream().use { out ->
                    input.copyTo(out)
                }
            }
        } finally {
            conn.disconnect()
        }

        val downloadedSha = sha256Hex(tmpZip)
        if (downloadedSha != expected) {
            tmpZip.delete()
            throw GradleException(
                "Downloaded FFmpeg bundle SHA-256 mismatch from $bundleUrl: expected $expected, got $downloadedSha"
            )
        }

        cachedZip.delete()
        if (!tmpZip.renameTo(cachedZip)) {
            tmpZip.copyTo(cachedZip, overwrite = true)
            tmpZip.delete()
        }
        return cachedZip
    }

    fun extractJniLibs(bundleZip: File, outputJniDir: File) {
        outputJniDir.deleteRecursively()
        outputJniDir.mkdirs()

        var extractedCount = 0
        ZipFile(bundleZip).use { zf ->
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val norm = entry.name.replace('\\', '/').trimStart('/')
                if (!norm.startsWith("jni/") || !norm.endsWith(".so")) continue

                val parts = norm.split('/')
                if (parts.size != 3) continue
                val abi = parts[1]
                val libName = parts[2]
                if (abi.isBlank() || libName.isBlank()) continue

                val outFile = File(File(outputJniDir, abi), libName)
                outFile.parentFile?.mkdirs()
                zf.getInputStream(entry).use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                extractedCount++
            }
        }

        if (extractedCount == 0) {
            throw GradleException("No native libraries found under jni/<abi>/*.so in ${bundleZip.name}")
        }

        for (abi in REQUIRED_ABIS) {
            val abiDir = File(outputJniDir, abi)
            for (lib in REQUIRED_LIBS) {
                val f = File(abiDir, lib)
                if (!f.isFile || f.length() == 0L) {
                    throw GradleException(
                        "FFmpeg bundle ${bundleZip.name} missing required library: $abi/$lib"
                    )
                }
            }
        }
    }
}

abstract class FetchFfmpegAudioTask : DefaultTask() {

    @get:Input
    abstract val bundleUrl: Property<String>

    @get:Input
    abstract val expectedSha256: Property<String>

    @get:Input
    @get:Optional
    abstract val localBundlePath: Property<String>

    @get:Internal
    abstract val cacheDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputJniDir: DirectoryProperty

    @TaskAction
    fun execute() {
        val bundleZip = FfmpegAudioBundleExtractor.resolveBundleZip(
            bundleUrl = bundleUrl.get(),
            expectedSha256 = expectedSha256.get(),
            localBundlePath = localBundlePath.orNull,
            cacheDir = cacheDir.get().asFile
        )
        FfmpegAudioBundleExtractor.extractJniLibs(bundleZip, outputJniDir.get().asFile)
    }
}
