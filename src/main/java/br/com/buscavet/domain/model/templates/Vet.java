package br.com.buscavet.domain.model.templates;

import java.util.List;

public record Vet(
        Long id,
        Long ownerAccountId,
        String crmv,
        String nome,
        String email,
        String cidade,
        double latitude,
        double longitude,
        String telefone,
        List<Specialty> especialidades) {

    public Vet {
        especialidades = List.copyOf(especialidades);
    }

    public Vet(
            Long id,
            String crmv,
            String nome,
            String email,
            String cidade,
            double latitude,
            double longitude,
            String telefone,
            List<Specialty> especialidades) {
        this(id, null, crmv, nome, email, cidade, latitude, longitude, telefone, especialidades);
    }
}
