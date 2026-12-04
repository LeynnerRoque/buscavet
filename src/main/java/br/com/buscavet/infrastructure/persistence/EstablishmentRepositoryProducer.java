package br.com.buscavet.infrastructure.persistence;

import br.com.buscavet.domain.repository.VeterinaryEstablishmentRepository;
import br.com.buscavet.infrastructure.persistence.csv.CsvVeterinaryEstablishmentRepository;
import br.com.buscavet.infrastructure.persistence.jpa.JpaVeterinaryEstablishmentRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Seleciona a implementação de armazenamento dos estabelecimentos veterinários
 * sem acoplar domínio, casos de uso ou camada REST ao formato físico (CSV ou PostgreSQL/JPA).
 */
@ApplicationScoped
public class EstablishmentRepositoryProducer {
    private static final Logger LOG = Logger.getLogger(EstablishmentRepositoryProducer.class);

    @Produces
    @ApplicationScoped
    public VeterinaryEstablishmentRepository produceEstablishmentRepository(
            @ConfigProperty(name = "buscavet.establishments.storage", defaultValue = "csv")
            String storageMode,
            CsvVeterinaryEstablishmentRepository csvRepository,
            JpaVeterinaryEstablishmentRepository jpaRepository) {
        if ("jpa".equalsIgnoreCase(storageMode.trim())) {
            LOG.info("BuscaVet configurado com armazenamento JPA/SQL para estabelecimentos veterinários.");
            return jpaRepository;
        }
        LOG.info("BuscaVet configurado com armazenamento CSV nacional em memória para estabelecimentos veterinários.");
        return csvRepository;
    }
}
