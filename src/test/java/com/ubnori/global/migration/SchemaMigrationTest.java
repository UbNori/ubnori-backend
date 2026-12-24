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
    void 마이그레이션이_적용되고_핵심_테이블이_만들어진다() {
        List<String> tables =
                jdbc.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()",
                        String.class);

        assertThat(tables)
                .containsExactlyInAnyOrder(
                        "university",
                        "mascot",
                        "users",
                        "social_account",
                        "verification_request",
                        "verification_document",
                        "admin_audit_log",
                        "admin_totp",
                        "user_consent",
                        "game",
                        "game_player",
                        "game_move",
                        "season",
                        "university_score",
                        "report",
                        "flyway_schema_history");

        List<String> applied =
                jdbc.queryForList(
                        "SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank",
                        String.class);
        assertThat(applied)
                .containsExactly("1", "2", "3", "4", "5", "6", "8", "9", "10", "11", "12");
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
