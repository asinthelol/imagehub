package com.imagehub.api.image;

/** The uploaded file isn't one of the formats in {@link ImageType}. */
public class UnsupportedImageException extends RuntimeException {

    public UnsupportedImageException() {
        super("Only JPG, PNG, GIF and WebP images can be uploaded.");
    }
}
