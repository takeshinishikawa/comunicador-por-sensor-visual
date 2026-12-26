pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "comunicador-por-sensor-visual"

// Android SDK presente? (ANDROID_HOME, ANDROID_SDK_ROOT ou sdk.dir em local.properties.) Só conta uma pasta que tenha
// `platforms/` com ao menos uma plataforma instalada (ex.: platforms/android-36/android.jar): ANDROID_HOME vazio ou
// apontando para pasta sem plataformas NÃO liga o caminho com SDK.
// Sem SDK: só os módulos puros entram, sem alvo Android, e o Android Gradle Plugin nem é resolvido. Ver AGENTS.md §5.
fun isUsableAndroidSdk(dir: java.io.File): Boolean =
    dir.isDirectory && (dir.resolve("platforms").listFiles()?.any { it.resolve("android.jar").isFile } ?: false)
val androidSdkDir: String? = listOfNotNull(
    providers.environmentVariable("ANDROID_HOME").orNull,
    providers.environmentVariable("ANDROID_SDK_ROOT").orNull,
    settingsDir.resolve("local.properties").takeIf { it.isFile }?.readLines()
        ?.firstOrNull { it.trim().startsWith("sdk.dir=") }
        ?.substringAfter("=")?.trim()?.replace("\\:", ":")?.replace("\\\\", "\\"),
).firstOrNull { it.isNotBlank() && isUsableAndroidSdk(java.io.File(it)) }
val hasAndroidSdk = androidSdkDir != null
gradle.extra["comunicador.hasAndroidSdk"] = hasAndroidSdk

include(":core")
include(":core:testing")
include(":gaze")
include(":g2p")
include(":interaction")
include(":safety")
include(":data")
include(":communication")
// Ferramenta JVM de desenvolvimento (fora do APK): replay de .ffs (TK-067).
include(":tools:replay")
if (hasAndroidSdk) {
    include(":vision")
    include(":voice")
    include(":ui:designsystem")
    include(":ui:screens")
    include(":app")
    include(":lab:f0")
} else {
    // Raiz sem o Android Gradle Plugin (build.gradle.kts declara AGP com `apply false`).
    rootProject.buildFileName = "build.jvm.gradle.kts"
    logger.lifecycle("Android SDK não encontrado: só módulos puros (:core, :core:testing, :gaze, :g2p, :interaction, :safety, :data, :communication) e :tools:replay, sem alvo Android.")
}
