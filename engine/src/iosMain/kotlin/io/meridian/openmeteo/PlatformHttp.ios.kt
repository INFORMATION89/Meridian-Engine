package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin

// Only waitsForConnectivity = false is taken from the M0.1 probe; system proxies stay on.
internal actual fun createOpenMeteoHttpClient(): HttpClient = HttpClient(Darwin) {
    followRedirects = false
    engine { configureSession { waitsForConnectivity = false } }
}
