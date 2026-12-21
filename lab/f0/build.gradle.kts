import java.net.URI
import java.security.MessageDigest

plugins {
    // AGP 9 traz Kotlin embutido: não aplicar org.jetbrains.kotlin.android.
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.takeshinishikawa.comunicador.lab.f0"
    // API 37.1: exigida pelas AARs do Compose BOM 2026.12.00 (checkDebugAarMetadata). Não muda minSdk nem targetSdk.
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        // Bancada da Fase 0: nunca publicada.
        applicationId = "io.github.takeshinishikawa.comunicador.lab.f0"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.0.1"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildFeatures {
        compose = true
    }

    // O modelo .task precisa ficar sem compressão no APK (o MediaPipe mapeia o arquivo do asset).
    androidResources {
        noCompress += "task"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":vision"))
    implementation(project(":gaze"))
    implementation(project(":g2p"))
    implementation(project(":voice"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
}

// --- Modelo do Face Landmarker (TK-025) ---------------------------------------------------------------------------
// Baixado NO BUILD da fonte oficial, com SHA-256 conferido, e posto como asset gerado. Nunca versionado no git e nunca
// baixado pelo app (o app não tem permissão INTERNET). Licença do modelo: Apache-2.0 (ver THIRD_PARTY.md).

/**
 * Baixa [url] para [outputDir]/[fileName] e falha se o SHA-256 não bater. Não baixa de novo se o arquivo já confere
 * (cache em build/). Conexão e leitura com prazo; sem rede, falha com mensagem que diz como colocar o arquivo à mão.
 */
abstract class DownloadVerifiedAsset : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:Input abstract val fileName: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun download() {
        val dir = outputDir.get().asFile.apply { mkdirs() }
        val target = dir.resolve(fileName.get())
        val expected = sha256.get().lowercase()
        if (target.isFile && sha256Of(target) == expected) return
        val part = dir.resolve(fileName.get() + ".part")
        try {
            val connection = URI(url.get()).toURL().openConnection().apply {
                connectTimeout = CONNECT_TIMEOUT_MILLIS
                readTimeout = READ_TIMEOUT_MILLIS
            }
            connection.getInputStream().use { input -> part.outputStream().use { input.copyTo(it) } }
        } catch (e: java.io.IOException) {
            part.delete()
            throw GradleException(
                "Não consegui baixar ${fileName.get()} (${e.javaClass.simpleName}: ${e.message}). " +
                    "O build precisa de rede uma vez para o modelo do Face Landmarker. Sem rede: baixe ${url.get()} " +
                    "em outra máquina e copie para ${target.absolutePath} (o SHA-256 $expected é conferido).",
                e,
            )
        }
        val actual = sha256Of(part)
        if (actual != expected) {
            part.delete()
            throw GradleException("SHA-256 de ${fileName.get()} não confere: esperado $expected, obtido $actual")
        }
        target.delete()
        if (!part.renameTo(target)) throw GradleException("não consegui mover ${part.name}")
    }

    private fun sha256Of(file: java.io.File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 30_000
        const val READ_TIMEOUT_MILLIS = 60_000
    }
}

val downloadFaceLandmarkerModel = tasks.register<DownloadVerifiedAsset>("downloadFaceLandmarkerModel") {
    // Caminho versionado (float16/1), imutável; "latest" mudaria sem aviso.
    url.set("https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task")
    sha256.set("64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff")
    fileName.set("face_landmarker.task")
    outputDir.set(layout.buildDirectory.dir("generated/mediapipe-model"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(downloadFaceLandmarkerModel, DownloadVerifiedAsset::outputDir)
    }
}
