// Non-shipped JVM tooling: the task 38 blend comparison. Not part of any published artifact.
// Command: ./gradlew :tools:verification:blendEvaluation [-Pdata=<dir>]  (inputs: datasets/task38_blend/fetch.py)
import org.gradle.jvm.tasks.Jar

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // Calls the engine's own internal parser and blend; friend access keeps the public API unchanged.
        // Mapping the jar task carries its build dependency, so a clean build cannot compile against a stale jar.
        val engineJar = project(":engine").tasks.named<Jar>("desktopJar")
        freeCompilerArgs.add(engineJar.map { "-Xfriend-paths=" + it.archiveFile.get().asFile.path })
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
}

tasks.register<JavaExec>("blendEvaluation") {
    group = "verification"
    description = "Writes docs/reports/TASK38_BLEND_RESULTS.md from the downloaded task 38 inputs."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("io.meridian.verification.BlendEvaluationKt")
    args(
        providers.gradleProperty("data").orElse(System.getProperty("user.home") + "/Developer/meridian-eval-data").get(),
        rootProject.file("datasets/task38_blend").path,
        rootProject.file("docs/reports/TASK38_BLEND_RESULTS.md").path,
    )
}

// ./gradlew :tools:verification:windEvaluation [-Pholdout]  (writes docs/reports/WIND_SPEED_*.md)
tasks.register<JavaExec>("windEvaluation") {
    group = "verification"
    description = "Scores the wind speed candidates on the June to September sample, or with -Pholdout on the holdout."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("io.meridian.verification.WindEvaluationKt")
    val holdout = providers.gradleProperty("holdout").isPresent
    val data = providers.gradleProperty("data").orElse(System.getProperty("user.home") + "/Developer/meridian-eval-data").get()
    args(
        if (holdout) "$data/wind-holdout" else data,
        rootProject.file(if (holdout) "datasets/wind_holdout" else "datasets/task38_blend").path,
        rootProject.file("docs/reports/WIND_SPEED_${if (holdout) "HOLDOUT" else "DIAGNOSTIC"}.md").path,
        if (holdout) "holdout" else "diagnostic (June to September 2026, already seen)",
    )
}
