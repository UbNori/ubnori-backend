package com.ubnori.university;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.global.storage.StorageProperties;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/** 폴더의 심볼을 저장소에 올리고 학교에 키를 적는 것을 실제 MySQL·S3Mock으로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SymbolImporterTest {

    @Autowired SymbolImporter importer;
    @Autowired UniversityRepository universities;
    @Autowired S3Client s3;
    @Autowired StorageProperties storage;
    @Autowired JdbcTemplate jdbc;

    @TempDir Path dir;

    private final List<University> created = new ArrayList<>();
    private final List<String> keys = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        keys.forEach(k -> s3.deleteObject(r -> r.bucket(storage.bucket()).key(k)));
        universities.deleteAll(created);
    }

    private University school(String name) {
        University saved =
                universities.save(
                        University.builder()
                                .name(name)
                                .shortName("올림")
                                .primaryColor("#111111")
                                .active(true)
                                .build());
        created.add(saved);
        return saved;
    }

    /** 실행할 때마다 다른 점 하나를 찍어, 테스트마다 내용(=키)이 다르게 한다. */
    private static byte[] png(int size) throws IOException {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, ThreadLocalRandom.current().nextInt() | 0xFF000000);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    /** 추출 도구가 만드는 모양: 256색 팔레트에 투명색이 있는 256×256 PNG. */
    private static byte[] palettePng() throws IOException {
        byte[] red = {0, (byte) ThreadLocalRandom.current().nextInt()};
        byte[] green = {0, 0};
        byte[] blue = {0, 0};
        byte[] alpha = {0, (byte) 255};
        IndexColorModel colors = new IndexColorModel(8, 2, red, green, blue, alpha);
        BufferedImage image = new BufferedImage(256, 256, BufferedImage.TYPE_BYTE_INDEXED, colors);
        image.getRaster().setSample(128, 128, 0, 1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private byte[] put(String fileName, byte[] bytes) throws IOException {
        Files.write(dir.resolve(fileName), bytes);
        return bytes;
    }

    private String keyOf(byte[] bytes) throws NoSuchAlgorithmException {
        String key =
                "symbols/"
                        + HexFormat.of()
                                .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                        + ".png";
        keys.add(key);
        return key;
    }

    private String symbolKey(University university) {
        return universities.findById(university.getId()).orElseThrow().getSymbolKey();
    }

    private byte[] stored(String key) {
        return s3.getObjectAsBytes(r -> r.bucket(storage.bucket()).key(key)).asByteArray();
    }

    @Test
    void 파일_이름의_학교에_올리고_키를_기록한다() throws Exception {
        University university = school("올림대학교");
        byte[] image = put("올림대학교.png", png(256));

        SymbolImporter.Report report = importer.importFrom(dir);

        assertThat(report.updated()).isEqualTo(1);
        assertThat(report.unchanged()).isZero();
        assertThat(report.unknown()).isEmpty();
        assertThat(report.rejected()).isEmpty();
        assertThat(symbolKey(university)).isEqualTo(keyOf(image));
        assertThat(stored(keyOf(image))).isEqualTo(image);
    }

    @Test
    void 투명색이_있는_256색_PNG도_올린다() throws Exception {
        University university = school("팔레트대학교");
        byte[] image = put("팔레트대학교.png", palettePng());

        SymbolImporter.Report report = importer.importFrom(dir);

        assertThat(report.updated()).isEqualTo(1);
        assertThat(report.rejected()).isEmpty();
        assertThat(symbolKey(university)).isEqualTo(keyOf(image));
        assertThat(stored(keyOf(image))).isEqualTo(image);
    }

    @Test
    void 두_번_실행하면_바뀌지_않고_사라진_파일은_다시_올린다() throws Exception {
        University university = school("두번대학교");
        byte[] image = put("두번대학교.png", png(256));
        importer.importFrom(dir);
        s3.deleteObject(r -> r.bucket(storage.bucket()).key(symbolKey(university)));

        SymbolImporter.Report second = importer.importFrom(dir);

        assertThat(second.updated()).isZero();
        assertThat(second.unchanged()).isEqualTo(1);
        assertThat(stored(keyOf(image))).isEqualTo(image);
    }

    @Test
    void 파일이_바뀌면_새_키가_된다() throws Exception {
        University university = school("변경대학교");
        byte[] first = put("변경대학교.png", png(256));
        importer.importFrom(dir);
        String before = symbolKey(university);
        byte[] second = put("변경대학교.png", png(256));

        SymbolImporter.Report report = importer.importFrom(dir);

        assertThat(report.updated()).isEqualTo(1);
        assertThat(symbolKey(university)).isEqualTo(keyOf(second)).isNotEqualTo(before);
        keyOf(first);
    }

    @Test
    void 자모가_풀린_파일_이름도_짝지어진다() throws Exception {
        University university = school("자모대학교");
        String decomposed = Normalizer.normalize("자모대학교", Normalizer.Form.NFD);
        byte[] image = put(decomposed + ".png", png(256));

        assertThat(importer.importFrom(dir).updated()).isEqualTo(1);
        assertThat(symbolKey(university)).isEqualTo(keyOf(image));
    }

    /** macOS의 Java는 파일 이름을 읽을 때 스스로 합치므로, 변환 자체는 글자로도 확인한다. */
    @Test
    void 파일_이름에서_학교_이름을_합친_글자로_읽는다() {
        String decomposed = Normalizer.normalize("자모대학교.PNG", Normalizer.Form.NFD);

        assertThat(SymbolImporter.schoolNameOf(decomposed)).isEqualTo("자모대학교");
    }

    @Test
    void 없는_학교_이름은_unknown에_남는다() throws Exception {
        put("어디에도없는대학교.png", png(256));

        SymbolImporter.Report report = importer.importFrom(dir);

        assertThat(report.updated()).isZero();
        assertThat(report.unknown()).containsExactly("어디에도없는대학교");
    }

    @Test
    void 숨김_파일과_밑줄_파일은_무시하고_맞지_않는_파일은_거절하며_나머지는_올린다() throws Exception {
        University university = school("정상대학교");
        school("글자대학교");
        school("작은대학교");
        school("큰대학교");
        byte[] image = put("정상대학교.png", png(256));
        put(".DS_Store", new byte[] {1});
        put("_check.png", png(256));
        put("글자대학교.png", "그림이 아니다".getBytes());
        put("작은대학교.png", png(100));
        // 그림은 멀쩡하고 파일만 512KB를 넘는다(끝에 덧붙인 바이트는 해석되지 않는다).
        put("큰대학교.png", Arrays.copyOf(png(256), 512 * 1024 + 1));
        put("메모.txt", new byte[] {1});

        SymbolImporter.Report report = importer.importFrom(dir);

        assertThat(report.updated()).isEqualTo(1);
        assertThat(report.unknown()).isEmpty();
        assertThat(report.rejected())
                .containsExactlyInAnyOrder("글자대학교.png", "작은대학교.png", "큰대학교.png", "메모.txt");
        assertThat(symbolKey(university)).isEqualTo(keyOf(image));
    }

    /** 예전에 꺼낸 폴더를 다시 가져와도, 사용 중단을 요청한 학교의 심볼은 되살아나지 않는다. */
    @Test
    void 차단한_학교는_올리지_않고_blocked에_남는다() throws Exception {
        University university = school("중단대학교");
        byte[] first = put("중단대학교.png", png(256));
        importer.importFrom(dir);
        jdbc.update("UPDATE university SET symbol_blocked = TRUE WHERE name = '중단대학교'");
        byte[] second = put("중단대학교.png", png(256));

        SymbolImporter.Report report = importer.importFrom(dir);

        assertThat(report.blocked()).containsExactly("중단대학교");
        assertThat(report.updated()).isZero();
        assertThat(report.unchanged()).isZero();
        assertThat(symbolKey(university)).isEqualTo(keyOf(first));
        assertThatThrownBy(() -> stored(keyOf(second))).isInstanceOf(NoSuchKeyException.class);
        assertThat(universities.findById(university.getId()).orElseThrow().symbolUrl()).isNull();
    }

    @Test
    void 폴더가_없으면_예외() {
        assertThatThrownBy(() -> importer.importFrom(dir.resolve("없는폴더")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
