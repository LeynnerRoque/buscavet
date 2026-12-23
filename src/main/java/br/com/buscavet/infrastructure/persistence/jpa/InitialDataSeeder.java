package br.com.buscavet.infrastructure.persistence.jpa;

import br.com.buscavet.domain.model.templates.Specialty;
import br.com.buscavet.domain.model.templates.Vet;
import br.com.buscavet.domain.repository.SpecialtyRepository;
import br.com.buscavet.domain.repository.VetRepository;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.Arrays;
import java.util.List;

@ApplicationScoped
public class InitialDataSeeder {
    private static final List<String> INITIAL_SPECIALTIES = List.of(
            "Clínica geral", "Dermatologia", "Ortopedia", "Cirurgia",
            "Felinos", "Cardiologia", "Oftalmologia", "Oncologia");

    private final SpecialtyRepository specialtyRepository;
    private final VetRepository vetRepository;

    @Inject
    public InitialDataSeeder(SpecialtyRepository specialtyRepository, VetRepository vetRepository) {
        this.specialtyRepository = specialtyRepository;
        this.vetRepository = vetRepository;
    }

    @Transactional
    void seed(@Observes StartupEvent ignored) {
        if (specialtyRepository.listAllSpecialties().isEmpty()) {
            INITIAL_SPECIALTIES.forEach(name -> specialtyRepository.save(new Specialty(null, name)));
        }
        if (vetRepository.listAllVets().isEmpty()) {
            List<Specialty> specialties = specialtyRepository.listAllSpecialties();
            vetRepository.save(vet("CRMV-SP 12345", "Dra. Ana Paula Martins", "ana.martins@buscavet.com.br",
                    "(19) 3234-1001", -22.9056, -47.0608, specialties, "Clínica geral", "Dermatologia"));
            vetRepository.save(vet("CRMV-SP 23456", "Dr. Rafael Costa", "rafael.costa@buscavet.com.br",
                    "(19) 3234-1002", -22.8971, -47.0524, specialties, "Ortopedia", "Cirurgia"));
            vetRepository.save(vet("CRMV-SP 34567", "Dra. Beatriz Oliveira", "beatriz.oliveira@buscavet.com.br",
                    "(19) 3234-1003", -22.9168, -47.0479, specialties, "Felinos", "Cardiologia"));
            vetRepository.save(vet("CRMV-SP 45678", "Dr. Lucas Ferreira", "lucas.ferreira@buscavet.com.br",
                    "(19) 3234-1004", -22.8912, -47.0781, specialties, "Clínica geral", "Oftalmologia"));
            vetRepository.save(vet("CRMV-SP 56789", "Dra. Mariana Souza", "mariana.souza@buscavet.com.br",
                    "(19) 3234-1005", -22.9294, -47.0552, specialties, "Oncologia", "Cirurgia"));
        }
    }

    private Vet vet(String crmv, String name, String email, String phone, double latitude,
                    double longitude, List<Specialty> allSpecialties, String... names) {
        List<Specialty> selected = allSpecialties.stream()
                .filter(specialty -> Arrays.asList(names).contains(specialty.nome()))
                .toList();
        return new Vet(null, crmv, name, email, "Campinas", latitude, longitude, phone, selected);
    }
}
