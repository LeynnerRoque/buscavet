package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.templates.Vet;
import br.com.buscavet.domain.repository.VetRepository;
import br.com.buscavet.infrastructure.persistence.jpa.mappers.VetMapper;
import br.com.buscavet.infrastructure.persistence.jpa.entities.SpecialtyJpaEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.VetJpaEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class JpaVetRepository implements VetRepository, PanacheRepositoryBase<VetJpaEntity, Long> {
    private final VetMapper mapper;
    private final EntityManager entityManager;

    @Inject
    public JpaVetRepository(VetMapper mapper, EntityManager entityManager) {
        this.mapper = mapper;
        this.entityManager = entityManager;
    }

    @Override
    public List<Vet> listAllVets() {
        return list("order by nome").stream().map(mapper::toDomain).toList();
    }

    @Override
    public Optional<Vet> findById(long id) {
        return findByIdOptional(id).map(mapper::toDomain);
    }

    @Override
    public boolean existsByCrmvOrEmail(String crmv, String email) {
        return count("crmv = ?1 or email = ?2", crmv, email) > 0;
    }

    @Override
    public boolean existsByCrmvOrEmailExcludingId(String crmv, String email, long id) {
        return count("(crmv = ?1 or email = ?2) and id <> ?3", crmv, email, id) > 0;
    }

    @Override
    @Transactional
    public Vet save(Vet vet) {
        VetJpaEntity entity = mapper.toEntity(vet);
        entity.especialidades = vet.especialidades().stream()
                .map(specialty -> entityManager.getReference(SpecialtyJpaEntity.class, specialty.id()))
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        persist(entity);
        entityManager.flush();
        return mapper.toDomain(entity);
    }

    @Override
    @Transactional
    public Vet update(Vet vet) {
        VetJpaEntity entity = findByIdOptional(vet.id())
                .orElseThrow(() -> new IllegalArgumentException("Veterinarian not found"));
        entity.crmv = vet.crmv();
        entity.nome = vet.nome();
        entity.email = vet.email();
        entity.cidade = vet.cidade();
        entity.latitude = vet.latitude();
        entity.longitude = vet.longitude();
        entity.telefone = vet.telefone();
        entity.especialidades.clear();
        entity.especialidades.addAll(vet.especialidades().stream()
                .map(specialty -> entityManager.getReference(SpecialtyJpaEntity.class, specialty.id()))
                .toList());
        entityManager.flush();
        return mapper.toDomain(entity);
    }

    @Override
    @Transactional
    public boolean deleteById(long id) {
        return delete("id", id) > 0;
    }
}
