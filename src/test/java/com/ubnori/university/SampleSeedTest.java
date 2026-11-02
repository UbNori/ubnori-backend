package com.ubnori.university;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.sql.Connection;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개발용 임시 학교 시드 스크립트를 직접 실행해 확인한다. 테스트 DB에는 이 스크립트가 자동으로 적용되지 않으므로(운영과 같은 일반 마이그레이션만 적용) 여기서 테스트
 * 트랜잭션 안에서 실행하고, 끝나면 되돌린다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class SampleSeedTest {

    private static final String SEED = "db/seed-sample/R__sample_universities.sql";

    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;

    private void runSeed() {
        // 테스트 트랜잭션에 참여하는 연결로 실행해야 끝난 뒤 함께 되돌려진다.
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(connection, new ClassPathResource(SEED));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    @Test
    void 샘플_학교_세_곳과_마스코트가_들어간다() {
        assertThat(count("university")).isZero();

        runSeed();

        assertThat(count("university")).isEqualTo(3);
        assertThat(count("mascot")).isEqualTo(3);
        List<String> colors =
                jdbc.queryForList("SELECT primary_color FROM university", String.class);
        assertThat(colors).allSatisfy(c -> assertThat(c).matches("#[0-9A-F]{6}"));
        // 학교마다 활성 상태이고 마스코트 하나, 이미지 주소가 채워져 있다.
        Integer complete =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM university u JOIN mascot m ON m.university_id = u.id "
                                + "WHERE u.active = TRUE AND m.name <> '' AND m.image_url <> '' AND m.piece_sprite_url <> ''",
                        Integer.class);
        assertThat(complete).isEqualTo(3);
    }

    @Test
    void 여러_번_실행해도_같은_결과이고_실제_데이터는_건드리지_않는다() {
        jdbc.update(
                "INSERT INTO university (name, short_name, primary_color, active) VALUES ('실제대학교', '실제', '#000000', TRUE)");
        jdbc.update(
                "INSERT INTO mascot (university_id, name, image_url, piece_sprite_url) "
                        + "SELECT id, '실제마스코트', '/real.svg', '/real-piece.svg' FROM university WHERE name = '실제대학교'");

        runSeed();
        runSeed();
        runSeed();

        assertThat(count("university")).isEqualTo(4);
        assertThat(count("mascot")).isEqualTo(4);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM mascot WHERE name = '실제마스코트'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void 실행하면_이미_있던_샘플_학교의_값을_갱신한다() {
        runSeed();
        jdbc.update(
                "UPDATE university SET primary_color = '#FFFFFF', active = FALSE WHERE short_name = '한울'");

        runSeed();

        assertThat(
                        jdbc.queryForObject(
                                "SELECT CONCAT(primary_color, '/', active) FROM university WHERE short_name = '한울'",
                                String.class))
                .isEqualTo("#C1272D/1");
        assertThat(count("university")).isEqualTo(3);
    }
}
