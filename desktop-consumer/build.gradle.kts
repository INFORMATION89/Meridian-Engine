plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.kotlinx.coroutines.core)
}

application {
    mainClass.set("io.meridian.consumer.MainKt")
}

distributions {
    main {
        contents {
            from(rootProject.file("LICENSE"))
            from(rootProject.file("THIRD-PARTY-NOTICES.md"))
        }
    }
}
