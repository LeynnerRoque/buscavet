package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import br.com.buscavet.domain.repository.VeterinaryEstablishmentRepository;
import br.com.buscavet.infrastructure.persistence.jpa.mappers.VeterinaryEstablishmentMapper;
import br.com.buscavet.infrastructure.persistence.jpa.entities.VeterinaryEstablishmentJpaEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
@Typed(JpaVeterinaryEstablishmentRepository.class)
public class JpaVeterinaryEstablishmentRepository
        implements VeterinaryEstablishmentRepository, PanacheRepositoryBase<VeterinaryEstablishmentJpaEntity, Long> {

    private final VeterinaryEstablishmentMapper mapper;
    private final EntityManager entityManager;

    @Inject
    public JpaVeterinaryEstablishmentRepository(
            VeterinaryEstablishmentMapper mapper,
            EntityManager entityManager) {
        this.mapper = mapper;
        this.entityManager = entityManager;
    }

    @Override
    public Optional<VeterinaryEstablishment> findById(long id) {
        return findByIdOptional(id).map(mapper::toDomain);
    }

    @Override
    public Optional<VeterinaryEstablishment> findByExternalId(String externalId) {
        if (externalId == null || externalId.isBlank()) {
            return Optional.empty();
        }
        return find("externalId", externalId).firstResultOptional().map(mapper::toDomain);
    }

    @Override
    public List<VeterinaryEstablishment> findWithinBounds(GeoBounds bounds, int limit) {
        TypedQuery<VeterinaryEstablishmentJpaEntity> query = entityManager.createQuery(
                "SELECT e FROM VeterinaryEstablishmentJpaEntity e "
                        + "WHERE e.latitude >= :south AND e.latitude <= :north "
                        + "AND e.longitude >= :west AND e.longitude <= :east "
                        + "ORDER BY e.id ASC",
                VeterinaryEstablishmentJpaEntity.class);
        query.setParameter("south", bounds.south());
        query.setParameter("north", bounds.north());
        query.setParameter("west", bounds.west());
        query.setParameter("east", bounds.east());
        if (limit > 0) {
            query.setMaxResults(limit);
        }
        return query.getResultList().stream().map(mapper::toDomain).toList();
    }

    @Override
    @Transactional
    public VeterinaryEstablishment save(VeterinaryEstablishment establishment) {
        VeterinaryEstablishmentJpaEntity entity = mapper.toEntity(establishment);
        persist(entity);
        entityManager.flush();
        return mapper.toDomain(entity);
    }

    @Override
    @Transactional
    public VeterinaryEstablishment update(VeterinaryEstablishment establishment) {
        VeterinaryEstablishmentJpaEntity entity = findByIdOptional(establishment.id())
                .orElseThrow(() -> new IllegalArgumentException("Veterinary establishment not found"));
        mapper.copyFields(establishment, entity);
        return mapper.toDomain(entity);
    }

    @Override
    public long countAll() {
        return count();
    }

    @Override
    public String storageMode() {
        return "jpa";
    }
}
