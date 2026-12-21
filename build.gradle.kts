plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
}

// Bytecode Java 17 em todos os módulos, sem exigir toolchain instalado (CI usa JDK 17).
subprojects {
    tasks.withType<JavaCompile>().configureEach {
        options.release.set(17)
    }
}
