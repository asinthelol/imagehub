"use client";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { useSearchParams } from "next/navigation";
import Button from "@/shared/components/button/Button";
import { useDeleteKeys } from "@/shared/deleteKeys";
import { useToast } from "@/shared/components/toast/Toast";
import { aspectRatio, displayName, type ImageItem } from "@/shared/types";
import { useImages } from "../../hooks/useImages";
import { deleteImage } from "../../api/deleteImage";
import { downloadImage } from "../../api/downloadImage";
import ImageCard, { CAPTION_HEIGHT } from "../ImageCard/ImageCard";
import MasonryGrid from "../MasonryGrid/MasonryGrid";
import Lightbox from "../Lightbox/Lightbox";
import ConfirmDialog from "../ConfirmDialog/ConfirmDialog";
import styles from "./browse-view.module.scss";

// Placeholder tiles for the loading state.
const SKELETONS = [0.8, 1.25, 1, 0.7, 1.5, 0.9, 1.1, 0.8, 1.3, 0.75, 1, 1.4].map((aspect, id) => ({ id, aspect }));

// Start loading the next page this far before the end of the grid is visible, or this many images
// before the end in the lightbox.
const LOAD_AHEAD = "1000px";
const LOAD_AHEAD_IMAGES = 5;

// Empty, no-matches and error screens share this layout.
function State({ title, text, action }: { title: ReactNode; text: string; action: ReactNode }) {
  return (
    <div className={styles.state}>
      <h2>{title}</h2>
      <p>{text}</p>
      {action}
    </div>
  );
}

export default function BrowseView() {
  // Search lives in the URL (?q=).
  const q = useSearchParams().get("q") ?? "";
  const [search, setSearch] = useState(q);
  useEffect(() => setSearch(q), [q]); // follow the URL when it changes elsewhere (back button, nav link)

  const onSearchChange = (next: string) => {
    setSearch(next);
    // Next.js syncs history.replaceState with useSearchParams
    window.history.replaceState(null, "", next ? `/search?q=${encodeURIComponent(next)}` : "/search");
  };

  const query = q.trim();
  const { list, error, moreFailed, reload, loadMore, remove } = useImages(query);
  const images = list?.images ?? null;
  const total = list?.total ?? 0;
  const hasMore = list?.hasMore ?? false;
  const toast = useToast();

  // Only images uploaded from this browser can be deleted from it.
  const deleteKeys = useDeleteKeys();
  const canDelete = (image: ImageItem) => !list?.needsDeleteKey || image.id in deleteKeys;

  // The open image is tracked by id, because its position changes when images are added or removed.
  const [openId, setOpenId] = useState<number | null>(null);
  const position = images?.findIndex((image) => image.id === openId) ?? -1;
  const openIndex = position === -1 ? null : position;
  const [pendingDelete, setPendingDelete] = useState<ImageItem | null>(null);

  // Tiles fade in one after another on the first load only. Afterwards they're remounted whenever the
  // number of columns changes (a resize).
  const loaded = images !== null;
  const hasImages = total > 0;
  const [intro, setIntro] = useState(true);
  useEffect(() => {
    if (!loaded) return;
    const timer = setTimeout(() => setIntro(false), 2000);
    return () => clearTimeout(timer);
  }, [loaded]);

  // Load the next page when the end of the grid, or of the lightbox, gets close. Runs again after each
  // page, in case the end is still close.
  const endRef = useRef<HTMLDivElement>(null);
  const autoLoad = hasMore && !moreFailed;
  useEffect(() => {
    const end = endRef.current;
    if (!autoLoad || !end) return;
    const observer = new IntersectionObserver(([entry]) => entry.isIntersecting && loadMore(), {
      rootMargin: LOAD_AHEAD,
    });
    observer.observe(end);
    return () => observer.disconnect();
  }, [autoLoad, loadMore]);

  const lightboxNearEnd = images !== null && openIndex !== null && openIndex >= images.length - LOAD_AHEAD_IMAGES;
  useEffect(() => {
    if (autoLoad && lightboxNearEnd) loadMore();
  }, [autoLoad, lightboxNearEnd, loadMore]);

  const handleDownload = async (image: ImageItem) => {
    try {
      await downloadImage(image);
    } catch {
      toast("Couldn't download that image.", "error");
    }
  };

  const confirmDelete = async () => {
    const target = pendingDelete;
    setPendingDelete(null);
    if (!target || !images) return;

    // If the image is open in the lightbox, show the one after it next (or before it, at the end).
    const index = images.findIndex((image) => image.id === target.id);
    const neighbour = images[index + 1] ?? images[index - 1];

    try {
      await deleteImage(target.id);
      remove(target.id);
      toast(`Deleted “${displayName(target)}”.`, "success");
      setOpenId((id) => (id === target.id ? (neighbour?.id ?? null) : id));
    } catch {
      toast("Couldn't delete that image.", "error");
    }
  };

  let body;
  if (error && images === null) {
    body = (
      <State
        title={
          <>
            Can&rsquo;t reach the <em>server</em>.
          </>
        }
        text="Make sure the backend is running on port 5001."
        action={
          <Button variant="solid" onClick={reload}>
            Try again
          </Button>
        }
      />
    );
  } else if (images === null) {
    body = (
      <div aria-busy="true">
        <span className="sr-only">Loading your images…</span>
        <MasonryGrid
          items={SKELETONS}
          getKey={(s) => s.id}
          getAspect={(s) => s.aspect}
          captionHeight={CAPTION_HEIGHT}
          renderItem={(s) => (
            <div className={styles.skeleton} aria-hidden="true">
              <div className={styles.skeletonFrame} style={{ aspectRatio: s.aspect }} />
              <div className={styles.skeletonCaption} style={{ height: CAPTION_HEIGHT }}>
                <span />
                <span />
              </div>
            </div>
          )}
        />
      </div>
    );
  } else if (total === 0 && !list?.search) {
    body = (
      <State
        title={
          <>
            Nothing here <em>yet</em>.
          </>
        }
        text="Upload your first image and it will show up here."
        action={
          <Button href="/upload" variant="solid" icon="arrow_forward">
            Upload an image
          </Button>
        }
      />
    );
  } else if (total === 0) {
    body = (
      <State
        title={
          <>
            No <em>matches</em>.
          </>
        }
        text={`Nothing found for “${list?.search}”.`}
        action={
          <Button variant="secondary" onClick={() => onSearchChange("")}>
            Clear search
          </Button>
        }
      />
    );
  } else {
    body = (
      <>
        <MasonryGrid
          items={images}
          getKey={(image) => image.id}
          getAspect={aspectRatio}
          captionHeight={CAPTION_HEIGHT}
          renderItem={(image, index) => (
            <ImageCard
              image={image}
              index={index}
              animate={intro}
              onOpen={() => setOpenId(image.id)}
              onDownload={() => handleDownload(image)}
              onDelete={canDelete(image) ? () => setPendingDelete(image) : undefined}
            />
          )}
        />
        {hasMore && (
          <div ref={endRef} className={styles.more}>
            {moreFailed ? (
              <>
                <p role="alert">Couldn&rsquo;t load more images.</p>
                <Button variant="secondary" onClick={loadMore}>
                  Try again
                </Button>
              </>
            ) : (
              <p>Loading more…</p>
            )}
          </div>
        )}
      </>
    );
  }

  return (
    <>
      <div className={styles.head}>
        <div>
          <h1 className={styles.title}>
            {query ? (
              <>
                Results for <em>“{query}”</em>
              </>
            ) : (
              <>
                Your <em>collection</em>
              </>
            )}
          </h1>
          <p className={`${styles.count} ${hasImages ? "" : styles.countHidden}`} aria-hidden={!hasImages}>
            {total} {total === 1 ? "image" : "images"}
          </p>
        </div>

        <form className={styles.search} role="search" onSubmit={(e) => e.preventDefault()}>
          <input
            type="search"
            value={search}
            onChange={(e) => onSearchChange(e.target.value)}
            placeholder="Search"
            aria-label="Search artwork"
            autoComplete="off"
          />
        </form>
      </div>

      {body}

      <Lightbox
        images={images ?? []}
        total={total}
        hasMore={hasMore}
        index={openIndex}
        onIndexChange={(index) => setOpenId(images?.[index]?.id ?? null)}
        onClose={() => setOpenId(null)}
        onDownload={handleDownload}
        canDelete={canDelete}
        onDelete={setPendingDelete}
      />

      <ConfirmDialog
        open={pendingDelete !== null}
        title={
          pendingDelete ? (
            <>
              Delete <em>“{displayName(pendingDelete)}”</em>?
            </>
          ) : (
            ""
          )
        }
        message="This permanently removes the picture. It cannot be undone."
        confirmLabel="Delete"
        onConfirm={confirmDelete}
        onCancel={() => setPendingDelete(null)}
      />
    </>
  );
}
