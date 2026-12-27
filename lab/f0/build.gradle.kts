import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject
import org.gradle.process.ExecOperations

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

    // Gravador do Teste do olhar (TK-230): Kotlin puro, compilado também por :tools:replay. Nenhum outro módulo o inclui.
    sourceSets.named("main") {
        kotlin.directories += "src/recording/kotlin"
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
    // Usado direto (FileProvider, ContextCompat): declarado, em vez de vir só por transitividade do Compose.
    implementation(libs.androidx.core)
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

// --- Vozes Piper pt_BR (TK-048, L07b) -------------------------------------------------------------------------------
// Do repositório oficial rhasspy/piper-voices (Hugging Face), fixado num commit (URL imutável) e com SHA-256 conferido.
// Entram como asset; nunca versionadas (.gitignore) e nunca baixadas pelo app. As três (faber, cadu, jeff) têm o mesmo
// .onnx.json (phoneme_type espeak, 166 IDs iguais, 22.050 Hz, 1 locutor) e o mesmo tamanho (63.221.984 bytes, fp32).
// - faber: fp32 como publicada (referência) + int8.
// - cadu, jeff: só int8 (o fp32 é baixado só como entrada da quantização; não vai para o APK).
// int8 = quantização dinâmica (pesos uint8) feita AQUI, no build, por scripts/voice/quantize_piper_int8.py num venv com
// versões fixadas por hash (scripts/voice/requirements-quant.txt; onnxruntime 1.28.0, a mesma do AAR). O resultado é
// determinístico e o SHA-256 da saída é conferido (falha se mudar; -Pvoice.int8.allowHashMismatch=true só avisa, para
// outra plataforma de build, e é recusada com CI=true). Precisa de python3 ≥ 3.12 com venv (Linux/macOS).
// Licenças e atribuição (Hi-Fi TTS, CC BY 4.0, só faber; cadu/jeff base rdh CC0) em THIRD_PARTY.md; os MODEL_CARDs vão
// junto como asset para os créditos. Para atualizar: trocar a revisão e os SHA-256 (o LFS do Hugging Face informa o do
// .onnx; o da int8 sai no log desta tarefa).
val piperVoicesRevision = "97f2183611472245675bc257b5849a85ad0e853e"

/** Uma voz pt_BR medium: SHA-256 do .onnx fp32, do .onnx.json, do MODEL_CARD e da int8 gerada; se o fp32 vai ao APK. */
data class PiperVoiceSpec(
    val name: String,
    val onnxSha256: String,
    val configSha256: String,
    val cardSha256: String,
    val int8Sha256: String,
    val packFp32: Boolean,
)

val piperVoices = listOf(
    PiperVoiceSpec(
        name = "faber",
        onnxSha256 = "75e913eb463db0b6ac7ddf68d3e4c9ac19ace36dc3b710a81039b448352b8ffc",
        configSha256 = "6b6801319e5a70aa4d75c63343515f55d1cd671ecd1ac511586bc16216812261",
        cardSha256 = "a99caaa7e04fea58294ba4dea46a7ba07fa1f7902c6dff65b6ea2be0e98c5132",
        int8Sha256 = "e2be5985ecec47ddd0d4d88aa42b4080a14d6b8b6f70f9c118db8ad3893f350a",
        packFp32 = true,
    ),
    PiperVoiceSpec(
        name = "cadu",
        onnxSha256 = "d5a662e3f606d5a49dd29ba9ce90c304ae45dd9543f8b0c773bcb0de282499de",
        configSha256 = "28c27ae86debf5e304176c5be533bbb3a483e456f42272eeb7dbfede48dae741",
        cardSha256 = "ccd97b4369f50e6fba3a4fb730643ef2675f87b43c5d22298404c58f8204a375",
        int8Sha256 = "73049f90b7abfec57a0bbb15ef74fcafdef7716de711b12b1a1058b620fcaddb",
        packFp32 = false,
    ),
    PiperVoiceSpec(
        name = "jeff",
        onnxSha256 = "82ddcdb01a0342f078bd89ce2815eda27185818d15e15f06fb9a72ac3bce94e1",
        configSha256 = "8dc6e33760a02bc217ae83f8a8ede973c08b0e46c240f48f7f9fb9f0dbe45e0b",
        cardSha256 = "a81ea309434fe2fa23ed89c8ae270bc8aa40908b14e182fae54c021cc368f7a8",
        int8Sha256 = "5843075ae8e6689e2e41387b5ed3ed5b75645a998dd54b64f1072d4168caef04",
        packFp32 = false,
    ),
)

/** Num `object` (e não função solta do script): tarefa que usasse função do script viraria classe interna, que o Gradle recusa. */
object VoiceVenv {
    /** Python dentro do venv: `Scripts/python.exe` no Windows (caminho não testado lá), `bin/python` no resto. */
    fun python(venv: java.io.File): java.io.File =
        venv.resolve(if (System.getProperty("os.name").startsWith("Windows")) "Scripts/python.exe" else "bin/python")
}

/**
 * Cria um venv com as ferramentas da quantização, instaladas só de wheels com hash conferido (`--require-hashes`).
 * Saída: o venv + um marcador; as tarefas de quantização dependem do marcador (não varrem o venv inteiro).
 */
abstract class PrepareVoiceQuantVenv : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val requirements: RegularFileProperty
    @get:Input abstract val python: Property<String>
    @get:Internal abstract val venvDir: DirectoryProperty
    @get:OutputFile abstract val marker: RegularFileProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun prepare() {
        val dir = venvDir.get().asFile
        dir.deleteRecursively()
        val need = "a quantização int8 das vozes precisa de Python ≥ 3.12 com venv; outro executável: -Pvoice.python=/caminho/python3"
        // Confere a versão antes: com Python antigo o pip falharia depois, com um erro de hash/wheel difícil de ler.
        val version = try {
            exec.exec {
                commandLine(python.get(), "-c", "import sys; sys.exit(0 if sys.version_info >= (3, 12) else 3)")
                isIgnoreExitValue = true
            }.exitValue
        } catch (e: Exception) {
            throw GradleException("Não consegui rodar '${python.get()}' ($need).", e)
        }
        if (version != 0) throw GradleException("'${python.get()}' é antigo demais ou não funciona ($need).")
        try {
            exec.exec { commandLine(python.get(), "-m", "venv", dir.absolutePath) }
        } catch (e: Exception) {
            throw GradleException("Não consegui criar o venv com '${python.get()}' ($need).", e)
        }
        exec.exec {
            commandLine(
                VoiceVenv.python(dir).absolutePath, "-m", "pip", "install", "--quiet", "--disable-pip-version-check",
                "--require-hashes", "--only-binary=:all:", "--no-deps", "-r", requirements.get().asFile.absolutePath,
            )
        }
        marker.get().asFile.writeText(requirements.get().asFile.readText())
    }
}

/** Gera `<saída>/[outputName]` (int8) a partir do fp32 baixado e confere o SHA-256 ([expectedSha256]). */
abstract class QuantizePiperVoice : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val sourceModel: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val script: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val venvMarker: RegularFileProperty
    @get:Internal abstract val venvDir: DirectoryProperty
    @get:Input abstract val outputName: Property<String>
    @get:Input abstract val expectedSha256: Property<String>
    @get:Input abstract val allowHashMismatch: Property<Boolean>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun quantize() {
        val dir = outputDir.get().asFile.apply { mkdirs() }
        val target = dir.resolve(outputName.get())
        val part = dir.resolve(outputName.get() + ".part.onnx")
        part.delete()
        exec.exec {
            commandLine(
                VoiceVenv.python(venvDir.get().asFile).absolutePath, "-I", script.get().asFile.absolutePath,
                sourceModel.get().asFile.absolutePath, part.absolutePath,
            )
        }
        val actual = sha256Of(part)
        val expected = expectedSha256.get().lowercase()
        if (actual != expected) {
            val msg = "SHA-256 da int8 ${outputName.get()} não confere: esperado $expected, obtido $actual " +
                "(${part.length()} bytes). Mesma entrada e mesmas versões deveriam dar o mesmo arquivo."
            // Na CI a flag é recusada: lá o hash tem de bater (senão o APK publicado leva uma int8 não conferida).
            val onCi = System.getenv("CI").equals("true", ignoreCase = true)
            if (!allowHashMismatch.get() || onCi) {
                part.delete()
                throw GradleException(
                    if (onCi) "$msg Na CI (CI=true) -Pvoice.int8.allowHashMismatch não vale: atualize o SHA-256 esperado."
                    else "$msg Em outra plataforma de build, -Pvoice.int8.allowHashMismatch=true só avisa.",
                )
            }
            logger.warn("AVISO: $msg")
        }
        target.delete()
        if (!part.renameTo(target)) throw GradleException("não consegui mover ${part.name}")
        logger.lifecycle("int8 ${outputName.get()}: ${target.length()} bytes, sha256=$actual")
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
}

val voiceQuantVenvDir = layout.buildDirectory.dir("voice-quant/venv")
val prepareVoiceQuantVenv = tasks.register<PrepareVoiceQuantVenv>("prepareVoiceQuantVenv") {
    requirements.set(rootProject.layout.projectDirectory.file("scripts/voice/requirements-quant.txt"))
    python.set(providers.gradleProperty("voice.python").orElse("python3"))
    venvDir.set(voiceQuantVenvDir)
    marker.set(layout.buildDirectory.file("voice-quant/venv.ready"))
}
val allowInt8HashMismatch = providers.gradleProperty("voice.int8.allowHashMismatch").map { it.toBoolean() }.orElse(false)

// Tarefas cujos diretórios entram como assets: modelo fp32 empacotado, .onnx.json e MODEL_CARD (downloads) e int8.
val piperVoiceDownloadAssets = mutableListOf<TaskProvider<DownloadVerifiedAsset>>()
val piperVoiceInt8Assets = mutableListOf<TaskProvider<QuantizePiperVoice>>()

piperVoices.forEach { v ->
    val cap = v.name.replaceFirstChar { it.uppercase() }
    val base = "https://huggingface.co/rhasspy/piper-voices/resolve/$piperVoicesRevision/pt/pt_BR/${v.name}/medium"
    val stem = "pt_BR-${v.name}-medium"
    val model = tasks.register<DownloadVerifiedAsset>("downloadPiperVoice${cap}Model") {
        url.set("$base/$stem.onnx")
        sha256.set(v.onnxSha256)
        fileName.set("$stem.onnx")
        outputDir.set(layout.buildDirectory.dir("generated/piper-voice/${v.name}/model"))
    }
    val config = tasks.register<DownloadVerifiedAsset>("downloadPiperVoice${cap}Config") {
        url.set("$base/$stem.onnx.json")
        sha256.set(v.configSha256)
        fileName.set("$stem.onnx.json")
        outputDir.set(layout.buildDirectory.dir("generated/piper-voice/${v.name}/config"))
    }
    val card = tasks.register<DownloadVerifiedAsset>("downloadPiperVoice${cap}ModelCard") {
        url.set("$base/MODEL_CARD")
        sha256.set(v.cardSha256)
        fileName.set("$stem.MODEL_CARD.txt")
        outputDir.set(layout.buildDirectory.dir("generated/piper-voice/${v.name}/card"))
    }
    val int8 = tasks.register<QuantizePiperVoice>("quantizePiperVoice${cap}Int8") {
        sourceModel.set(model.flatMap { it.outputDir.file("$stem.onnx") })
        script.set(rootProject.layout.projectDirectory.file("scripts/voice/quantize_piper_int8.py"))
        venvMarker.set(prepareVoiceQuantVenv.flatMap { it.marker })
        venvDir.set(voiceQuantVenvDir)
        outputName.set("$stem.int8.onnx")
        expectedSha256.set(v.int8Sha256)
        allowHashMismatch.set(allowInt8HashMismatch)
        outputDir.set(layout.buildDirectory.dir("generated/piper-voice/${v.name}/int8"))
    }
    if (v.packFp32) piperVoiceDownloadAssets += model
    piperVoiceDownloadAssets += listOf(config, card)
    piperVoiceInt8Assets += int8
}

androidComponents {
    onVariants { variant ->
        val assets = variant.sources.assets ?: return@onVariants
        assets.addGeneratedSourceDirectory(downloadFaceLandmarkerModel, DownloadVerifiedAsset::outputDir)
        piperVoiceDownloadAssets.forEach { assets.addGeneratedSourceDirectory(it, DownloadVerifiedAsset::outputDir) }
        piperVoiceInt8Assets.forEach { assets.addGeneratedSourceDirectory(it, QuantizePiperVoice::outputDir) }
    }
}
