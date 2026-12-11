package br.com.buscavet.infrastructure.persistence.csv;

import br.com.buscavet.domain.model.EstablishmentType;
import br.com.buscavet.domain.model.VeterinaryEstablishment;
import org.jboss.logging.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Leitor RFC-4180 dedicado exclusivamente ao CSV nacional do BuscaVet.
 * Desacoplado de planilhas Excel e sem dependência de banco de dados.
 */
public final class CsvEstablishmentParser {
    private static final Logger LOG = Logger.getLogger(CsvEstablishmentParser.class);
    private static final String DEFAULT_SOURCE = "OpenStreetMap (Geofabrik Brasil — ODbL)";

    private CsvEstablishmentParser() {
    }

    public static List<VeterinaryEstablishment> parseFile(Path csvPath) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            return parseReader(reader);
        }
    }

    public static List<VeterinaryEstablishment> parseReader(BufferedReader reader) throws IOException {
        List<String> header = readCsvRecord(reader);
        if (header == null || header.isEmpty()) {
            return List.of();
        }
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String colName = header.get(i);
            if (i == 0 && !colName.isEmpty() && colName.charAt(0) == '\uFEFF') {
                colName = colName.substring(1);
            }
            columns.put(colName.trim().toLowerCase(Locale.ROOT), i);
        }

        List<VeterinaryEstablishment> result = new ArrayList<>();
        int skipped = 0;
        long lineNumber = 1;
        List<String> row;
        while ((row = readCsvRecord(reader)) != null) {
            lineNumber++;
            if (row.size() == 1 && row.get(0).isBlank()) {
                continue;
            }
            try {
                VeterinaryEstablishment est = mapRow(row, columns);
                if (est != null) {
                    result.add(est);
                } else {
                    skipped++;
                }
            } catch (RuntimeException exception) {
                skipped++;
                if (skipped <= 5) {
                    LOG.warnf("Linha %d ignorada no CSV nacional: %s", lineNumber, exception.getMessage());
                }
            }
        }
        if (skipped > 0) {
            LOG.warnf("Total de linhas ignoradas na leitura do CSV nacional: %d", skipped);
        }
        return result;
    }

    private static VeterinaryEstablishment mapRow(List<String> row, Map<String, Integer> columns) {
        // Prioriza coordenadas ativas publicadas pela calibração geográfica (latitude_active/longitude_active),
        // preservando compatibilidade integral com CSVs sem colunas de calibração.
        Double latitudeActive = parseValidCoordinate(col(row, columns, "latitude_active"), -90.0, 90.0);
        Double longitudeActive = parseValidCoordinate(col(row, columns, "longitude_active"), -180.0, 180.0);
        Double latitude = (latitudeActive != null && longitudeActive != null)
                ? latitudeActive
                : parseValidCoordinate(col(row, columns, "latitude"), -90.0, 90.0);
        Double longitude = (latitudeActive != null && longitudeActive != null)
                ? longitudeActive
                : parseValidCoordinate(col(row, columns, "longitude"), -180.0, 180.0);
        if (latitude == null || longitude == null) {
            return null;
        }

        String geoPrecision = col(row, columns, "precisao_geografica");
        String calibratedPrecision = col(row, columns, "geo_precision_level");
        if (calibratedPrecision != null && parseBoolean(col(row, columns, "entry_verified"))
                && latitudeActive != null && longitudeActive != null) {
            Double latOrig = parseValidCoordinate(col(row, columns, "latitude_original"), -90.0, 90.0);
            Double lonOrig = parseValidCoordinate(col(row, columns, "longitude_original"), -180.0, 180.0);
            boolean activeMoved = latOrig != null && lonOrig != null
                    && (Math.abs(latitudeActive - latOrig) > 1e-7 || Math.abs(longitudeActive - lonOrig) > 1e-7);
            if (activeMoved || geoPrecision == null) {
                geoPrecision = calibratedPrecision;
            }
        }

        Long id = parseLong(col(row, columns, "id"));
        Long osmId = parseLong(col(row, columns, "osm_id"));
        String osmType = col(row, columns, "osm_type");
        String internalId = col(row, columns, "id_interno");
        String externalId = col(row, columns, "external_id");

        if (id == null && osmId != null) {
            id = computeStableId(osmType, osmId);
        }

        EstablishmentType type = parseType(col(row, columns, "tipo"));
        String dataSource = col(row, columns, "fonte");
        if (dataSource == null) {
            dataSource = DEFAULT_SOURCE;
        }

        Instant importedAt = parseInstant(col(row, columns, "data_importacao"));
        Instant updatedAt = parseInstant(col(row, columns, "data_atualizacao"));
        if (updatedAt == null) {
            updatedAt = importedAt != null ? importedAt : Instant.now();
        }
        if (importedAt == null) {
            importedAt = updatedAt;
        }

        return new VeterinaryEstablishment(
                id,
                internalId,
                osmId,
                osmType,
                externalId,
                col(row, columns, "cnpj"),
                col(row, columns, "nome"),
                type,
                col(row, columns, "endereco"),
                col(row, columns, "bairro"),
                col(row, columns, "municipio"),
                col(row, columns, "uf"),
                col(row, columns, "regiao"),
                col(row, columns, "cep"),
                latitude,
                longitude,
                geoPrecision,
                col(row, columns, "telefone"),
                col(row, columns, "email"),
                col(row, columns, "whatsapp"),
                sanitizeHttpUrl(col(row, columns, "website")),
                col(row, columns, "horarios"),
                parseBoolean(col(row, columns, "funcionamento_24h")),
                parseBoolean(col(row, columns, "atendimento_emergencia")),
                parseBoolean(col(row, columns, "animais_silvestres")),
                parseBoolean(col(row, columns, "animais_exoticos")),
                parseBoolean(col(row, columns, "cirurgias")),
                parseBoolean(col(row, columns, "internacao")),
                parseList(col(row, columns, "especialidades")),
                parseList(col(row, columns, "servicos")),
                col(row, columns, "crmv"),
                dataSource,
                importedAt,
                updatedAt,
                col(row, columns, "status_verificacao"));
    }

    static List<String> readCsvRecord(BufferedReader reader) throws IOException {
        int ch = reader.read();
        if (ch == -1) {
            return null;
        }
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        while (ch != -1) {
            char c = (char) ch;
            if (inQuotes) {
                if (c == '"') {
                    reader.mark(1);
                    int next = reader.read();
                    if (next == '"') {
                        current.append('"');
                    } else {
                        inQuotes = false;
                        if (next != -1) {
                            reader.reset();
                        }
                    }
                } else {
                    current.append(c);
                }
            } else {
                if (c == '"' && current.isEmpty()) {
                    inQuotes = true;
                } else if (c == ',') {
                    fields.add(current.toString());
                    current.setLength(0);
                } else if (c == '\r') {
                    reader.mark(1);
                    int next = reader.read();
                    if (next != '\n' && next != -1) {
                        reader.reset();
                    }
                    fields.add(current.toString());
                    return fields;
                } else if (c == '\n') {
                    fields.add(current.toString());
                    return fields;
                } else {
                    current.append(c);
                }
            }
            ch = reader.read();
        }

        fields.add(current.toString());
        return fields;
    }

    private static String col(List<String> row, Map<String, Integer> columns, String name) {
        Integer idx = columns.get(name);
        if (idx == null || idx >= row.size()) {
            return null;
        }
        String value = row.get(idx).trim();
        return value.isEmpty() ? null : value;
    }

    private static Long parseLong(String value) {
        if (value == null) return null;
        return Long.parseLong(value);
    }

    private static Double parseDouble(String value) {
        if (value == null) return null;
        double parsed = Double.parseDouble(value);
        return Double.isFinite(parsed) ? parsed : null;
    }

    private static Double parseValidCoordinate(String value, double min, double max) {
        if (value == null) return null;
        try {
            double parsed = Double.parseDouble(value);
            return (Double.isFinite(parsed) && parsed >= min && parsed <= max) ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static String sanitizeHttpUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return trimmed;
        }
        return null;
    }

    private static boolean parseBoolean(String value) {
        if (value == null) return false;
        String lower = value.toLowerCase(Locale.ROOT);
        return "true".equals(lower) || "1".equals(lower) || "sim".equals(lower) || "yes".equals(lower);
    }

    private static Instant parseInstant(String value) {
        if (value == null) return null;
        try {
            return Instant.parse(value);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static EstablishmentType parseType(String value) {
        if (value == null) return EstablishmentType.CLINIC;
        try {
            return EstablishmentType.fromString(value);
        } catch (IllegalArgumentException ignored) {
            return EstablishmentType.OTHER;
        }
    }

    private static List<String> parseList(String value) {
        if (value == null) return List.of();
        return Arrays.stream(value.split("[;|]"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static long computeStableId(String osmType, long osmId) {
        if ("way".equalsIgnoreCase(osmType)) {
            return 200_000_000_000_000L + osmId;
        }
        if ("relation".equalsIgnoreCase(osmType)) {
            return 300_000_000_000_000L + osmId;
        }
        return 100_000_000_000_000L + osmId;
    }
}
