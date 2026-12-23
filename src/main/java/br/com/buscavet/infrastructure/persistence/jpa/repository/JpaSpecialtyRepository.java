package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.templates.Specialty;
import br.com.buscavet.domain.repository.SpecialtyRepository;
import br.com.buscavet.infrastructure.persistence.jpa.mappers.SpecialtyMapper;
import br.com.buscavet.infrastructure.persistence.jpa.entities.SpecialtyJpaEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;

@ApplicationScoped
public class JpaSpecialtyRepository
        implements SpecialtyRepository, PanacheRepositoryBase<SpecialtyJpaEntity, Long> {
    private final SpecialtyMapper mapper;

    @Inject
    public JpaSpecialtyRepository(SpecialtyMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<Specialty> listAllSpecialties() {
        return list("order by nome").stream().map(mapper::toDomain).toList();
    }

    @Override
    public List<Specialty> findSpecialtiesByIds(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return list("id in ?1", ids).stream().map(mapper::toDomain).toList();
    }

    @Override
    @Transactional
    public Specialty save(Specialty specialty) {
        SpecialtyJpaEntity entity = mapper.toEntity(specialty);
        if (entity.id == null) {
            persist(entity);
            return mapper.toDomain(entity);
        }
        return mapper.toDomain(getEntityManager().merge(entity));
    }
}
