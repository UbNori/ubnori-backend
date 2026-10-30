package com.ubnori.global.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SchemaMigrationTest {

    @Autowired JdbcTemplate jdbc;

    @Test
    void V1_마이그레이션이_적용되고_핵심_테이블이_만들어진다() {
        List<String> tables =
                jdbc.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()",
                        String.class);

        assertThat(tables)
                .containsExactlyInAnyOrder(
                        "university", "mascot", "users", "social_account", "flyway_schema_history");

        Integer applied =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = 1",
                        Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void 테이블은_utf8mb4로_만들어진다() {
        List<String> collations =
                jdbc.queryForList(
                        "SELECT table_collation FROM information_schema.tables "
                                + "WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'",
                        String.class);

        assertThat(collations).isNotEmpty().allSatisfy(c -> assertThat(c).startsWith("utf8mb4"));
    }
}
