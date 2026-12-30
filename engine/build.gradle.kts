@file:OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)

import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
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
            xcf.add(this)
        }
    }

    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.android)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }

        getByName("desktopMain").dependencies {
            implementation(libs.ktor.client.cio)
        }
        getByName("desktopTest").dependencies {
            implementation(kotlin("test"))
        }
    }
}
