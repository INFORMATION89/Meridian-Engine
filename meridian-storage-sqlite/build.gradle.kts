@file:OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.sqldelight)
}

kotlin {
    abiValidation {
        // Linux and Windows do not build Apple targets; keep their reference dump entries.
        keepLocallyUnsupportedTargets.set(true)
    }
    jvmToolchain(21)
    explicitApi()
    compilerOptions { allWarningsAsErrors.set(true) }
    android {
        namespace = "io.meridian.storage.sqlite"
        compileSdk = 36
        minSdk = 26
    }
    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            api(project(":engine"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.sqldelight.runtime)
        }
        androidMain.dependencies {
            implementation(libs.sqldelight.android.driver)
        }
        getByName("desktopMain").dependencies {
            implementation(libs.sqldelight.sqlite.driver)
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
        }
    }
}

sqldelight {
    databases {
        register("ForecastCacheDatabase") {
            packageName.set("io.meridian.storage.sqlite.db")
        }
    }
}
