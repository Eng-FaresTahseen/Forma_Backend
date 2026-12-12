package com.ft.forma.ai;

import java.util.Base64;
import java.util.Set;

/**
 * One image handed to a vision model: the raw bytes plus a media type the caller has already
 * validated (see {@code logic/ImageValidator}). Held in memory only - never persisted.
 *
 * toString/equals deliberately never expose the bytes, so an accidental log line or a usage
 * record cannot leak a photo.
 */
public record ImageInput(byte[] bytes, String mediaType) {

    /** The only formats adapters will serialise. Keep in sync with ImageValidator. */
    public static final Set<String> SUPPORTED_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    public ImageInput {
        if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("image is empty");
        if (mediaType == null || !SUPPORTED_TYPES.contains(mediaType)) {
            throw new IllegalArgumentException("unsupported image type");
        }
        bytes = bytes.clone(); // the record owns its copy
    }

    @Override public byte[] bytes() { return bytes.clone(); }

    public int size() { return bytes.length; }

    /** Standard base64 (no line breaks) as both Gemini inlineData and data: URLs expect. */
    public String base64() { return Base64.getEncoder().encodeToString(bytes); }

    /** {@code data:image/jpeg;base64,...} for OpenAI-compatible image_url parts. */
    public String dataUrl() { return "data:" + mediaType + ";base64," + base64(); }

    @Override public String toString() { return "ImageInput[" + mediaType + ", " + bytes.length + " bytes]"; }

    @Override public boolean equals(Object o) {
        return o instanceof ImageInput i && mediaType.equals(i.mediaType) && java.util.Arrays.equals(bytes, i.bytes);
    }

    @Override public int hashCode() { return 31 * mediaType.hashCode() + java.util.Arrays.hashCode(bytes); }
}
