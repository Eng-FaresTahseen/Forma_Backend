package com.ft.forma.logic;

import com.ft.forma.ai.ImageInput;

import java.util.Locale;

/**
 * Validates an uploaded photo from its REAL bytes (magic numbers), never from the declared
 * MIME type alone. Pure logic: no Spring, no I/O. Nothing is stored.
 *
 * Accepts JPEG, PNG and WebP. The declared content type and the file extension, when given,
 * must agree with the sniffed format (a mismatch is rejected, not silently corrected).
 */
public final class ImageValidator {

    private final int maxBytes;

    public ImageValidator(int maxBytes) {
        if (maxBytes < 1024) throw new IllegalArgumentException("maxBytes");
        this.maxBytes = maxBytes;
    }

    public int maxBytes() { return maxBytes; }

    public ImageInput validate(byte[] data, String declaredContentType, String filename) {
        if (data == null || data.length == 0) throw new ImageRejectedException("The image is empty.");
        if (data.length > maxBytes) {
            throw new ImageRejectedException("The image is too large (maximum " + (maxBytes / 1_000_000.0) + " MB).");
        }
        String sniffed = sniff(data);
        if (sniffed == null) {
            throw new ImageRejectedException("Unsupported image. Please send a JPEG, PNG or WebP photo.");
        }
        String declared = normalizeType(declaredContentType);
        if (declared != null && !declared.equals(sniffed)) {
            throw new ImageRejectedException("The image content does not match its declared type.");
        }
        String ext = extensionOf(filename);
        if (ext != null) {
            String fromExt = switch (ext) {
                case "jpg", "jpeg" -> "image/jpeg";
                case "png" -> "image/png";
                case "webp" -> "image/webp";
                default -> "?";
            };
            if (!fromExt.equals(sniffed)) {
                throw new ImageRejectedException("The file extension does not match the image content.");
            }
        }
        return new ImageInput(data, sniffed);
    }

    /** Magic-number check. Returns the canonical media type or null. */
    static String sniff(byte[] d) {
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (d.length >= 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G'
                && d[4] == 0x0D && d[5] == 0x0A && d[6] == 0x1A && d[7] == 0x0A) {
            return "image/png";
        }
        if (d.length >= 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private static String normalizeType(String ct) {
        if (ct == null || ct.isBlank()) return null;
        String t = ct.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return t.equals("image/jpg") ? "image/jpeg" : t;
    }

    private static String extensionOf(String filename) {
        if (filename == null) return null;
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) return null;
        return filename.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
    }
}
