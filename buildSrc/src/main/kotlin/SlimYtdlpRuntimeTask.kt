import java.io.File
import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Extracts `youtubedl-android`'s `library` AAR and writes slimmed per-ABI `libpython.zip.so`
 * files and the YouTube-focused initial `res/raw/ytdlp` zipapp into variant source directories.
 */
abstract class SlimYtdlpRuntimeTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val libraryAar: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputJniDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputResDir: DirectoryProperty

    @TaskAction
    fun execute() {
        val aarFile = libraryAar.singleFile
        val jniOut = outputJniDir.get().asFile
        val resOut = outputResDir.get().asFile
        jniOut.deleteRecursively()
        resOut.deleteRecursively()
        jniOut.mkdirs()
        resOut.mkdirs()

        var pythonCount = 0
        var ytdlpFound = false

        ZipFile(aarFile).use { aarZip ->
            val entries = aarZip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue

                val name = entry.name
                if (name.startsWith("jni/") && name.endsWith("/libpython.zip.so")) {
                    val parts = name.split('/')
                    if (parts.size == 3) {
                        val abi = parts[1]
                        val bytes = aarZip.getInputStream(entry).use { it.readBytes() }
                        YtdlpRuntimeSlimmer.slimPythonZip(bytes, File(jniOut, "$abi/libpython.zip.so"))
                        pythonCount++
                    }
                } else if (name == "res/raw/ytdlp") {
                    val bytes = aarZip.getInputStream(entry).use { it.readBytes() }
                    YtdlpRuntimeSlimmer.slimYtdlpZipApp(bytes, File(resOut, "raw/ytdlp"))
                    ytdlpFound = true
                }
            }
        }

        if (pythonCount == 0 || !ytdlpFound) {
            throw GradleException(
                "SlimYtdlpRuntimeTask failed: pythonCount=$pythonCount, ytdlpFound=$ytdlpFound in ${aarFile.name}"
            )
        }
    }
}
