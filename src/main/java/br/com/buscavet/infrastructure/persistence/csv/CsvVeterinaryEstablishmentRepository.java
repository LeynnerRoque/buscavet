package br.com.buscavet.infrastructure.persistence.csv;

import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import br.com.buscavet.domain.repository.VeterinaryEstablishmentRepository;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Repositório nacional baseado no arquivo CSV oficial do BuscaVet,
 * com cache atômico em memória e índice espacial em grade (0.1° ≈ 11 km)
 * para consultas sub-milissegundo por proximidade e viewport em todo o Brasil.
 */
@ApplicationScoped
@Typed(CsvVeterinaryEstablishmentRepository.class)
public class CsvVeterinaryEstablishmentRepository implements VeterinaryEstablishmentRepository {
    private static final Logger LOG = Logger.getLogger(CsvVeterinaryEstablishmentRepository.class);
    private static final double GRID_CELL_DEGREES = 0.1;
    private static final long MAX_GRID_CELLS_BEFORE_SCAN = 2500L;

    private final String configuredCsvPath;
    private final boolean loadOnStartup;
    private final AtomicReference<DatasetSnapshot> snapshotRef = new AtomicReference<>(DatasetSnapshot.empty());
    private final AtomicLong syntheticIdSequence = new AtomicLong(900_000_000_000_000L);
    private final Object mutationLock = new Object();

    @Inject
    public CsvVeterinaryEstablishmentRepository(
            @ConfigProperty(name = "buscavet.establishments.csv-path", defaultValue = "data/national/buscavet_estabelecimentos.csv")
            String configuredCsvPath,
            @ConfigProperty(name = "buscavet.establishments.csv-load-on-startup", defaultValue = "true")
            boolean loadOnStartup) {
        this.configuredCsvPath = configuredCsvPath;
        this.loadOnStartup = loadOnStartup;
    }

    @PostConstruct
    void init() {
        if (loadOnStartup) {
            reload();
        }
    }

    @Override
    public Optional<VeterinaryEstablishment> findById(long id) {
        return Optional.ofNullable(snapshotRef.get().byId.get(id));
    }

    @Override
    public Optional<VeterinaryEstablishment> findByExternalId(String externalId) {
        if (externalId == null || externalId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(snapshotRef.get().byExternalId.get(externalId));
    }

    @Override
    public Optional<VeterinaryEstablishment> findByInternalId(String internalId) {
        if (internalId == null || internalId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(snapshotRef.get().byInternalId.get(internalId));
    }

    @Override
    public List<VeterinaryEstablishment> findWithinBounds(GeoBounds bounds, int limit) {
        DatasetSnapshot snap = snapshotRef.get();
        if (snap.all.isEmpty()) {
            return List.of();
        }

        int minLatCell = cellIndex(bounds.south());
        int maxLatCell = cellIndex(bounds.north());
        int minLngCell = cellIndex(bounds.west());
        int maxLngCell = cellIndex(bounds.east());

        long cellCount = (long) (maxLatCell - minLatCell + 1) * (long) (maxLngCell - minLngCell + 1);
        List<VeterinaryEstablishment> matches = new ArrayList<>();

        if (cellCount > MAX_GRID_CELLS_BEFORE_SCAN) {
            for (VeterinaryEstablishment est : snap.all) {
                if (isInside(est, bounds)) {
                    matches.add(est);
                    if (limit > 0 && matches.size() >= limit) {
                        return matches;
                    }
                }
            }
            return matches;
        }

        for (int latCell = minLatCell; latCell <= maxLatCell; latCell++) {
            for (int lngCell = minLngCell; lngCell <= maxLngCell; lngCell++) {
                List<VeterinaryEstablishment> bucket = snap.spatialGrid.get(cellKey(latCell, lngCell));
                if (bucket == null) {
                    continue;
                }
                for (VeterinaryEstablishment est : bucket) {
                    if (isInside(est, bounds)) {
                        matches.add(est);
                        if (limit > 0 && matches.size() >= limit) {
                            return matches;
                        }
                    }
                }
            }
        }
        return matches;
    }

    @Override
    public VeterinaryEstablishment save(VeterinaryEstablishment establishment) {
        synchronized (mutationLock) {
            long id = establishment.id() != null
                    ? establishment.id()
                    : syntheticIdSequence.incrementAndGet();
            VeterinaryEstablishment withId = withId(establishment, id);
            DatasetSnapshot current = snapshotRef.get();
            List<VeterinaryEstablishment> updated = new ArrayList<>(current.all.size() + 1);
            updated.addAll(current.all);
            updated.add(withId);
            snapshotRef.set(DatasetSnapshot.build(updated, current.sourcePath, Instant.now()));
            return withId;
        }
    }

    @Override
    public VeterinaryEstablishment update(VeterinaryEstablishment establishment) {
        if (establishment.id() == null) {
            throw new IllegalArgumentException("Establishment id is required for update");
        }
        synchronized (mutationLock) {
            DatasetSnapshot current = snapshotRef.get();
            if (!current.byId.containsKey(establishment.id())) {
                throw new IllegalArgumentException("Veterinary establishment not found: " + establishment.id());
            }
            List<VeterinaryEstablishment> updated = new ArrayList<>(current.all.size());
            for (VeterinaryEstablishment item : current.all) {
                updated.add(item.id().equals(establishment.id()) ? establishment : item);
            }
            snapshotRef.set(DatasetSnapshot.build(updated, current.sourcePath, Instant.now()));
            return establishment;
        }
    }

    @Override
    public long countAll() {
        return snapshotRef.get().all.size();
    }

    @Override
    public int reload() {
        synchronized (mutationLock) {
            Path resolved = resolveCsvPath(configuredCsvPath);
            if (resolved == null || !Files.exists(resolved)) {
                LOG.warnf("Base CSV nacional não encontrada em '%s'. Repositório iniciado vazio.", configuredCsvPath);
                snapshotRef.set(DatasetSnapshot.empty());
                return 0;
            }
            long startNanos = System.nanoTime();
            try {
                List<VeterinaryEstablishment> parsed = CsvEstablishmentParser.parseFile(resolved);
                DatasetSnapshot next = DatasetSnapshot.build(parsed, resolved.toAbsolutePath().normalize(), Instant.now());
                snapshotRef.set(next);
                long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
                LOG.infof("Base CSV nacional carregada em memória: %d estabelecimentos (%d células espaciais) de %s em %d ms",
                        next.all.size(), next.spatialGrid.size(), resolved.toAbsolutePath().normalize(), elapsedMs);
                return next.all.size();
            } catch (IOException exception) {
                LOG.errorf(exception, "Falha ao ler base CSV nacional em %s", resolved);
                throw new IllegalStateException("Falha ao carregar base CSV nacional: " + resolved, exception);
            }
        }
    }

    @Override
    public Map<String, Long> countByState() {
        return snapshotRef.get().countByState;
    }

    @Override
    public String storageMode() {
        return "csv";
    }

    public Instant loadedAt() {
        return snapshotRef.get().loadedAt;
    }

    public String resolvedSourcePath() {
        Path p = snapshotRef.get().sourcePath;
        return p == null ? configuredCsvPath : p.toString();
    }

    /**
     * Utilitário para testes ou reinicialização controlada em memória.
     */
    public void replaceAll(List<VeterinaryEstablishment> items) {
        synchronized (mutationLock) {
            snapshotRef.set(DatasetSnapshot.build(items, null, Instant.now()));
        }
    }

    private Path resolveCsvPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        Path direct = Path.of(rawPath);
        if (Files.exists(direct)) {
            return direct;
        }
        Path parentFallback = Path.of("..").resolve(rawPath);
        if (Files.exists(parentFallback)) {
            return parentFallback;
        }
        return direct;
    }

    private static boolean isInside(VeterinaryEstablishment est, GeoBounds bounds) {
        return est.latitude() >= bounds.south()
                && est.latitude() <= bounds.north()
                && est.longitude() >= bounds.west()
                && est.longitude() <= bounds.east();
    }

    private static int cellIndex(double value) {
        return (int) Math.floor(value / GRID_CELL_DEGREES);
    }

    private static long cellKey(int latCell, int lngCell) {
        return (((long) latCell) << 32) ^ (lngCell & 0xffffffffL);
    }

    private static VeterinaryEstablishment withId(VeterinaryEstablishment est, long id) {
        return new VeterinaryEstablishment(
                id,
                est.internalId(),
                est.osmId(),
                est.osmType(),
                est.externalId(),
                est.cnpj(),
                est.name(),
                est.type(),
                est.address(),
                est.neighborhood(),
                est.city(),
                est.state(),
                est.region(),
                est.postalCode(),
                est.latitude(),
                est.longitude(),
                est.geoPrecision(),
                est.phone(),
                est.email(),
                est.whatsapp(),
                est.website(),
                est.openingHours(),
                est.open24Hours(),
                est.emergencyCare(),
                est.wildAnimalsCare(),
                est.exoticAnimalsCare(),
                est.surgeryService(),
                est.hospitalizationService(),
                est.specialties(),
                est.services(),
                est.crmv(),
                est.dataSource(),
                est.importedAt(),
                est.lastUpdated(),
                est.verificationStatus());
    }

    private static final class DatasetSnapshot {
        final List<VeterinaryEstablishment> all;
        final Map<Long, VeterinaryEstablishment> byId;
        final Map<String, VeterinaryEstablishment> byInternalId;
        final Map<String, VeterinaryEstablishment> byExternalId;
        final Map<Long, List<VeterinaryEstablishment>> spatialGrid;
        final Map<String, Long> countByState;
        final Path sourcePath;
        final Instant loadedAt;

        private DatasetSnapshot(
                List<VeterinaryEstablishment> all,
                Map<Long, VeterinaryEstablishment> byId,
                Map<String, VeterinaryEstablishment> byInternalId,
                Map<String, VeterinaryEstablishment> byExternalId,
                Map<Long, List<VeterinaryEstablishment>> spatialGrid,
                Map<String, Long> countByState,
                Path sourcePath,
                Instant loadedAt) {
            this.all = all;
            this.byId = byId;
            this.byInternalId = byInternalId;
            this.byExternalId = byExternalId;
            this.spatialGrid = spatialGrid;
            this.countByState = countByState;
            this.sourcePath = sourcePath;
            this.loadedAt = loadedAt;
        }

        static DatasetSnapshot empty() {
            return new DatasetSnapshot(
                    List.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), null, Instant.EPOCH);
        }

        static DatasetSnapshot build(List<VeterinaryEstablishment> items, Path sourcePath, Instant loadedAt) {
            Map<Long, VeterinaryEstablishment> byId = new LinkedHashMap<>(items.size() * 2);
            Map<String, VeterinaryEstablishment> byInternalId = new HashMap<>(items.size() * 2);
            Map<String, VeterinaryEstablishment> byExternalId = new HashMap<>(items.size() * 2);
            Map<Long, List<VeterinaryEstablishment>> grid = new HashMap<>();
            Map<String, Long> states = new TreeMap<>();

            List<VeterinaryEstablishment> deduped = new ArrayList<>(items.size());
            long fallbackId = 800_000_000_000_000L;

            for (VeterinaryEstablishment item : items) {
                VeterinaryEstablishment normalized = item.id() != null ? item : withId(item, ++fallbackId);
                if (normalized.externalId() != null && byExternalId.containsKey(normalized.externalId())) {
                    continue;
                }
                if (byId.containsKey(normalized.id())) {
                    continue;
                }
                deduped.add(normalized);
                byId.put(normalized.id(), normalized);
                if (normalized.internalId() != null && !normalized.internalId().isBlank()) {
                    byInternalId.put(normalized.internalId(), normalized);
                }
                if (normalized.externalId() != null && !normalized.externalId().isBlank()) {
                    byExternalId.put(normalized.externalId(), normalized);
                }
                long key = cellKey(cellIndex(normalized.latitude()), cellIndex(normalized.longitude()));
                grid.computeIfAbsent(key, ignored -> new ArrayList<>()).add(normalized);

                String uf = (normalized.state() == null || normalized.state().isBlank()) ? "N/I" : normalized.state();
                states.merge(uf, 1L, Long::sum);
            }

            Map<Long, List<VeterinaryEstablishment>> immutableGrid = new HashMap<>(grid.size() * 2);
            for (Map.Entry<Long, List<VeterinaryEstablishment>> entry : grid.entrySet()) {
                immutableGrid.put(entry.getKey(), List.copyOf(entry.getValue()));
            }

            return new DatasetSnapshot(
                    List.copyOf(deduped),
                    Collections.unmodifiableMap(byId),
                    Collections.unmodifiableMap(byInternalId),
                    Collections.unmodifiableMap(byExternalId),
                    Collections.unmodifiableMap(immutableGrid),
                    Collections.unmodifiableMap(states),
                    sourcePath,
                    loadedAt);
        }
    }
}
