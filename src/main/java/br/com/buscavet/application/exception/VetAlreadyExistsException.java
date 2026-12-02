package br.com.buscavet.application.exception;

public class VetAlreadyExistsException extends RuntimeException {
    public VetAlreadyExistsException() {
        super("A veterinarian with this CRMV or email already exists");
    }
}
