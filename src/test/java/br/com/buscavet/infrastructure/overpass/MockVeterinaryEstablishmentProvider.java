package br.com.buscavet.infrastructure.overpass;

import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import br.com.buscavet.domain.repository.VeterinaryEstablishmentProvider;
import io.quarkus.test.Mock;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

@Mock
@ApplicationScoped
public class MockVeterinaryEstablishmentProvider implements VeterinaryEstablishmentProvider {
    @Override
    public List<VeterinaryEstablishment> findWithinBounds(GeoBounds bounds) {
        return List.of();
    }
}
