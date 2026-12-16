package com.imagehub.api.image;

/** The upload has the right format, but it's damaged or too large to accept. The message is shown to the user. */
public class InvalidImageException extends RuntimeException {

    public InvalidImageException(String message) {
        super(message);
    }

    public InvalidImageException(String message, Throwable cause) {
        super(message, cause);
    }

    static InvalidImageException damaged(Throwable cause) {
        return new InvalidImageException("That image is damaged and can't be read.", cause);
    }
}
