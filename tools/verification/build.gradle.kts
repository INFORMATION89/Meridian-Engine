// Non-shipped JVM tooling: the M0.3 baseline evaluation. Moved out of the engine library.
// Command: ./gradlew :tools:verification:baselineEvaluation -Pout=docs/reports/m0_3_baseline [-Pcommit=<hash>]
// It needs the local observation files (`datasets/m0_3_mexico_sample/fetch.py observations`) and never touches the held-out period.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        optIn.add("io.meridian.contractspike.ExperimentalWeatherContractSpike")
        // The evaluation reads engine-internal types (it was part of the engine); friend access keeps the engine API unchanged.
        freeCompilerArgs.add(
            provider { "-Xfriend-paths=" + project(":engine").layout.buildDirectory.file("libs/engine-desktop.jar").get().asFile.path }
        )
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
}

tasks.register<JavaExec>("baselineEvaluation") {
    group = "verification"
    description = "Writes the M0.3 baseline report and manifest (development period only)."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("io.meridian.verification.BaselineEvaluationMain")
    workingDir = projectDir
    val outDir = rootProject.file(providers.gradleProperty("out").orElse("docs/reports/m0_3_baseline").get())
    args("--out", outDir.path, "--commit", providers.gradleProperty("commit").orElse("unknown").get())
}
