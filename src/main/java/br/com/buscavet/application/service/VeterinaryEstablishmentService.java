package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.EstablishmentFilterCriteria;
import br.com.buscavet.application.dto.VeterinaryEstablishmentResponse;
import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.GeoLocation;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import br.com.buscavet.domain.repository.VeterinaryEstablishmentProvider;
import br.com.buscavet.domain.repository.VeterinaryEstablishmentRepository;
import br.com.buscavet.domain.service.DistanceCalculator;
import br.com.buscavet.domain.service.OpeningHoursEvaluator;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@ApplicationScoped
public class VeterinaryEstablishmentService {
    private static final Logger LOG = Logger.getLogger(VeterinaryEstablishmentService.class);
    public static final double DEFAULT_RADIUS_KM = 2.0;
    private static final double MAX_RADIUS_KM = 100.0;
    private static final double MAX_DISCOVER_SPAN_DEGREES = 1.5;
    private static final long TILE_CACHE_TTL_SECONDS = 1800;
    private static final long ERROR_RETRY_TTL_SECONDS = 45;
    private static final int DEFAULT_LIMIT = 300;
    private static final int CANDIDATE_FETCH_LIMIT = 10000;

    private final VeterinaryEstablishmentRepository repository;
    private final VeterinaryEstablishmentUpsertService upsertService;
    private final VeterinaryEstablishmentProvider provider;
    private final boolean autoDiscoverEnabled;
    private final long interactiveWaitMs;

    private final Map<String, TileState> discoveredTiles = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Boolean>> inFlightTiles = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "buscavet-osm-discovery");
        thread.setDaemon(true);
        return thread;
    });

    @Inject
    public VeterinaryEstablishmentService(
            VeterinaryEstablishmentRepository repository,
            VeterinaryEstablishmentUpsertService upsertService,
            VeterinaryEstablishmentProvider provider,
            @ConfigProperty(name = "buscavet.overpass.auto-discover", defaultValue = "true")
            boolean autoDiscoverEnabled,
            @ConfigProperty(name = "buscavet.overpass.interactive-wait-ms", defaultValue = "1200")
            long interactiveWaitMs) {
        this.repository = repository;
        this.upsertService = upsertService;
        this.provider = provider;
        this.autoDiscoverEnabled = autoDiscoverEnabled;
        this.interactiveWaitMs = Math.max(0, interactiveWaitMs);
    }

    public QueryResult findNearby(
            double latitude,
            double longitude,
            Double radiusKmParam,
            EstablishmentFilterCriteria filters,
            boolean autoDiscover) {
        GeoLocation origin = new GeoLocation(latitude, longitude);
        double radiusKm = radiusKmParam == null ? DEFAULT_RADIUS_KM : radiusKmParam;
        if (!Double.isFinite(radiusKm) || radiusKm <= 0 || radiusKm > MAX_RADIUS_KM) {
            throw new IllegalArgumentException("radiusKm must be between 0 and " + (int) MAX_RADIUS_KM);
        }

        GeoBounds searchBounds = DistanceCalculator.boundingBoxAround(origin, radiusKm);
        SyncState syncState = triggerDiscoveryAndAwaitIfCold(searchBounds, autoDiscover, origin, radiusKm, filters);
        List<VeterinaryEstablishmentResponse> results = queryNearby(origin, searchBounds, radiusKm, filters);
        return new QueryResult(results, syncState);
    }

    public QueryResult findByBounds(
            GeoBounds bounds,
            Double referenceLat,
            Double referenceLng,
            EstablishmentFilterCriteria filters,
            boolean autoDiscover) {
        if ((referenceLat == null) != (referenceLng == null)) {
            throw new IllegalArgumentException("lat and lng must be provided together");
        }
        GeoLocation reference = (referenceLat != null && referenceLng != null)
                ? new GeoLocation(referenceLat, referenceLng)
                : bounds.center();

        SyncState syncState = triggerDiscoveryForBounds(bounds, autoDiscover);
        List<VeterinaryEstablishmentResponse> results = queryBounds(bounds, reference, filters);
        return new QueryResult(results, syncState);
    }

    public Optional<VeterinaryEstablishmentResponse> findById(long id, Double referenceLat, Double referenceLng) {
        if (id <= 0) {
            throw new IllegalArgumentException("id must be positive");
        }
        if ((referenceLat == null) != (referenceLng == null)) {
            throw new IllegalArgumentException("lat and lng must be provided together");
        }
        GeoLocation reference = (referenceLat != null && referenceLng != null)
                ? new GeoLocation(referenceLat, referenceLng)
                : null;

        return repository.findById(id).map(est -> {
            Double dist = reference == null
                    ? null
                    : DistanceCalculator.haversineKm(reference.latitude(), reference.longitude(), est.latitude(), est.longitude());
            return VeterinaryEstablishmentResponse.from(est, dist);
        });
    }

    public DatasetStatus getDatasetStatus() {
        return new DatasetStatus(
                repository.storageMode(),
                repository.countAll(),
                repository.countByState());
    }

    public DatasetStatus reloadDataset() {
        repository.reload();
        discoveredTiles.clear();
        return getDatasetStatus();
    }

    private List<VeterinaryEstablishmentResponse> queryNearby(
            GeoLocation origin,
            GeoBounds bounds,
            double radiusKm,
            EstablishmentFilterCriteria filters) {
        return repository.findWithinBounds(bounds, CANDIDATE_FETCH_LIMIT).stream()
                .filter(est -> matchesFilters(est, filters))
                .map(est -> new Ranked(
                        est,
                        DistanceCalculator.haversineKm(origin.latitude(), origin.longitude(), est.latitude(), est.longitude())))
                .filter(item -> item.distanceKm <= radiusKm)
                .sorted(Comparator.comparingDouble(Ranked::distanceKm))
                .limit(DEFAULT_LIMIT)
                .map(item -> VeterinaryEstablishmentResponse.from(item.establishment, item.distanceKm))
                .toList();
    }

    private List<VeterinaryEstablishmentResponse> queryBounds(
            GeoBounds bounds,
            GeoLocation reference,
            EstablishmentFilterCriteria filters) {
        return repository.findWithinBounds(bounds, CANDIDATE_FETCH_LIMIT).stream()
                .filter(est -> matchesFilters(est, filters))
                .map(est -> new Ranked(
                        est,
                        DistanceCalculator.haversineKm(reference.latitude(), reference.longitude(), est.latitude(), est.longitude())))
                .sorted(Comparator.comparingDouble(Ranked::distanceKm))
                .limit(DEFAULT_LIMIT)
                .map(item -> VeterinaryEstablishmentResponse.from(item.establishment, item.distanceKm))
                .toList();
    }

    private boolean matchesFilters(VeterinaryEstablishment est, EstablishmentFilterCriteria filters) {
        if (filters == null) {
            return true;
        }
        if (filters.types() != null && !filters.types().isEmpty() && !filters.types().contains(est.type())) {
            return false;
        }
        if (filters.hoursMode() == EstablishmentFilterCriteria.HoursMode.OPEN_24H && !est.open24Hours()) {
            return false;
        }
        if (filters.hoursMode() == EstablishmentFilterCriteria.HoursMode.OPEN_NOW) {
            Boolean openNow = OpeningHoursEvaluator.isOpenNow(est.openingHours(), est.open24Hours());
            if (!Boolean.TRUE.equals(openNow)) {
                return false;
            }
        }
        if (filters.wildAnimals() && !est.wildAnimalsCare()) {
            return false;
        }
        if (filters.exoticAnimals() && !est.exoticAnimalsCare()) {
            return false;
        }
        if (filters.emergency() && !est.emergencyCare()) {
            return false;
        }
        if (filters.surgery() && !est.surgeryService()) {
            return false;
        }
        if (filters.hospitalization() && !est.hospitalizationService()) {
            return false;
        }
        return true;
    }

    private SyncState triggerDiscoveryAndAwaitIfCold(
            GeoBounds bounds,
            boolean autoDiscover,
            GeoLocation origin,
            double radiusKm,
            EstablishmentFilterCriteria filters) {
        if (!autoDiscoverEnabled) {
            return SyncState.READY;
        }
        String key = tileKey(bounds);
        if (!autoDiscover) {
            return currentSyncState(key);
        }
        CompletableFuture<Boolean> future = startDiscoveryIfNeeded(bounds, key);
        if (future == null) {
            return currentSyncState(key);
        }
        boolean hasLocalData = !queryNearby(origin, bounds, radiusKm, filters).isEmpty();
        if (!hasLocalData && interactiveWaitMs > 0) {
            return awaitBriefly(future, interactiveWaitMs);
        }
        return future.isDone() ? currentSyncState(key) : SyncState.PENDING;
    }

    private SyncState triggerDiscoveryForBounds(GeoBounds bounds, boolean autoDiscover) {
        if (!autoDiscoverEnabled) {
            return SyncState.READY;
        }
        if (bounds.latitudeSpan() > MAX_DISCOVER_SPAN_DEGREES
                || bounds.longitudeSpan() > MAX_DISCOVER_SPAN_DEGREES) {
            return SyncState.READY;
        }
        String key = tileKey(bounds);
        if (!autoDiscover) {
            return currentSyncState(key);
        }
        CompletableFuture<Boolean> future = startDiscoveryIfNeeded(bounds, key);
        if (future == null) {
            return currentSyncState(key);
        }
        boolean hasLocalData = !repository.findWithinBounds(bounds, 1).isEmpty();
        if (!hasLocalData && interactiveWaitMs > 0) {
            return awaitBriefly(future, interactiveWaitMs);
        }
        return future.isDone() ? currentSyncState(key) : SyncState.PENDING;
    }

    private CompletableFuture<Boolean> startDiscoveryIfNeeded(GeoBounds bounds, String key) {
        if (bounds.latitudeSpan() > MAX_DISCOVER_SPAN_DEGREES
                || bounds.longitudeSpan() > MAX_DISCOVER_SPAN_DEGREES) {
            return null;
        }
        CompletableFuture<Boolean> inFlight = inFlightTiles.get(key);
        if (inFlight != null && !inFlight.isDone()) {
            return inFlight;
        }

        Instant now = Instant.now();
        TileState existing = discoveredTiles.get(key);
        if (existing != null && now.isBefore(existing.expiresAt)) {
            return null;
        }

        discoveredTiles.put(key, new TileState(now.plusSeconds(TILE_CACHE_TTL_SECONDS), false));
        CompletableFuture<Boolean> future = CompletableFuture.supplyAsync(() -> {
            try {
                // Slightly pad narrow bounds (e.g., 2km radius) to cover nearby map pans in one single call
                GeoBounds fetchBounds = expandMinimumBounds(bounds);
                List<VeterinaryEstablishment> fetched = provider.findWithinBounds(fetchBounds);
                if (!fetched.isEmpty()) {
                    upsertService.upsertBatch(fetched);
                }
                discoveredTiles.put(key, new TileState(Instant.now().plusSeconds(TILE_CACHE_TTL_SECONDS), false));
                LOG.infof("Loaded %d real OSM veterinary establishments for tile %s", fetched.size(), key);
                return true;
            } catch (RuntimeException exception) {
                discoveredTiles.put(key, new TileState(Instant.now().plusSeconds(ERROR_RETRY_TTL_SECONDS), true));
                LOG.warnf("Could not refresh OSM veterinary establishments for tile %s: %s", key, exception.getMessage());
                return false;
            } finally {
                inFlightTiles.remove(key);
            }
        }, executor);

        inFlightTiles.put(key, future);
        return future;
    }

    private GeoBounds expandMinimumBounds(GeoBounds bounds) {
        double minSpan = 0.18; // ~20km box caches an entire city/metro area in a single Overpass call
        double latPad = bounds.latitudeSpan() < minSpan ? (minSpan - bounds.latitudeSpan()) / 2.0 : 0.0;
        double lngPad = bounds.longitudeSpan() < minSpan ? (minSpan - bounds.longitudeSpan()) / 2.0 : 0.0;
        return new GeoBounds(
                Math.max(-89.9999, bounds.south() - latPad),
                Math.max(-179.9999, bounds.west() - lngPad),
                Math.min(89.9999, bounds.north() + latPad),
                Math.min(179.9999, bounds.east() + lngPad));
    }

    private SyncState awaitBriefly(CompletableFuture<Boolean> future, long waitMs) {
        try {
            boolean ok = future.get(waitMs, TimeUnit.MILLISECONDS);
            return ok ? SyncState.READY : SyncState.ERROR;
        } catch (TimeoutException timeout) {
            return SyncState.PENDING;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SyncState.PENDING;
        } catch (Exception exception) {
            return SyncState.ERROR;
        }
    }

    private SyncState currentSyncState(String key) {
        CompletableFuture<Boolean> inFlight = inFlightTiles.get(key);
        if (inFlight != null && !inFlight.isDone()) {
            return SyncState.PENDING;
        }
        TileState state = discoveredTiles.get(key);
        if (state != null && state.failed && Instant.now().isBefore(state.expiresAt)) {
            return SyncState.ERROR;
        }
        return SyncState.READY;
    }

    private String tileKey(GeoBounds bounds) {
        GeoLocation center = bounds.center();
        return String.format(Locale.ROOT, "%.1f:%.1f",
                Math.floor(center.latitude() * 5.0) / 5.0,
                Math.floor(center.longitude() * 5.0) / 5.0);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    public enum SyncState {
        READY,
        PENDING,
        ERROR
    }

    public record QueryResult(List<VeterinaryEstablishmentResponse> items, SyncState syncState) {
    }

    public record DatasetStatus(String storageMode, long totalEstablishments, Map<String, Long> byState) {
    }

    private record Ranked(VeterinaryEstablishment establishment, double distanceKm) {
    }

    private record TileState(Instant expiresAt, boolean failed) {
    }
}
