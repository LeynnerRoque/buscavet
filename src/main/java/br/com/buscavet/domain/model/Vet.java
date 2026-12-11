package br.com.buscavet.domain.model;

import java.util.List;

public record Vet(
        Long id,
        String crmv,
        String nome,
        String email,
        String cidade,
        double latitude,
        double longitude,
        String telefone,
        List<Specialty> especialidades,
        Long ownerAccountId) {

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
        this(id, crmv, nome, email, cidade, latitude, longitude, telefone, especialidades, null);
    }
}
