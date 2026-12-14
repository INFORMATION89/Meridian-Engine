// Non-shipped JVM tooling: the task 38 blend comparison. Not part of any published artifact.
// Command: ./gradlew :tools:verification:blendEvaluation [-Pdata=<dir>]  (inputs: datasets/task38_blend/fetch.py)
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // Calls the engine's own internal parser and blend; friend access keeps the public API unchanged.
        freeCompilerArgs.add(
            provider { "-Xfriend-paths=" + project(":engine").layout.buildDirectory.file("libs/engine-desktop.jar").get().asFile.path }
        )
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
