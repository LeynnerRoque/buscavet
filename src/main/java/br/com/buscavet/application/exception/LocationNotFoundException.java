package br.com.buscavet.application.exception;

public class LocationNotFoundException extends RuntimeException {
    public LocationNotFoundException() {
        super("No location found for the supplied search query");
    }
}
