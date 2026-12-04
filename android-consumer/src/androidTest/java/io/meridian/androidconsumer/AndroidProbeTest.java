package io.meridian.androidconsumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import io.meridian.probe.AndroidStorageProbe;
import io.meridian.contractspike.AndroidContractSpike;
import io.meridian.contractspike.CachePolicy;
import io.meridian.contractspike.DataFreshness;
import io.meridian.contractspike.FetchAsync;
import io.meridian.contractspike.FixtureClock;
import io.meridian.contractspike.FixtureObserver;
import io.meridian.contractspike.FixtureScenario;
import io.meridian.contractspike.MeridianFixtures;
import io.meridian.contractspike.PlaceSearchRequest;
import io.meridian.contractspike.PlaceSearchResult;
import io.meridian.contractspike.StorageOption;
import io.meridian.contractspike.WeatherContractDemo;
import io.meridian.contractspike.WeatherContractEngine;
import io.meridian.contractspike.WeatherResult;
import io.meridian.storage.sqlite.SqliteStorage;
import java.io.File;
import io.meridian.contractspike.FeatureOutcome;
import io.meridian.contractspike.Sample;
import io.meridian.contractspike.SampleValue;
import io.meridian.contractspike.ValidTime;
import io.meridian.contractspike.WeatherFeature;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import io.meridian.probe.MeridianProbe;
import io.meridian.probe.ProbeErrorCode;
import io.meridian.probe.ProbeFailure;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class AndroidProbeTest {
    private static final long DEFAULT_TIMEOUT_MILLIS = 5_000L;


    @Test
    public void consumesM02WeatherContractWithoutSolstice() {
        assertEquals(
            "current=available;hourly=unavailable;air=18.0C;apparent=21.0C",
            AndroidContractSpike.verifySampleRequest()
        );
    }

    @Test
    public void readsOneSampleThroughThePublicApi() throws Exception {
        // Test 9: valid time, value and provider id read from Java through the public API.
        WeatherContractEngine engine = WeatherContractDemo.INSTANCE.createEngine();
        try {
            WeatherResult result = FetchAsync.fetchAsync(
                engine,
                WeatherContractDemo.INSTANCE.sampleRequest(CachePolicy.NETWORK_ONLY, 0L)
            ).get(5, TimeUnit.SECONDS);
            FeatureOutcome.Available available = (FeatureOutcome.Available)
                result.getOutcomes().get(WeatherFeature.CURRENT_CONDITIONS);
            Sample sample = available.getData().getSeries().get(0).getSamples().get(0);
            assertEquals(950L, ((ValidTime.At) sample.getValidTime()).getEpochMillis());
            assertEquals(18.0, ((SampleValue.Present) sample.getValue()).getValue(), 0.0);
            assertEquals("fixture-local", sample.getProvenance().getSource().getProviderId());
        } finally {
            engine.close();
        }
    }

    @Test
    public void getsAnOpenMeteoForecastFromFixturesThroughTheFactoryPath() throws Exception {
        // Task 27: the real Open-Meteo source, reading a fixed response instead of the network.
        try (WeatherContractEngine engine = MeridianFixtures.INSTANCE.openMeteoEngine(
            new FixtureClock(1_700_000_000_000L),
            StorageOption.Companion.none()
        )) {
            WeatherResult result = FetchAsync.fetchAsync(
                engine,
                WeatherContractDemo.INSTANCE.sampleRequest(CachePolicy.NETWORK_ONLY, 0L)
            ).get(5, TimeUnit.SECONDS);
            FeatureOutcome.Available current = (FeatureOutcome.Available)
                result.getOutcomes().get(WeatherFeature.CURRENT_CONDITIONS);
            Sample sample = current.getData().getSeries().get(0).getSamples().get(0);
            assertEquals("open-meteo", sample.getProvenance().getSource().getProviderId());
            assertTrue(result.getOutcomes().get(WeatherFeature.HOURLY_FORECAST)
                instanceof FeatureOutcome.Available);
        }
    }

    @Test
    public void searchesPlacesFromJavaThroughThePublicApi() throws Exception {
        try (WeatherContractEngine engine = MeridianFixtures.INSTANCE.openMeteoEngine(
            new FixtureClock(1_700_000_000_000L),
            StorageOption.Companion.none()
        )) {
            PlaceSearchResult result = FetchAsync.searchPlacesAsync(
                engine, new PlaceSearchRequest("Mexico City", null, 5, null)
            ).get(5, TimeUnit.SECONDS);
            assertTrue(result instanceof PlaceSearchResult.Found);
            PlaceSearchResult.Found found = (PlaceSearchResult.Found) result;
            assertEquals(1, found.getPlaces().size());
            assertEquals("Mexico City", found.getPlaces().get(0).getName());
            assertEquals("https://www.geonames.org", result.getAttributions().get(0).getUrl());
        }
    }

    @Test
    public void savesForecastsInTheNoBackupDirectoryAndReopensThem() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        StorageOption storage = SqliteStorage.persistent(context);
        FixtureClock clock = new FixtureClock(1_000L);
        try (WeatherContractEngine engine = MeridianFixtures.INSTANCE.engine(
            FixtureScenario.ALL_AVAILABLE, clock, storage, null
        )) {
            FetchAsync.clearStoredDataAsync(engine).get(5, TimeUnit.SECONDS);
            WeatherResult result = FetchAsync.fetchAsync(
                engine, WeatherContractDemo.INSTANCE.sampleRequest(CachePolicy.ALLOW_STALE, 10_000L)
            ).get(5, TimeUnit.SECONDS);
            assertTrue(result.getOutcomes().get(WeatherFeature.CURRENT_CONDITIONS)
                instanceof FeatureOutcome.Available);
        }
        String databaseName = "meridian-forecast-cache.db";
        assertTrue(new File(context.getNoBackupFilesDir(), databaseName).isFile());
        assertTrue(!context.getDatabasePath(databaseName).exists());
        clock.advanceBy(1_500L);
        try (WeatherContractEngine engine = MeridianFixtures.INSTANCE.engine(
            FixtureScenario.SOURCE_FAILS, clock, storage, null
        )) {
            try {
                WeatherResult result = FetchAsync.fetchAsync(
                    engine, WeatherContractDemo.INSTANCE.sampleRequest(CachePolicy.ALLOW_STALE, 10_000L)
                ).get(5, TimeUnit.SECONDS);
                FeatureOutcome.Partial partial = (FeatureOutcome.Partial)
                    result.getOutcomes().get(WeatherFeature.CURRENT_CONDITIONS);
                assertEquals(DataFreshness.STALE, partial.getData().getFreshness());
            } finally {
                FetchAsync.clearStoredDataAsync(engine).get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    public void servesStaleCachedDataOfflineThroughPublicApi() {
        assertEquals(
            "online=available;offline=stale;fetchedAt=1000;"
                + "problems=SOURCE_UNAVAILABLE,STALE_CACHE_USED",
            AndroidContractSpike.verifyOfflineCache()
        );
    }

    @Test
    public void cancellingTheFetchAsyncFutureCancelsTheSourceCall() throws Exception {
        // L16: the same check as the desktop consumer, through the Android consumer.
        FixtureObserver observer = new FixtureObserver();
        try (WeatherContractEngine engine = MeridianFixtures.INSTANCE.engine(
            FixtureScenario.SOURCE_WAITS_UNTIL_CANCELLED,
            new FixtureClock(1_000L),
            StorageOption.Companion.none(),
            observer
        )) {
            CompletableFuture<WeatherResult> future = FetchAsync.fetchAsync(
                engine,
                WeatherContractDemo.INSTANCE.sampleRequest(CachePolicy.NETWORK_ONLY, 0L)
            );
            awaitTrue(observer::getStarted);
            assertTrue(future.cancel(true));
            awaitTrue(observer::getCancelled);
            assertTrue(future.isCancelled());
        }
    }

    private static void awaitTrue(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + DEFAULT_TIMEOUT_MILLIS * 1_000_000L;
        while (!condition.getAsBoolean()) {
            assertTrue("Timed out waiting for the source call", System.nanoTime() < deadline);
            Thread.sleep(10);
        }
    }

    @Test
    public void loadsSharedProbeAndMapsTypedFailure() {
        MeridianProbe probe = new MeridianProbe();
        assertEquals("meridian:11", probe.transform(" Meridian ", 11));

        ProbeFailure failure = assertThrows(
            ProbeFailure.class,
            () -> probe.requireNonEmpty(" ")
        );
        assertEquals(ProbeErrorCode.EMPTY_INPUT, failure.getCode());
    }

    @Test
    public void createsAndClosesAndroidKtorEngine() {
        assertTrue(io.meridian.probe.AndroidKtorProbe.verifyClientLifecycle());
    }

    @Test
    public void requestsLocalFixtureThroughAndroidEngine() {
        assertTrue(io.meridian.probe.AndroidKtorProbe.verifyFixtureRequest(
            "http://10.0.2.2:8765/probe.json"
        ));
    }

    @Test
    public void mapsHttpStatusAndMalformedFixtureResponses() {
        assertTrue(io.meridian.probe.AndroidKtorProbe.verifyFixtureFailure(
            "http://10.0.2.2:8765/status/503", ProbeErrorCode.HTTP_STATUS, DEFAULT_TIMEOUT_MILLIS));
        assertTrue(io.meridian.probe.AndroidKtorProbe.verifyFixtureFailure(
            "http://10.0.2.2:8765/malformed.json", ProbeErrorCode.MALFORMED_RESPONSE, DEFAULT_TIMEOUT_MILLIS));
    }

    @Test
    public void mapsFixtureTimeoutAndTransportFailure() {
        assertTrue(io.meridian.probe.AndroidKtorProbe.verifyFixtureFailure(
            "http://10.0.2.2:8765/slow", ProbeErrorCode.TIMEOUT, 50L));
        assertTrue(io.meridian.probe.AndroidKtorProbe.verifyFixtureFailure(
            "http://10.0.2.2:8766/offline", ProbeErrorCode.TRANSPORT, DEFAULT_TIMEOUT_MILLIS));
    }

    @Test
    public void mapsEmptyAndPartialFixtureResponses() {
        assertTrue(io.meridian.probe.AndroidKtorProbe.verifyFixtureFailure(
            "http://10.0.2.2:8765/empty.json", ProbeErrorCode.EMPTY_RESPONSE, DEFAULT_TIMEOUT_MILLIS));
        assertTrue(io.meridian.probe.AndroidKtorProbe.verifyFixtureFailure(
            "http://10.0.2.2:8765/partial.json", ProbeErrorCode.PARTIAL_RESPONSE, DEFAULT_TIMEOUT_MILLIS));
    }

    @Test
    public void propagatesRequestCancellationThroughAndroidEngine() {
        assertTrue(io.meridian.probe.AndroidKtorProbe.verifyFixtureCancellation(
            "http://10.0.2.2:8765/cancel"));
    }

    @Test
    public void persistsSqliteDataAcrossDriverReopen() {
        assertTrue(AndroidStorageProbe.verifyReopen(
            InstrumentationRegistry.getInstrumentation().getTargetContext()
        ));
    }
}
