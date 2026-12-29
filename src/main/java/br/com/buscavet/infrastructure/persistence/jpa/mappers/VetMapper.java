package br.com.buscavet.infrastructure.persistence.jpa.mappers;

import br.com.buscavet.domain.model.templates.Vet;
import br.com.buscavet.infrastructure.persistence.jpa.entities.VetJpaEntity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

@ApplicationScoped
public class VetMapper {
    private final SpecialtyMapper specialtyMapper;

    @Inject
    public VetMapper(SpecialtyMapper specialtyMapper) {
        this.specialtyMapper = specialtyMapper;
    }

    public Vet toDomain(VetJpaEntity entity) {
        return new Vet(
                entity.id,
                entity.ownerAccountId,
                entity.crmv,
                entity.nome,
                entity.email,
                entity.cidade,
                entity.latitude,
                entity.longitude,
                entity.telefone,
                entity.especialidades.stream().map(specialtyMapper::toDomain).toList());
    }

    public VetJpaEntity toEntity(Vet vet) {
        VetJpaEntity entity = new VetJpaEntity();
        entity.id = vet.id();
        entity.ownerAccountId = vet.ownerAccountId();
        entity.crmv = vet.crmv();
        entity.nome = vet.nome();
        entity.email = vet.email();
        entity.cidade = vet.cidade();
        entity.latitude = vet.latitude();
        entity.longitude = vet.longitude();
        entity.telefone = vet.telefone();
        entity.especialidades = vet.especialidades().stream()
                .map(specialtyMapper::toEntity)
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        return entity;
    }
}
