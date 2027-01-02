plugins {
    // AGP 9 traz Kotlin embutido: não aplicar org.jetbrains.kotlin.android.
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.takeshinishikawa.comunicador"
    // Versão menor exigida pelas AARs do Compose (ver gradle/libs.versions.toml).
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "io.github.takeshinishikawa.comunicador"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        // Número da execução da CI + commit, como no :lab:f0: a tela mostra qual APK está instalado.
        val runNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()
        val commit = providers.environmentVariable("LAB_COMMIT").orNull?.take(7)
        versionCode = runNumber ?: 1
        versionName = if (runNumber != null) "0.1.$runNumber-${commit ?: "?"}" else "0.1.0-local"
    }

    // Um APK por ABI, como no :lab:f0.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    // A voz embutida ainda não entra no app (só a do sistema): sem as ~29 MB por ABI do ONNX Runtime, que vem com :voice.
    packaging {
        jniLibs.excludes += "**/libonnxruntime*.so"
        // Com minSdk 28, o padrão passa a ser guardar o código (.dex) sem comprimir: +31,6 MB por ABI, acima dos 50 MB do RNF-04.
        dex.useLegacyPackaging = true
    }

    // O MediaPipe mapeia o modelo direto do APK.
    androidResources {
        noCompress += "task"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Testes de tela na JVM (Robolectric) leem o manifesto mesclado e os recursos.
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(project(":core"))
    implementation(project(":vision"))
    implementation(project(":gaze"))
    implementation(project(":interaction"))
    implementation(project(":voice"))
    implementation(project(":g2p"))
    implementation(project(":safety"))
    implementation(project(":data"))
    implementation(project(":communication"))
    implementation(project(":ui:designsystem"))
    implementation(project(":ui:screens"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(project(":core:testing"))
}

apply(from = rootProject.file("gradle/face-landmarker.gradle.kts"))

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(tasks.named("downloadFaceLandmarkerModel")) {
            it.extra["assetsDir"] as DirectoryProperty
        }
    }
}

// Estes testes só rodam inteiros na CI: a mensagem da falha precisa sair no log.
tasks.withType<Test>().configureEach {
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
