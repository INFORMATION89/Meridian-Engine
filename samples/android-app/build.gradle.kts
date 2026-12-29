plugins {
    alias(libs.plugins.android.application)
}

// Standalone sample: depends only on Meridian's public modules and AndroidX test libraries.
// It never imports an internal package, Solstice, or anything outside this repository.
//
// -Pmeridian.aarDir=<dir> builds it against the distributed AARs (an unzipped
// meridian-android-<version>.zip) instead of the Gradle projects, the way a real app would.
val aarDir = providers.gradleProperty("meridian.aarDir").orNull?.let { rootProject.file(it) }

// The two modes declare different dependencies, so each has its own lock file.
if (aarDir != null) {
    dependencyLocking { lockFile = file("gradle-aar.lockfile") }
}

android {
    namespace = "io.meridian.sample"
    compileSdk = 36

    // Instrument the minified release variant when explicitly requested.
    val releaseTest = providers.gradleProperty("meridian.releaseTest").orNull == "true"
    testBuildType = if (releaseTest) "release" else "debug"

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (releaseTest) proguardFiles("release-test-rules.pro")
            testProguardFiles("test-proguard-rules.pro")
            // The sample is installed on test emulators using the debug key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    defaultConfig {
        applicationId = "io.meridian.sample"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1-sample"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    if (aarDir == null) {
        implementation(project(":engine"))
        implementation(project(":meridian-storage-sqlite"))
    } else {
        val aars = aarDir.listFiles { file -> file.extension == "aar" }.orEmpty().sorted()
        require(aars.size == 2) { "meridian.aarDir must hold the two Meridian AARs; found ${aars.size} in $aarDir" }
        implementation(files(aars))
        // The AARs have no POM, so an app declares what they need. kotlinx-datetime is part of the public API.
        implementation(libs.kotlinx.datetime)
        runtimeOnly(libs.kotlinx.serialization.json)
        runtimeOnly(libs.ktor.client.core)
        runtimeOnly(libs.ktor.client.android)
        runtimeOnly(libs.sqldelight.runtime)
        runtimeOnly(libs.sqldelight.android.driver)
    }
    implementation(libs.kotlinx.coroutines.core)
    androidTestImplementation(libs.kotlinx.coroutines.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
