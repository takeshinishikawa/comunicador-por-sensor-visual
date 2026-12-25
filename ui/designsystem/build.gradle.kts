import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.compose)
}

// Só alvo Android por enquanto (entra só com SDK); a tela fica em commonMain para iOS e desktop aproveitarem depois.
// namespace, compileSdk, minSdk, jvmTarget e testes de host vêm da convenção em build.gradle.kts da raiz.
kotlin {
    android {}

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core"))
            api(libs.compose.mp.ui)
            api(libs.compose.mp.foundation)
            api(libs.compose.mp.material3)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        // Testes de tela: Compose num Android simulado (Robolectric), sem aparelho.
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test.junit)
            implementation(libs.compose.mp.ui.test)
            implementation(libs.robolectric)
        }
    }
}

// Estes testes só rodam na CI: a mensagem inteira da falha precisa sair no log.
tasks.withType<Test>().configureEach {
    testLogging { exceptionFormat = TestExceptionFormat.FULL }
}
