package com.imagehub.api.image;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Proves that a file is a picture by decoding it, and measures it. For animations that's the first frame. */
final class ImageInspector {

    record Size(int width, int height) {
        long pixels() {
            return (long) width * height;
        }
    }

    /**
     * The maximum megapixels an image can be.
     */
    static final long MAX_PIXELS = 50_000_000;

    private ImageInspector() {}

    /** @throws InvalidImageException if the picture can't be decoded or is too large */
    static Size inspect(ImageType type, byte[] file) {
        Size canvas = canvasSize(type, file);
        if (canvas != null) {
            requireSaneSize(canvas);
        }
        Size decoded = decode(isAnimatedWebp(type, file) ? firstFrame(file) : file);
        return canvas != null ? canvas : decoded;
    }

    private static Size decode(byte[] file) {
        // Not ImageIO.createImageInputStream, which would write a temporary file.
        try (ImageInputStream in = new MemoryCacheImageInputStream(new ByteArrayInputStream(file))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw InvalidImageException.damaged(null);
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                Size size = new Size(reader.getWidth(0), reader.getHeight(0));
                requireSaneSize(size);

                // Reads the whole picture but keeps one pixel in 64, which saves most of the memory.
                // (The WebP reader ignores this.)
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceSubsampling(8, 8, 0, 0);
                if (reader.canReadRaster()) {
                    reader.readRaster(0, param); // unlike read(), also handles CMYK JPEGs
                } else {
                    reader.read(0, param);
                }
                return size;
            } finally {
                reader.dispose();
            }
        } catch (InvalidImageException e) {
            throw e;
        } catch (IOException | RuntimeException e) { // decoders throw all sorts of things at broken files
            throw InvalidImageException.damaged(e);
        }
    }

    private static void requireSaneSize(Size size) {
        if (size.width() <= 0 || size.height() <= 0) {
            throw InvalidImageException.damaged(null);
        }
        if (size.pixels() > MAX_PIXELS) {
            throw new InvalidImageException(
                    "That image is too large. The limit is " + MAX_PIXELS / 1_000_000 + " megapixels.");
        }
    }

    /** The size of the whole animation, which a frame may not fill. Null if the decoder can tell us instead. */
    private static Size canvasSize(ImageType type, byte[] file) {
        ByteBuffer data = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        if (type == ImageType.GIF) {
            return new Size(Short.toUnsignedInt(data.getShort(6)), Short.toUnsignedInt(data.getShort(8)));
        }
        if (isAnimatedWebp(type, file)) {
            return new Size((data.getInt(24) & 0xFFFFFF) + 1, (data.getInt(26) >>> 8) + 1);
        }
        return null;
    }

    // ---- animated WebP -----------------------------------------------------------------------------

    private static boolean isAnimatedWebp(ImageType type, byte[] file) {
        return type == ImageType.WEBP && file.length >= 30 && name(file, 12).equals("VP8X") && (file[20] & 0x02) != 0;
    }

    /** Repackages the first frame as a WebP of its own. The chunk lengths are checked by MetadataStripper. */
    private static byte[] firstFrame(byte[] file) {
        ByteBuffer data = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        int pos = 12;
        while (pos + 8 <= file.length) {
            int length = data.getInt(pos + 4);
            if (name(file, pos).equals("ANMF") && length > 24) {
                int header = pos + 8; // x, y, width, height (3 bytes each), then duration and flags
                int picture = header + 16;
                int pictureLength = length - 16;
                ByteBuffer frame = ByteBuffer.allocate(30 + pictureLength).order(ByteOrder.LITTLE_ENDIAN);
                frame.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(22 + pictureLength);
                frame.put("WEBPVP8X".getBytes(StandardCharsets.US_ASCII)).putInt(10);
                frame.putInt(name(file, picture).equals("ALPH") ? 0x10 : 0); // flags
                frame.put(file, header + 6, 6);                                // width and height
                frame.put(file, picture, pictureLength);
                return frame.array();
            }
            pos += 8 + length + (length & 1);
        }
        throw InvalidImageException.damaged(null);
    }

    private static String name(byte[] file, int pos) {
        return new String(file, pos, 4, StandardCharsets.ISO_8859_1);
    }
}
