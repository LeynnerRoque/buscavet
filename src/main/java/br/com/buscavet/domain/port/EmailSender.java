package br.com.buscavet.domain.port;

import br.com.buscavet.domain.model.templates.EmailMessage;

public interface EmailSender {
    void send (EmailMessage message);
}
