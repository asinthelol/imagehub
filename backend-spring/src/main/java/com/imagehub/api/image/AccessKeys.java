package com.imagehub.api.image;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Generates keys for image deletion and checks whether a key belongs to an uploader or admin.
 * The admin key can delete any image. Without one configured, admin access is disabled.
 */
@Component
public class AccessKeys {

    private final SecureRandom random = new SecureRandom();
    private final String adminKey;

    public AccessKeys(@Value("${imagehub.admin-key}") String adminKey) {
        this.adminKey = adminKey.strip();
    }

    public String create() {
        byte[] key = new byte[32];
        random.nextBytes(key);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(key);
    }

    // Considered stronger methods like pbkdf2, but that's unnecessary for this app.
    // If was storing passwords, probably would.
    public String hash(String key) {
        return HexFormat.of().formatHex(sha256(key));
    }

    /** Returns false if the image has no key, as with older uploads. */
    public boolean matches(String key, String hash) {
        return key != null && hash != null && MessageDigest.isEqual(sha256(key), HexFormat.of().parseHex(hash));
    }

    // Compare hashes to avoid comparing the actual keys directly.
    public boolean isAdmin(String key) {
        return key != null && !adminKey.isEmpty() && MessageDigest.isEqual(sha256(key), sha256(adminKey));
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java has it.
        }
    }
}
