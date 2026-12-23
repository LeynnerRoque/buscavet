package br.com.buscavet.infrastructure.overpass;

import br.com.buscavet.domain.model.enums.EstablishmentType;
import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import br.com.buscavet.domain.repository.VeterinaryEstablishmentProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fetches real veterinary establishments from OpenStreetMap via the Overpass API.
 * Prioritizes verified veterinary classifications (amenity=veterinary, healthcare=veterinary)
 * and never invents missing fields.
 */
@ApplicationScoped
public class OpenStreetMapVeterinaryAdapter implements VeterinaryEstablishmentProvider {
    private static final Logger LOG = Logger.getLogger(OpenStreetMapVeterinaryAdapter.class);
    public static final String DATA_SOURCE = "OpenStreetMap (Overpass API)";

    private final ObjectMapper objectMapper;
    private final List<String> endpoints;
    private final String userAgent;
    private final int timeoutSeconds;
    private final long minIntervalMillis;
    private final long cacheTtlSeconds;
    private final HttpClient httpClient;

    private final Object rateLimitLock = new Object();
    private long lastRequestEpochMs = 0L;
    private final AtomicInteger preferredEndpointIndex = new AtomicInteger(0);
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    @Inject
    public OpenStreetMapVeterinaryAdapter(
            ObjectMapper objectMapper,
            @ConfigProperty(name = "buscavet.overpass.endpoint", defaultValue = "https://maps.mail.ru/osm/tools/overpass/api/interpreter")
            String primaryEndpoint,
            @ConfigProperty(name = "buscavet.overpass.fallback-endpoints", defaultValue = "https://overpass-api.de/api/interpreter")
            String fallbackEndpoints,
            @ConfigProperty(name = "buscavet.geocoding.user-agent", defaultValue = "BuscaVet/1.0 (Java geospatial API)")
            String userAgent,
            @ConfigProperty(name = "buscavet.overpass.timeout-seconds", defaultValue = "18")
            int timeoutSeconds,
            @ConfigProperty(name = "buscavet.overpass.min-interval-ms", defaultValue = "800")
            long minIntervalMillis,
            @ConfigProperty(name = "buscavet.overpass.cache-ttl-seconds", defaultValue = "1800")
            long cacheTtlSeconds) {
        this.objectMapper = objectMapper;
        List<String> urls = new ArrayList<>();
        urls.add(primaryEndpoint.trim());
        if (fallbackEndpoints != null && !fallbackEndpoints.isBlank()) {
            for (String item : fallbackEndpoints.split(",")) {
                String trimmed = item.trim();
                if (!trimmed.isEmpty() && !urls.contains(trimmed)) {
                    urls.add(trimmed);
                }
            }
        }
        this.endpoints = List.copyOf(urls);
        this.userAgent = userAgent;
        this.timeoutSeconds = Math.max(4, timeoutSeconds);
        this.minIntervalMillis = Math.max(0, minIntervalMillis);
        this.cacheTtlSeconds = Math.max(0, cacheTtlSeconds);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .build();
    }

    @Override
    public List<VeterinaryEstablishment> findWithinBounds(GeoBounds bounds) {
        String cacheKey = String.format(Locale.ROOT, "%.2f:%.2f:%.2f:%.2f",
                bounds.south(), bounds.west(), bounds.north(), bounds.east());
        List<VeterinaryEstablishment> cached = getCached(cacheKey);
        if (cached != null) {
            return cached;
        }

        String query = buildOverpassQuery(bounds);
        String body = executeWithFailover(query);
        List<VeterinaryEstablishment> parsed = parseResponse(body);
        putCached(cacheKey, parsed);
        return parsed;
    }

    String buildOverpassQuery(GeoBounds bounds) {
        String bbox = String.format(Locale.ROOT, "%.5f,%.5f,%.5f,%.5f",
                bounds.south(), bounds.west(), bounds.north(), bounds.east());
        return String.format(Locale.ROOT,
                "[out:json][timeout:%d];("
                        + "nwr[\"amenity\"=\"veterinary\"](%s);"
                        + "nwr[\"healthcare\"=\"veterinary\"](%s);"
                        + "nwr[\"healthcare\"=\"clinic\"][\"veterinary\"=\"yes\"](%s);"
                        + "nwr[\"shop\"=\"pet\"][\"veterinary\"=\"yes\"](%s);"
                        + ");out center tags;",
                timeoutSeconds, bbox, bbox, bbox, bbox);
    }

    List<VeterinaryEstablishment> parseResponse(String jsonBody) {
        if (jsonBody == null || jsonBody.isBlank()) {
            return List.of();
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(jsonBody);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Invalid JSON returned by Overpass API", exception);
        }

        JsonNode elements = root.path("elements");
        if (!elements.isArray() || elements.isEmpty()) {
            return List.of();
        }

        Instant now = Instant.now();
        Map<String, VeterinaryEstablishment> deduplicated = new LinkedHashMap<>();
        for (JsonNode element : elements) {
            VeterinaryEstablishment est = parseElement(element, now);
            if (est != null) {
                deduplicated.putIfAbsent(est.externalId(), est);
            }
        }
        return new ArrayList<>(deduplicated.values());
    }

    private VeterinaryEstablishment parseElement(JsonNode element, Instant now) {
        String osmType = textOrNull(element, "type");
        long osmId = element.path("id").asLong(-1);
        if (osmType == null || osmId <= 0) {
            return null;
        }

        double[] coords = extractCoordinates(element);
        if (coords == null) {
            return null;
        }

        JsonNode tags = element.path("tags");
        if (tags.isMissingNode() || !tags.isObject() || !isVerifiedVeterinary(tags)) {
            return null;
        }

        String name = firstTag(tags, "name", "official_name", "short_name", "brand", "operator");
        String normalizedName = normalize(name);
        String normalizedDesc = normalize(firstTag(tags, "description", "note"));

        EstablishmentType type = classifyType(tags, normalizedName, normalizedDesc);

        String street = firstTag(tags, "addr:street", "addr:place");
        String houseNumber = firstTag(tags, "addr:housenumber");
        String neighborhood = firstTag(tags, "addr:suburb", "addr:neighbourhood", "addr:quarter", "addr:district");
        String city = firstTag(tags, "addr:city", "addr:municipality", "addr:town");
        String state = firstTag(tags, "addr:state", "is_in:state_code");
        String postalCode = normalizePostalCode(firstTag(tags, "addr:postcode"));
        String address = buildAddress(firstTag(tags, "addr:full"), street, houseNumber, neighborhood, city, state, postalCode);

        String phone = firstTag(tags, "phone", "contact:phone", "mobile", "contact:mobile");
        String whatsapp = firstTag(tags, "contact:whatsapp", "whatsapp");
        String website = normalizeWebsite(firstTag(tags, "website", "contact:website", "url"));
        String openingHours = firstTag(tags, "opening_hours");

        boolean open24Hours = isConfirmed24Hours(openingHours, tags);
        boolean emergencyCare = isPositive(tags, "emergency", "veterinary:emergency")
                || containsAny(normalizedName, "pronto socorro", "pronto-socorro", "emergencia", "urgencia")
                || containsAny(normalizedDesc, "emergencia", "pronto socorro", "pronto-socorro");
        boolean wildAnimalsCare = isPositive(tags, "veterinary:wild_animals", "animal:wild")
                || containsAny(normalize(firstTag(tags, "veterinary:animal", "animal", "species", "healthcare:speciality")), "wild", "silvestre")
                || containsAny(normalizedDesc, "silvestre", "fauna silvestre");
        boolean exoticAnimalsCare = isPositive(tags, "veterinary:exotic", "veterinary:exotic_animals", "animal:exotic")
                || containsAny(normalize(firstTag(tags, "veterinary:animal", "animal", "species", "healthcare:speciality")), "exotic", "exotico")
                || containsAny(normalizedDesc, "exotico", "exoticos", "aves", "repteis");
        boolean surgeryService = isPositive(tags, "veterinary:surgery", "service:surgery")
                || containsAny(normalize(firstTag(tags, "healthcare:speciality", "veterinary:speciality")), "surgery", "cirurgia")
                || containsAny(normalizedDesc, "cirurgia", "cirurgias", "centro cirurgico");
        boolean hospitalizationService = isPositive(tags, "veterinary:hospitalization", "inpatient", "boarding")
                || type == EstablishmentType.HOSPITAL
                || containsAny(normalizedDesc, "internacao", "internamento", "uti veterinaria");

        List<String> specialties = extractSpecialties(tags);
        List<String> services = extractServices(tags, emergencyCare, surgeryService, hospitalizationService, wildAnimalsCare, exoticAnimalsCare);
        String crmv = firstTag(tags, "ref:crmv", "crmv");

        return new VeterinaryEstablishment(
                null,
                "osm:" + osmType + "/" + osmId,
                truncate(name, 220),
                type,
                truncate(address, 340),
                truncate(city, 120),
                truncate(state, 60),
                coords[0],
                coords[1],
                truncate(phone, 100),
                truncate(whatsapp, 100),
                truncate(website, 300),
                truncate(openingHours, 250),
                open24Hours,
                emergencyCare,
                wildAnimalsCare,
                exoticAnimalsCare,
                surgeryService,
                hospitalizationService,
                specialties,
                services,
                truncate(crmv, 80),
                DATA_SOURCE,
                now);
    }

    private boolean isVerifiedVeterinary(JsonNode tags) {
        String amenity = lowerTag(tags, "amenity");
        String healthcare = lowerTag(tags, "healthcare");
        String shop = lowerTag(tags, "shop");
        if ("veterinary".equals(amenity) || "veterinary".equals(healthcare)) {
            return true;
        }
        if ("pet".equals(shop) && isPositive(tags, "veterinary", "service:veterinary")) {
            return true;
        }
        return ("clinic".equals(healthcare) || "hospital".equals(healthcare))
                && isPositive(tags, "veterinary", "service:veterinary");
    }

    private EstablishmentType classifyType(JsonNode tags, String normalizedName, String normalizedDesc) {
        String vetTag = lowerTag(tags, "veterinary");
        String healthcare = lowerTag(tags, "healthcare");
        if ("hospital".equals(vetTag)
                || "hospital".equals(healthcare)
                || containsAny(normalizedName, "hospital", "pronto socorro", "pronto-socorro", "hosp vet")
                || containsAny(normalizedDesc, "hospital veterinario")) {
            return EstablishmentType.HOSPITAL;
        }
        if ("office".equals(vetTag)
                || containsAny(normalizedName, "consultorio")) {
            return EstablishmentType.OFFICE;
        }
        return EstablishmentType.CLINIC;
    }

    private boolean isConfirmed24Hours(String openingHours, JsonNode tags) {
        if (openingHours != null) {
            String normalized = openingHours.trim().toLowerCase(Locale.ROOT);
            if (normalized.contains("24/7") || normalized.equals("00:00-24:00") || normalized.contains("24 hours")) {
                return true;
            }
        }
        return isPositive(tags, "opening_hours:24_7", "24h");
    }

    private List<String> extractSpecialties(JsonNode tags) {
        String raw = firstTag(tags, "healthcare:speciality", "veterinary:speciality", "speciality");
        if (raw == null) {
            return List.of();
        }
        Set<String> items = new LinkedHashSet<>();
        for (String token : raw.split("[;,]")) {
            String clean = token.trim().replace('_', ' ');
            if (!clean.isEmpty()) {
                items.add(Character.toUpperCase(clean.charAt(0)) + clean.substring(1));
            }
        }
        return List.copyOf(items);
    }

    private List<String> extractServices(
            JsonNode tags,
            boolean emergencyCare,
            boolean surgeryService,
            boolean hospitalizationService,
            boolean wildAnimalsCare,
            boolean exoticAnimalsCare) {
        Set<String> services = new LinkedHashSet<>();
        if (emergencyCare) services.add("Emergência");
        if (surgeryService) services.add("Cirurgias");
        if (hospitalizationService) services.add("Internação");
        if (wildAnimalsCare) services.add("Animais silvestres");
        if (exoticAnimalsCare) services.add("Animais exóticos");
        if (isPositive(tags, "veterinary:vaccination", "vaccination")) services.add("Vacinação");
        if (isPositive(tags, "veterinary:laboratory", "laboratory")) services.add("Exames laboratoriais");
        if (isPositive(tags, "veterinary:ultrasound", "veterinary:xray")) services.add("Diagnóstico por imagem");
        if (isPositive(tags, "grooming", "service:grooming")) services.add("Banho e tosa");
        return List.copyOf(services);
    }

    private String executeWithFailover(String overpassQuery) {
        String encoded = "data=" + URLEncoder.encode(overpassQuery, StandardCharsets.UTF_8);
        Exception lastError = null;
        int startIndex = Math.floorMod(preferredEndpointIndex.get(), endpoints.size());

        for (int attempt = 0; attempt < endpoints.size(); attempt++) {
            int idx = (startIndex + attempt) % endpoints.size();
            String endpoint = endpoints.get(idx);
            try {
                enforceRateLimit();
                HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                        .timeout(Duration.ofSeconds(timeoutSeconds + 2L))
                        .header("Accept", "application/json")
                        .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                        .header("User-Agent", userAgent)
                        .POST(HttpRequest.BodyPublishers.ofString(encoded, StandardCharsets.UTF_8))
                        .build();

                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                String body = response.body() == null ? "" : response.body().trim();
                if (response.statusCode() == 200 && body.startsWith("{")) {
                    preferredEndpointIndex.set(idx);
                    return body;
                }
                if (response.statusCode() == 200) {
                    lastError = new IOException("Overpass returned non-JSON payload from " + endpoint);
                    LOG.warnf("Overpass non-JSON HTTP 200 on %s (mirror %d/%d)",
                            endpoint, attempt + 1, endpoints.size());
                } else {
                    lastError = new IOException("Overpass returned HTTP " + response.statusCode() + " from " + endpoint);
                    LOG.warnf("Overpass HTTP %d on %s (mirror %d/%d)",
                            response.statusCode(), endpoint, attempt + 1, endpoints.size());
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Overpass request interrupted", exception);
            } catch (HttpTimeoutException exception) {
                lastError = exception;
                LOG.warnf("Overpass timeout (%ds) on %s (mirror %d/%d)",
                        timeoutSeconds, endpoint, attempt + 1, endpoints.size());
            } catch (IOException exception) {
                lastError = exception;
                LOG.warnf("Overpass I/O failure on %s: %s", endpoint, exception.getMessage());
            }
        }
        throw new IllegalStateException("Overpass API unavailable across all mirrors", lastError);
    }

    private void enforceRateLimit() throws InterruptedException {
        if (minIntervalMillis <= 0) return;
        synchronized (rateLimitLock) {
            long now = System.currentTimeMillis();
            long waitMs = (lastRequestEpochMs + minIntervalMillis) - now;
            if (waitMs > 0) {
                Thread.sleep(waitMs);
            }
            lastRequestEpochMs = System.currentTimeMillis();
        }
    }

    private double[] extractCoordinates(JsonNode element) {
        JsonNode latNode = element.get("lat");
        JsonNode lonNode = element.get("lon");
        if (latNode == null || lonNode == null) {
            JsonNode center = element.get("center");
            if (center != null && center.isObject()) {
                latNode = center.get("lat");
                lonNode = center.get("lon");
            }
        }
        if (latNode == null || lonNode == null || !latNode.isNumber() || !lonNode.isNumber()) {
            return null;
        }
        double lat = latNode.asDouble();
        double lon = lonNode.asDouble();
        if (!Double.isFinite(lat) || !Double.isFinite(lon)
                || lat < -90 || lat > 90 || lon < -180 || lon > 180) {
            return null;
        }
        return new double[]{lat, lon};
    }

    private String buildAddress(
            String fullAddress,
            String street,
            String houseNumber,
            String neighborhood,
            String city,
            String state,
            String postalCode) {
        if (fullAddress != null) return fullAddress;
        List<String> parts = new ArrayList<>();
        if (street != null) {
            parts.add(houseNumber != null ? street + ", " + houseNumber : street);
        }
        if (neighborhood != null) parts.add(neighborhood);
        if (city != null && state != null) parts.add(city + " - " + state);
        else if (city != null) parts.add(city);
        else if (state != null) parts.add(state);
        if (postalCode != null) parts.add("CEP " + postalCode);
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    private String normalizePostalCode(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 8) {
            return digits.substring(0, 5) + "-" + digits.substring(5);
        }
        return raw.trim();
    }

    private String normalizeWebsite(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed;
        if (trimmed.contains(".") && !trimmed.contains(" ")) return "https://" + trimmed;
        return null;
    }

    private boolean isPositive(JsonNode tags, String... keys) {
        for (String key : keys) {
            String value = lowerTag(tags, key);
            if ("yes".equals(value) || "true".equals(value) || "only".equals(value) || "designated".equals(value)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsAny(String text, String... needles) {
        if (text == null || text.isEmpty()) return false;
        for (String needle : needles) {
            if (text.contains(needle)) return true;
        }
        return false;
    }

    private String firstTag(JsonNode tags, String... keys) {
        for (String key : keys) {
            String value = textOrNull(tags, key);
            if (value != null) return value;
        }
        return null;
    }

    private String lowerTag(JsonNode tags, String key) {
        String value = textOrNull(tags, key);
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null || child.isNull() || child.isMissingNode()) return null;
        String value = child.asString("").trim();
        return value.isEmpty() ? null : value;
    }

    private String normalize(String value) {
        if (value == null || value.isBlank()) return "";
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT);
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) return value;
        return value.substring(0, maxLength);
    }

    private List<VeterinaryEstablishment> getCached(String key) {
        if (cacheTtlSeconds <= 0) return null;
        CacheEntry entry = cache.get(key);
        if (entry == null) return null;
        if (Instant.now().isAfter(entry.expiresAt)) {
            cache.remove(key);
            return null;
        }
        return entry.items;
    }

    private void putCached(String key, List<VeterinaryEstablishment> items) {
        if (cacheTtlSeconds <= 0) return;
        if (cache.size() > 500) cache.clear();
        cache.put(key, new CacheEntry(List.copyOf(items), Instant.now().plusSeconds(cacheTtlSeconds)));
    }

    private record CacheEntry(List<VeterinaryEstablishment> items, Instant expiresAt) {
    }
}
