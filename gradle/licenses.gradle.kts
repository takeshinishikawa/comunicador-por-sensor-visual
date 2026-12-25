// Licença REAL (lida do POM, subindo pelos POMs pai) de tudo que vai para um binário: `./gradlew checkLicenses`.
// Confere todas as dependências resolvidas, diretas e transitivas, das configurações de execução (debug e release) de
// cada módulo que gera APK ou distribuição. Fecha por padrão: licença ausente, ilegível ou fora de
// scripts/licenses-allowlist.txt reprova. Prova com violações plantadas: scripts/test/build-rules-test.sh.
//
// Escolhas:
// - Licença dupla: várias <license> no POM = o usuário escolhe uma (convenção do Maven); passa se uma for permitida.
// - GPL com exceção (ex.: Classpath Exception) sozinha é reprovada como qualquer GPL: quem decide é o dono.
// Limites: confia no que o POM declara. Não vê código nativo ligado estaticamente nem classes copiadas para dentro de um
// AAR/JAR, nem modelos e dados (THIRD_PARTY.md). Nomes de arquivo dentro do APK: scripts/check-licenses.
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import org.w3c.dom.Element

val binaryPluginIds = listOf("com.android.application", "com.android.dynamic-feature", "application")
val prohibited = Regex("\\b[al]?gpl|affero|(general|lesser|library) public licen|non-?commercial|research", RegexOption.IGNORE_CASE)

fun rules(file: String): List<String> =
    rootDir.resolve("scripts/$file").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

fun isTest(configuration: String) = configuration.startsWith("test") || configuration.contains("Test")

/** Uma <license> do POM. */
data class License(val name: String, val url: String) {
    override fun toString() = listOf(name, url).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "sem nome" }
}

fun Element.children(tag: String): List<Element> =
    (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

fun Element.text(tag: String): String = children(tag).firstOrNull()?.textContent.orEmpty().trim().replace(Regex("\\s+"), " ")

fun readPom(project: Project, coordinate: String): Element? {
    val (group, name, version) = coordinate.split(":")
    val file = project.dependencies.createArtifactResolutionQuery().forModule(group, name, version)
        .withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java).execute().resolvedComponents
        .flatMap { it.getArtifacts(MavenPomArtifact::class.java) }.filterIsInstance<ResolvedArtifactResult>().firstOrNull()?.file
        ?: return null
    val factory = DocumentBuilderFactory.newInstance()
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    return factory.newDocumentBuilder().parse(file).documentElement
}

/** Licenças do POM ou, se ele não declara, do pai mais próximo que declara. Lista vazia = nenhuma. */
fun licensesOf(project: Project, coordinate: String): Pair<List<License>, String> {
    var current = coordinate
    val seen = mutableSetOf<String>()
    while (seen.add(current)) {
        val pom = readPom(project, current) ?: return emptyList<License>() to "não consegui ler o POM de $current"
        val licenses = pom.children("licenses").flatMap { it.children("license") }.map { License(it.text("name"), it.text("url")) }
        if (licenses.isNotEmpty()) return licenses to if (current == coordinate) "" else " (do POM pai $current)"
        val parent = pom.children("parent").firstOrNull() ?: break
        current = listOf("groupId", "artifactId", "version").joinToString(":") { parent.text(it) }
    }
    return emptyList<License>() to "nenhuma licença no POM nem nos POMs pai"
}

/** Caminho até o módulo que puxou a dependência: ":voice → a:b:1 → c:d:2". */
fun pathTo(component: ResolvedComponentResult): String {
    val path = mutableListOf(component)
    while (true) {
        path += path.last().dependents.map { it.from }.firstOrNull { it !in path } ?: break
        if (path.last().id is ProjectComponentIdentifier) break
    }
    return path.reversed().joinToString(" → ") { (it.id as? ProjectComponentIdentifier)?.projectPath ?: it.id.displayName }
}

allprojects {
    binaryPluginIds.forEach { plugin ->
        pluginManager.withPlugin(plugin) {
            tasks.register("checkLicenses") {
                group = "verification"
                description = "Confere a licença (POM) de toda dependência que vai para o binário."
                notCompatibleWithConfigurationCache("resolve as dependências e lê os POMs na execução")
                doLast { checkLicenses(project) }
            }
        }
    }
}

fun checkLicenses(module: Project) {
    val allowed = rules("licenses-allowlist.txt").associate { line ->
        val (spdx, name) = line.split("|", limit = 2).map { it.trim() }
        name.lowercase() to spdx
    }
    val forbiddenNames = rules("forbidden-components.txt")
    // coreLibraryDesugaring também vai para o APK, mas fica fora do *RuntimeClasspath.
    val configurations = module.configurations.filter {
        val runtime = it.name.endsWith("runtimeClasspath", ignoreCase = true) && !isTest(it.name)
        it.isCanBeResolved && (runtime || it.name == "coreLibraryDesugaring")
    }
    val components = sortedMapOf<String, ResolvedComponentResult>()
    val errors = sortedSetOf<String>()
    configurations.forEach { configuration ->
        val result = configuration.incoming.resolutionResult
        result.allDependencies.filterIsInstance<UnresolvedDependencyResult>().forEach {
            errors += "${it.attempted.displayName}: não resolvida em ${configuration.name}: ${it.failure.message}"
        }
        val modules = result.allComponents.filter { it.id is ModuleComponentIdentifier }
        modules.forEach { components.putIfAbsent(it.id.displayName, it) }
        logger.lifecycle("${module.path} ${configuration.name}: ${modules.size} dependências externas")
    }
    // JAR/AAR local (`files(...)`) não tem POM: a licença não pode ser lida. Vale para todo módulo, que o binário pode usar.
    val declares = Regex("(implementation|api|runtimeOnly)$", RegexOption.IGNORE_CASE)
    module.rootProject.allprojects.flatMap { owner -> owner.configurations.map { owner.path to it } }
        .filter { (_, configuration) -> declares.containsMatchIn(configuration.name) && !isTest(configuration.name) }
        .forEach { (owner, configuration) ->
            configuration.dependencies.filterIsInstance<FileCollectionDependency>().forEach {
                errors += "$owner: '${configuration.name}' usa arquivo local, sem POM para ler a licença: ${it.files.files.map(File::getName)}"
            }
        }
    components.forEach { (coordinate, component) ->
        val (licenses, source) = licensesOf(module, coordinate)
        val accepted = licenses.firstNotNullOfOrNull { license ->
            allowed[license.name.lowercase()].takeUnless { prohibited.containsMatchIn("${license.name} ${license.url}") }
        }
        val read = licenses.joinToString(" OU ") + source
        logger.lifecycle("  $coordinate | $read | ${accepted ?: "REPROVADA"}")
        val reason = when {
            forbiddenNames.any { it in coordinate.lowercase().filter(Char::isLetterOrDigit) } -> "componente proibido pelo nome; licença lida: $read"
            accepted != null -> null
            licenses.isEmpty() -> "licença ausente: $source"
            licenses.any { prohibited.containsMatchIn(it.toString()) } -> "licença proibida: $read"
            else -> "licença fora da lista permitida: $read"
        }
        if (reason != null) errors += "$coordinate: $reason. Puxada por: ${pathTo(component)}"
    }
    if (components.isEmpty()) errors += "${module.path}: nenhuma dependência lida (a checagem não achou as configurações do binário)"
    if (errors.isNotEmpty()) {
        throw GradleException(
            "Licenças reprovadas em ${module.path}. Não contorne nem amplie a lista: retire a dependência ou leve a " +
                "decisão ao dono (AGENTS.md §3).\n" + errors.joinToString("\n") { "  - $it" },
        )
    }
    logger.lifecycle("OK: ${module.path}: ${components.size} dependências com licença permitida")
}
