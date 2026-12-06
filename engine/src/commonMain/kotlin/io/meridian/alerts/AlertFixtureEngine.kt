@file:OptIn(ExperimentalWeatherContractSpike::class, InternalAPI::class)

package io.meridian.alerts

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import io.meridian.contractspike.ExperimentalWeatherContractSpike

/**
 * A network-free HTTP engine that serves one hand-built, synthetic CAP feed and message for
 * the SMN address, written for the fixed fixture clock (1,700,000,000,000 ms). It is not
 * recorded data and names no real forecaster.
 */
internal class AlertFixtureEngine(private val others: HttpClientEngineBase? = null) : HttpClientEngineBase("meridian-alert-fixture") {
    override val config: HttpClientEngineConfig = HttpClientEngineConfig()

    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val url = data.url.toString()
        if (others != null && data.url.host != "smn.conagua.gob.mx") return others.execute(data)
        val (status, type, body) = when (url) {
            SmnAlertService.FEED_URL -> Triple(HttpStatusCode.OK, "application/xml", FEED)
            MESSAGE_URL -> Triple(HttpStatusCode.OK, "text/xml", MESSAGE)
            else -> Triple(HttpStatusCode.NotFound, "text/plain", "")
        }
        return HttpResponseData(
            status, GMTDate(), headersOf(HttpHeaders.ContentType, type), HttpProtocolVersion.HTTP_1_1,
            ByteReadChannel(body.encodeToByteArray()), callContext(),
        )
    }

    companion object {
        private const val MESSAGE_URL = "https://smn.conagua.gob.mx/tools/PHP/feedsmn/FILES/xml_cap/fixture-1.xml"

        /** SMN addresses are served here; every other address goes to [others] (the Open-Meteo fixture). */
        fun client(others: HttpClientEngineBase? = null): HttpClient =
            HttpClient(AlertFixtureEngine(others)) { followRedirects = false }

        // 2023-11-14T21:00:00Z, one hour before the fixture clock.
        private const val FEED = """<?xml version="1.0" encoding="utf-8"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Fixture</title><entry><id>fixture-1</id><updated>2023-11-14T15:00:00-06:00</updated><link rel="alternate" type="application/cap+xml" href="$MESSAGE_URL" /></entry></feed>"""

        private const val MESSAGE = """<?xml version="1.0" encoding="utf-8"?>
<alert xmlns="urn:oasis:names:tc:emergency:cap:1.2">
<identifier>fixture-1</identifier><sender>fixture@example.invalid</sender><sent>2023-11-14T15:00:00-06:00</sent>
<status>Actual</status><msgType>Alert</msgType><scope>Public</scope>
<info><language>es-MX</language><category>Met</category><event>Aviso de lluvias (muestra)</event>
<urgency>Expected</urgency><severity>Moderate</severity><certainty>Likely</certainty>
<effective>2023-11-14T15:00:00-06:00</effective><expires>2023-11-15T00:00:00-06:00</expires>
<senderName>Servicio de muestra</senderName><headline>Lluvias de muestra</headline><description>Texto de muestra.</description>
<area><areaDesc>Zona de muestra</areaDesc><polygon>19.0,-99.5 19.0,-98.8 19.8,-98.8 19.8,-99.5 19.0,-99.5</polygon></area></info></alert>"""
    }
}
