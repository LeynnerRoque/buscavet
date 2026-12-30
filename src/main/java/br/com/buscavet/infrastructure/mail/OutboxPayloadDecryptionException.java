package br.com.buscavet.infrastructure.mail;

/**
 * Thrown when an encrypted email_outbox payload cannot be authenticated or decrypted
 * with the configured key(s). Treated as a deterministic terminal failure (no useless retries).
 */
public class OutboxPayloadDecryptionException extends RuntimeException {

    public OutboxPayloadDecryptionException(String message) {
        super(message);
    }

    public OutboxPayloadDecryptionException(String message, Throwable cause) {
        super(message, cause);
    }
}
