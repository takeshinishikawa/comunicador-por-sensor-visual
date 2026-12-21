// Guarda (aplicada pelas DUAS raízes, build.gradle.kts e build.jvm.gradle.kts): :core:testing só pode entrar em
// configurações de TESTE. O escritor .ffs e o gerador sintético não podem ir para um binário (core/testing/MODULE.md).
// Falha na configuração do build se uma configuração que não seja de teste declarar dependência de :core:testing.
val guardedPath = ":core:testing"

// Configurações de teste do KMP/Android: commonTestImplementation, jvmTestApi, androidHostTestImplementation,
// androidDeviceTestImplementation, testImplementation… (o nome traz "test"/"Test" como palavra do camelCase).
fun isTestConfiguration(name: String): Boolean =
    name.startsWith("test") || Regex("Tests?(?![a-z])").containsMatchIn(name)

allprojects {
    val owner = path
    configurations.configureEach {
        val configurationName = name
        if (owner == guardedPath || isTestConfiguration(configurationName)) return@configureEach
        dependencies.withType<ProjectDependency>().configureEach {
            if (path == guardedPath) {
                throw GradleException(
                    "$owner: a configuração '$configurationName' depende de $guardedPath. " +
                        "Fixtures de teste só em configurações de teste (ex.: commonTest.dependencies). Ver core/testing/MODULE.md.",
                )
            }
        }
    }
}
