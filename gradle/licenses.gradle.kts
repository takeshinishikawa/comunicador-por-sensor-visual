// Licença REAL (lida do POM, subindo pelos POMs pai) de tudo que vai para um binário: `./gradlew checkLicenses`.
// Confere todas as dependências resolvidas, diretas e transitivas, das configurações de execução (debug e release) de
// cada módulo que gera APK ou distribuição. Fecha por padrão: licença ausente, ilegível ou fora de
// scripts/licenses-allowlist.txt reprova. Prova com violações plantadas: scripts/test/build-rules-test.sh.
//
// Escolhas:
// - Licença dupla: várias <license> no POM = o usuário escolhe uma (convenção do Maven); passa se uma for permitida.
// - GPL com exceção (ex.: Classpath Exception) sozinha é reprovada como qualquer GPL: quem decide é o dono.
// - Exceção por biblioteca embutida (scripts/licenses-exceptions.txt, decisão do dono): vale só para o trio nome, licença e dependência que a
//   traz, nas linhas `dentro:` dos créditos. Nunca é lida ao conferir a licença de uma dependência.
// - Créditos (só :app, que tem a tela): cada dependência precisa de linha em app/src/main/assets/creditos/componentes.txt, com a
//   mesma licença, e cada linha precisa casar com alguma. `-Pcreditos=ARQUIVO` troca a lista, só para o teste.
// Limites: confia no que o POM declara. Não vê código nativo ligado estaticamente nem classes copiadas para dentro de um
// AAR/JAR, nem modelos e dados: o que foi achado à mão está nas linhas `dentro:` dos créditos e em THIRD_PARTY.md. Nomes de
// arquivo dentro do APK: scripts/check-licenses.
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

/** Uma linha de componentes.txt (o formato está no começo dele). */
class CreditRow(val name: String, val license: String, val checks: List<String>) {
    fun patterns(kind: String) = checks.filter { it.startsWith("$kind:") }.map { it.removePrefix("$kind:") }
}

fun creditRows(file: File): List<CreditRow> = file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
    val fields = line.split("|").map { it.trim() }
    if (fields.size != 6) throw GradleException("${file.name}: linha com ${fields.size} campos, e não 6: $line")
    CreditRow(fields[0], fields[1], fields[5].split(" "))
}

/** GRUPO cobre o grupo e os subgrupos; GRUPO:ARTEFATO e GRUPO:ARTEFATO:VERSÃO, só o que dizem. */
fun covers(pattern: String, coordinate: String): Boolean =
    if (":" in pattern) "$coordinate:".startsWith("$pattern:") else coordinate.substringBefore(":").let { it == pattern || it.startsWith("$pattern.") }

/** As licenças de uma linha `projeto`: a deste app e a dos dados do Common Voice. */
val ownLicenses = setOf("MIT", "CC0-1.0")

/** O que a tela de créditos diz contra [licenses], a licença aceita de cada dependência do binário. */
fun creditErrors(file: File, licenses: Map<String, String>, allowed: Set<String>, exceptions: Set<List<String>>): List<String> {
    val rows = creditRows(file)
    val errors = mutableListOf<String>()
    licenses.forEach { (coordinate, license) ->
        val (pattern, row) = rows.flatMap { row -> row.patterns("maven").map { it to row } }
            .filter { covers(it.first, coordinate) }.maxByOrNull { it.first.length } ?: (null to null)
        if (row == null) errors += "$coordinate: sem linha nos créditos (${file.name})"
        else if (row.license != license) errors += "$coordinate: nos créditos ($pattern) a licença é ${row.license}, e no POM é $license"
    }
    rows.forEach { row ->
        (row.patterns("maven") + row.patterns("dentro")).filter { pattern -> licenses.keys.none { covers(pattern, it) } }
            .forEach { errors += "créditos, ${row.name}: '$it' não casa com nenhuma dependência" }
        // `projeto` é o que foi escrito ou gerado aqui, sem código de terceiro para conferir: só as licenças que usamos nisso.
        val accepted = if ("projeto" in row.checks) row.license in ownLicenses else row.license in allowed || row.checks.all { check ->
            check.startsWith("dentro:") && listOf(row.name, row.license, check.split(":").drop(1).take(2).joinToString(":")) in exceptions
        }
        if (!accepted) errors += "créditos, ${row.name}: licença fora da lista permitida e sem exceção do dono: ${row.license} (${row.checks.joinToString(" ")})"
    }
    exceptions.filter { (name, license, inside) ->
        rows.none { row -> row.name == name && row.license == license && row.patterns("dentro").any { covers(inside, it) } }
    }.forEach { errors += "exceção do dono sem linha nos créditos: ${it.joinToString(" | ")}" }
    return errors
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
    val acceptedLicenses = sortedMapOf<String, String>()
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
        if (accepted != null) acceptedLicenses[coordinate] = accepted
        if (reason != null) errors += "$coordinate: $reason. Puxada por: ${pathTo(component)}"
    }
    if (module.path == ":app") {
        val credits = module.rootProject.file(module.findProperty("creditos") ?: "app/src/main/assets/creditos/componentes.txt")
        val exceptions = rules("licenses-exceptions.txt").map { line -> line.split("|").map { it.trim() } }.toSet()
        errors += creditErrors(credits, acceptedLicenses, allowed.values.toSet(), exceptions)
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
