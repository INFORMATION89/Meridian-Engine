package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO

internal actual fun createOpenMeteoHttpClient(): HttpClient = HttpClient(CIO) { followRedirects = false }
