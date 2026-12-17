package br.com.casadasmolduras.storage;

import br.com.casadasmolduras.exception.ApiException;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

public class ProductPhotos {
    public static final int MAX_BYTES = 900 * 1024;
    public static final int MIN_SIDE = 200;
    public static final int MAX_SIDE = 2400;
    public static final String URL_PREFIX = "/uploads/products/";
    private static final Pattern NAME =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg");
    private final Path directory;

    public ProductPhotos(Path directory) {
        this.directory = directory.toAbsolutePath().normalize();
    }

    public static ProductPhotos fromEnvironment() {
        return fromEnvironment(System::getenv);
    }

    static ProductPhotos fromEnvironment(Function<String, String> environment) {
        String value = environment.apply("UPLOAD_DIR");
        Path root = Path.of(value == null || value.isBlank() ? "uploads" : value.strip());
        return new ProductPhotos(root.resolve("products"));
    }

    public String store(byte[] jpeg) throws IOException {
        BufferedImage image = decode(jpeg);
        Files.createDirectories(directory);
        String name = UUID.randomUUID() + ".jpg";
        Path temporary = Files.createTempFile(directory, "envio-", ".tmp");
        try {
            try (OutputStream output = Files.newOutputStream(temporary)) {
                encode(image, output);
            }
            Files.move(temporary, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
        return URL_PREFIX + name;
    }

    public Optional<Path> find(String name) {
        if (name == null || !NAME.matcher(name).matches()) return Optional.empty();
        Path file = directory.resolve(name);
        return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
    }

    public int removeUnused(Collection<String> urlsInUse, Duration age) throws IOException {
        if (!Files.isDirectory(directory)) return 0;
        Instant limit = Instant.now().minus(age);
        int removed = 0;
        try (var files = Files.list(directory)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                boolean stale = Files.getLastModifiedTime(file).toInstant().isBefore(limit);
                if (!stale || urlsInUse.contains(URL_PREFIX + name)) continue;
                if (NAME.matcher(name).matches() || name.startsWith("envio-")) {
                    if (Files.deleteIfExists(file)) removed++;
                }
            }
        }
        return removed;
    }

    static BufferedImage decode(byte[] bytes) throws IOException {
        if (bytes.length < 3 || (bytes[0] & 0xff) != 0xff || (bytes[1] & 0xff) != 0xd8 || (bytes[2] & 0xff) != 0xff)
            throw invalid();
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalid();
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (Math.min(width, height) < MIN_SIDE || Math.max(width, height) > MAX_SIDE)
                    throw new ApiException(
                            400,
                            "INVALID_PHOTO_SIZE",
                            "A foto precisa ter entre " + MIN_SIDE + " e " + MAX_SIDE + " pixels de cada lado.");
                BufferedImage source = reader.read(0);
                BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                Graphics2D graphics = image.createGraphics();
                try {
                    graphics.setColor(Color.WHITE);
                    graphics.fillRect(0, 0, width, height);
                    graphics.drawImage(source, 0, 0, null);
                } finally {
                    graphics.dispose();
                }
                return image;
            } catch (IOException | RuntimeException exception) {
                if (exception instanceof ApiException api) throw api;
                throw invalid();
            } finally {
                reader.dispose();
            }
        }
    }

    private static void encode(BufferedImage image, OutputStream output) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(output)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.88f);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    private static ApiException invalid() {
        return new ApiException(400, "INVALID_PHOTO", "Não foi possível ler a foto. Envie uma imagem JPG.");
    }
}
