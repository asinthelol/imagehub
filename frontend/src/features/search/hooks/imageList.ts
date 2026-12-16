import type { ImagePage } from "../api/fetchImages";

// A page of images with its search term
export type ImageList = ImagePage & { search: string };

/** Adds the newest images while keeping older loaded images. */
export function withNewest(list: ImageList, page: ImagePage): ImageList {
  const oldest = page.images.at(-1);
  if (!page.hasMore || !oldest) return { ...page, search: list.search };

  // Reload if new images may have appeared between the loaded pages.
  const gap = list.images.length > 0 && list.images[0].id < oldest.id;
  const older = gap ? [] : list.images.filter((image) => image.id < oldest.id);

  return {
    search: list.search,
    images: [...page.images, ...older],
    total: page.total,
    hasMore: older.length > 0 ? list.hasMore : true,
  };
}

/** Adds older images if the list has not changed since the request. */
export function withOlder(list: ImageList, page: ImagePage, before: number): ImageList {
  if (list.images.at(-1)?.id !== before) return list;
  return { ...page, search: list.search, images: [...list.images, ...page.images] };
}
