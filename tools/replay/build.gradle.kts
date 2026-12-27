import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Ferramenta de desenvolvimento (fora de qualquer binário do app, ADR-006/ADR-008): só JVM, sem alvo Android.
// Pode depender de :core:testing em main (leitor .ffs); a guarda (gradle/module-rules.gradle.kts) libera só
// projetos :tools:* e proíbe qualquer outro módulo de depender de :tools:*.
kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        // O gravador do Teste do olhar, de verdade (Kotlin puro): o leitor e as provas usam o mesmo código do Lab.
        jvmMain { kotlin.srcDir(rootProject.file("lab/f0/src/recording/kotlin")) }
        jvmMain.dependencies {
            implementation(project(":core"))
            implementation(project(":core:testing"))
            implementation(project(":gaze"))
            implementation(project(":interaction"))
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

// ./gradlew :tools:replay:run --args="/caminho/arquivo.ffs"
// ./gradlew :tools:replay:run --args="olhar /caminho/gravacao.zip --csv /fora/do/repositorio/saida.csv"
// Caminhos absolutos: a tarefa roda nesta pasta. O --csv dentro de um repositório é recusado.
tasks.register<JavaExec>("run") {
    group = "application"
    description = "Replay de um .ffs (direção e piscada longa) ou, com olhar, de uma gravação do Teste do olhar."
    val main = kotlin.jvm().compilations.getByName("main")
    classpath(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("io.github.takeshinishikawa.comunicador.tools.replay.ReplayKt")
}

// O LabBackupTest lê estes fontes: sem declarar, mudar só um deles não rodaria o teste de novo.
tasks.withType<Test>().configureEach {
    for (module in listOf("lab/f0", "app")) {
        inputs.files(rootProject.fileTree("$module/src/main") { include("AndroidManifest.xml", "res/xml/*.xml") })
            .withPropertyName("backup-$module").withPathSensitivity(PathSensitivity.RELATIVE)
    }
}
