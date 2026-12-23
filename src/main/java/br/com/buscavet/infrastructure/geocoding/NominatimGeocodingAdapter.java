package br.com.buscavet.infrastructure.geocoding;

import br.com.buscavet.application.exception.GeocodingUnavailableException;
import br.com.buscavet.application.exception.GeocodingTimeoutException;
import br.com.buscavet.application.exception.LocationNotFoundException;
import br.com.buscavet.domain.model.templates.GeocodedLocation;
import br.com.buscavet.domain.repository.GeocodingProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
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
import java.time.Duration;

@ApplicationScoped
public class NominatimGeocodingAdapter implements GeocodingProvider {
    private static final String SEARCH_ENDPOINT = "https://nominatim.openstreetmap.org/search";
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    private final ObjectMapper objectMapper;
    private final String userAgent;

    @Inject
    public NominatimGeocodingAdapter(
            ObjectMapper objectMapper,
            @ConfigProperty(name = "buscavet.geocoding.user-agent") String userAgent) {
        this.objectMapper = objectMapper;
        this.userAgent = userAgent;
    }

    @Override
    public GeocodedLocation search(String query) {
        URI uri = URI.create(SEARCH_ENDPOINT + "?format=jsonv2&limit=1&countrycodes=br&q="
                + URLEncoder.encode(query, StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json")
                .header("User-Agent", userAgent)
                .GET()
                .build();

        try {
            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new GeocodingUnavailableException(
                        "Address search provider returned HTTP " + response.statusCode(), null);
            }
            return parseFirstResult(response.body());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new GeocodingUnavailableException("Address search was interrupted", exception);
        } catch (HttpTimeoutException exception) {
            throw new GeocodingTimeoutException(exception);
        } catch (IOException exception) {
            throw new GeocodingUnavailableException("Address search provider is unavailable", exception);
        }
    }

    private GeocodedLocation parseFirstResult(String body) {
        try {
            JsonNode results = objectMapper.readTree(body);
            if (!results.isArray() || results.isEmpty()) {
                throw new LocationNotFoundException();
            }
            JsonNode first = results.get(0);
            double latitude = Double.parseDouble(first.path("lat").asText());
            double longitude = Double.parseDouble(first.path("lon").asText());
            if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                    || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) {
                throw new NumberFormatException("Coordinates outside valid ranges");
            }
            return new GeocodedLocation(latitude, longitude, first.path("display_name").asText());
        } catch (JacksonException | NumberFormatException exception) {
            throw new GeocodingUnavailableException("Address search provider returned an invalid response", exception);
        }
    }
}
