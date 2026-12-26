// Regras de dependência entre módulos (AGENTS.md §4), aplicadas pelas DUAS raízes (build.gradle.kts e
// build.jvm.gradle.kts): valem com e sem Android SDK. Conferidas no fim da configuração, em qualquer tarefa; o erro
// lista todas as violações de uma vez. O que entra depois disso reprova na hora, uma por vez. Prova com violações
// plantadas: scripts/test/build-rules-test.sh.
//
// Limites: vê as dependências das configurações de cada módulo. Não vê detachedConfiguration, troca feita na resolução
// (dependencySubstitution, eachDependency), nem uso por reflexão ou por código copiado.

// Lista permitida: módulo → módulos de que pode depender, em qualquer configuração (inclusive teste).
// Módulo sem linha aqui falha. Mudar a lista é mudar a arquitetura: decisão do dono, não da tarefa.
val allowedModules: Map<String, Set<String>> = mapOf(
    ":" to emptySet(),
    ":core" to emptySet(),
    ":core:testing" to setOf(":core"),
    ":gaze" to setOf(":core"),
    ":g2p" to setOf(":core"),
    ":vision" to setOf(":core"),
    ":voice" to setOf(":core", ":g2p"),
    ":interaction" to setOf(":core"),
    ":safety" to setOf(":core"),
    ":data" to setOf(":core"),
    ":communication" to setOf(":core"),
    ":ui:designsystem" to setOf(":core"),
    ":ui:screens" to setOf(":core", ":ui:designsystem"),
    ":app" to setOf(
        ":core", ":vision", ":gaze", ":interaction", ":voice", ":g2p", ":safety", ":data", ":communication",
        ":ui:designsystem", ":ui:screens",
    ),
    ":lab:f0" to setOf(":core", ":vision", ":gaze", ":g2p", ":voice"),
    ":tools:replay" to setOf(":core", ":core:testing", ":gaze", ":g2p", ":interaction"),
)

// Biblioteca (grupo Maven, com subgrupos) → único módulo que pode declará-la, e nunca como `api` (vazaria para os outros).
val libraryOwners: Map<String, String> = mapOf(
    "androidx.camera" to ":vision",
    "com.google.mediapipe" to ":vision",
    "com.microsoft.onnxruntime" to ":voice",
    "androidx.room" to ":data",
    "androidx.datastore" to ":data",
)

// :core:testing (escritor .ffs e gerador sintético) não pode ir para um binário: só em configurações de TESTE de
// qualquer módulo, ou em :tools:*, que por isso não podem virar APK/AAR nem ser dependência de ninguém.
val testingPath = ":core:testing"
val toolsPrefix = ":tools:"
val androidPluginIds = listOf(
    "com.android.application",
    "com.android.library",
    "com.android.kotlin.multiplatform.library",
    "com.android.dynamic-feature",
    "com.android.test",
)

// Configurações de teste do KMP/Android: commonTestImplementation, jvmTestApi, androidHostTestImplementation,
// androidDeviceTestImplementation, testImplementation… (o nome traz "test"/"Test" como palavra do camelCase).
fun isTestConfiguration(name: String): Boolean =
    name.startsWith("test") || Regex("Tests?(?![a-z])").containsMatchIn(name)

fun projectViolation(owner: String, configuration: String, target: String): String? {
    val allowed = allowedModules[owner].orEmpty()
    return when {
        target == owner -> null // o AGP liga o teste de um módulo ao próprio módulo
        target.startsWith(":lab:") -> "nenhum módulo pode depender de :lab:*"
        target.startsWith(toolsPrefix) -> "ferramentas (:tools:*) ficam fora dos módulos do app. Ver tools/replay/AGENTS.md"
        target == testingPath && isTestConfiguration(configuration) -> null
        target == testingPath && target !in allowed ->
            "fixtures de teste só em configurações de teste (ex.: commonTest.dependencies). Ver core/testing/AGENTS.md"
        target !in allowed -> "fora da lista permitida (permitidos: ${allowed.joinToString().ifEmpty { "nenhum" }})"
        else -> null
    }
}

fun libraryViolation(owner: String, configuration: String, group: String): String? {
    val (library, libraryOwner) = libraryOwners.entries.firstOrNull { group == it.key || group.startsWith(it.key + ".") } ?: return null
    return when {
        owner != libraryOwner -> "só $libraryOwner pode usar $library"
        configuration.endsWith("api", ignoreCase = true) -> "$library não pode ser 'api': os outros módulos passariam a usá-la"
        else -> null
    }
}

fun pluginViolation(owner: String, plugin: String): String? =
    if (!owner.startsWith(toolsPrefix)) null
    else "$owner: ferramentas (:tools:*) não podem aplicar o plugin Android '$plugin'. Ver tools/replay/AGENTS.md"

fun dependencyViolation(owner: String, configuration: String, dependency: Dependency): String? {
    val target = if (dependency is ProjectDependency) dependency.path else "${dependency.group}:${dependency.name}"
    val reason = if (dependency is ProjectDependency) {
        projectViolation(owner, configuration, target)
    } else {
        libraryViolation(owner, configuration, dependency.group.orEmpty())
    }
    return reason?.let { "$owner: '$configuration' depende de $target: $it" }
}

fun failIfAny(violations: Collection<String>) {
    if (violations.isEmpty()) return
    throw GradleException(
        "Dependências proibidas entre módulos (gradle/module-rules.gradle.kts, AGENTS.md §4):\n" +
            violations.joinToString("\n") { "  - $it" },
    )
}

gradle.projectsEvaluated {
    val violations = sortedSetOf<String>()
    allprojects.forEach { module ->
        val owner = module.path
        // :lab, :tools e :ui são só pastas (sem arquivo de build): não precisam de linha.
        if (owner !in allowedModules && module.buildFile.isFile) {
            violations += "$owner: módulo sem linha na lista permitida"
        }
        androidPluginIds.filter { module.pluginManager.hasPlugin(it) }.mapNotNullTo(violations) { pluginViolation(owner, it) }
        module.configurations.toList().forEach { configuration ->
            configuration.dependencies.toList().mapNotNullTo(violations) { dependencyViolation(owner, configuration.name, it) }
        }
    }
    failIfAny(violations)

    // Daqui em diante, vigia: o que entrar depois (withDependencies e defaultDependencies só rodam na resolução) reprova na hora.
    allprojects.forEach { module ->
        val owner = module.path
        androidPluginIds.forEach { id -> module.pluginManager.withPlugin(id) { failIfAny(listOfNotNull(pluginViolation(owner, id))) } }
        module.configurations.configureEach {
            val configuration = name
            dependencies.configureEach { failIfAny(listOfNotNull(dependencyViolation(owner, configuration, this))) }
        }
    }
}
