package com.imagehub.api.image;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.imagehub.api.event.ImageEvent;
import com.imagehub.api.event.ImageEventPublisher;

@Service
public class ImageService {

    private static final Logger log = LoggerFactory.getLogger(ImageService.class);
    private static final String THUMB_PREFIX = "/uploads/thumbs/";

    private final ImageRepository repository;
    private final ImageEventPublisher events;
    private final AccessKeys keys;
    private final TransactionTemplate transaction;
    private final Path uploadDir;

    public ImageService(ImageRepository repository,
                        ImageEventPublisher events,
                        AccessKeys keys,
                        TransactionTemplate transaction,
                        @Value("${imagehub.upload-dir}") String uploadDir) {
        this.repository = repository;
        this.events = events;
        this.keys = keys;
        this.transaction = transaction;
        this.uploadDir = Path.of(uploadDir).toAbsolutePath();
    }

    public ImagePage findPage(int before, String search, int size) {
        // One extra row tells us whether there's another page.
        List<Image> found = repository.findPage(before, search, Limit.of(size + 1));
        boolean hasMore = found.size() > size;
        return new ImagePage(hasMore ? found.subList(0, size) : found, repository.countMatches(search), hasMore);
    }

    public Optional<Image> find(int id) {
        return repository.findById(id);
    }

    /** Returns the deletion key once; only its hash is stored in the database. */
    public record Uploaded(Image image, String deleteKey) {}

    /**
     * Saves an image without its hidden metadata.
     *
     * @throws UnsupportedImageException if the file isn't an image we accept.
     * @throws InvalidImageException if it is, but it's damaged or too large.
     */
    public Uploaded upload(MultipartFile file, String name) {
        byte[] original = bytesOf(file);
        ImageType type = ImageType.detect(original).orElseThrow(UnsupportedImageException::new);
        MetadataStripper.Stripped cleaned = MetadataStripper.strip(type, original);
        ImageInspector.Size size = ImageInspector.inspect(type, cleaned.bytes());

        // A random file name means a URL is never reused.
        // (a switch between backends would put a new picture at an old URL)
        // The extension decides the content type the file is served with, so it comes from what the
        // file contains and never from the name it was sent with.
        String fileName = UUID.randomUUID() + type.extension();
        Path target = uploadDir.resolve(fileName);

        try {
            Files.createDirectories(uploadDir);
            Files.write(target, cleaned.bytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        Image created = new Image(name.replace(" ", "_"), "/uploads/" + fileName);
        if (cleaned.sideways()) {
            created.setDimensions(size.height(), size.width());
        } else {
            created.setDimensions(size.width(), size.height());
        }

        String deleteKey = keys.create();
        created.setDeleteKeyHash(keys.hash(deleteKey));

        // The row and its event commit together; OutboxRelay sends the event later.
        // A template rather than @Transactional, so a failed commit is caught here too.
        try {
            return transaction.execute(status -> {
                Image image = repository.save(created);
                events.publish(new ImageEvent(ImageEvent.Type.UPLOADED, image.getId(), image.getPath()));
                return new Uploaded(image, deleteKey);
            });
        } catch (RuntimeException e) {
            deleteQuietly(target);
            throw e;
        }
    }

    /**
     * Called when the thumbnail service reports that a thumbnail exists. Returns the image if it
     * was updated, or empty if the image is gone (deleted meanwhile) or the path isn't acceptable.
     */
    public Optional<Image> attachThumbnail(Integer id, String thumbPath) {
        boolean valid = id != null && thumbPath != null && thumbPath.startsWith(THUMB_PREFIX)
                && thumbPath.length() < 300 && !thumbPath.contains("..") && !thumbPath.contains("\\");
        if (!valid) {
            log.warn("Ignoring thumbnail event for image {} with path {}", id, thumbPath);
            return Optional.empty();
        }

        return repository.findById(id).map(image -> {
            image.setThumbPath(thumbPath);
            return repository.save(image);
        });
    }

    /**
     * Re-publishes UPLOADED for every image that has no thumbnail, so the thumbnail service picks
     * them up like any new upload. Used to back-fill images that were uploaded before it existed.
     */
    @Transactional
    public int requestMissingThumbnails() {
        List<Image> missing = repository.findByThumbPathIsNull();
        missing.forEach(image ->
                events.publish(new ImageEvent(ImageEvent.Type.UPLOADED, image.getId(), image.getPath())));
        return missing.size();
    }

    /**
     * Returns false if there's no such image.
     *
     * @throws WrongKeyException if `deleteKey` isn't the image's and the caller isn't an admin.
     */
    public boolean delete(int id, String deleteKey, boolean admin) {
        // The row and its event commit together; OutboxRelay sends the event later.
        // The event carries the original's path so the thumbnail service can remove the thumbnail.
        String path = transaction.execute(status -> repository.findById(id).map(image -> {
            if (!admin && !keys.matches(deleteKey, image.deleteKeyHash())) {
                throw new WrongKeyException();
            }
            repository.delete(image);
            events.publish(new ImageEvent(ImageEvent.Type.DELETED, id, image.getPath()));
            return image.getPath();
        }).orElse(null));
        if (path == null) {
            return false;
        }

        // The file goes only after the commit.
        // If this fails, we create a file on disk wit no related row.
        Path file = uploadDir.resolve(Path.of(path).getFileName());
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Deleted image {} but could not remove {}", id, file, e);
        }
        return true;
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
        }
    }

    private static byte[] bytesOf(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
