package br.com.buscavet.domain.model.templates;

public record EmailMessage(
        String idempotencyKey,
        String to,
        String subject,
        String textBody,
        String htmlBody
) {}