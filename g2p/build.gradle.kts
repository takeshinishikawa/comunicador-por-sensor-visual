import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    // Módulo puro: só commonMain. jvm() roda os testes; o alvo Android entra abaixo quando há SDK; iOS/desktop depois.
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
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
    jvmArgumentProviders += objects.newInstance<MainClasspathArgument>().apply {
        classpath.from(configurations.named("jvmCompileClasspath"))
    }
}

// Alvo Android só com Android SDK; sem SDK o desenvolvimento local fica na JVM (AGENTS.md §5).
// namespace/compileSdk/minSdk/jvmTarget vêm da convenção em build.gradle.kts da raiz.
if (gradle.extra["comunicador.hasAndroidSdk"] == true) {
    apply(plugin = libs.plugins.android.kotlin.multiplatform.library.get().pluginId)
}
