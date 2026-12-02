package br.com.buscavet.application.exception;

public class GeocodingTimeoutException extends RuntimeException {
    public GeocodingTimeoutException(Throwable cause) {
        super("Address search provider timed out", cause);
    }
}
