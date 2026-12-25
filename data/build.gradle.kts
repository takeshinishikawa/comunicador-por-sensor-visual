import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    // Módulo puro: compila sem Android SDK. A lógica fica em commonMain (testada na JVM); androidMain, se houver, é casca
    // fina e só compila com SDK.
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core"))
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(project(":core:testing"))
        }
    }
}

// Alvo Android só com Android SDK; sem SDK o desenvolvimento local fica na JVM (AGENTS.md §5).
// namespace/compileSdk/minSdk/jvmTarget vêm da convenção em build.gradle.kts da raiz.
if (gradle.extra["comunicador.hasAndroidSdk"] == true) {
    apply(plugin = libs.plugins.android.kotlin.multiplatform.library.get().pluginId)
    kotlin.sourceSets {
        // Só aqui entra o DataStore (AGENTS.md §4).
        getByName("androidMain").dependencies {
            implementation(libs.androidx.datastore.preferences)
        }
        // O DataStore de verdade, num Android simulado (Robolectric); só roda na CI.
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test.junit)
            implementation(libs.robolectric)
        }
    }
}
