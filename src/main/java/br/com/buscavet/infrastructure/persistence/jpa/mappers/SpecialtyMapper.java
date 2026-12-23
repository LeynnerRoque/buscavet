package br.com.buscavet.infrastructure.persistence.jpa.mappers;

import br.com.buscavet.domain.model.templates.Specialty;
import br.com.buscavet.infrastructure.persistence.jpa.entities.SpecialtyJpaEntity;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class SpecialtyMapper {
    public Specialty toDomain(SpecialtyJpaEntity entity) {
        return new Specialty(entity.id, entity.nome);
    }

    public SpecialtyJpaEntity toEntity(Specialty specialty) {
        SpecialtyJpaEntity entity = new SpecialtyJpaEntity();
        entity.id = specialty.id();
        entity.nome = specialty.nome();
        return entity;
    }
}
