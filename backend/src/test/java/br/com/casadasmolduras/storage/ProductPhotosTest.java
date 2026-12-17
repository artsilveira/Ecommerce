package br.com.casadasmolduras.storage;

import static org.junit.jupiter.api.Assertions.*;

import br.com.casadasmolduras.exception.ApiException;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProductPhotosTest {
    @TempDir
    Path root;

    static byte[] image(String format, int width, int height) throws Exception {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        graphics.setColor(new Color(120, 80, 40));
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        var output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, output));
        return output.toByteArray();
    }

    @Test
    void storesAReencodedJpegUnderARandomName() throws Exception {
        var photos = ProductPhotos.fromEnvironment(Map.of("UPLOAD_DIR", root.toString())::get);
        String url = photos.store(image("jpg", 800, 600));
        assertTrue(url.matches("/uploads/products/[0-9a-f-]{36}\\.jpg"), url);
        Path file =
                photos.find(url.substring(ProductPhotos.URL_PREFIX.length())).orElseThrow();
        assertEquals(root.resolve("products").toAbsolutePath(), file.getParent());
        var stored = ImageIO.read(new ByteArrayInputStream(Files.readAllBytes(file)));
        assertEquals(800, stored.getWidth());
        assertEquals(600, stored.getHeight());
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void refusesWhatIsNotAJpegOfAReasonableSize() throws Exception {
        var photos = new ProductPhotos(root);
        for (byte[] bytes : new byte[][] {
            image("png", 800, 600), "não é foto".getBytes(), new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0, 1}
        }) {
            var error = assertThrows(ApiException.class, () -> photos.store(bytes));
            assertEquals("INVALID_PHOTO", error.code());
        }
        assertEquals(
                "INVALID_PHOTO_SIZE",
                assertThrows(ApiException.class, () -> photos.store(image("jpg", 150, 600)))
                        .code());
        assertEquals(
                "INVALID_PHOTO_SIZE",
                assertThrows(ApiException.class, () -> photos.store(image("jpg", 2500, 600)))
                        .code());
        assertFalse(Files.exists(root) && Files.list(root).findAny().isPresent());
    }

    @Test
    void findOnlyAcceptsGeneratedNames() throws Exception {
        var photos = new ProductPhotos(root);
        Files.createDirectories(root);
        Files.writeString(root.resolve("segredo.txt"), "x");
        for (String name : new String[] {
            null, "segredo.txt", "../segredo.txt", "00000000-0000-0000-0000-000000000000.jpg", "a/b.jpg"
        }) assertTrue(photos.find(name).isEmpty(), String.valueOf(name));
    }

    @Test
    void removesOnlyOldFilesThatNoProductUses() throws Exception {
        var photos = new ProductPhotos(root);
        String used = photos.store(image("jpg", 400, 300));
        String unused = photos.store(image("jpg", 400, 300));
        String recent = photos.store(image("jpg", 400, 300));
        Path folder = root.toAbsolutePath();
        Path leftover = Files.writeString(folder.resolve("envio-123.tmp"), "x");
        Path other = Files.writeString(folder.resolve("leia-me.txt"), "x");
        var old = FileTime.from(Instant.now().minus(Duration.ofDays(2)));
        for (String url : new String[] {used, unused})
            Files.setLastModifiedTime(folder.resolve(url.substring(ProductPhotos.URL_PREFIX.length())), old);
        Files.setLastModifiedTime(leftover, old);
        Files.setLastModifiedTime(other, old);
        assertEquals(2, photos.removeUnused(Set.of(used), Duration.ofDays(1)));
        assertTrue(
                photos.find(used.substring(ProductPhotos.URL_PREFIX.length())).isPresent());
        assertTrue(
                photos.find(unused.substring(ProductPhotos.URL_PREFIX.length())).isEmpty());
        assertTrue(
                photos.find(recent.substring(ProductPhotos.URL_PREFIX.length())).isPresent());
        assertFalse(Files.exists(leftover));
        assertTrue(Files.exists(other));
    }

    @Test
    void cleaningAMissingFolderRemovesNothing() throws Exception {
        assertEquals(0, new ProductPhotos(root.resolve("nada")).removeUnused(Set.of(), Duration.ZERO));
    }
}
