package io.meridian.cli

import io.meridian.Attribution as SourceAttribution

/** Credit lines the licences require. They appear on every output that shows data. */
internal object Attribution {
    const val WEATHER_TEXT = "Weather data by Open-Meteo.com"
    const val WEATHER_URL = "https://open-meteo.com/"
    const val LICENCE = "CC BY 4.0"
    const val LICENCE_URL = "https://creativecommons.org/licenses/by/4.0/"
    const val CHANGES = "Units converted by Meridian."
    const val TEXT_LINE = "$WEATHER_TEXT ($WEATHER_URL), licensed $LICENCE ($LICENCE_URL). $CHANGES"

    /** GeoNames is CC BY 4.0; credit with a link (confirmed 2026-11-29, M1 spec section 9). */
    const val LOCATION_LINE = "Location data based on GeoNames (https://www.geonames.org)"
}

internal fun SourceAttribution.linkedText(): String = "$text ($url)"

internal fun SourceAttribution.creditLine(changes: String?): String = buildString {
    append(linkedText()).append(", licensed ").append(licence).append(" (").append(licenceUrl).append(").")
    changes?.let { append(' ').append(it) }
}
