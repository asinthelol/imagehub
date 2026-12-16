package com.imagehub.api.image;

import java.io.ByteArrayOutputStream;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * Removes hidden data (location, camera, dates, comments, anything after the end of the image)
 * without re-encoding.
 *
 * Two things are kept for display purposes: the color profile and the rotation.
 */
final class MetadataStripper {

    /** @param orientation the EXIF rotation, 1 (none) to 8 */
    record Stripped(byte[] bytes, int orientation) {
        /** Whether the picture is shown on its side; width and height trade places. */
        boolean sideways() {
            return orientation >= 5;
        }
    }

    private static final Set<String> PNG_KEPT = Set.of(
            "IHDR", "PLTE", "IDAT", "IEND", "tRNS",             // the picture
            "gAMA", "cHRM", "sRGB", "iCCP", "cICP", "sBIT", "mDCV", "cLLI", // its colors
            "bKGD", "pHYs",
            "acTL", "fcTL", "fdAT");                                        // animation
    private static final Set<String> WEBP_KEPT = Set.of(
            "VP8 ", "VP8L", "VP8X", "ALPH", "ICCP", "ANIM", "ANMF");
    // These are common color profiles for GIF.
    private static final Set<String> GIF_APPS_KEPT = Set.of("NETSCAPE2.0", "ANIMEXTS1.0", "ICCRGBG1012");

    private static final byte[] EXIF_PREFIX = ascii("Exif\0\0");

    private final byte[] in;
    private final ByteArrayOutputStream out;
    private int orientation = 1;

    private MetadataStripper(byte[] in) {
        this.in = in;
        this.out = new ByteArrayOutputStream(in.length);
    }

    /** @throws InvalidImageException if the file's structure is broken, for example because it was cut off */
    static Stripped strip(ImageType type, byte[] file) {
        var stripper = new MetadataStripper(file);
        try {
            byte[] bytes = switch (type) {
                case JPEG -> stripper.jpeg();
                case PNG -> stripper.png();
                case GIF -> stripper.gif();
                case WEBP -> stripper.webp();
            };
            return new Stripped(bytes, stripper.orientation);
        } catch (IndexOutOfBoundsException e) { // a block claims to be longer than the file
            throw InvalidImageException.damaged(e);
        }
    }

    // ---- JPEG: FF, marker, 2-byte length, data -----------------------------------------------------

    private byte[] jpeg() {
        copy(0, 2);
        int pos = 2;
        while (true) {
            while (u8(pos) != 0xFF || u8(pos + 1) == 0xFF) {
                pos++; // padding between segments
            }
            int marker = u8(pos + 1);
            if (marker == 0xD9) { // end of image; phones hide extra pictures after it
                copy(pos, 2);
                return out.toByteArray();
            }
            if (marker <= 0x01 || (marker >= 0xD0 && marker <= 0xD8)) {
                pos += 2; // these have no data and mean nothing here
                continue;
            }

            int length = 2 + u16(pos + 2);
            if (length < 4) {
                throw InvalidImageException.damaged(null);
            }
            if (keepJpegSegment(marker, pos + 4)) {
                copy(pos, length);
            } else if (marker == 0xE1 && orientation == 1 && startsWith(pos + 4, EXIF_PREFIX)) {
                readOrientation(pos + 4, pos + length);
                if (orientation != 1) {
                    byte[] exif = concat(EXIF_PREFIX, orientationOnlyExif());
                    write(new byte[] {(byte) 0xFF, (byte) 0xE1, 0, (byte) (exif.length + 2)});
                    write(exif);
                }
            }
            pos += length;

            if (marker == 0xDA) { // start of scan: compressed pixels follow, up to the next marker
                int start = pos;
                while (u8(pos) != 0xFF || isInsideScan(u8(pos + 1))) {
                    pos++;
                }
                copy(start, pos - start);
            }
        }
    }

    // In pixel data FF is written as FF 00, and FF D0-D7 are sync points.
    private static boolean isInsideScan(int marker) {
        return marker == 0x00 || (marker >= 0xD0 && marker <= 0xD7);
    }

    private boolean keepJpegSegment(int marker, int data) {
        return switch (marker) {
            case 0xE0 -> startsWith(data, ascii("JFIF\0"));
            case 0xE2 -> startsWith(data, ascii("ICC_PROFILE\0"));
            case 0xEE -> startsWith(data, ascii("Adobe")); // says how the colors are stored
            case 0xFE -> false;                        // comment
            default -> marker < 0xE0 || marker > 0xEF; // E0-EF are for applications: EXIF, XMP...
        };
    }

    // ---- PNG: 4-byte length, name, data, checksum --------------------------------------------------

    private byte[] png() {
        copy(0, 8);
        int pos = 8;
        while (true) {
            int length = i32(pos);
            String name = name(pos + 4);
            int end = end(pos + 8, length);
            if (PNG_KEPT.contains(name)) {
                copy(pos, end + 4 - pos);
            } else if (name.equals("eXIf")) {
                readOrientation(pos + 8, end);
                if (orientation != 1) {
                    writePngExif();
                }
            }
            pos = end + 4;
            if (name.equals("IEND")) {
                return out.toByteArray();
            }
        }
    }

    private void writePngExif() {
        byte[] exif = orientationOnlyExif();
        byte[] body = concat(ascii("eXIf"), exif);
        var checksum = new CRC32();
        checksum.update(body);
        write(ByteBuffer.allocate(4).putInt(exif.length).array());
        write(body);
        write(ByteBuffer.allocate(4).putInt((int) checksum.getValue()).array());
    }

    // ---- GIF: header, color table, then blocks made of sub-blocks ----------------------------------

    private byte[] gif() {
        int pos = 13 + colourTableSize(u8(10));
        copy(0, pos);
        while (true) {
            int start = pos;
            switch (u8(pos)) {
                case 0x3B -> { // trailer
                    copy(pos, 1);
                    return out.toByteArray();
                }
                case 0x2C -> { // a frame
                    pos = endOfSubBlocks(pos + 11 + colourTableSize(u8(pos + 9)));
                    copy(start, pos - start);
                }
                case 0x21 -> { // an extension
                    int label = u8(pos + 1);
                    pos = endOfSubBlocks(pos + 2);
                    boolean keep = switch (label) {
                        case 0xFF -> u8(start + 2) == 11 && GIF_APPS_KEPT.contains(text(start + 3, 11));
                        case 0xF9, 0x01 -> true; // frame timing, drawn text
                        default -> false;        // comments
                    };
                    if (keep) {
                        copy(start, pos - start);
                    }
                }
                default -> throw InvalidImageException.damaged(null);
            }
        }
    }

    private static int colourTableSize(int flags) {
        return (flags & 0x80) == 0 ? 0 : 3 << ((flags & 0x07) + 1);
    }

    private int endOfSubBlocks(int pos) {
        while (u8(pos) != 0) {
            pos += 1 + u8(pos);
        }
        return pos + 1;
    }

    // ---- WebP: "RIFF", length, "WEBP", then name, length, data -------------------------------------

    private byte[] webp() {
        int fileEnd = end(8, Integer.reverseBytes(i32(4)));
        copy(0, 12);
        int flagsAt = -1;
        int pos = 12;
        while (pos < fileEnd) {
            String name = name(pos);
            int end = end(pos + 8, Integer.reverseBytes(i32(pos + 4)));
            if (WEBP_KEPT.contains(name)) {
                if (name.equals("VP8X")) {
                    flagsAt = out.size() + 8;
                }
                copy(pos, end - pos);
                padToEven();
            } else if (name.equals("EXIF") && flagsAt >= 0) {
                int tiff = startsWith(pos + 8, EXIF_PREFIX) ? pos + 8 + EXIF_PREFIX.length : pos + 8;
                readOrientation(tiff, end);
                if (orientation != 1) {
                    byte[] exif = orientationOnlyExif();
                    write(ascii("EXIF"));
                    write(littleEndian(exif.length));
                    write(exif);
                    padToEven();
                }
            }
            pos = end + ((end - pos) & 1);
        }

        byte[] result = out.toByteArray();
        System.arraycopy(littleEndian(result.length - 8), 0, result, 4, 4);
        if (flagsAt >= 0) {
            result[flagsAt] &= ~0x04; // has XMP
            if (orientation == 1) {
                result[flagsAt] &= ~0x08; // has EXIF
            }
        }
        return result;
    }

    private void padToEven() {
        if (out.size() % 2 != 0) {
            out.write(0);
        }
    }

    // ---- EXIF --------------------------------------------------------------------------------------

    private static final int ORIENTATION_TAG = 0x0112;

    /** Finds the rotation in an EXIF block. Broken EXIF counts as "not rotated". */
    private void readOrientation(int from, int to) {
        if (startsWith(from, EXIF_PREFIX)) {
            from += EXIF_PREFIX.length;
        }
        try {
            ByteBuffer exif = ByteBuffer.wrap(Arrays.copyOfRange(in, from, to));
            exif.order(exif.get(0) == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
            exif.position(exif.getInt(4));
            int entries = Short.toUnsignedInt(exif.getShort());
            for (int i = 0; i < entries; i++) {
                int tag = Short.toUnsignedInt(exif.getShort());
                exif.position(exif.position() + 6); // type and count
                int value = Short.toUnsignedInt(exif.getShort());
                exif.position(exif.position() + 2);
                if (tag == ORIENTATION_TAG) {
                    orientation = value >= 1 && value <= 8 ? value : 1;
                    return;
                }
            }
        } catch (IllegalArgumentException | IndexOutOfBoundsException | BufferUnderflowException e) {
            orientation = 1;
        }
    }

    /** A complete EXIF block that says nothing except how the picture is rotated. */
    private byte[] orientationOnlyExif() {
        return ByteBuffer.allocate(26)
                .put(ascii("MM")).putShort((short) 42).putInt(8) // header; the entries start at byte 8
                .putShort((short) 1) // one entry:
                .putShort((short) ORIENTATION_TAG).putShort((short) 3).putInt(1)
                .putShort((short) orientation).putShort((short) 0)
                .putInt(0) // nothing after it
                .array();
    }

    // ---- bytes -------------------------------------------------------------------------------------

    private int u8(int pos) {
        return in[pos] & 0xFF;
    }

    private int u16(int pos) {
        return u8(pos) << 8 | u8(pos + 1);
    }

    private int i32(int pos) {
        return u16(pos) << 16 | u16(pos + 2);
    }

    /** Where a block ends. */
    private int end(int start, int length) {
        if (length < 0 || length > in.length - start) {
            throw InvalidImageException.damaged(null);
        }
        return start + length;
    }

    private String name(int pos) {
        return text(pos, 4);
    }

    private String text(int pos, int length) {
        return new String(in, pos, length, StandardCharsets.ISO_8859_1);
    }

    private boolean startsWith(int pos, byte[] prefix) {
        return pos + prefix.length <= in.length
                && Arrays.equals(in, pos, pos + prefix.length, prefix, 0, prefix.length);
    }

    private void copy(int pos, int length) {
        out.write(in, pos, length);
    }

    private void write(byte[] bytes) {
        out.write(bytes, 0, bytes.length);
    }

    private static byte[] littleEndian(int value) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        return ByteBuffer.allocate(a.length + b.length).put(a).put(b).array();
    }
}
