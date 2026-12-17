package com.imagehub.api.image;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import com.jayway.jsonpath.JsonPath;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.imagehub.api.event.ImageEventPublisher;

/** Who can delete images and use the admin route, over HTTP. The database is mocked. */
@WebMvcTest(controllers = {UploadController.class, ImageController.class, ThumbnailController.class},
        properties = "imagehub.admin-key=the-admin-key")
@Import({ImageService.class, AccessKeys.class})
class AccessKeysTest {

    private static final String BACKFILL = "/api/admin/thumbnails/backfill";

    @TempDir
    static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("imagehub.upload-dir", temp::toString);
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

    private Image image;
    private String response;
    private String deleteKey;

    @BeforeEach
    void uploadAnImage() throws Exception {
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        response = mvc.perform(multipart("/api/upload")
                        .file(new MockMultipartFile("file", "a.png", "image/png", TestImages.image("png", 8, 8)))
                        .param("imageName", "A title"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        deleteKey = JsonPath.read(response, "$.deleteKey");

        var saved = ArgumentCaptor.forClass(Image.class);
        verify(repository).save(saved.capture());
        image = saved.getValue();
        when(repository.findById(1)).thenReturn(Optional.of(image));
    }

    @Test
    void theUploaderCanDeleteTheImage() throws Exception {
        mvc.perform(delete("/api/images/1").header("X-Delete-Key", deleteKey)).andExpect(status().isOk());

        verify(repository).delete(image);
        assertFalse(Files.exists(temp.resolve(Path.of(image.getPath()).getFileName())));
    }

    @Test
    void theAdminCanDeleteAnyImage() throws Exception {
        image.setDeleteKeyHash(null); // uploaded before keys existed

        mvc.perform(delete("/api/images/1").header("X-Admin-Key", "the-admin-key")).andExpect(status().isOk());

        verify(repository).delete(image);
    }

    @Test
    void nobodyElseCan() throws Exception {
        mvc.perform(delete("/api/images/1")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/images/1").header("X-Delete-Key", "wrong")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/images/1").header("X-Delete-Key", image.deleteKeyHash()))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/images/1").header("X-Delete-Key", "the-admin-key")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/images/1").header("X-Admin-Key", deleteKey)).andExpect(status().isForbidden());
        image.setDeleteKeyHash(null);
        mvc.perform(delete("/api/images/1").header("X-Delete-Key", deleteKey)).andExpect(status().isForbidden());

        verify(repository, never()).delete(any());
        assertTrue(Files.exists(temp.resolve(Path.of(image.getPath()).getFileName())));
    }

    @Test
    void neitherTheKeyNorItsHashIsStoredOrShownWhereItShouldNotBe() {
        assertFalse(image.deleteKeyHash().contains(deleteKey));
        assertFalse(response.contains(image.deleteKeyHash()));
        assertFalse(response.contains("deleteKeyHash"));
    }

    @Test
    void theBackfillNeedsTheAdminKey() throws Exception {
        mvc.perform(post(BACKFILL)).andExpect(status().isForbidden());
        mvc.perform(post(BACKFILL).header("X-Admin-Key", "wrong")).andExpect(status().isForbidden());
        verify(repository, never()).findByThumbPathIsNull();

        when(repository.findByThumbPathIsNull()).thenReturn(List.of());
        mvc.perform(post(BACKFILL).header("X-Admin-Key", "the-admin-key")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void withoutAnAdminKeySetNobodyIsAdmin(String unset) {
        var keys = new AccessKeys(unset);

        assertFalse(keys.isAdmin(unset));
        assertFalse(keys.isAdmin(""));
        assertFalse(keys.isAdmin(null));
    }

    @Test
    void onlyOurFrontendMaySendAKeyFromABrowser() throws Exception {
        mvc.perform(options("/api/images/1").header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "DELETE")
                        .header("Access-Control-Request-Headers", "x-delete-key"))
                .andExpect(status().isOk());
        mvc.perform(options("/api/images/1").header("Origin", "http://evil.example")
                        .header("Access-Control-Request-Method", "DELETE")
                        .header("Access-Control-Request-Headers", "x-delete-key"))
                .andExpect(status().isForbidden());
    }
}
