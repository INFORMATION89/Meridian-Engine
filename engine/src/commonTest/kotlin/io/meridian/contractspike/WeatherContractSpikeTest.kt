@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WeatherContractSpikeTest {
    @Test
    fun noStorageModeReturnsIndependentFeatureOutcomes() = runBlocking {
        assertEquals(
            "current=available;hourly=unavailable;air=18.0C;apparent=21.0C",
            WeatherContractDemo.verifySampleRequest(),
        )
    }

    @Test
    fun freshCachedFeatureDoesNotCallSource() = runBlocking {
        val store = InMemoryWeatherStore()
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
        val key = FeatureCacheKey.of(request.location, WeatherFeature.CURRENT_CONDITIONS)
        val cached = FixtureData.singleSeries(feature = WeatherFeature.CURRENT_CONDITIONS, providerId = "fixture-local", productVersion = "cached", nature = DataNature.FORECAST, issuedAt = 900, fetchedAt = 1_000, expiresAt = 2_000, validAt = 1_400, value = 18.0)
        store.write(key, cached)

        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
                }
            },
            clock = object : WeatherClock {
                override fun nowEpochMillis(): Long = 1_500
            },
            store = store,
        )
        val result = engine.fetch(request.copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS)))
        assertIs<FeatureOutcome.Available>(result.outcomes[WeatherFeature.CURRENT_CONDITIONS])
        assertEquals(0, sourceCalls)
    }

    @Test
    fun partialFeatureResultIsNotCachedAsAvailable() = runBlocking {
        val store = InMemoryWeatherStore()
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        val partialData = FixtureData.singleSeries(feature = WeatherFeature.CURRENT_CONDITIONS, providerId = "fixture-local", productVersion = "partial-cache-test", nature = DataNature.OBSERVATION, issuedAt = null, fetchedAt = 1_500, expiresAt = 2_000, validAt = 1_450, value = 18.0)
        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Partial(
                        partialData,
                        listOf(WeatherProblem(WeatherProblemCode.SOURCE_FAILURE, "One source was unavailable.")),
                    )
                }
            },
            clock = object : WeatherClock {
                override fun nowEpochMillis(): Long = 1_600
            },
            store = store,
        )

        repeat(2) {
            val outcome = engine.fetch(request).outcomes[WeatherFeature.CURRENT_CONDITIONS]
            val partial = assertIs<FeatureOutcome.Partial>(outcome)
            assertTrue(partial.problems.any { it.code == WeatherProblemCode.SOURCE_FAILURE })
        }
        assertEquals(2, sourceCalls)
    }

    @Test
    fun sourceOutcomesMustMatchTheRequestedFeature() = runBlocking {
        val request = WeatherContractDemo.sampleRequest()
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        val mismatchedData = cachedCurrent(
            fetchedAt = 1_500,
            expiresAt = 3_000,
            sourceId = "fixture-wrong-feature",
        ).asFeature(WeatherFeature.HOURLY_FORECAST)
        val invalidOutcomes = listOf(
            FeatureOutcome.Available(mismatchedData),
            FeatureOutcome.Partial(
                mismatchedData,
                listOf(WeatherProblem(WeatherProblemCode.SOURCE_FAILURE)),
            ),
        )

        for (invalidOutcome in invalidOutcomes) {
            val engine = WeatherContractEngine(
                source = object : WeatherSource {
                    override suspend fun fetchFeature(
                        request: WeatherRequest,
                        feature: WeatherFeature,
                    ): FeatureOutcome = invalidOutcome
                },
                clock = fixedClock(1_500),
            )

            val failure = assertIs<FeatureOutcome.Failed>(
                engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
            )
            assertEquals(WeatherProblemCode.SOURCE_FAILURE, failure.problem.code)
            assertEquals("Source returned data for a different feature.", failure.problem.detail)
        }
    }

    @Test
    fun cacheEntryForAnotherFeatureIsRejectedAndReported() = runBlocking {
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        val store = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData =
                cachedCurrent(
                    fetchedAt = 1_000,
                    expiresAt = 3_000,
                    sourceId = "fixture-corrupt-cache",
                ).asFeature(WeatherFeature.HOURLY_FORECAST)

            override suspend fun write(key: FeatureCacheKey, data: FeatureData) = Unit
            override suspend fun clear() = Unit
        }
        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Available(
                        cachedCurrent(
                            fetchedAt = 1_500,
                            expiresAt = 3_000,
                            sourceId = "fixture-network",
                        ),
                    )
                }
            },
            clock = fixedClock(1_500),
            store = store,
        )

        val partial = assertIs<FeatureOutcome.Partial>(
            engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
        )
        assertEquals(1, sourceCalls)
        assertEquals(WeatherFeature.CURRENT_CONDITIONS, partial.data.feature)
        assertEquals("fixture-network", partial.data.sourceId)
        assertTrue(partial.problems.any { it.code == WeatherProblemCode.STORAGE_READ_FAILED })
    }

    @Test
    fun staleDataIsExplicitAndOnlyUsedWhenAllowed() = runBlocking {
        val store = InMemoryWeatherStore()
        val request = WeatherContractDemo.sampleRequest(
            cachePolicy = CachePolicy.ALLOW_STALE,
            // Expired at 1_000 and now 1_500: 500 ms past expiry is inside 600 ms. Measured
            // from the 500 ms fetch time it would be 1_000 ms and rejected.
            maxStaleAgeMillis = 600,
        )
        val key = FeatureCacheKey.of(request.location, WeatherFeature.CURRENT_CONDITIONS)
        store.write(
            key,
            FixtureData.singleSeries(feature = WeatherFeature.CURRENT_CONDITIONS, providerId = "fixture-local", productVersion = "cached", nature = DataNature.FORECAST, issuedAt = 400, fetchedAt = 500, expiresAt = 1_000, validAt = 800, value = 18.0),
        )
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature) =
                    FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
            },
            clock = object : WeatherClock {
                override fun nowEpochMillis(): Long = 1_500
            },
            store = store,
        )
        val result = engine.fetch(request.copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS)))
        val partial = assertIs<FeatureOutcome.Partial>(result.outcomes[WeatherFeature.CURRENT_CONDITIONS])
        assertEquals(DataFreshness.STALE, partial.data.freshness)
        val staleSample = partial.data.series.single().samples.single()
        assertEquals(400L, staleSample.provenance.issuedAtEpochMillis)
        assertEquals(500L, staleSample.provenance.retrieval?.fetchedAtEpochMillis)
        assertEquals(800L, staleSample.validTime.startEpochMillis)
        assertEquals(1_000L, staleSample.provenance.retrieval?.expiresAtEpochMillis)
        assertTrue(partial.problems.any { it.code == WeatherProblemCode.STALE_CACHE_USED })
    }

    @Test
    fun forecastLeadIsDerivedFromIssueAndValidTimes() = runBlocking {
        val forecast = FixtureData.singleSeries(feature = WeatherFeature.HOURLY_FORECAST, providerId = "fixture-local", productVersion = "forecast-time-test", nature = DataNature.FORECAST, issuedAt = 1_000, fetchedAt = 1_100, expiresAt = 7_200, validAt = 4_600, value = 19.0)
        assertEquals(3_600L, forecast.series.single().samples.single().forecastLeadMillis)
    }

    @Test
    fun cancellationIsNotConvertedIntoFeatureFailure() = runBlocking {
        // L7: cancelling the caller while a source call runs propagates as a cancellation.
        val started = CompletableDeferred<Unit>()
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    started.complete(Unit)
                    awaitCancellation()
                }
            },
            clock = fixedClock(1_500),
        )
        val caller = async { engine.fetch(currentRequest()) }
        started.await()

        caller.cancel()

        assertFailsWith<CancellationException> { caller.await() }
        assertTrue(caller.isCancelled)
        Unit
    }

    @Test
    fun invalidCoordinatesAndEmptyFeatureRequestsAreRejected() {
        assertFailsWith<IllegalArgumentException> { GeoCoordinates(91.0, 0.0) }
        assertFailsWith<IllegalArgumentException> {
            WeatherRequest(GeoCoordinates(0.0, 0.0), emptySet())
        }
    }

    @Test
    fun cacheBeyondTheStaleLimitIsReportedExpiredWithNoData() = runBlocking {
        val store = InMemoryWeatherStore()
        val request = WeatherContractDemo.sampleRequest(
            cachePolicy = CachePolicy.ALLOW_STALE,
            maxStaleAgeMillis = 500,
        ).copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        store.write(
            cacheKey(request),
            cachedCurrent(fetchedAt = 500, expiresAt = 1_000),
        )
        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Unavailable(
                        WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE),
                    )
                }
            },
            clock = fixedClock(1_500),
            store = store,
        )

        val outcome = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)

        // F3: exactly at expiresAt + maxStaleAge the record is expired, and no data comes back.
        val unavailable = assertIs<FeatureOutcome.Unavailable>(outcome)
        assertEquals(WeatherProblemCode.CACHE_EXPIRED, unavailable.problem.code)
        assertTrue(unavailable.problems.any { it.code == WeatherProblemCode.SOURCE_UNAVAILABLE })
        assertEquals(1, sourceCalls)
    }

    @Test
    fun nothingCachedAndSourceUnavailableIsUnavailable() = runBlocking {
        val request = WeatherContractDemo.sampleRequest(
            cachePolicy = CachePolicy.ALLOW_STALE,
            maxStaleAgeMillis = 10_000,
        ).copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = FeatureOutcome.Unavailable(
                    WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE),
                )
            },
            clock = fixedClock(1_500),
            store = InMemoryWeatherStore(),
        )

        // F4
        val outcome = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)

        val unavailable = assertIs<FeatureOutcome.Unavailable>(outcome)
        assertEquals(WeatherProblemCode.SOURCE_UNAVAILABLE, unavailable.problem.code)
    }

    @Test
    fun recordIsStaleNotFreshExactlyAtExpiry() = runBlocking {
        val store = InMemoryWeatherStore()
        val request = WeatherContractDemo.sampleRequest(
            cachePolicy = CachePolicy.ALLOW_STALE,
            maxStaleAgeMillis = 100,
        ).copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        store.write(cacheKey(request), cachedCurrent(fetchedAt = 500, expiresAt = 1_000))
        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Unavailable(
                        WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE),
                    )
                }
            },
            clock = fixedClock(1_000),
            store = store,
        )

        // F5: now == expiresAt is stale, so the source is consulted and the stale record used.
        val outcome = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)

        val partial = assertIs<FeatureOutcome.Partial>(outcome)
        assertEquals(DataFreshness.STALE, partial.data.freshness)
        assertEquals(1, sourceCalls)
    }

    @Test
    fun clockBehindFetchTimeStillCountsAsFreshBeforeExpiry() = runBlocking {
        val store = InMemoryWeatherStore()
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        store.write(cacheKey(request), cachedCurrent(fetchedAt = 1_000, expiresAt = 2_000))
        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Unavailable(
                        WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE),
                    )
                }
            },
            clock = fixedClock(500),
            store = store,
        )

        // F6: the clock is behind fetchedAt (skew) but before expiresAt: still fresh.
        val outcome = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)

        val available = assertIs<FeatureOutcome.Available>(outcome)
        assertEquals(DataFreshness.FRESH, available.data.freshness)
        assertEquals(0, sourceCalls)
    }

    @Test
    fun offlineCacheIsServedThroughThePublicApi() = runBlocking {
        // F8 (common part; the JVM, Android and Swift consumers run the same check).
        assertEquals(
            "online=available;offline=stale;fetchedAt=1000;problems=SOURCE_UNAVAILABLE,STALE_CACHE_USED",
            WeatherContractDemo.verifyOfflineCache(),
        )
    }

    @Test
    fun preferFreshWithNoStorageBehavesLikeNetworkOnly() = runBlocking {
        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Available(cachedCurrent(fetchedAt = 1_500, expiresAt = 3_000))
                }
            },
            clock = fixedClock(1_500),
            storage = StorageOption.none(),
        )
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))

        // F9
        engine.fetch(request)
        val second = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)

        assertIs<FeatureOutcome.Available>(second)
        assertEquals(2, sourceCalls)
    }

    @Test
    fun cacheReadFailureAndSourceFailureAreBothReported() = runBlocking {
        val store = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? =
                throw IllegalStateException("storage down")
            override suspend fun write(key: FeatureCacheKey, data: FeatureData) = Unit
            override suspend fun clear() = Unit
        }
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = FeatureOutcome.Failed(
                    WeatherProblem(WeatherProblemCode.SOURCE_FAILURE),
                )
            },
            clock = fixedClock(1_500),
            store = store,
        )
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))

        // F10 (R1): no storage problem is lost behind a source failure.
        val outcome = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)

        val failed = assertIs<FeatureOutcome.Failed>(outcome)
        assertEquals(
            listOf(WeatherProblemCode.SOURCE_FAILURE, WeatherProblemCode.STORAGE_READ_FAILED),
            failed.problems.map { it.code },
        )
    }

    @Test
    fun cacheKeysAreNormalisedAndCoarseEnoughToProtectPrivacy() = runBlocking {
        // F11 (R2): -0.0 and 0.0 share an entry.
        assertEquals(
            FeatureCacheKey.of(GeoCoordinates(0.0, 10.0), WeatherFeature.CURRENT_CONDITIONS),
            FeatureCacheKey.of(GeoCoordinates(-0.0, 10.0), WeatherFeature.CURRENT_CONDITIONS),
        )
        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Available(cachedCurrent(fetchedAt = 1_500, expiresAt = 3_000))
                }
            },
            clock = fixedClock(1_500),
            storage = StorageOption.inMemory(),
        )
        val features = setOf(WeatherFeature.CURRENT_CONDITIONS)
        val base = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH).copy(features = features)

        engine.fetch(base.copy(location = GeoCoordinates(0.0, 10.0)))
        engine.fetch(base.copy(location = GeoCoordinates(-0.0, 10.0)))
        assertEquals(1, sourceCalls)

        // Two requests about 250 m apart inside one 2-decimal cell share an entry.
        engine.fetch(base.copy(location = GeoCoordinates(19.4326, -99.1332)))
        engine.fetch(base.copy(location = GeoCoordinates(19.4348, -99.1332)))
        assertEquals(2, sourceCalls)

        // A request about 2.2 km away (0.02 degrees of latitude) gets its own entry.
        engine.fetch(base.copy(location = GeoCoordinates(19.4526, -99.1332)))
        assertEquals(3, sourceCalls)

        // The stored key never carries more than 2 decimals.
        assertEquals(
            19.43,
            FeatureCacheKey.of(GeoCoordinates(19.4326, -99.1332), WeatherFeature.CURRENT_CONDITIONS).latitude,
        )
    }

    @Test
    fun expiredCacheIsRefreshedInsteadOfReturnedAsStale() = runBlocking {
        val store = InMemoryWeatherStore()
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        store.write(
            cacheKey(request),
            cachedCurrent(fetchedAt = 500, expiresAt = 1_000),
        )
        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Available(
                        cachedCurrent(
                            fetchedAt = 1_500,
                            expiresAt = 3_000,
                            sourceId = "fixture-network",
                        ),
                    )
                }
            },
            clock = fixedClock(1_500),
            store = store,
        )

        val outcome = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)
        val available = assertIs<FeatureOutcome.Available>(outcome)

        assertEquals("fixture-network", available.data.sourceId)
        assertEquals(DataFreshness.FRESH, available.data.freshness)
        assertEquals(1, sourceCalls)
    }

    @Test
    fun cacheReadFailureDoesNotBlockSourceAndIsReported() = runBlocking {
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        val store = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? =
                throw IllegalStateException("fixture read failure")

            override suspend fun write(key: FeatureCacheKey, data: FeatureData) = Unit
            override suspend fun clear() = Unit
        }
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = FeatureOutcome.Available(
                    cachedCurrent(
                        fetchedAt = 1_500,
                        expiresAt = 3_000,
                        sourceId = "fixture-network",
                    ),
                )
            },
            clock = fixedClock(1_500),
            store = store,
        )

        val outcome = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)
        val partial = assertIs<FeatureOutcome.Partial>(outcome)

        assertEquals("fixture-network", partial.data.sourceId)
        assertTrue(partial.problems.any { it.code == WeatherProblemCode.STORAGE_READ_FAILED })
    }

    @Test
    fun cacheWriteFailurePreservesDataButReportsPartialOutcome() = runBlocking {
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        val store = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? = null

            override suspend fun write(key: FeatureCacheKey, data: FeatureData) {
                throw IllegalStateException("fixture write failure")
            }

            override suspend fun clear() = Unit
        }
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = FeatureOutcome.Available(
                    cachedCurrent(
                        fetchedAt = 1_500,
                        expiresAt = 3_000,
                        sourceId = "fixture-network",
                    ),
                )
            },
            clock = fixedClock(1_500),
            store = store,
        )

        val outcome = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)
        val partial = assertIs<FeatureOutcome.Partial>(outcome)

        assertEquals(18.0, partial.data.firstValue)
        assertTrue(partial.problems.any { it.code == WeatherProblemCode.STORAGE_WRITE_FAILED })
    }

    @Test
    fun clearGenerationReadFailureKeepsDataReportsStorageFailureAndWritesNothing() = runBlocking {
        val request = WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        var writes = 0
        val store = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? = null

            override suspend fun clearGeneration(): Long = throw IllegalStateException("fixture token failure")

            override suspend fun write(key: FeatureCacheKey, data: FeatureData) {
                writes++
            }

            override suspend fun write(
                key: FeatureCacheKey,
                data: FeatureData,
                maxStaleAgeMillis: Long,
                expectedClearGeneration: Long,
            ) {
                writes++
            }

            override suspend fun clear() = Unit
        }
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = FeatureOutcome.Available(
                    cachedCurrent(fetchedAt = 1_500, expiresAt = 3_000, sourceId = "fixture-network"),
                )
            },
            clock = fixedClock(1_500),
            store = store,
        )

        val partial = assertIs<FeatureOutcome.Partial>(
            engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
        )

        assertEquals(18.0, partial.data.firstValue)
        assertTrue(partial.problems.any { it.code == WeatherProblemCode.STORAGE_WRITE_FAILED })
        assertEquals(0, writes)
    }

    @Test
    fun untrustedExceptionMessagesAreNotExposedInWeatherProblems() = runBlocking {
        val sensitiveMessage = "token=secret-value&latitude=19.4326"
        val request = WeatherContractDemo.sampleRequest()
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))

        val transportEngine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = throw IllegalStateException(sensitiveMessage)
            },
            clock = fixedClock(1_500),
        )
        val transportProblem = assertIs<FeatureOutcome.Failed>(
            transportEngine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
        ).problem
        // L12: an unexpected exception is a bug, not network trouble, and carries no message.
        assertEquals(WeatherProblemCode.INTERNAL_ERROR, transportProblem.code)
        assertEquals(null, transportProblem.detail)

        val readFailureStore = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? =
                throw IllegalStateException(sensitiveMessage)

            override suspend fun write(key: FeatureCacheKey, data: FeatureData) = Unit
            override suspend fun clear() = Unit
        }
        val readFailureEngine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = FeatureOutcome.Available(
                    cachedCurrent(1_500, 3_000, "fixture-network"),
                )
            },
            clock = fixedClock(1_500),
            store = readFailureStore,
        )
        val readFailure = assertIs<FeatureOutcome.Partial>(
            readFailureEngine.fetch(request.copy(cachePolicy = CachePolicy.PREFER_FRESH))
                .outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
        ).problems.single { it.code == WeatherProblemCode.STORAGE_READ_FAILED }
        assertEquals(null, readFailure.detail)

        val writeFailureStore = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? = null

            override suspend fun write(key: FeatureCacheKey, data: FeatureData) {
                throw IllegalStateException(sensitiveMessage)
            }

            override suspend fun clear() = Unit
        }
        val writeFailureEngine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = FeatureOutcome.Available(
                    cachedCurrent(1_500, 3_000, "fixture-network"),
                )
            },
            clock = fixedClock(1_500),
            store = writeFailureStore,
        )
        val writeFailure = assertIs<FeatureOutcome.Partial>(
            writeFailureEngine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
        ).problems.single { it.code == WeatherProblemCode.STORAGE_WRITE_FAILED }
        assertEquals(null, writeFailure.detail)
    }

    @Test
    fun sourceOutcomeDetailsAreNotExposedToConsumers() = runBlocking {
        val sensitiveMessage = "token=secret-value&latitude=19.4326"
        val request = WeatherContractDemo.sampleRequest()
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))
        val sourceOutcomes = listOf(
            FeatureOutcome.Partial(
                cachedCurrent(1_500, 3_000, "fixture-partial"),
                listOf(WeatherProblem(WeatherProblemCode.SOURCE_FAILURE, sensitiveMessage)),
            ),
            FeatureOutcome.Unavailable(
                WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE, sensitiveMessage),
            ),
            FeatureOutcome.Failed(
                WeatherProblem(WeatherProblemCode.SOURCE_FAILURE, sensitiveMessage),
            ),
        )

        for (sourceOutcome in sourceOutcomes) {
            val engine = WeatherContractEngine(
                source = object : WeatherSource {
                    override suspend fun fetchFeature(
                        request: WeatherRequest,
                        feature: WeatherFeature,
                    ): FeatureOutcome = sourceOutcome
                },
                clock = fixedClock(1_500),
            )

            val result = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)
            when (sourceOutcome) {
                is FeatureOutcome.Partial -> {
                    val sanitized = assertIs<FeatureOutcome.Partial>(result)
                    assertEquals(WeatherProblemCode.SOURCE_FAILURE, sanitized.problems.single().code)
                    assertEquals(null, sanitized.problems.single().detail)
                }
                is FeatureOutcome.Unavailable -> {
                    val sanitized = assertIs<FeatureOutcome.Unavailable>(result)
                    assertEquals(WeatherProblemCode.SOURCE_UNAVAILABLE, sanitized.problem.code)
                    assertEquals(null, sanitized.problem.detail)
                }
                is FeatureOutcome.Failed -> {
                    val sanitized = assertIs<FeatureOutcome.Failed>(result)
                    assertEquals(WeatherProblemCode.SOURCE_FAILURE, sanitized.problem.code)
                    assertEquals(null, sanitized.problem.detail)
                }
                is FeatureOutcome.Available -> error("Unexpected available fixture outcome.")
            }
        }
    }

    @Test
    fun cancellationDuringCacheReadPropagatesUnchanged() = runBlocking {
        // L8: cancelling the caller during a cache read propagates; the source never runs.
        val started = CompletableDeferred<Unit>()
        val store = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? {
                started.complete(Unit)
                awaitCancellation()
            }

            override suspend fun write(key: FeatureCacheKey, data: FeatureData) = Unit
            override suspend fun clear() = Unit
        }
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = error("Source must not run after cache-read cancellation")
            },
            clock = fixedClock(1_500),
            store = store,
        )
        val caller = async { engine.fetch(currentRequest()) }
        started.await()

        caller.cancel()

        assertFailsWith<CancellationException> { caller.await() }
        Unit
    }

    @Test
    fun cancellationDuringCacheWritePropagatesUnchanged() = runBlocking {
        // L8: cancelling the caller during a cache write propagates.
        val started = CompletableDeferred<Unit>()
        val store = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? = null

            override suspend fun write(key: FeatureCacheKey, data: FeatureData) {
                started.complete(Unit)
                awaitCancellation()
            }

            override suspend fun clear() = Unit
        }
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome = FeatureOutcome.Available(
                    cachedCurrent(
                        fetchedAt = 1_500,
                        expiresAt = 3_000,
                        sourceId = "fixture-network",
                    ),
                )
            },
            clock = fixedClock(1_500),
            store = store,
        )
        val caller = async { engine.fetch(currentRequest()) }
        started.await()

        caller.cancel()

        assertFailsWith<CancellationException> { caller.await() }
        Unit
    }

    @Test
    fun concurrentRequestsOnOneEngineKeepLocationAndCacheResultsIsolated() = runBlocking {
        val bothRequestsStarted = CompletableDeferred<Unit>()
        var sourceCalls = 0
        val store = InMemoryWeatherStore()
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(
                    request: WeatherRequest,
                    feature: WeatherFeature,
                ): FeatureOutcome {
                    sourceCalls += 1
                    if (sourceCalls == 2) {
                        bothRequestsStarted.complete(Unit)
                    }
                    withTimeout(5_000) {
                        bothRequestsStarted.await()
                    }

                    val latitude = request.location.latitude
                    return FeatureOutcome.Available(
                        FixtureData.singleSeries(feature = feature, providerId = "fixture-latitude-$latitude", productVersion = "concurrency-test", nature = DataNature.OBSERVATION, issuedAt = null, fetchedAt = 1_500, expiresAt = 3_000, validAt = 1_500, value = latitude),
                    )
                }
            },
            clock = fixedClock(1_500),
            store = store,
        )
        val feature = setOf(WeatherFeature.CURRENT_CONDITIONS)
        val firstRequest = WeatherContractDemo.sampleRequest()
            .copy(location = GeoCoordinates(19.0, -99.0), features = feature)
        val secondRequest = WeatherContractDemo.sampleRequest()
            .copy(location = GeoCoordinates(20.0, -99.0), features = feature)

        val initialResults = listOf(
            async { engine.fetch(firstRequest) },
            async { engine.fetch(secondRequest) },
        ).awaitAll()

        val firstData = assertIs<FeatureOutcome.Available>(
            initialResults[0].outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
        ).data
        val secondData = assertIs<FeatureOutcome.Available>(
            initialResults[1].outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
        ).data
        assertEquals(19.0, firstData.firstValue)
        assertEquals(20.0, secondData.firstValue)
        assertEquals("fixture-latitude-19.0", firstData.sourceId)
        assertEquals("fixture-latitude-20.0", secondData.sourceId)
        assertEquals(2, sourceCalls)

        val cachedFirst = engine.fetch(firstRequest.copy(cachePolicy = CachePolicy.PREFER_FRESH))
        val cachedSecond = engine.fetch(secondRequest.copy(cachePolicy = CachePolicy.PREFER_FRESH))
        assertEquals(
            19.0,
            assertIs<FeatureOutcome.Available>(
                cachedFirst.outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
            ).data.firstValue,
        )
        assertEquals(
            20.0,
            assertIs<FeatureOutcome.Available>(
                cachedSecond.outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS),
            ).data.firstValue,
        )
        assertEquals(2, sourceCalls)
    }

    private fun currentRequest(): WeatherRequest =
        WeatherContractDemo.sampleRequest(CachePolicy.PREFER_FRESH)
            .copy(features = setOf(WeatherFeature.CURRENT_CONDITIONS))

    @Test
    fun aSourceThatTimesOutOnItsOwnFailsOnlyThatFeature() = runBlocking {
        // A TimeoutCancellationException is a CancellationException; it must not cancel the request.
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    if (feature == WeatherFeature.CURRENT_CONDITIONS) {
                        withTimeout(10) { awaitCancellation() }
                    }
                    return FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
                }
            },
            clock = fixedClock(1_500),
        )

        val outcomes = engine.fetch(WeatherContractDemo.sampleRequest()).outcomes

        val timedOut = assertIs<FeatureOutcome.Failed>(outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS))
        assertEquals(WeatherProblemCode.TIMEOUT, timedOut.problem.code)
        assertIs<FeatureOutcome.Unavailable>(outcomes.getValue(WeatherFeature.HOURLY_FORECAST))
        // The caller stays active: the timeout was a failure of one source call, not a cancellation.
        assertTrue(isActive)
    }

    @Test
    fun aPlainCancellationExceptionFromASourceIsAnInternalError() = runBlocking {
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    if (feature == WeatherFeature.CURRENT_CONDITIONS) {
                        throw CancellationException("token=secret-value")
                    }
                    return FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
                }
            },
            clock = fixedClock(1_500),
        )

        val outcomes = engine.fetch(WeatherContractDemo.sampleRequest()).outcomes

        val failed = assertIs<FeatureOutcome.Failed>(outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS))
        assertEquals(WeatherProblemCode.INTERNAL_ERROR, failed.problem.code)
        assertEquals(null, failed.problem.detail)
        assertIs<FeatureOutcome.Unavailable>(outcomes.getValue(WeatherFeature.HOURLY_FORECAST))
        assertTrue(isActive)
    }

    @Test
    fun aCancellationExceptionFromTheStoreIsAStorageFailureNotACancellation() = runBlocking {
        fun engineWith(store: WeatherStore) = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome =
                    FeatureOutcome.Available(cachedCurrent(fetchedAt = 1_500, expiresAt = 3_000, sourceId = "fixture-network"))
            },
            clock = fixedClock(1_500),
            store = store,
        )
        val failingRead = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? = throw CancellationException("store read")
            override suspend fun write(key: FeatureCacheKey, data: FeatureData) = Unit
            override suspend fun clear() = Unit
        }
        val failingWrite = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? = null
            override suspend fun write(key: FeatureCacheKey, data: FeatureData) {
                throw CancellationException("store write")
            }
            override suspend fun clear() = Unit
        }

        val read = engineWith(failingRead).fetch(currentRequest()).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)
        val write = engineWith(failingWrite).fetch(currentRequest()).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)

        assertEquals(
            listOf(WeatherProblemCode.STORAGE_READ_FAILED),
            assertIs<FeatureOutcome.Partial>(read).problems.map { it.code },
        )
        assertEquals(
            listOf(WeatherProblemCode.STORAGE_WRITE_FAILED),
            assertIs<FeatureOutcome.Partial>(write).problems.map { it.code },
        )
        assertTrue(isActive)
    }

    @Test
    fun closeTwiceDoesNotThrow() {
        // L1
        val engine = WeatherContractDemo.createEngine()
        engine.close()
        engine.close()
    }

    @Test
    fun fetchAfterCloseThrowsBeforeAnySourceCall() = runBlocking {
        // L2
        var calls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    calls += 1
                    return FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
                }
            },
            clock = fixedClock(1_500),
        )
        engine.close()

        assertFailsWith<EngineClosedException> { engine.fetch(WeatherContractDemo.sampleRequest()) }
        assertEquals(0, calls)
    }

    @Test
    fun closeDuringSlowFetchEndsWithEngineClosedExceptionNotCancellation() = runBlocking {
        // L3
        val started = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    started.complete(Unit)
                    never.await()
                    return FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
                }
            },
            clock = fixedClock(1_500),
        )
        val caller = async {
            try {
                engine.fetch(currentRequest())
                null
            } catch (failure: Throwable) {
                failure
            }
        }
        started.await()

        engine.close()
        val thrown = caller.await()

        assertIs<EngineClosedException>(thrown)
        // The caller's own coroutine was never cancelled; it received a normal error.
        assertFalse(caller.isCancelled)
    }

    @Test
    fun closeReleasesTheEngineOwnedSourceExactlyOnce() {
        // L4
        val source = object : WeatherSource {
            var closeCount = 0
            override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome =
                FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))

            override fun close() {
                closeCount += 1
            }
        }
        val engine = WeatherContractEngine(source = source, clock = fixedClock(1_500))

        engine.close()
        engine.close()

        assertEquals(1, source.closeCount)
    }

    @Test
    fun featuresRunConcurrently() = runBlocking {
        // L5: HOURLY_FORECAST completes while CURRENT_CONDITIONS is still gated.
        val gateCurrent = CompletableDeferred<Unit>()
        val hourlyRan = CompletableDeferred<Unit>()
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    return if (feature == WeatherFeature.CURRENT_CONDITIONS) {
                        gateCurrent.await()
                        FeatureOutcome.Available(cachedCurrent(fetchedAt = 1_500, expiresAt = 3_000))
                    } else {
                        hourlyRan.complete(Unit)
                        FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
                    }
                }
            },
            clock = fixedClock(1_500),
        )
        val result = async { engine.fetch(WeatherContractDemo.sampleRequest()) }

        hourlyRan.await()
        assertFalse(result.isCompleted)
        gateCurrent.complete(Unit)
        val outcomes = result.await().outcomes

        assertIs<FeatureOutcome.Available>(outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS))
        assertIs<FeatureOutcome.Unavailable>(outcomes.getValue(WeatherFeature.HOURLY_FORECAST))
        Unit
    }

    @Test
    fun sourceTimeoutFailsOnlyThatFeature() = runBlocking {
        // L6
        val never = CompletableDeferred<Unit>()
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    if (feature == WeatherFeature.CURRENT_CONDITIONS) never.await()
                    return FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
                }
            },
            clock = fixedClock(1_500),
        )

        val outcomes = engine.fetch(WeatherContractDemo.sampleRequest().copy(timeoutMillis = 50)).outcomes

        val timedOut = assertIs<FeatureOutcome.Failed>(outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS))
        assertEquals(WeatherProblemCode.TIMEOUT, timedOut.problem.code)
        assertIs<FeatureOutcome.Unavailable>(outcomes.getValue(WeatherFeature.HOURLY_FORECAST))
        Unit
    }

    private class GatedWrites {
        var gated = false
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = InMemoryWeatherStore(
            beforeCommit = {
                if (gated) {
                    entered.complete(Unit)
                    release.await()
                }
            },
        )
    }

    private fun engineWritingNewRecord(store: WeatherStore) = WeatherContractEngine(
        source = object : WeatherSource {
            override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome =
                FeatureOutcome.Available(cachedCurrent(fetchedAt = 1_500, expiresAt = 3_000, sourceId = "fixture-new"))
        },
        clock = fixedClock(1_500),
        store = store,
    )

    @Test
    fun cancellationDuringStoreWriteLeavesThePreviousRecordReadable() = runBlocking {
        // L9
        val writes = GatedWrites()
        val request = currentRequest()
        val old = cachedCurrent(fetchedAt = 500, expiresAt = 1_000, sourceId = "fixture-old")
        writes.store.write(cacheKey(request), old)
        writes.gated = true
        val job = launch { engineWritingNewRecord(writes.store).fetch(request) }
        writes.entered.await()

        job.cancelAndJoin()

        assertEquals(old, writes.store.read(cacheKey(request)))
    }

    @Test
    fun readerDuringAWriteSeesTheOldOrTheNewRecordNeverAMixture() = runBlocking {
        // L10
        val writes = GatedWrites()
        val request = currentRequest()
        val old = cachedCurrent(fetchedAt = 500, expiresAt = 1_000, sourceId = "fixture-old")
        writes.store.write(cacheKey(request), old)
        writes.gated = true
        val job = launch { engineWritingNewRecord(writes.store).fetch(request) }
        writes.entered.await()

        assertEquals(old, writes.store.read(cacheKey(request)))
        writes.release.complete(Unit)
        job.join()

        val committed = writes.store.read(cacheKey(request))
        assertEquals("fixture-new", committed?.sourceId)
        assertEquals(3_000L, committed?.earliestExpiryEpochMillis)
    }

    @Test
    fun cancelledFetchDoesNotWriteAfterTheSourceReturns() = runBlocking {
        // L11: the source ignores cancellation and still returns data afterwards.
        val reached = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val store = InMemoryWeatherStore()
        val request = currentRequest()
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    withContext(NonCancellable) {
                        reached.complete(Unit)
                        gate.await()
                    }
                    return FeatureOutcome.Available(cachedCurrent(fetchedAt = 1_500, expiresAt = 3_000))
                }
            },
            clock = fixedClock(1_500),
            store = store,
        )
        val job = launch { engine.fetch(request) }
        reached.await()

        job.cancel()
        yield()
        gate.complete(Unit)
        job.join()

        assertEquals(null, store.read(cacheKey(request)))
    }

    @Test
    fun typedSourceExceptionsMapToTheirOwnProblemCodes() = runBlocking {
        // L13
        fun engineThrowing(failure: Exception) = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome =
                    throw failure
            },
            clock = fixedClock(1_500),
        )
        val request = currentRequest()

        val transport = engineThrowing(TransportException("connection reset for 19.4326")).fetch(request)
            .outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)
        val invalid = engineThrowing(SourceResponseInvalidException("bad json at token=abc")).fetch(request)
            .outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)

        assertEquals(WeatherProblemCode.TRANSPORT_FAILURE, assertIs<FeatureOutcome.Failed>(transport).problem.code)
        assertEquals(null, assertIs<FeatureOutcome.Failed>(transport).problem.detail)
        assertEquals(WeatherProblemCode.SOURCE_RESPONSE_INVALID, assertIs<FeatureOutcome.Failed>(invalid).problem.code)
        assertEquals(null, assertIs<FeatureOutcome.Failed>(invalid).problem.detail)
    }

    private fun cacheKey(request: WeatherRequest) =
        FeatureCacheKey.of(request.location, WeatherFeature.CURRENT_CONDITIONS)

    private fun cachedCurrent(
        fetchedAt: Long,
        expiresAt: Long,
        sourceId: String = "fixture-cache",
    ) = FixtureData.singleSeries(
        feature = WeatherFeature.CURRENT_CONDITIONS,
        providerId = sourceId,
        productVersion = "contract-test",
        nature = DataNature.OBSERVATION,
        issuedAt = null,
        fetchedAt = fetchedAt,
        expiresAt = expiresAt,
        validAt = fetchedAt,
        value = 18.0,
    )

    private fun FeatureData.asFeature(feature: WeatherFeature) = FeatureData(feature, timeZone, series)

    private val FeatureData.sourceId: String
        get() = series.first().samples.first().provenance.source!!.providerId

    private val FeatureData.firstValue: Double
        get() = (series.first().samples.first().value as SampleValue.Present).value

    private fun fixedClock(now: Long) = object : WeatherClock {
        override fun nowEpochMillis(): Long = now
    }

}
