// Raiz usada SEM Android SDK (escolhida em settings.gradle.kts): só os módulos puros, sem o Android Gradle Plugin.
// Com SDK (CI), vale build.gradle.kts. Mantenha os dois em sincronia ao mexer em plugins comuns.
plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
}

// Regras de dependência entre módulos (lista permitida): falha o build se um módulo sair dela.
apply(from = "gradle/module-rules.gradle.kts")

// Licença do que vai para o binário: tarefa checkLicenses nos módulos que geram APK.
apply(from = "gradle/licenses.gradle.kts")
