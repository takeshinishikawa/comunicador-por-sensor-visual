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
        // Versão por build da CI: número da execução + commit, para o dono conferir na tela que instalou o APK novo.
        // Build local: versionCode 1 e "local".
        val runNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()
        val commit = providers.environmentVariable("LAB_COMMIT").orNull?.take(7)
        versionCode = runNumber ?: 1
        versionName = if (runNumber != null) "0.0.$runNumber-${commit ?: "?"}" else "0.0.0-local"
    }

    // Um APK por ABI (só arm64-v8a e armeabi-v7a; sem universal): o ONNX Runtime sozinho tem ~29 MB de .so em arm64
    // e ~20 MB em armv7, e o APK com as duas ABIs carregava as duas. A CI publica o arm64 como artefato principal
    // (aparelhos de 2017 em diante) e o armv7 à parte (aparelhos de entrada só 32 bits). Substitui ndk.abiFilters
    // (o AGP não aceita os dois juntos).
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Modelos sem compressão no APK: o MediaPipe mapeia o .task do asset e o motor de voz mapeia o .onnx direto do APK
    // (openFd + FileChannel.map) para o ONNX Runtime, sem cópia no armazenamento do app.
    androidResources {
        noCompress += listOf("task", "onnx")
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
                    "O build precisa de rede uma vez para os modelos (Face Landmarker e voz). Sem rede: baixe ${url.get()} " +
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

// --- Voz Piper pt_BR-faber-medium (TK-048) ------------------------------------------------------------------------
// Do repositório oficial rhasspy/piper-voices (Hugging Face), fixado num commit (URL imutável) e com SHA-256 conferido.
// Entra como asset; nunca versionada (.gitignore) e nunca baixada pelo app. A F0 começa com a medium oficial (fp32, como
// publicada, 63.221.984 bytes): não existe int8 pronta no repositório oficial — quantização fica para tarefa posterior.
// Licenças e atribuição (Hi-Fi TTS, CC BY 4.0) em THIRD_PARTY.md; o MODEL_CARD vai junto como asset para os créditos.
// Para atualizar: trocar a revisão e os três SHA-256 (o LFS do Hugging Face informa o SHA-256 do .onnx).
val piperVoicesRevision = "97f2183611472245675bc257b5849a85ad0e853e"
val piperVoiceBaseUrl = "https://huggingface.co/rhasspy/piper-voices/resolve/$piperVoicesRevision/pt/pt_BR/faber/medium"

val downloadPiperVoiceModel = tasks.register<DownloadVerifiedAsset>("downloadPiperVoiceModel") {
    url.set("$piperVoiceBaseUrl/pt_BR-faber-medium.onnx")
    sha256.set("75e913eb463db0b6ac7ddf68d3e4c9ac19ace36dc3b710a81039b448352b8ffc")
    fileName.set("pt_BR-faber-medium.onnx")
    outputDir.set(layout.buildDirectory.dir("generated/piper-voice/model"))
}
val downloadPiperVoiceConfig = tasks.register<DownloadVerifiedAsset>("downloadPiperVoiceConfig") {
    url.set("$piperVoiceBaseUrl/pt_BR-faber-medium.onnx.json")
    sha256.set("6b6801319e5a70aa4d75c63343515f55d1cd671ecd1ac511586bc16216812261")
    fileName.set("pt_BR-faber-medium.onnx.json")
    outputDir.set(layout.buildDirectory.dir("generated/piper-voice/config"))
}
val downloadPiperVoiceModelCard = tasks.register<DownloadVerifiedAsset>("downloadPiperVoiceModelCard") {
    url.set("$piperVoiceBaseUrl/MODEL_CARD")
    sha256.set("a99caaa7e04fea58294ba4dea46a7ba07fa1f7902c6dff65b6ea2be0e98c5132")
    fileName.set("pt_BR-faber-medium.MODEL_CARD.txt")
    outputDir.set(layout.buildDirectory.dir("generated/piper-voice/card"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(downloadFaceLandmarkerModel, DownloadVerifiedAsset::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(downloadPiperVoiceModel, DownloadVerifiedAsset::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(downloadPiperVoiceConfig, DownloadVerifiedAsset::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(downloadPiperVoiceModelCard, DownloadVerifiedAsset::outputDir)
    }
}
