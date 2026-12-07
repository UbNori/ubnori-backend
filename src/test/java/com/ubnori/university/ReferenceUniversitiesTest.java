package com.ubnori.university;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.annotation.Transactional;

/**
 * 참여 학교 등록 마이그레이션(db/reference)을 직접 실행해 확인한다. 테스트 DB에는 자동으로 적용되지 않으므로(학교 표가 비어 있다고 가정하는 테스트가 있다)
 * 테스트 트랜잭션 안에서 실행하고, 끝나면 되돌린다.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class ReferenceUniversitiesTest {

    private static final String SCRIPT = "db/reference/V7__register_universities.sql";

    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;

    private void register() {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        ScriptUtils.executeSqlScript(
                connection,
                new EncodedResource(new ClassPathResource(SCRIPT), StandardCharsets.UTF_8));
    }

    private List<String> column(String sql) {
        return jdbc.queryForList(sql, String.class);
    }

    private static double contrastWithWhite(String color) {
        double[] linear = new double[3];
        for (int i = 0; i < 3; i++) {
            double c = Integer.parseInt(color.substring(1 + i * 2, 3 + i * 2), 16) / 255.0;
            linear[i] = c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
        }
        return 1.05 / (0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2] + 0.05);
    }

    @Test
    void 학교_139곳이_활성으로_들어간다() {
        register();

        List<String> names = column("SELECT name FROM university WHERE active = TRUE");
        assertThat(names).hasSize(139).doesNotHaveDuplicates();
        assertThat(names)
                .contains("서울대학교", "국립경국대학교", "이화여자대학교", "인제대학교", "국립공주대학교")
                .doesNotContain("강릉원주대학교", "안동대학교", "이회여자대학교", "인재대학교", "공주대학교");
        assertThat(column("SELECT short_name FROM university"))
                .allSatisfy(s -> assertThat(s).hasSizeBetween(2, 30));
        assertThat(column("SELECT primary_color FROM university"))
                .allSatisfy(
                        c -> {
                            assertThat(c).matches("#[0-9A-F]{6}");
                            assertThat(contrastWithWhite(c)).isGreaterThanOrEqualTo(4.5);
                        });
    }

    @Test
    void 같은_이름의_학교가_이미_있으면_그대로_둔다() {
        jdbc.update(
                "INSERT INTO university (name, short_name, primary_color, active) "
                        + "VALUES ('서울대학교', '먼저', '#000000', FALSE)");

        register();

        assertThat(
                        column(
                                "SELECT CONCAT(short_name, '/', primary_color, '/', active) FROM university "
                                        + "WHERE name = '서울대학교'"))
                .containsExactly("먼저/#000000/0");
        assertThat(column("SELECT name FROM university")).hasSize(139);
    }

    /** 이 위치를 빼먹으면 서버에는 학교가 하나도 등록되지 않는다. */
    @Test
    void 모든_실행_설정이_등록_마이그레이션을_읽는다() throws IOException {
        for (String file :
                List.of("application.yml", "application-local.yml", "application-dev.yml")) {
            String yaml =
                    new FileSystemResource("src/main/resources/" + file)
                            .getContentAsString(StandardCharsets.UTF_8);

            assertThat(yaml.lines().filter(l -> l.strip().startsWith("locations:")))
                    .as(file)
                    .singleElement()
                    .asString()
                    .contains("classpath:db/migration", "classpath:db/reference");
        }
    }
}
