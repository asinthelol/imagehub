package com.imagehub.api.image;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/upload")
public class UploadController {

    private static final int MAX_NAME_LENGTH = 255; // the size of the database column

    private final ImageService images;

    public UploadController(ImageService images) {
        this.images = images;
    }

    // The frontend also sends "imagePath", "width" and "height"; they're ignored because the server works those out.
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> postImage(@RequestParam(required = false) MultipartFile file,
                                       @RequestParam(required = false) String imageName) {
        if (file == null || file.isEmpty() || imageName == null || imageName.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "No file uploaded or missing image name."));
        }
        if (imageName.length() > MAX_NAME_LENGTH) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "The image name can be at most " + MAX_NAME_LENGTH + " characters."));
        }

        ImageService.Uploaded uploaded = images.upload(file, imageName);
        return ResponseEntity.ok(Map.of(
                "message", "Image uploaded successfully",
                "image", uploaded.image(),
                "deleteKey", uploaded.deleteKey()));
    }

    @ExceptionHandler
    ResponseEntity<?> unsupportedImage(UnsupportedImageException e) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<?> invalidImage(InvalidImageException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", e.getMessage()));
    }
}
