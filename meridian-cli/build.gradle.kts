plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // The engine API is still experimental (M0.2); the CLI is Meridian's own consumer of it.
        optIn.add("io.meridian.contractspike.ExperimentalWeatherContractSpike")
    }
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
}

application {
    mainClass.set("io.meridian.cli.MainKt")
    applicationName = "meridian"
    applicationDefaultJvmArgs = listOf("-Djava.net.useSystemProxies=true")
}

distributions {
    main {
        contents {
            from(rootProject.file("LICENSE"))
            from(rootProject.file("THIRD-PARTY-NOTICES.md"))
        }
    }
}
