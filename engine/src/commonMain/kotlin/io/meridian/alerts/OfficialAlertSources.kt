package io.meridian.alerts

import io.meridian.AlertCoverage
import io.meridian.AlertSnapshot
import io.meridian.AlertSource
import io.meridian.LatLon
import io.meridian.OfficialAlert
import io.meridian.Problem
import io.meridian.SourceException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class OfficialAlertSources(
    private val smn: SmnAlertService,
    private val nws: NwsAlertService,
) : AlertSource {
    override suspend fun routes(location: LatLon): Set<AlertRoute> = withContext(Dispatchers.Default) {
        UsAlertRouting.sources(Point(location.latitude, location.longitude))
    }

    override suspend fun alerts(location: LatLon, language: String?): AlertSnapshot =
        alertsWithTimeout(location, language, 15.seconds)

    override suspend fun alertsWithTimeout(location: LatLon, language: String?, timeout: Duration): AlertSnapshot = coroutineScope {
        val routes = routes(location)
        val mexico = if (AlertRoute.SMN in routes) async {
            answer(timeout) { smn.coveredAlerts(Point(location.latitude, location.longitude), language).alerts }
        } else null
        val unitedStates = if (AlertRoute.NWS in routes) async {
            answer(timeout) { nws.read(location) }
        } else null
        combine(routes, mexico?.await(), unitedStates?.await())
    }

    // Combining two independently optional replies keeps failures and partial coverage distinct.
    @Suppress("CyclomaticComplexMethod")
    private fun combine(
        routes: Set<AlertRoute>, smnResult: Result<List<OfficialAlert>>?, nwsResult: Result<NwsAlertService.Answer>?,
    ): AlertSnapshot {
        val smnAlerts = smnResult?.getOrNull()
        val nwsAnswer = nwsResult?.getOrNull()
        val answered = buildSet {
            if (smnAlerts != null) add(AlertRoute.SMN)
            if (nwsAnswer != null) add(AlertRoute.NWS)
        }
        val coverage = when {
            routes.isEmpty() -> AlertCoverage.NOT_COVERED
            answered.isEmpty() -> throw (nwsResult?.exceptionOrNull() ?: checkNotNull(smnResult?.exceptionOrNull()))
            answered.size < routes.size -> AlertCoverage.PARTIAL
            else -> AlertCoverage.COVERED
        }
        return AlertSnapshot(
            coverage,
            (smnAlerts.orEmpty() + nwsAnswer?.alerts.orEmpty()).sortedWith(ALERT_ORDER),
            answered,
            nwsAnswer?.freshUntilMillis,
            nwsAnswer?.fetchedAtMillis,
        )
    }

    private suspend fun <T : Any> answer(timeout: Duration, fetch: suspend () -> T): Result<T> = try {
        val value = withTimeoutOrNull(timeout) { fetch() } ?: throw SourceException(Problem.TIMEOUT)
        Result.success(value)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: SourceException) {
        Result.failure(failure)
    } catch (_: Exception) {
        Result.failure(SourceException(Problem.SOURCE_ERROR))
    }
}

internal val ALERT_ORDER: Comparator<OfficialAlert> = compareBy<OfficialAlert> { it.severity.ordinal }
    .thenBy { it.urgency.ordinal }
    .thenBy { it.onsetAtEpochMillis ?: it.effectiveAtEpochMillis }
    .thenBy { it.id.sender }
    .thenBy { it.id.identifier }
