plugins {
    alias(libs.plugins.android.application)
}

// Standalone sample: depends only on Meridian's public modules and AndroidX test libraries.
// It never imports an internal package, Solstice, or anything outside this repository.
android {
    namespace = "io.meridian.sample"
    compileSdk = 36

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
    implementation(project(":engine"))
    implementation(project(":meridian-storage-sqlite"))
    implementation(libs.kotlinx.coroutines.core)
    androidTestImplementation(libs.kotlinx.coroutines.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
