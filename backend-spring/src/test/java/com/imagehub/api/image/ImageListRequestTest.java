package com.imagehub.api.image;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ImageController.class)
class ImageListRequestTest {

    @Autowired MockMvc mvc;
    @MockitoBean ImageService images;
    @MockitoBean AccessKeys keys;

    @BeforeEach
    void setUp() {
        when(images.findPage(anyInt(), any(), anyInt()))
                .thenReturn(new ImagePage(List.of(new Image("a", "/uploads/a.png")), 7, true));
    }

    @Test
    void withoutParametersItReturnsTheNewestImages() throws Exception {
        mvc.perform(get("/api/images"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.images[0].name").value("a"))
                .andExpect(jsonPath("$.total").value(7))
                .andExpect(jsonPath("$.hasMore").value(true));

        verify(images).findPage(Integer.MAX_VALUE, "", 40);
    }

    @ParameterizedTest
    @CsvSource({"20, 20", "1000000, 100", "0, 1", "-5, 1"})
    void aClientCannotAskForTheWholeTable(String asked, int used) throws Exception {
        mvc.perform(get("/api/images").param("before", "9").param("search", " sky ").param("size", asked))
                .andExpect(status().isOk());

        verify(images).findPage(9, "sky", used);
    }

    @Test
    void aBadCursorIsABadRequest() throws Exception {
        mvc.perform(get("/api/images").param("before", "abc")).andExpect(status().isBadRequest());
    }
}
