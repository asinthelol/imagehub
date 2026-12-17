package com.imagehub.api.image;

import java.util.Map;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/thumbnails")
public class ThumbnailController {

    private final ImageService images;
    private final AccessKeys keys;

    public ThumbnailController(ImageService images, AccessKeys keys) {
        this.images = images;
        this.keys = keys;
    }

    // Asks the thumbnail service to (re)generate thumbnails for every image that lacks one.
    @PostMapping("/backfill")
    public Map<String, Integer> backfill(@RequestHeader(name = "X-Admin-Key", required = false) String adminKey) {
        if (!keys.isAdmin(adminKey)) {
            throw new WrongKeyException();
        }
        return Map.of("queued", images.requestMissingThumbnails());
    }
}
