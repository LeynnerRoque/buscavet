package br.com.buscavet.application.service;

import jakarta.ws.rs.BadRequestException;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates and sanitizes profile/pet photos:
 * - Restricts external HTTPS URLs strictly to a trusted OIDC avatar host allowlist (prevents Open Redirect / tracking).
 * - Validates real binary magic bytes for PNG, JPEG, and WebP (prevents polyglots / disguised HTML/SVG).
 * - Strips EXIF/GPS/XMP/text metadata from uploaded JPEG, PNG, and WebP images.
 */
public final class PhotoUrlValidator {
    public static final int MAX_PHOTO_DATA_URL_LENGTH = 14_500_000;
    public static final int MAX_PHOTO_BINARY_BYTES = 10 * 1024 * 1024;
    public static final int MAX_PHOTO_HTTPS_LENGTH = 1024;
    public static final int MAX_IMAGE_DIMENSION = 4096;

    private static final Pattern SAFE_DATA_IMAGE_PATTERN =
            Pattern.compile("^data:image/(png|jpeg|jpg|webp);base64,[A-Za-z0-9+/=]+$");

    private static final Set<String> TRUSTED_OIDC_AVATAR_HOSTS = Set.of(
            "lh3.googleusercontent.com",
            "lh4.googleusercontent.com",
            "lh5.googleusercontent.com",
            "lh6.googleusercontent.com",
            "graph.microsoft.com"
    );

    private static final Set<String> PNG_METADATA_CHUNKS = Set.of(
            "eXIf", "tEXt", "iTXt", "zTXt", "tIME"
    );

    private PhotoUrlValidator() {}

    public static String validate(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("data:")) {
            return validateAndSanitizeDataImage(trimmed);
        }
        if (isTrustedOidcAvatarUrl(trimmed)) {
            return trimmed;
        }
        throw new BadRequestException(
                "URL de foto inválida. Envie uma imagem PNG, JPEG ou WebP válida.");
    }

    public static String sanitizeExternalPictureUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        return isTrustedOidcAvatarUrl(trimmed) ? trimmed : null;
    }

    public static boolean isTrustedOidcAvatarUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_PHOTO_HTTPS_LENGTH) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c) || c < 0x21 || c == '<' || c == '>' || c == '"' || c == '\'') {
                return false;
            }
        }
        try {
            URI uri = URI.create(trimmed);
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            if (uri.getUserInfo() != null) {
                return false;
            }
            int port = uri.getPort();
            if (port != -1 && port != 443) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || !TRUSTED_OIDC_AVATAR_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
                return false;
            }
            String path = uri.getRawPath();
            return path != null && path.startsWith("/") && !path.contains("..");
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public static boolean matchesMagicBytes(String mime, byte[] bytes) {
        if (mime == null || bytes == null || bytes.length < 3) {
            return false;
        }
        return switch (mime.toLowerCase(Locale.ROOT)) {
            case "image/png" -> bytes.length >= 8
                    && (bytes[0] & 0xFF) == 0x89
                    && bytes[1] == 0x50
                    && bytes[2] == 0x4E
                    && bytes[3] == 0x47
                    && bytes[4] == 0x0D
                    && bytes[5] == 0x0A
                    && bytes[6] == 0x1A
                    && bytes[7] == 0x0A;
            case "image/jpeg", "image/jpg" -> bytes.length >= 3
                    && (bytes[0] & 0xFF) == 0xFF
                    && (bytes[1] & 0xFF) == 0xD8
                    && (bytes[2] & 0xFF) == 0xFF;
            case "image/webp" -> bytes.length >= 12
                    && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                    && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
            default -> false;
        };
    }

    private static String validateAndSanitizeDataImage(String trimmed) {
        if (trimmed.length() > MAX_PHOTO_DATA_URL_LENGTH) {
            throw new BadRequestException("A foto excede o limite máximo de 10 MB");
        }
        if (!SAFE_DATA_IMAGE_PATTERN.matcher(trimmed).matches()) {
            throw new BadRequestException("Formato de foto inválido. Utilize apenas PNG, JPEG ou WebP");
        }
        int commaIdx = trimmed.indexOf(',');
        String header = trimmed.substring(5, commaIdx);
        String mime = header.substring(0, header.length() - ";base64".length()).toLowerCase(Locale.ROOT);
        String base64Body = trimmed.substring(commaIdx + 1);

        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(base64Body);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Conteúdo Base64 da foto inválido.");
        }
        if (decoded.length == 0 || decoded.length > MAX_PHOTO_BINARY_BYTES) {
            throw new BadRequestException("Tamanho da imagem inválido (máximo 10 MB).");
        }
        if (!matchesMagicBytes(mime, decoded)) {
            throw new BadRequestException("O arquivo enviado não corresponde a uma imagem " + mime + " válida.");
        }

        return switch (mime) {
            case "image/jpeg", "image/jpg" -> sanitizeJpeg(decoded);
            case "image/png" -> sanitizePng(trimmed, decoded);
            case "image/webp" -> sanitizeWebp(trimmed, decoded);
            default -> throw new BadRequestException("Formato de imagem não suportado.");
        };
    }

    private static String sanitizeJpeg(byte[] bytes) {
        BufferedImage img = decodeAndValidateDimensions(bytes, "JPEG");
        BufferedImage clean = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = clean.createGraphics();
        try {
            g.drawImage(img, 0, 0, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(clean, "jpg", baos)) {
                throw new BadRequestException("Não foi possível processar a imagem JPEG.");
            }
        } catch (IOException ex) {
            throw new BadRequestException("Não foi possível processar a imagem JPEG.");
        }
        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    private static String sanitizePng(String originalDataUrl, byte[] bytes) {
        BufferedImage img = decodeAndValidateDimensions(bytes, "PNG");
        if (!pngHasMetadataOrTrailingData(bytes)) {
            return originalDataUrl;
        }
        int targetType = img.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage clean = new BufferedImage(img.getWidth(), img.getHeight(), targetType);
        Graphics2D g = clean.createGraphics();
        try {
            g.drawImage(img, 0, 0, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(clean, "png", baos)) {
                throw new BadRequestException("Não foi possível processar a imagem PNG.");
            }
        } catch (IOException ex) {
            throw new BadRequestException("Não foi possível processar a imagem PNG.");
        }
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    private static BufferedImage decodeAndValidateDimensions(byte[] bytes, String label) {
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
            if (img == null || img.getWidth() <= 0 || img.getHeight() <= 0) {
                throw new BadRequestException("Arquivo " + label + " inválido ou corrompido.");
            }
            if (img.getWidth() > MAX_IMAGE_DIMENSION || img.getHeight() > MAX_IMAGE_DIMENSION) {
                throw new BadRequestException("Dimensões da imagem excedem o limite máximo de " + MAX_IMAGE_DIMENSION + "px.");
            }
            return img;
        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BadRequestException("Arquivo " + label + " inválido ou corrompido.");
        }
    }

    private static boolean pngHasMetadataOrTrailingData(byte[] bytes) {
        int offset = 8;
        boolean foundIend = false;
        while (offset + 12 <= bytes.length) {
            int length = ((bytes[offset] & 0xFF) << 24)
                    | ((bytes[offset + 1] & 0xFF) << 16)
                    | ((bytes[offset + 2] & 0xFF) << 8)
                    | (bytes[offset + 3] & 0xFF);
            if (length < 0 || offset + 12L + length > bytes.length) {
                return true;
            }
            String chunkType = new String(bytes, offset + 4, 4, StandardCharsets.US_ASCII);
            if (PNG_METADATA_CHUNKS.contains(chunkType)) {
                return true;
            }
            offset += 12 + length;
            if ("IEND".equals(chunkType)) {
                foundIend = true;
                break;
            }
        }
        return !foundIend || offset != bytes.length;
    }

    private static String sanitizeWebp(String originalDataUrl, byte[] bytes) {
        if (bytes.length < 20) {
            throw new BadRequestException("Arquivo WebP inválido ou incompleto.");
        }
        long declaredRiffSize = readUint32LE(bytes, 4);
        if (declaredRiffSize < 12 || declaredRiffSize + 8 > bytes.length) {
            throw new BadRequestException("Estrutura RIFF do arquivo WebP inválida.");
        }
        int limit = (int) (declaredRiffSize + 8);
        int offset = 12;
        boolean hasImageChunk = false;
        boolean strippedAny = limit < bytes.length;

        ByteArrayOutputStream chunksOut = new ByteArrayOutputStream();
        while (offset + 8 <= limit) {
            String fourCc = new String(bytes, offset, 4, StandardCharsets.US_ASCII);
            long chunkSize = readUint32LE(bytes, offset + 4);
            long paddedSize = chunkSize + (chunkSize % 2);
            if (chunkSize < 0 || offset + 8 + paddedSize > limit) {
                throw new BadRequestException("Chunk WebP corrompido.");
            }
            if ("VP8 ".equals(fourCc) || "VP8L".equals(fourCc) || "VP8X".equals(fourCc)) {
                hasImageChunk = true;
            }
            if ("EXIF".equals(fourCc) || "XMP ".equals(fourCc)) {
                strippedAny = true;
            } else {
                int totalLen = (int) (8 + paddedSize);
                byte[] copy = new byte[totalLen];
                System.arraycopy(bytes, offset, copy, 0, totalLen);
                if ("VP8X".equals(fourCc) && chunkSize >= 10) {
                    // Clear EXIF (bit 3 = 0x08) and XMP (bit 2 = 0x04) feature flags in VP8X header
                    copy[8] = (byte) (copy[8] & ~(0x08 | 0x04));
                }
                chunksOut.write(copy, 0, totalLen);
            }
            offset += (int) (8 + paddedSize);
        }
        if (!hasImageChunk) {
            throw new BadRequestException("Arquivo WebP sem dados de imagem válidos.");
        }
        if (!strippedAny) {
            return originalDataUrl;
        }
        byte[] cleanChunks = chunksOut.toByteArray();
        ByteArrayOutputStream riff = new ByteArrayOutputStream(12 + cleanChunks.length);
        riff.write('R');
        riff.write('I');
        riff.write('F');
        riff.write('F');
        int riffPayloadSize = 4 + cleanChunks.length;
        riff.write(riffPayloadSize & 0xFF);
        riff.write((riffPayloadSize >>> 8) & 0xFF);
        riff.write((riffPayloadSize >>> 16) & 0xFF);
        riff.write((riffPayloadSize >>> 24) & 0xFF);
        riff.write('W');
        riff.write('E');
        riff.write('B');
        riff.write('P');
        riff.write(cleanChunks, 0, cleanChunks.length);
        return "data:image/webp;base64," + Base64.getEncoder().encodeToString(riff.toByteArray());
    }

    private static long readUint32LE(byte[] b, int offset) {
        return (b[offset] & 0xFFL)
                | ((b[offset + 1] & 0xFFL) << 8)
                | ((b[offset + 2] & 0xFFL) << 16)
                | ((b[offset + 3] & 0xFFL) << 24);
    }
}
