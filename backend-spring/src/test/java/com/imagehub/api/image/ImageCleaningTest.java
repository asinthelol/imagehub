package com.imagehub.api.image;

import static com.imagehub.api.image.TestImages.*;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.Random;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.imagehub.api.image.ImageInspector.Size;
import com.imagehub.api.image.MetadataStripper.Stripped;

/** Every hidden thing planted in these images contains the word SECRET. */
class ImageCleaningTest {

    private static final ByteOrder BIG = ByteOrder.BIG_ENDIAN;
    private static final ByteOrder LITTLE = ByteOrder.LITTLE_ENDIAN;

    // ---- JPEG ----

    @Test
    void jpegMetadataIsRemovedAndThePictureIsUntouched() throws Exception {
        byte[] clean = image("jpg", 160, 80);
        byte[] dirty = join(insert(clean, 2,
                        jpegSegment(0xE1, join(bytes("Exif\0\0"), exif(1, "SECRET camera", BIG))),
                        jpegSegment(0xE1, bytes("http://ns.adobe.com/xap/1.0/\0SECRET xmp")),
                        jpegSegment(0xE2, bytes("MPF\0SECRET index of extra pictures")),
                        jpegSegment(0xED, bytes("Photoshop 3.0\0SECRET iptc")),
                        jpegSegment(0xFE, bytes("SECRET comment"))),
                bytes("SECRET after the end"));

        Stripped result = strip(ImageType.JPEG, dirty);

        assertArrayEquals(clean, result.bytes());
        assertEquals(1, result.orientation());
    }

    @Test
    void jpegRotationSurvivesWithoutTheRestOfTheExif() throws Exception {
        for (ByteOrder order : new ByteOrder[] {BIG, LITTLE}) {
            byte[] dirty = insert(image("jpg", 160, 80), 2,
                    jpegSegment(0xE1, join(bytes("Exif\0\0"), exif(6, "SECRET camera", order))));

            Stripped result = strip(ImageType.JPEG, dirty);

            assertEquals(6, result.orientation());
            assertTrue(result.sideways());
            assertEquals(6, strip(ImageType.JPEG, result.bytes()).orientation(), "must still be readable afterwards");
            assertArrayEquals(pixels(dirty), pixels(result.bytes()));
        }
    }

    @Test
    void jpegColourProfileIsKept() {
        byte[] profile = jpegSegment(0xE2, bytes("ICC_PROFILE\0\1\1colours"));

        Stripped result = strip(ImageType.JPEG, insert(image("jpg", 16, 16), 2, profile));

        assertTrue(text(result.bytes()).contains("ICC_PROFILE\0\1\1colours"));
    }

    @Test
    void progressiveJpegsWithSeveralScansAreCopiedWhole() throws Exception {
        var writer = ImageIO.getImageWritersByFormatName("jpg").next();
        var out = new ByteArrayOutputStream();
        try (var stream = ImageIO.createImageOutputStream(out)) {
            var param = writer.getDefaultWriteParam();
            param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
            writer.setOutput(stream);
            writer.write(null, new IIOImage(new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB), null, null), param);
        }
        writer.dispose();

        assertArrayEquals(out.toByteArray(), strip(ImageType.JPEG, out.toByteArray()).bytes());
    }

    @Test
    void brokenExifIsRemovedWithoutRejectingThePicture() {
        byte[] clean = image("jpg", 16, 16);
        byte[] dirty = insert(clean, 2, jpegSegment(0xE1, bytes("Exif\0\0MM\0*\177\177\177\177")));

        assertArrayEquals(clean, strip(ImageType.JPEG, dirty).bytes());
    }

    // ---- PNG ----

    @Test
    void pngMetadataIsRemovedAndThePictureIsUntouched() {
        byte[] clean = image("png", 160, 80);
        byte[] dirty = join(insert(clean, 33, // just after the header chunk
                        pngChunk("tEXt", bytes("Author\0SECRET")),
                        pngChunk("iTXt", bytes("XML:com.adobe.xmp\0\0\0\0\0SECRET")),
                        pngChunk("eXIf", exif(1, "SECRET camera", BIG)),
                        pngChunk("prVt", bytes("SECRET unknown chunk"))),
                bytes("SECRET after the end"));

        assertArrayEquals(clean, strip(ImageType.PNG, dirty).bytes());
    }

    @Test
    void pngRotationSurvives() throws Exception {
        byte[] dirty = insert(image("png", 160, 80), 33, pngChunk("eXIf", exif(8, "SECRET camera", LITTLE)));

        Stripped result = strip(ImageType.PNG, dirty);

        assertEquals(8, strip(ImageType.PNG, result.bytes()).orientation());
        assertArrayEquals(pixels(dirty), pixels(result.bytes()));
    }

    // ---- GIF ----

    @Test
    void gifCommentsAreRemovedButTheAnimationKeepsLooping() {
        byte[] gif = image("gif", 160, 80);
        int firstBlock = 13 + (3 << ((gif[10] & 7) + 1));
        byte[] loop = join(new byte[] {0x21, (byte) 0xFF, 11}, bytes("NETSCAPE2.0"), new byte[] {3, 1, 0, 0, 0});
        byte[] comment = join(new byte[] {0x21, (byte) 0xFE, 6}, bytes("SECRET"), new byte[1]);
        byte[] xmp = join(new byte[] {0x21, (byte) 0xFF, 11}, bytes("XMP DataXMP"), new byte[] {6}, bytes("SECRET"), new byte[1]);

        Stripped result = strip(ImageType.GIF, join(insert(gif, firstBlock, comment, loop, xmp), bytes("SECRET")));

        assertArrayEquals(insert(gif, firstBlock, loop), result.bytes());
    }

    @Test
    void bothGifVersionsAreRecognised() {
        assertEquals(Optional.of(ImageType.GIF), ImageType.detect(bytes("GIF87a")));
        assertEquals(Optional.of(ImageType.GIF), ImageType.detect(bytes("GIF89a")));
        assertEquals(Optional.empty(), ImageType.detect(bytes("GIF88a")));
    }

    // ---- WebP ----

    @Test
    void webpMetadataIsRemovedAndThePictureIsUntouched() throws Exception {
        byte[] picture = webpPicture(160, 80);
        byte[] dirty = join(webpFile(webpFeatures(0x0C, 160, 80), picture,
                        webpChunk("EXIF", exif(1, "SECRET camera", LITTLE)),
                        webpChunk("XMP ", bytes("SECRET xmp"))),
                bytes("SECRET after the end"));

        Stripped result = strip(ImageType.WEBP, dirty);

        assertArrayEquals(webpFile(webpFeatures(0, 160, 80), picture), result.bytes());
        assertEquals(new Size(160, 80), ImageInspector.inspect(ImageType.WEBP, result.bytes()));
    }

    @Test
    void webpRotationSurvives() {
        byte[] dirty = webpFile(webpFeatures(0x08, 160, 80), webpPicture(160, 80),
                webpChunk("EXIF", exif(6, "SECRET camera", LITTLE)));

        Stripped result = strip(ImageType.WEBP, dirty);

        assertEquals(6, strip(ImageType.WEBP, result.bytes()).orientation());
        assertEquals(0x08, result.bytes()[20], "the header must still say there is EXIF");
        assertEquals(new Size(160, 80), ImageInspector.inspect(ImageType.WEBP, result.bytes()));
    }

    @Test
    void animatedWebpIsAcceptedAndKeptWhole() {
        byte[] animation = webpFile(webpFeatures(0x02, 160, 80), webpChunk("ANIM", new byte[6]),
                webpFrame(160, 80), webpFrame(100, 60));

        assertArrayEquals(animation, strip(ImageType.WEBP, animation).bytes());
        assertEquals(new Size(160, 80), ImageInspector.inspect(ImageType.WEBP, animation));
    }

    @Test
    void animatedWebpWithABrokenFrameIsRejected() {
        byte[] animation = webpFile(webpFeatures(0x02, 160, 80), webpChunk("ANIM", new byte[6]),
                webpChunk("ANMF", join(new byte[16], webpChunk("VP8 ", bytes("this is not a picture")))));

        assertThrows(InvalidImageException.class, () -> ImageInspector.inspect(ImageType.WEBP, animation));
    }

    // ---- all formats ----

    @ParameterizedTest
    @EnumSource(ImageType.class)
    void ordinaryImagesPassThroughUnchangedAndAreMeasured(ImageType type) {
        byte[] file = image(type.extension().substring(1), 161, 83);

        assertArrayEquals(file, strip(type, file).bytes());
        assertEquals(new Size(161, 83), ImageInspector.inspect(type, file));
    }

    @ParameterizedTest
    @EnumSource(ImageType.class)
    void aCutOffFileIsRejected(ImageType type) {
        byte[] file = image(type.extension().substring(1), 160, 80);

        assertThrows(InvalidImageException.class,
                () -> MetadataStripper.strip(type, Arrays.copyOf(file, file.length / 2)));
    }

    // Whatever is in the file, the only acceptable outcomes are success and InvalidImageException.
    @ParameterizedTest
    @EnumSource(ImageType.class)
    void randomDamageNeverCausesACrashOrAnEndlessLoop(ImageType type) {
        byte[] file = image(type.extension().substring(1), 64, 48);
        var random = new Random(1);
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            for (int i = 0; i < 3000; i++) {
                byte[] damaged = file.clone();
                for (int n = random.nextInt(6); n >= 0; n--) {
                    damaged[12 + random.nextInt(Math.min(damaged.length - 12, 400))] = (byte) random.nextInt(256);
                }
                try {
                    ImageInspector.inspect(type, MetadataStripper.strip(type, damaged).bytes());
                } catch (InvalidImageException expected) {
                    // fine
                }
            }
        });
    }

    @Test
    void aTinyFileClaimingToBeGiganticIsRejectedBeforeDecoding() {
        byte[] header = ByteBuffer.allocate(13).putInt(60_000).putInt(60_000).put(new byte[] {8, 2, 0, 0, 0}).array();
        byte[] png = image("png", 16, 16);
        byte[] bomb = join(Arrays.copyOf(png, 8), pngChunk("IHDR", header), Arrays.copyOfRange(png, 33, png.length));

        var e = assertThrows(InvalidImageException.class, () -> ImageInspector.inspect(ImageType.PNG, bomb));
        assertEquals("That image is too large. The limit is 50 megapixels.", e.getMessage());
    }

    private static Stripped strip(ImageType type, byte[] file) {
        Stripped result = MetadataStripper.strip(type, file);
        assertFalse(text(result.bytes()).contains("SECRET"));
        return result;
    }

    private static String text(byte[] file) {
        return new String(file, StandardCharsets.ISO_8859_1);
    }
}
