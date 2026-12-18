package com.imagehub.api.image;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.mock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

import com.imagehub.api.event.ImageEventPublisher;

/**
 * Tests image queries against PostgreSQL. Requires `docker compose up -d`.
 * Each test is rolled back and uses a unique search term to avoid existing data.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ImagePageTest {

    private static final int START = Integer.MAX_VALUE;

    @Autowired ImageRepository repository;

    private final String word = UUID.randomUUID().toString();

    @Test
    void pagesCoverEveryImageOnceNewestFirst() {
        List<Integer> saved = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            saved.add(save(word + i));
        }

        ImagePage first = page(START, 2);
        ImagePage second = page(last(first), 2);
        ImagePage third = page(last(second), 2);

        assertEquals(saved.reversed(), ids(first, second, third));
        assertTrue(first.hasMore());
        assertTrue(second.hasMore());
        assertFalse(third.hasMore());
        assertEquals(5, second.total(), "the total counts every match, not just this page");
    }

    @Test
    void aFullLastPageHasNothingAfterIt() {
        save(word);
        save(word);

        assertFalse(page(START, 2).hasMore());
    }

    @Test
    void anUploadOrDeleteBetweenPagesNeitherRepeatsNorSkipsAnImage() {
        int a = save(word);
        int b = save(word);
        int c = save(word);
        int d = save(word);
        ImagePage first = page(START, 2);

        save(word);
        repository.deleteById(d);

        assertEquals(List.of(d, c), ids(first));
        assertEquals(List.of(b, a), ids(page(last(first), 2)));
    }

    @Test
    void searchIgnoresCaseAndTakesEveryCharacterLiterally() {
        int id = save(word + " Blue 100% Sky");
        int underscored = save(word + " my_file");

        assertEquals(List.of(id), ids(search(word + " blue")));
        assertEquals(List.of(id), ids(search(word + " BLUE 100%")));
        assertEquals(List.of(), ids(search(word + "%sky")), "% is not a wildcard");
        assertEquals(List.of(underscored), ids(search("my_file")));
        assertEquals(List.of(), ids(search(word + " my file")), "an underscore is not a space");
        assertEquals(0, search(word + " red").total());
    }

    private int save(String name) {
        return repository.saveAndFlush(new Image(name, "/uploads/x.png")).getId();
    }

    private ImagePage page(int before, int size) {
        return service().findPage(before, word, size);
    }

    private ImagePage search(String text) {
        return service().findPage(START, text, 10);
    }

    private ImageService service() {
        return new ImageService(repository, mock(ImageEventPublisher.class), null, null, "uploads");
    }

    private static int last(ImagePage page) {
        return page.images().getLast().getId();
    }

    private static List<Integer> ids(ImagePage... pages) {
        return List.of(pages).stream().flatMap(p -> p.images().stream()).map(Image::getId).toList();
    }
}
