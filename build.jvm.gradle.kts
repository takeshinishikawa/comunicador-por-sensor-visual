// Raiz usada SEM Android SDK (escolhida em settings.gradle.kts): só os módulos puros, sem o Android Gradle Plugin.
// Com SDK (CI), vale build.gradle.kts. Mantenha os dois em sincronia ao mexer em plugins comuns.
plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
}

// Guarda: :core:testing só em configurações de teste (falha o build se não).
apply(from = "gradle/core-testing-guard.gradle.kts")
