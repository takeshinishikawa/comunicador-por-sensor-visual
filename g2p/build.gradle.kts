import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Dados versionados (TSV/texto) embutidos como constantes Kotlin geradas: commonMain não lê arquivos (sem kotlinx-io,
// sem java.*), e assim o léxico vale igual em todo alvo. g2p/data → G2pData (main); g2p/testdata → G2pTestData (testes).
abstract class EmbedTextResources : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val objectName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val pkg = "io.github.takeshinishikawa.comunicador.g2p"
        val dir = outputDir.get().asFile.resolve(pkg.replace('.', '/'))
        outputDir.get().asFile.deleteRecursively()
        dir.mkdirs()
        val sb = StringBuilder("// Gerado pela tarefa ${name} a partir de arquivos versionados. Não edite.\n")
        sb.append("package $pkg\n\ninternal object ${objectName.get()} {\n")
        sources.files.sortedBy { it.name }.forEach { f ->
            val constName = f.name.substringBefore('.').uppercase().replace(Regex("[^A-Z0-9]"), "_")
            // Pedaços < 64 KiB em UTF-8 (limite de constante da JVM).
            val chunks = f.readText(Charsets.UTF_8).replace("\r", "").chunked(12_000).joinToString(",\n        ") { chunk ->
                "\"" + chunk.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
                    .replace("\n", "\\n").replace("\t", "\\t") + "\""
            }
            sb.append("    val $constName: String = listOf(\n        $chunks,\n    ).joinToString(\"\")\n")
        }
        sb.append("}\n")
        dir.resolve("${objectName.get()}.kt").writeText(sb.toString(), Charsets.UTF_8)
    }
}
val embedG2pData = tasks.register<EmbedTextResources>("embedG2pData") {
    sources.from(fileTree("data") { include("*.tsv") })
    objectName.set("G2pData")
    outputDir.set(layout.buildDirectory.dir("generated/g2pData/commonMain"))
}
val embedG2pTestData = tasks.register<EmbedTextResources>("embedG2pTestData") {
    sources.from(fileTree("testdata") { include("*.tsv", "*.txt") })
    objectName.set("G2pTestData")
    outputDir.set(layout.buildDirectory.dir("generated/g2pData/commonTest"))
}

kotlin {
    // Módulo puro: só commonMain. jvm() roda os testes; o alvo Android entra abaixo quando há SDK; iOS/desktop depois.
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain { kotlin.srcDir(embedG2pData) }
        commonTest { kotlin.srcDir(embedG2pTestData) }
        commonMain.dependencies {
            // G2P próprio, SEM dependências externas (TK-054): só :core. G2pDependencyGuardTest falha se ganhar outra.
            implementation(project(":core"))
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

// Passa ao G2pDependencyGuardTest o classpath de compilação do código principal (só nomes/caminhos).
abstract class MainClasspathArgument : CommandLineArgumentProvider {
    @get:Classpath
    abstract val classpath: ConfigurableFileCollection

    override fun asArguments(): List<String> =
        listOf("-Dg2p.mainCompileClasspath=" + classpath.files.joinToString("|") { it.invariantSeparatorsPath })
}
tasks.named<Test>("jvmTest") {
    testLogging.showStandardStreams = providers.gradleProperty("g2p.report").isPresent // -Pg2p.report: imprime o relatório da regressão
    jvmArgumentProviders += objects.newInstance<MainClasspathArgument>().apply {
        classpath.from(configurations.named("jvmCompileClasspath"))
    }
}

// Alvo Android só com Android SDK; sem SDK o desenvolvimento local fica na JVM (AGENTS.md §5).
// namespace/compileSdk/minSdk/jvmTarget vêm da convenção em build.gradle.kts da raiz.
if (gradle.extra["comunicador.hasAndroidSdk"] == true) {
    apply(plugin = libs.plugins.android.kotlin.multiplatform.library.get().pluginId)
}
