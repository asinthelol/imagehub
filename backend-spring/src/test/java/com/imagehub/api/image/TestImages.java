package com.imagehub.api.image;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

/** Real images, and the building blocks to hide things in them. */
final class TestImages {

    private TestImages() {}

    static byte[] image(String format, int width, int height) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, (x * 5 % 256) << 16 | (y * 3 % 256) << 8 | (x + y) % 256);
            }
        }
        var out = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(image, format, out)) {
                throw new IllegalStateException("No writer for " + format);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    static int[] pixels(byte[] file) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(file));
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** EXIF with a rotation and a camera name. */
    static byte[] exif(int orientation, String camera, ByteOrder order) {
        byte[] name = bytes(camera + "\0");
        return ByteBuffer.allocate(38 + name.length).order(order)
                .put(bytes(order == ByteOrder.BIG_ENDIAN ? "MM" : "II")).putShort((short) 42).putInt(8)
                .putShort((short) 2)
                .putShort((short) 0x0110).putShort((short) 2).putInt(name.length).putInt(38) // camera model
                .putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0)
                .putInt(0)
                .put(name).array();
    }

    static byte[] jpegSegment(int marker, byte[] data) {
        return ByteBuffer.allocate(4 + data.length)
                .put((byte) 0xFF).put((byte) marker).putShort((short) (data.length + 2)).put(data).array();
    }

    static byte[] pngChunk(String name, byte[] data) {
        byte[] body = join(bytes(name), data);
        var checksum = new CRC32();
        checksum.update(body);
        return ByteBuffer.allocate(8 + body.length).putInt(data.length).put(body).putInt((int) checksum.getValue()).array();
    }

    static byte[] webpChunk(String name, byte[] data) {
        return ByteBuffer.allocate(8 + data.length + data.length % 2).order(ByteOrder.LITTLE_ENDIAN)
                .put(bytes(name)).putInt(data.length).put(data).array();
    }

    static byte[] webpFile(byte[]... chunks) {
        return webpChunk("RIFF", join(bytes("WEBP"), join(chunks)));
    }

    /** Feature flags and the canvas size. */
    static byte[] webpFeatures(int flags, int width, int height) {
        return webpChunk("VP8X", join(new byte[] {(byte) flags, 0, 0, 0}, int24(width - 1), int24(height - 1)));
    }

    /** A WebP without its 12-byte file header. */
    static byte[] webpPicture(int width, int height) {
        byte[] file = image("webp", width, height);
        return Arrays.copyOfRange(file, 12, file.length);
    }

    static byte[] webpFrame(int width, int height) {
        return webpChunk("ANMF", join(int24(0), int24(0), int24(width - 1), int24(height - 1),
                int24(100), new byte[1], webpPicture(width, height)));
    }

    static byte[] insert(byte[] file, int at, byte[]... extra) {
        return join(Arrays.copyOf(file, at), join(extra), Arrays.copyOfRange(file, at, file.length));
    }

    static byte[] join(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] int24(int value) {
        return new byte[] {(byte) value, (byte) (value >> 8), (byte) (value >> 16)};
    }
}
