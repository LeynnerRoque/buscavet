package br.com.buscavet.application.service;

import jakarta.ws.rs.BadRequestException;

import java.util.regex.Pattern;

public final class PhotoUrlValidator {
    public static final int MAX_PHOTO_DATA_URL_LENGTH = 14_500_000;
    public static final int MAX_PHOTO_HTTPS_LENGTH = 1024;

    private static final Pattern SAFE_DATA_IMAGE_PATTERN =
            Pattern.compile("^data:image/(png|jpeg|jpg|webp);base64,[A-Za-z0-9+/=]+$");
    private static final Pattern SAFE_HTTPS_URL_PATTERN =
            Pattern.compile("^https://[^\\s<>\"']+$");

    private PhotoUrlValidator() {}

    public static String validate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("data:")) {
            if (trimmed.length() > MAX_PHOTO_DATA_URL_LENGTH) {
                throw new BadRequestException("A foto excede o limite máximo de 10 MB");
            }
            if (!SAFE_DATA_IMAGE_PATTERN.matcher(trimmed).matches()) {
                throw new BadRequestException("Formato de foto inválido. Utilize apenas PNG, JPEG ou WebP");
            }
            return trimmed;
        }
        if (trimmed.length() > MAX_PHOTO_HTTPS_LENGTH || !SAFE_HTTPS_URL_PATTERN.matcher(trimmed).matches()) {
            throw new BadRequestException("URL de foto inválida. Utilize uma imagem PNG/JPEG/WebP ou URL HTTPS válida");
        }
        return trimmed;
    }

    public static String sanitizeExternalPictureUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() <= MAX_PHOTO_HTTPS_LENGTH && SAFE_HTTPS_URL_PATTERN.matcher(trimmed).matches()) {
            return trimmed;
        }
        return null;
    }
}
