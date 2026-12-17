package com.imagehub.api.image;

import java.io.IOException;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.imagehub.api.event.ImageEventPublisher;

/** Uploads over HTTP with real files. Only the database and the outbox are mocked. */
@WebMvcTest(UploadController.class)
@Import({ImageService.class, AccessKeys.class})
class UploadValidationTest {

    private static final byte[] HTML = "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);
    private static final byte[] PNG = TestImages.image("png", 32, 16);

    @TempDir
    static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("imagehub.upload-dir", () -> uploads().toString());
    }

    @TestConfiguration
    static class Config {
        @Bean
        TransactionTemplate transactionTemplate() {
            return new TransactionTemplate(mock(PlatformTransactionManager.class));
        }
    }

    @Autowired MockMvc mvc;
    @MockitoBean ImageRepository repository;
    @MockitoBean ImageEventPublisher events;

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(uploads());
        for (Path file : savedFiles()) {
            Files.delete(file);
        }
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    @ParameterizedTest
    @CsvSource({"jpg, image/jpeg", "png, image/png", "gif, image/gif", "webp, image/webp"})
    void realImagesAreSavedAndServedAsTheirRealType(String format, String contentType) throws Exception {
        byte[] bytes = TestImages.image(format, 32, 16);

        upload("photo." + format, bytes)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.image.width").value(32))
                .andExpect(jsonPath("$.image.height").value(16));

        String saved = onlySavedFile();
        assertTrue(saved.endsWith("." + format), saved);
        assertArrayEquals(bytes, Files.readAllBytes(uploads().resolve(saved)), "the file must be stored whole");
        mvc.perform(get("/uploads/" + saved))
                .andExpect(status().isOk())
                .andExpect(content().contentType(contentType));
    }

    @Test
    void aSidewaysPhotoIsSavedWithoutMetadataAndMeasuredAsItIsShown() throws Exception {
        byte[] exif = TestImages.exif(6, "SECRET camera", ByteOrder.BIG_ENDIAN);
        byte[] photo = TestImages.insert(TestImages.image("jpg", 32, 16), 2,
                TestImages.jpegSegment(0xE1, TestImages.join(TestImages.bytes("Exif\0\0"), exif)));

        upload("photo.jpg", photo)
                .andExpect(jsonPath("$.image.width").value(16))
                .andExpect(jsonPath("$.image.height").value(32));

        String saved = Files.readString(uploads().resolve(onlySavedFile()), StandardCharsets.ISO_8859_1);
        assertFalse(saved.contains("SECRET"));
    }

    @Test
    void aDamagedImageIsRejectedWithAnExplanation() throws Exception {
        upload("photo.png", Arrays.copyOf(PNG, PNG.length / 2))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("That image is damaged and can't be read."));

        assertEquals(List.of(), savedFiles());
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"evil.html", "evil.svg", "evil.png", "evil"})
    void aFileThatIsNotAnImageIsRejectedWhateverItIsCalled(String fileName) throws Exception {
        upload(fileName, HTML) // sent with an image/png content type, which the server must not trust
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("Only JPG, PNG, GIF and WebP images can be uploaded."));

        assertEquals(List.of(), savedFiles());
        verify(repository, never()).save(any());
        verify(events, never()).publish(any());
    }

    @Test
    void aRealImageWithAMisleadingNameGetsTheRightExtension() throws Exception {
        upload("photo.html", PNG).andExpect(status().isOk());

        assertTrue(onlySavedFile().endsWith(".png"));
    }

    @Test
    void aRiffFileThatIsNotWebpIsRejected() throws Exception {
        upload("sound.webp", HexFormat.of().parseHex("524946462400000057415645")) // "RIFF....WAVE"
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void aFileShorterThanASignatureIsRejected() throws Exception {
        upload("tiny.jpg", new byte[] {(byte) 0xff, (byte) 0xd8}).andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void aTitleTooLongForTheDatabaseIsABadRequest() throws Exception {
        mvc.perform(multipart("/api/upload")
                        .file(new MockMultipartFile("file", "a.png", "image/png", PNG))
                        .param("imageName", "x".repeat(256)))
                .andExpect(status().isBadRequest());

        assertEquals(List.of(), savedFiles());
    }

    // Covers files saved before uploads were validated.
    @Test
    void uploadedFilesCannotRunAsPages() throws Exception {
        Files.write(uploads().resolve("old.html"), HTML);

        mvc.perform(get("/uploads/old.html"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; sandbox"));
    }

    private ResultActions upload(String fileName, byte[] bytes) throws Exception {
        return mvc.perform(multipart("/api/upload")
                .file(new MockMultipartFile("file", fileName, "image/png", bytes))
                .param("imageName", "A title"));
    }

    private static Path uploads() {
        return temp.resolve("uploads");
    }

    private static List<String> names(List<Path> files) {
        return files.stream().map(p -> p.getFileName().toString()).toList();
    }

    private static List<Path> savedFiles() throws IOException {
        try (Stream<Path> files = Files.list(uploads())) {
            return files.toList();
        }
    }

    private static String onlySavedFile() throws IOException {
        List<String> saved = names(savedFiles());
        assertEquals(1, saved.size(), saved.toString());
        return saved.getFirst();
    }
}
