import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

kotlin {
    // Android: AudioTrack, TextToSpeech do sistema e (TK-049) o runner ONNX Runtime.
    android {
        namespace = "io.github.takeshinishikawa.comunicador.voice"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        // jvmTarget 17 e withHostTest vêm da convenção em build.gradle.kts da raiz.
    }
    // JVM: roda na CI os testes do código comum.
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core"))
            implementation(project(":g2p"))
        }
        // Só aqui entra o ONNX Runtime (AGENTS.md §4).
        androidMain.dependencies {
            implementation(libs.onnxruntime.android)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(project(":core:testing"))
        }
    }
}
