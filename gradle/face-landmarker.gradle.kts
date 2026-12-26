// Modelo do Face Landmarker para um app: baixado NO BUILD da fonte oficial, com SHA-256 conferido, e posto como asset gerado.
// Nunca versionado e nunca baixado pelo app, que não tem INTERNET. Licença: Apache-2.0 (THIRD_PARTY.md).
//
// Uso (ver app/build.gradle.kts): aplicar este arquivo e ligar a tarefa `downloadFaceLandmarkerModel` aos assets de cada
// variante; a pasta de saída está em `extra["assetsDir"]`, porque o tipo da tarefa não é visível fora daqui.
// O :lab:f0 ainda tem a própria cópia, com a mesma URL e o mesmo SHA-256: a classe dele também baixa as vozes.
import java.net.URI
import java.security.MessageDigest

abstract class DownloadFaceLandmarker : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:Input abstract val fileName: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun download() {
        val dir = outputDir.get().asFile.apply { mkdirs() }
        val target = dir.resolve(fileName.get())
        val expected = sha256.get()
        if (target.isFile && sha256Of(target) == expected) return
        val part = temporaryDir.resolve(fileName.get())
        try {
            val connection = URI(url.get()).toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
            }
            connection.getInputStream().use { input -> part.outputStream().use { input.copyTo(it) } }
        } catch (e: java.io.IOException) {
            throw GradleException(
                "Não consegui baixar ${fileName.get()} (${e.javaClass.simpleName}: ${e.message}). O build precisa de rede uma vez. " +
                    "Sem rede: baixe ${url.get()} em outra máquina e copie para ${target.absolutePath}.",
                e,
            )
        }
        val actual = sha256Of(part)
        if (actual != expected) throw GradleException("SHA-256 de ${fileName.get()} não confere: esperado $expected, obtido $actual")
        part.copyTo(target, overwrite = true)
        part.delete()
    }

    private fun sha256Of(file: java.io.File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
}

tasks.register<DownloadFaceLandmarker>("downloadFaceLandmarkerModel") {
    // Caminho versionado (float16/1), imutável; "latest" mudaria sem aviso.
    url.set("https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task")
    sha256.set("64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff")
    fileName.set("face_landmarker.task")
    outputDir.set(layout.buildDirectory.dir("generated/mediapipe-model"))
    extra["assetsDir"] = outputDir
}
