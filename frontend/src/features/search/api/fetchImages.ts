import { API_URL } from "@/shared/config";
import { displayName, type ImageItem } from "@/shared/types";

export type ImagePage = {
  images: ImageItem[]; // newest first
  total: number; // total number of matches
  hasMore: boolean;
  needsDeleteKey: boolean; // false for the .NET backend, where anyone can delete
};

// `before` loads images older than the given id. Omit it to load the newest images.
// Throws an error if the request fails.
export async function fetchImages(search: string, before?: number): Promise<ImagePage> {
  const params = new URLSearchParams({ search });
  if (before !== undefined) params.set("before", String(before));

  const response = await fetch(`${API_URL}/api/images?${params}`);
  if (!response.ok) throw new Error("Failed to fetch images");
  const data: Omit<ImagePage, "needsDeleteKey"> | ImageItem[] = await response.json();

  // The .NET backend ignores the parameters and returns every image as a plain array.
  // Filter and sort locally when the backend returns all images instead of a page.
  if (Array.isArray(data)) {
    const images = data
      .filter((image) => displayName(image).toLowerCase().includes(search.toLowerCase()))
      .sort((a, b) => b.id - a.id);
    return { images, total: images.length, hasMore: false, needsDeleteKey: false };
  }
  return { ...data, needsDeleteKey: true };
}
