package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android

internal actual fun createOpenMeteoHttpClient(): HttpClient = HttpClient(Android) { followRedirects = false }
