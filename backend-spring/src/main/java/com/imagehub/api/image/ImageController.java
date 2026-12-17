package com.imagehub.api.image;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/images")
public class ImageController {

    private static final Map<String, String> NOT_FOUND = Map.of("message", "Image not found.");
    private static final int MAX_PAGE_SIZE = 100;

    private final ImageService images;
    private final AccessKeys keys;

    public ImageController(ImageService images, AccessKeys keys) {
        this.images = images;
        this.keys = keys;
    }

    @GetMapping
    public ImagePage getImages(@RequestParam(defaultValue = "" + Integer.MAX_VALUE) int before,
                               @RequestParam(defaultValue = "") String search,
                               @RequestParam(defaultValue = "40") int size) {
        return images.findPage(before, search.strip(), Math.clamp(size, 1, MAX_PAGE_SIZE));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getImage(@PathVariable int id) {
        return images.find(id)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(404).body(NOT_FOUND));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteImage(@PathVariable int id,
                                         @RequestHeader(name = "X-Delete-Key", required = false) String deleteKey,
                                         @RequestHeader(name = "X-Admin-Key", required = false) String adminKey) {
        if (!images.delete(id, deleteKey, keys.isAdmin(adminKey))) {
            return ResponseEntity.status(404).body(NOT_FOUND);
        }
        return ResponseEntity.ok(Map.of("message", "Image deleted successfully."));
    }
}
