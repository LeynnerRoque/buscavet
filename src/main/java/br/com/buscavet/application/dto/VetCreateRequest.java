package br.com.buscavet.application.dto;

import java.util.List;

public record VetCreateRequest(
        String nome,
        String crmv,
        String email,
        String cidade,
        double latitude,
        double longitude,
        List<Long> especialidades) {
}
