package com.ubnori.university;

import com.ubnori.global.storage.StorageProperties;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * 폴더의 {@code <학교 이름>.png}를 저장소에 올리고 학교에 심볼 키를 적는다. 파일은 {@code tools/symbols}의 도구가 만든다.
 *
 * <p>몇 번을 실행해도 결과가 같다. 중간에 실패해도 그때까지 올린 학교는 남으므로 다시 실행하면 된다. 이름이 {@code .}이나 {@code _}로 시작하는 파일은
 * 무시한다.
 */
@Component
@RequiredArgsConstructor
public class SymbolImporter {

    private static final int SIDE = 256;
    private static final long MAX_BYTES = 512 * 1024;
    private static final byte[] PNG_SIGNATURE = {
        (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'
    };

    private final UniversityRepository universityRepository;
    private final S3Client s3;
    private final StorageProperties storage;

    /**
     * 가져오기 결과.
     *
     * @param updated 심볼이 새로 붙었거나 바뀐 학교 수
     * @param unchanged 이미 같은 심볼이던 학교 수
     * @param blocked 사용을 차단해 올리지 않은 학교 이름
     * @param unknown 파일 이름에 해당하는 학교가 없는 이름
     * @param rejected 256×256 PNG(512KB 이하)가 아니라 올리지 않은 파일 이름
     */
    public record Report(
            int updated,
            int unchanged,
            List<String> blocked,
            List<String> unknown,
            List<String> rejected) {}

    public Report importFrom(Path dir) {
        if (!Files.isDirectory(dir)) {
            throw new IllegalArgumentException("심볼 폴더가 없습니다: " + dir);
        }
        int updated = 0;
        int unchanged = 0;
        List<String> blocked = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        for (Path file : filesIn(dir)) {
            String fileName = file.getFileName().toString();
            byte[] image = symbolBytes(file).orElse(null);
            if (image == null) {
                rejected.add(fileName);
                continue;
            }
            University university =
                    universityRepository.findByName(schoolNameOf(fileName)).orElse(null);
            if (university == null) {
                unknown.add(schoolNameOf(fileName));
                continue;
            }
            if (university.isSymbolBlocked()) {
                blocked.add(university.getName());
                continue;
            }
            String key = "symbols/" + sha256(image) + ".png";
            // 키가 같아도 올린다. 저장소가 비워졌거나 새로 만든 환경이면 파일만 없을 수 있다.
            s3.putObject(
                    r -> r.bucket(storage.bucket()).key(key).contentType("image/png"),
                    RequestBody.fromBytes(image));
            if (Objects.equals(university.getSymbolKey(), key)) {
                unchanged++;
                continue;
            }
            university.changeSymbol(key);
            universityRepository.save(university);
            updated++;
        }
        return new Report(
                updated,
                unchanged,
                List.copyOf(blocked),
                List.copyOf(unknown),
                List.copyOf(rejected));
    }

    /** 확장자를 떼고 자모를 합친다(NFC). macOS에서 만든 파일 이름은 자모가 풀려 있을 수 있다. */
    static String schoolNameOf(String fileName) {
        String base = fileName.substring(0, fileName.lastIndexOf('.'));
        return Normalizer.normalize(base, Normalizer.Form.NFC);
    }

    private static List<Path> filesIn(Path dir) {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile)
                    .filter(
                            f -> {
                                String name = f.getFileName().toString();
                                return !name.startsWith(".") && !name.startsWith("_");
                            })
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 올릴 수 있는 심볼이면 그 내용. */
    private static Optional<byte[]> symbolBytes(Path file) {
        if (!file.getFileName().toString().toLowerCase().endsWith(".png")) {
            return Optional.empty();
        }
        try {
            if (Files.size(file) > MAX_BYTES) {
                return Optional.empty();
            }
            byte[] bytes = Files.readAllBytes(file);
            return isSymbolPng(bytes) ? Optional.of(bytes) : Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean isSymbolPng(byte[] bytes) {
        if (bytes.length < PNG_SIGNATURE.length
                || !Arrays.equals(
                        bytes, 0, PNG_SIGNATURE.length, PNG_SIGNATURE, 0, PNG_SIGNATURE.length)) {
            return false;
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            return image != null && image.getWidth() == SIDE && image.getHeight() == SIDE;
        } catch (IOException e) {
            return false; // 서명만 PNG이고 깨진 파일
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
