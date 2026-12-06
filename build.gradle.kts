plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.sqldelight) apply false
    alias(libs.plugins.detekt) apply false
}

// Lock every resolvable configuration so platform CI consumes the committed lockfiles.
// Dependency locks and artifact checksums are refreshed only through an explicit
// maintenance change; pull-request CI never mutates the branch it is validating.
allprojects {
    dependencyLocking {
        lockAllConfigurations()
    }
}

// Lint: detekt on the shipped library modules and the CLI. Existing findings live in each
// module's detekt-baseline.xml so new code is held to config/detekt.yml.
val lintedModules = setOf(":engine", ":meridian-storage-sqlite", ":meridian-cli")
subprojects {
    if (path in lintedModules) {
        apply(plugin = "io.gitlab.arturbosch.detekt")
        // The detekt tool classpath is checksum-verified but not locked (it is not shipped).
        configurations.matching { it.name == "detekt" }.configureEach { resolutionStrategy.deactivateDependencyLocking() }
        extensions.configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
            config.setFrom(rootProject.file("config/detekt.yml"))
            baseline = file("detekt-baseline.xml")
            buildUponDefaultConfig = true
            source.setFrom(fileTree("src") { include("*Main/kotlin/**/*.kt", "main/kotlin/**/*.kt") })
        }
    }
}
