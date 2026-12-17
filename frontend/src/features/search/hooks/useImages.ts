"use client";
import { useCallback, useEffect, useRef, useState } from "react";
import { Client } from "@stomp/stompjs";
import { WS_URL } from "@/shared/config";
import type { ImageItem } from "@/shared/types";
import { fetchImages } from "../api/fetchImages";
import { withNewest, withOlder, type ImageList } from "./imageList";

const TYPING_DELAY = 250; // ms without a keystroke before searching
const REFRESH_DELAY = 300; // ms during which live events share one request

type LiveEvent = { type: "UPLOADED" | "DELETED" | "THUMBNAIL_READY"; imageId: number; thumbPath?: string };

/**
 * Loads images matching the search, newest first, and supports pagination and live updates.
 * The Spring backend sends events for uploads, deletions, and completed thumbnails.
 * The .NET backend does not support WebSocket updates, so images refresh on load and local changes.
 */
export function useImages(search: string) {
  const [list, setList] = useState<ImageList | null>(null); // null = first page still loading.
  const [error, setError] = useState(false);
  const [moreFailed, setMoreFailed] = useState(false);

  const currentSearch = useRef(search);
  const newestRequest = useRef(0);
  const refreshTimer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const olderRequest = useRef<string | null>(null);

  // Remember live changes so they can also be applied to older responses.
  const deleted = useRef(new Set<number>());
  const thumbs = useRef(new Map<number, string>());
  const withEvents = useCallback(
    (images: ImageItem[]) =>
      images
        .filter((image) => !deleted.current.has(image.id))
        .map((image) => (thumbs.current.has(image.id) ? { ...image, thumbPath: thumbs.current.get(image.id) } : image)),
    [],
  );

   // Load the newest page for a new search or refresh.
  const loadNewest = useCallback(async () => {
    const request = ++newestRequest.current;
    const search = currentSearch.current;
    const outdated = () => request !== newestRequest.current || search !== currentSearch.current;
    try {
      const page = await fetchImages(search);
      if (outdated()) return;
      const fresh = { ...page, images: withEvents(page.images) };
      setList((prev) => (prev?.search === search ? withNewest(prev, fresh) : { ...fresh, search }));
      setError(false);
      setMoreFailed(false);
    } catch {
      if (outdated()) return;
      // Ignore failed refreshes without clearing the images already displayed.
      setList((prev) => (prev?.search === search ? prev : null));
      setError(true);
    }
  }, [withEvents]);

  const loadMore = useCallback(async () => {
    const before = list?.images.at(-1)?.id;
    if (!list?.hasMore || before === undefined) return;

    const request = `${before} ${list.search}`;
    if (olderRequest.current === request) return; // prevent duplicate requests
    olderRequest.current = request;
    setMoreFailed(false);
    try {
      const page = await fetchImages(list.search, before);
      const older = { ...page, images: withEvents(page.images) };
      setList((prev) => (prev?.search === list.search ? withOlder(prev, older, before) : prev));
    } catch {
      if (olderRequest.current === request) setMoreFailed(true);
    } finally {
      if (olderRequest.current === request) olderRequest.current = null;
    }
  }, [list, withEvents]);

  // Combine events that arrive close together into one refresh.
  const refreshSoon = useCallback(() => {
    if (refreshTimer.current !== undefined) return;
    refreshTimer.current = setTimeout(() => {
      refreshTimer.current = undefined;
      loadNewest();
    }, REFRESH_DELAY);
  }, [loadNewest]);

  // Remove the image immediately. The next refresh updates the total.
  const remove = useCallback(
    (id: number) => {
      deleted.current.add(id);
      setList((prev) =>
        prev?.images.some((image) => image.id === id)
          ? { ...prev, images: prev.images.filter((image) => image.id !== id), total: prev.total - 1 }
          : prev,
      );
      refreshSoon();
    },
    [refreshSoon],
  );

  useEffect(() => {
    currentSearch.current = search;
    const timer = setTimeout(loadNewest, newestRequest.current === 0 ? 0 : TYPING_DELAY);
    return () => clearTimeout(timer);
  }, [search, loadNewest]);

  useEffect(() => {
    const onEvent = ({ type, imageId, thumbPath }: LiveEvent) => {
      if (type === "DELETED") {
        remove(imageId);
      } else if (type === "THUMBNAIL_READY" && thumbPath) {
        // The event already contains the updated thumbnail path.
        thumbs.current.set(imageId, thumbPath);
        setList((prev) =>
          prev?.images.some((image) => image.id === imageId) ? { ...prev, images: withEvents(prev.images) } : prev,
        );
      } else {
        refreshSoon();
      }
    };

    const client = new Client({
      brokerURL: WS_URL,
      reconnectDelay: 5000,
      onConnect: () => {
        client.subscribe("/topic/images", (message) => onEvent(JSON.parse(message.body)));
        refreshSoon(); // check for changes that happened while disconnected
      },
    });
    client.activate();

    return () => {
      client.deactivate();
      clearTimeout(refreshTimer.current);
      refreshTimer.current = undefined;
    };
  }, [refreshSoon, remove, withEvents]);

  return { list, error, moreFailed, reload: loadNewest, loadMore, remove };
}
