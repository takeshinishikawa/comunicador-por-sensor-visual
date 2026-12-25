import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

kotlin {
    // Android: adaptadores nativos (androidMain recebe só CameraX/MediaPipe/ONNX Runtime nos próximos lotes).
    android {
        namespace = "io.github.takeshinishikawa.comunicador.vision"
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
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        // Só aqui entram CameraX (e o Landmarker, TK-025): nada disso aparece na API pública.
        androidMain.dependencies {
            implementation(libs.androidx.camera.core)
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.lifecycle)
            implementation(libs.androidx.camera.view)
            // Sem a telemetria do Google que o MediaPipe traz (AGENTS.md §1). O MediaPipe ainda chama essas classes: os
            // substitutos vazios estão em src/androidMain/kotlin/com/google/android/datatransport.
            implementation(libs.mediapipe.tasks.vision.get().toString()) {
                exclude(group = "com.google.android.datatransport")
                exclude(group = "com.google.firebase")
            }
        }
    }
}
