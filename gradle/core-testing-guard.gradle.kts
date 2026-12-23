// Guarda (aplicada pelas DUAS raízes, build.gradle.kts e build.jvm.gradle.kts): :core:testing só pode entrar em
// configurações de TESTE. O escritor .ffs e o gerador sintético não podem ir para um binário (core/testing/MODULE.md).
// Falha na configuração do build se uma configuração que não seja de teste declarar dependência de :core:testing.
// Exceção: ferramentas de desenvolvimento em :tools:* (ex.: :tools:replay lê .ffs), que não entram em binário — e, para
// continuar assim, nenhum outro módulo pode depender de :tools:*.
val guardedPath = ":core:testing"
val toolsPrefix = ":tools:"

// Configurações de teste do KMP/Android: commonTestImplementation, jvmTestApi, androidHostTestImplementation,
// androidDeviceTestImplementation, testImplementation… (o nome traz "test"/"Test" como palavra do camelCase).
fun isTestConfiguration(name: String): Boolean =
    name.startsWith("test") || Regex("Tests?(?![a-z])").containsMatchIn(name)

// A exceção de :tools:* vale por nome: para um módulo :tools:* não virar APK/AAR com o leitor .ffs e o gerador dentro,
// nenhum deles pode aplicar plugin Android.
val androidPluginIds = listOf(
    "com.android.application",
    "com.android.library",
    "com.android.kotlin.multiplatform.library",
    "com.android.dynamic-feature",
    "com.android.test",
)

allprojects {
    val owner = path
    if (owner.startsWith(toolsPrefix)) {
        androidPluginIds.forEach { id ->
            pluginManager.withPlugin(id) {
                throw GradleException("$owner: ferramentas (:tools:*) não podem aplicar o plugin Android '$id'. Ver tools/replay/MODULE.md.")
            }
        }
    }
    configurations.configureEach {
        val configurationName = name
        if (owner == guardedPath || isTestConfiguration(configurationName)) return@configureEach
        val isTool = owner.startsWith(toolsPrefix)
        dependencies.withType<ProjectDependency>().configureEach {
            if (!isTool && path.startsWith(toolsPrefix)) {
                throw GradleException(
                    "$owner: a configuração '$configurationName' depende de $path. Ferramentas (:tools:*) ficam fora " +
                        "dos módulos do app. Ver tools/replay/MODULE.md.",
                )
            }
            if (path == guardedPath && !isTool) {
                throw GradleException(
                    "$owner: a configuração '$configurationName' depende de $guardedPath. " +
                        "Fixtures de teste só em configurações de teste (ex.: commonTest.dependencies). Ver core/testing/MODULE.md.",
                )
            }
        }
    }
}
