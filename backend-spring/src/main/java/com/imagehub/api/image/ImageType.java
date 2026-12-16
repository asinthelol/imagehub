package com.imagehub.api.image;

import java.util.Optional;

/**
 * The image formats we accept, recognised by the bytes a file starts with.
 * The file name and content type of an upload are chosen by the sender,
 * so neither says what the file really is.
 */
enum ImageType {
    JPEG(".jpg"),
    PNG(".png"),
    GIF(".gif"),
    WEBP(".webp");

    /** How many bytes {@link #detect} needs to see. */
    static final int HEADER_LENGTH = 12;

    private final String extension;

    ImageType(String extension) {
        this.extension = extension;
    }

    String extension() {
        return extension;
    }

    static Optional<ImageType> detect(byte[] header) {
        if (matches(header, 0, 0xFF, 0xD8, 0xFF)) {
            return Optional.of(JPEG);
        }
        if (matches(header, 0, 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n')) {
            return Optional.of(PNG);
        }
        if (matches(header, 0, 'G', 'I', 'F', '8', '7', 'a') || matches(header, 0, 'G', 'I', 'F', '8', '9', 'a')) {
            return Optional.of(GIF);
        }
        if (matches(header, 0, 'G', 'I', 'F', '8', '9', 'a') || matches(header, 0, 'G', 'I', 'F', '8', '9', 'a')) {
            return Optional.of(GIF);
        }
        // Bytes 4-7 are the file's length. "RIFF" alone isn't enough b/c WAV and AVI files start with it too.
        if (matches(header, 0, 'R', 'I', 'F', 'F') && matches(header, 8, 'W', 'E', 'B', 'P')) {
            return Optional.of(WEBP);
        }
        return Optional.empty();
    }

    private static boolean matches(byte[] header, int offset, int... expected) {
        if (header.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((header[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
