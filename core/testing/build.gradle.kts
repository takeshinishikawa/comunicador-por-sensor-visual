import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Fixtures de teste: só para `commonTest` de outros módulos (`implementation(project(":core:testing"))`),
// NUNCA para main nem para :app/:lab (o escritor .ffs e o gerador não podem ir para um binário).
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// Alvo Android só com Android SDK (AGENTS.md §5); convenção na raiz.
if (gradle.extra["comunicador.hasAndroidSdk"] == true) {
    apply(plugin = libs.plugins.android.kotlin.multiplatform.library.get().pluginId)
}
