package br.com.buscavet.infrastructure.overpass;

import br.com.buscavet.domain.model.enums.EstablishmentType;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenStreetMapVeterinaryAdapterTest {
    private final OpenStreetMapVeterinaryAdapter adapter = new OpenStreetMapVeterinaryAdapter(
            new ObjectMapper(),
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
            "",
            "BuscaVet-Test/1.0",
            10,
            0,
            0);

    @Test
    void parsesVerifiedVeterinaryEstablishmentsWithoutInventingMissingFields() {
        String payload = """
                {
                  "elements": [
                    {
                      "type": "node",
                      "id": 1001,
                      "lat": -22.9056,
                      "lon": -47.0608,
                      "tags": {
                        "amenity": "veterinary",
                        "name": "Hospital Veterinário 24h Campinas",
                        "addr:street": "Av. Brasil",
                        "addr:housenumber": "120",
                        "addr:city": "Campinas",
                        "addr:state": "SP",
                        "phone": "+55 19 3232-0001",
                        "contact:whatsapp": "+55 19 99999-0001",
                        "website": "hospvetcampinas.com.br",
                        "opening_hours": "24/7",
                        "emergency": "yes",
                        "veterinary:wild_animals": "yes",
                        "veterinary:exotic": "yes",
                        "veterinary:surgery": "yes",
                        "healthcare:speciality": "cardiologia;ortopedia",
                        "ref:crmv": "CRMV-SP 99999"
                      }
                    },
                    {
                      "type": "way",
                      "id": 2002,
                      "center": { "lat": -22.9070, "lon": -47.0620 },
                      "tags": {
                        "healthcare": "veterinary",
                        "name": "Consultório Veterinário Cambuí"
                      }
                    },
                    {
                      "type": "node",
                      "id": 3003,
                      "lat": -22.9080,
                      "lon": -47.0630,
                      "tags": {
                        "shop": "pet",
                        "name": "Pet Shop Comum"
                      }
                    }
                  ]
                }
                """;

        List<VeterinaryEstablishment> results = adapter.parseResponse(payload);
        assertEquals(2, results.size());

        VeterinaryEstablishment hospital = results.get(0);
        assertEquals("Hospital Veterinário 24h Campinas", hospital.name());
        assertEquals(EstablishmentType.HOSPITAL, hospital.type());
        assertTrue(hospital.open24Hours());
        assertTrue(hospital.emergencyCare());
        assertTrue(hospital.wildAnimalsCare());
        assertTrue(hospital.exoticAnimalsCare());
        assertTrue(hospital.surgeryService());
        assertTrue(hospital.hospitalizationService());
        assertEquals("CRMV-SP 99999", hospital.crmv());
        assertEquals("https://hospvetcampinas.com.br", hospital.website());
        assertEquals("+55 19 99999-0001", hospital.whatsapp());
        assertEquals(OpenStreetMapVeterinaryAdapter.DATA_SOURCE, hospital.dataSource());

        VeterinaryEstablishment office = results.get(1);
        assertEquals(EstablishmentType.OFFICE, office.type());
        assertFalse(office.open24Hours());
        assertNull(office.phone());
        assertNull(office.whatsapp());
        assertNull(office.website());
        assertNull(office.openingHours());
        assertNull(office.crmv());
    }
}
