// Raiz usada COM Android SDK (CI e Android Studio). Sem SDK, settings.gradle.kts troca para build.jvm.gradle.kts.
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
}

// Convenção do alvo Android para módulos KMP com com.android.kotlin.multiplatform.library (ex.: :core, :gaze, :g2p,
// que aplicam o plugin só quando há SDK). O bloco `kotlin { android { ... } }` do próprio módulo, se existir, prevalece.
val androidCompileSdk = libs.versions.android.compileSdk.get().toInt()
val androidMinSdk = libs.versions.android.minSdk.get().toInt()
subprojects {
    val modulePath = path
    pluginManager.withPlugin("com.android.kotlin.multiplatform.library") {
        extensions.configure<KotlinMultiplatformExtension> {
            targets.withType<KotlinMultiplatformAndroidLibraryTarget>().configureEach {
                // :core:testing -> io.github.takeshinishikawa.comunicador.core.testing
                namespace = "io.github.takeshinishikawa.comunicador" + modulePath.replace(':', '.')
                compileSdk = androidCompileSdk
                minSdk = androidMinSdk
                // Roda o commonTest também no alvo Android (testes de host na JVM do Android); sem isto o plugin
                // ignora commonTest no Android.
                withHostTest {}
            }
        }
        tasks.withType<KotlinJvmCompile>().configureEach {
            compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
        }
    }
}

// Regras de dependência entre módulos (lista permitida): falha o build se um módulo sair dela.
apply(from = "gradle/module-rules.gradle.kts")

// Licença do que vai para o binário: tarefa checkLicenses nos módulos que geram APK.
apply(from = "gradle/licenses.gradle.kts")
