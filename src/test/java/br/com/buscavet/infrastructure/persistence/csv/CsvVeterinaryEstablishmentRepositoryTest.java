package br.com.buscavet.infrastructure.persistence.csv;

import br.com.buscavet.domain.model.enums.EstablishmentType;
import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CsvVeterinaryEstablishmentRepositoryTest {

    @Test
    void parsesRfc4180CsvAndIndexesSpatiallyAcrossRegions(@TempDir Path tempDir) throws IOException {
        String csv = """
                id,id_interno,osm_id,osm_type,external_id,cnpj,nome,tipo,tipo_descricao,endereco,bairro,municipio,uf,regiao,cep,latitude,longitude,precisao_geografica,telefone,email,website,whatsapp,horarios,funcionamento_24h,atendimento_emergencia,animais_silvestres,animais_exoticos,cirurgias,internacao,especialidades,servicos,crmv,fonte,data_importacao,data_atualizacao,status_verificacao,possivel_duplicidade,uf_origem,campos_incompletos
                100000000001001,BV-N-1001,1001,node,osm:node:1001,12345678000199,"Hospital Vet ""Central"", 24h",HOSPITAL,Hospital veterinário,"Av. Paulista, 1000 - Bela Vista",Bela Vista,São Paulo,SP,Sudeste,01310-100,-23.5614000,-46.6559000,OSM_EXATO,+55 (11) 3333-4444,contato@vetcentral.example,https://vetcentral.example,+55 (11) 99999-4444,24/7,true,true,true,true,true,true,"Cardiologia; Animais silvestres","Atendimento 24 horas; Emergência; Cirurgias; Internação",CRMV-SP 12345,OpenStreetMap (Geofabrik Brasil — ODbL),2026-12-04T17:00:00Z,2026-12-04T12:00:00Z,OSM_COMPLETO,,OSM_TAG,
                40098765432000111,BV-CNPJ-98765432000111,,,rfb:cnpj:98765432000111,98765432000111,Clínica Amazônia Vet,CLINIC,Clínica veterinária,,,Belém,PA,Norte,,-1.4558000,-48.4902000,ENDERECO_EXATO,,,,,,,,,,,,,,,Receita Federal (CNPJ 2026-11) + IBGE CNEFE,2026-12-04T17:00:00Z,2026-12-04T12:00:00Z,RFB_CNPJ_ATIVO,,RFB_CNPJ,"endereco; telefone; horarios"
                """;
        Path csvPath = tempDir.resolve("buscavet_estabelecimentos.csv");
        Files.writeString(csvPath, csv, StandardCharsets.UTF_8);

        CsvVeterinaryEstablishmentRepository repo =
                new CsvVeterinaryEstablishmentRepository(csvPath.toString(), true);
        int loaded = repo.reload();

        assertEquals(2, loaded);
        assertEquals(2L, repo.countAll());
        assertEquals(1L, repo.countByState().get("SP"));
        assertEquals(1L, repo.countByState().get("PA"));

        VeterinaryEstablishment sp = repo.findById(100000000001001L).orElseThrow();
        assertEquals("BV-N-1001", sp.internalId());
        assertEquals(1001L, sp.osmId());
        assertEquals("node", sp.osmType());
        assertEquals("Hospital Vet \"Central\", 24h", sp.name());
        assertEquals(EstablishmentType.HOSPITAL, sp.type());
        assertEquals("Bela Vista", sp.neighborhood());
        assertEquals("01310-100", sp.postalCode());
        assertEquals("contato@vetcentral.example", sp.email());
        assertEquals("12345678000199", sp.cnpj());
        assertEquals("OSM_EXATO", sp.geoPrecision());
        assertTrue(sp.open24Hours());
        assertTrue(sp.wildAnimalsCare());
        assertEquals(List.of("Cardiologia", "Animais silvestres"), sp.specialties());

        VeterinaryEstablishment pa = repo.findByInternalId("BV-CNPJ-98765432000111").orElseThrow();
        assertNull(pa.osmId());
        assertNull(pa.osmType());
        assertEquals("98765432000111", pa.cnpj());
        assertEquals("ENDERECO_EXATO", pa.geoPrecision());
        assertNull(pa.address());
        assertNull(pa.phone());
        assertNull(pa.openingHours());
        assertFalse(pa.open24Hours());
        assertEquals("PA", pa.state());

        List<VeterinaryEstablishment> belem = repo.findWithinBounds(new GeoBounds(-1.6, -48.6, -1.3, -48.3), 100);
        assertEquals(1, belem.size());
        assertEquals("Clínica Amazônia Vet", belem.get(0).name());

        List<VeterinaryEstablishment> saoPaulo = repo.findWithinBounds(new GeoBounds(-23.7, -46.8, -23.4, -46.5), 100);
        assertEquals(1, saoPaulo.size());
        assertEquals(100000000001001L, saoPaulo.get(0).id());
    }

    @Test
    void loadsRealNationalCsvAndQueriesMultipleBrazilianRegions() {
        Path nationalCsv = Path.of("data/national/buscavet_estabelecimentos.csv");
        assertTrue(Files.exists(nationalCsv), "Base nacional CSV deve existir em data/national/");

        CsvVeterinaryEstablishmentRepository repo =
                new CsvVeterinaryEstablishmentRepository(nationalCsv.toString(), true);
        int loaded = repo.reload();

        assertTrue(loaded > 1000, "Base nacional deve conter >1000 estabelecimentos reais");
        assertEquals(loaded, repo.countAll());
        // Verifica presença em todas as 5 regiões brasileiras (ex.: SP, RS, BA, DF, PA)
        assertTrue(repo.countByState().getOrDefault("SP", 0L) > 0);
        assertTrue(repo.countByState().getOrDefault("RS", 0L) > 0);
        assertTrue(repo.countByState().getOrDefault("BA", 0L) > 0);
        assertTrue(repo.countByState().getOrDefault("DF", 0L) > 0);
        assertTrue(repo.countByState().getOrDefault("PA", 0L) > 0);
    }

    @Test
    void usesActiveCalibratedCoordinatesWhenPublishedAndNeverLeaksUnpublishedCandidate(@TempDir Path tempDir) throws IOException {
        String csv = """
                id,id_interno,osm_id,osm_type,external_id,cnpj,nome,tipo,tipo_descricao,endereco,bairro,municipio,uf,regiao,cep,latitude,longitude,precisao_geografica,telefone,email,website,whatsapp,horarios,funcionamento_24h,atendimento_emergencia,animais_silvestres,animais_exoticos,cirurgias,internacao,especialidades,servicos,crmv,fonte,data_importacao,data_atualizacao,status_verificacao,possivel_duplicidade,uf_origem,campos_incompletos,latitude_original,longitude_original,latitude_calibrated,longitude_calibrated,latitude_active,longitude_active,geo_status,geo_confidence,geo_precision_level,geo_source,calibration_method,entry_type,entry_verified,distance_from_original_meters,calibrated_at
                100000000002001,BV-N-2001,2001,way,osm:way:2001,,Clínica Entrada Publicada,CLINIC,Clínica veterinária,"Rua A, 100",Centro,Campinas,SP,Sudeste,13010-000,-22.9050000,-47.0600000,OSM_CENTROIDE,,,,,,,,,,,,,,,OpenStreetMap (Geofabrik Brasil — ODbL),2026-12-04T17:00:00Z,2026-12-04T17:00:00Z,OSM_COMPLETO,,OSM_TAG,,-22.9050000,-47.0600000,-22.9051200,-47.0600800,-22.9051200,-47.0600800,CONFIRMED_ENTRY,0.9300,BUILDING_ENTRANCE,OSM_BUILDING_ENTRANCE,OSM_BUILDING_VERTEX_ENTRANCE,MAIN_ENTRANCE,true,15.60,2026-12-07T10:00:00Z
                100000000002002,BV-N-2002,2002,way,osm:way:2002,,Clínica Em Simulação,CLINIC,Clínica veterinária,"Rua B, 200",Centro,Campinas,SP,Sudeste,13010-000,-22.9060000,-47.0610000,ENDERECO_EXATO,,,,,,,,,,,,,,,Receita Federal (CNPJ 2026-11) + IBGE CNEFE,2026-12-04T17:00:00Z,2026-12-04T17:00:00Z,RFB_CNPJ_ATIVO,,RFB_CNPJ,,-22.9060000,-47.0610000,-22.9061500,-47.0610900,-22.9060000,-47.0610000,MANUAL_REVIEW,0.7000,BUILDING_ENTRANCE,OSM_BUILDING_ENTRANCE,AMBIGUOUS_MULTIPLE_ENTRANCES,UNIDENTIFIED_ENTRANCE,false,19.10,2026-12-07T10:00:00Z
                """;
        Path csvPath = tempDir.resolve("buscavet_calibrated.csv");
        Files.writeString(csvPath, csv, StandardCharsets.UTF_8);

        CsvVeterinaryEstablishmentRepository repo =
                new CsvVeterinaryEstablishmentRepository(csvPath.toString(), true);
        assertEquals(2, repo.reload());

        VeterinaryEstablishment published = repo.findByInternalId("BV-N-2001").orElseThrow();
        assertEquals(-22.90512, published.latitude(), 1e-6);
        assertEquals(-47.06008, published.longitude(), 1e-6);
        assertEquals("BUILDING_ENTRANCE", published.geoPrecision());

        VeterinaryEstablishment simulated = repo.findByInternalId("BV-N-2002").orElseThrow();
        assertEquals(-22.90600, simulated.latitude(), 1e-6);
        assertEquals(-47.06100, simulated.longitude(), 1e-6);
        assertEquals("ENDERECO_EXATO", simulated.geoPrecision());
    }
}
