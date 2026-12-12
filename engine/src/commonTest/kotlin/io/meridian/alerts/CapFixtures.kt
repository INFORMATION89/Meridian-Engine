package io.meridian.alerts

/**
 * SYNTHETIC CAP 1.2 messages modelled on the structure of one real SMN rain alert (see
 * docs/fixtures/smn-cap/PROVENANCE.md). Names, identifiers and areas are invented.
 */
internal object CapFixtures {
    const val NS = "urn:oasis:names:tc:emergency:cap:1.2"

    // A square around Mexico City: lat 19.0..19.8, lon -99.5..-98.8.
    const val SQUARE = "19.0,-99.5 19.0,-98.8 19.8,-98.8 19.8,-99.5 19.0,-99.5"

    fun message(
        identifier: String = "synthetic-1",
        sent: String = "2026-12-01T10:00:00-06:00",
        status: String = "Actual",
        msgType: String = "Alert",
        scope: String = "Public",
        references: String? = null,
        language: String = "es-MX",
        severity: String = "Moderate",
        effective: String? = "2026-12-01T10:00:00-06:00",
        expires: String? = "2026-12-01T22:00:00-06:00",
        area: String = "<areaDesc>Zona sintetica</areaDesc><polygon>$SQUARE</polygon>",
        extra: String = "",
    ): String = """<?xml version="1.0" encoding="utf-8"?>
<alert xmlns="$NS">
<identifier>$identifier</identifier><sender>synthetic@example.invalid</sender><sent>$sent</sent>
<status>$status</status><msgType>$msgType</msgType><scope>$scope</scope>
${references?.let { "<references>$it</references>" } ?: ""}
<info><language>$language</language><category>Met</category><event>Aviso de lluvias</event>
<urgency>Expected</urgency><severity>$severity</severity><certainty>Likely</certainty>
${effective?.let { "<effective>$it</effective>" } ?: ""}
${expires?.let { "<expires>$it</expires>" } ?: ""}
<senderName>Servicio Sintetico</senderName><headline>Lluvias</headline><description>Descripcion</description>
<parameter><valueName>forecaster</valueName><value>Nombre Inventado</value></parameter>
<contact>Persona Inventada</contact>
$extra
<area>$area</area></info></alert>"""

    const val HTML_ERROR = "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0 Transitional//EN\" \"x\"><html><body>Error</body></html>"
}
