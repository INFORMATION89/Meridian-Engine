package io.meridian.openmeteo

import io.ktor.client.HttpClient

/**
 * The platform HTTP client for network sources: no automatic redirects (the source follows
 * same-host redirects itself), system proxy settings kept.
 */
internal expect fun createOpenMeteoHttpClient(): HttpClient
