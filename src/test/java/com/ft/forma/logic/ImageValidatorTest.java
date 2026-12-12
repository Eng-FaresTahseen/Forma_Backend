package com.ft.forma.logic;

import com.ft.forma.ai.ImageInput;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ImageValidatorTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F'};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 1, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    private final ImageValidator v = new ImageValidator(4096);

    private static byte[] pad(byte[] head, int size) {
        byte[] out = new byte[size];
        System.arraycopy(head, 0, out, 0, head.length);
        return out;
    }

    @Test
    void acceptsJpegPngWebpFromRealBytes() {
        assertEquals("image/jpeg", v.validate(JPEG, "image/jpeg", "a.jpg").mediaType());
        assertEquals("image/png", v.validate(PNG, "image/png", "a.png").mediaType());
        assertEquals("image/webp", v.validate(WEBP, "image/webp", "a.webp").mediaType());
    }

    @Test
    void contentTypeAndFilenameAreOptional() {
        assertEquals("image/jpeg", v.validate(JPEG, null, null).mediaType());
        assertEquals("image/jpeg", v.validate(JPEG, "image/jpg", "photo").mediaType());
        assertEquals("image/png", v.validate(PNG, "IMAGE/PNG; charset=binary", "x.PNG").mediaType());
    }

    @Test
    void rejectsEmptyAndNull() {
        assertThrows(ImageRejectedException.class, () -> v.validate(new byte[0], "image/jpeg", "a.jpg"));
        assertThrows(ImageRejectedException.class, () -> v.validate(null, "image/jpeg", "a.jpg"));
    }

    @Test
    void rejectsOversized() {
        assertThrows(ImageRejectedException.class, () -> v.validate(pad(JPEG, 4097), "image/jpeg", "a.jpg"));
        assertDoesNotThrow(() -> v.validate(pad(JPEG, 4096), "image/jpeg", "a.jpg"));
    }

    @Test
    void rejectsUnsupportedFormatsEvenWithImageMime() {
        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0};
        byte[] text = "<svg xmlns=...>".getBytes();
        byte[] pdf = "%PDF-1.7".getBytes();
        assertThrows(ImageRejectedException.class, () -> v.validate(gif, "image/gif", "a.gif"));
        assertThrows(ImageRejectedException.class, () -> v.validate(text, "image/jpeg", "a.jpg"));
        assertThrows(ImageRejectedException.class, () -> v.validate(pdf, "image/png", "a.png"));
    }

    @Test
    void mimeSpoofingIsRejected() {
        assertThrows(ImageRejectedException.class, () -> v.validate(PNG, "image/jpeg", "a.jpg"));
    }

    @Test
    void extensionMismatchIsRejected() {
        assertThrows(ImageRejectedException.class, () -> v.validate(JPEG, "image/jpeg", "a.png"));
        assertThrows(ImageRejectedException.class, () -> v.validate(JPEG, null, "a.exe"));
    }

    @Test
    void imageInputNeverPrintsItsBytes() {
        ImageInput in = v.validate(JPEG, "image/jpeg", "a.jpg");
        assertFalse(in.toString().contains("FF"));
        assertTrue(in.toString().contains("image/jpeg"));
        assertTrue(in.dataUrl().startsWith("data:image/jpeg;base64,"));
        in.bytes()[0] = 0; // callers get a copy
        assertEquals((byte) 0xFF, in.bytes()[0]);
    }
}
