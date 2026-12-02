package br.com.buscavet.application.dto;

import java.util.List;

public record VetResponse(
        Long id,
        String crmv,
        String nome,
        String email,
        String cidade,
        double latitude,
        double longitude,
        String telefone,
        List<SpecialtyResponse> especialidades) {

    public VetResponse {
        especialidades = List.copyOf(especialidades);
    }
}
