import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.sqldelight)
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "io.meridian.engine"
        compileSdk = 36
        minSdk = 26
        withHostTest {}
    }

    val xcf = XCFramework("MeridianShared")
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "MeridianShared"
            isStatic = true
            linkerOpts("-lsqlite3")
            xcf.add(this)
        }
    }

    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.ktor.client.core)
            implementation(libs.sqldelight.runtime)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.android)
            implementation(libs.sqldelight.android.driver)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.sqldelight.native.driver)
        }

        getByName("desktopMain").dependencies {
            implementation(libs.ktor.client.cio)
            implementation(libs.sqldelight.sqlite.driver)
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
        }
    }
}

sqldelight {
    databases {
        register("ProbeDatabase") {
            packageName.set("io.meridian.probe.db")
        }
    }
}

// The one documented command for the M0.3 baseline report:
//   ./gradlew :engine:baselineEvaluation -Pout=docs/reports/m0_3_baseline [-Pcommit=<hash>]
// It needs the local observation files (`datasets/m0_3_mexico_sample/fetch.py build`) and never touches the held-out period.
afterEvaluate {
    val desktop = kotlin.targets.getByName("desktop")
    val main = desktop.compilations.getByName("main")
    tasks.register<JavaExec>("baselineEvaluation") {
        group = "verification"
        description = "Writes the M0.3 baseline report and manifest (development period only)."
        dependsOn(main.compileTaskProvider)
        classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
        mainClass.set("io.meridian.verification.BaselineEvaluationMain")
        workingDir = projectDir
        val outDir = rootProject.file(providers.gradleProperty("out").orElse("docs/reports/m0_3_baseline").get())
        args("--out", outDir.path, "--commit", providers.gradleProperty("commit").orElse("unknown").get())
    }
}
