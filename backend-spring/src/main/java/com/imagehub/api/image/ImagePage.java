package com.imagehub.api.image;

import java.util.List;

/**
 * Part of the image list, newest first. `total` counts every match, not only the ones here.
 * When `hasMore` is true, the next page starts before the id of the last image.
 */
public record ImagePage(List<Image> images, long total, boolean hasMore) {}
