package com.imagehub.api.image;

import java.util.List;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ImageRepository extends JpaRepository<Image, Integer> {

    // Names are stored with underscores but shown, and searched, with spaces.
    // locate() rather than LIKE, so a search for % or _ is taken literally. An empty search matches all.
    String MATCHES = "locate(lower(:search), lower(replace(i.name, '_', ' '))) > 0";

    // Fetches the next page of older images. Using the id index avoids the
    // performance cost of OFFSET, even when navigating to later pages.
    @Query("select i from Image i where i.id < :before and " + MATCHES + " order by i.id desc")
    List<Image> findPage(int before, String search, Limit limit);

    @Query("select count(i) from Image i where " + MATCHES)
    long countMatches(String search);

    // Images that don't have a thumbnail yet.
    List<Image> findByThumbPathIsNull();
}
