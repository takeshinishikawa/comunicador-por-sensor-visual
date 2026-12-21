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
            api(libs.kotlinx.coroutines.core) // Flow/CoroutineDispatcher fazem parte das portas
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.io.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

// Alvo Android só com Android SDK; sem SDK o desenvolvimento local fica na JVM (AGENTS.md §5).
// namespace/compileSdk/minSdk/jvmTarget vêm da convenção em build.gradle.kts da raiz.
if (gradle.extra["comunicador.hasAndroidSdk"] == true) {
    apply(plugin = libs.plugins.android.kotlin.multiplatform.library.get().pluginId)
}
