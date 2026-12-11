package com.ubnori.game.record;

import com.ubnori.game.state.FinishedGames;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** 게임 기록 테스트가 쓰는 학교·회원을 만들고, 끝나면 기록까지 지운다(외래 키 때문에 기록을 먼저 지운다). */
final class RecordFixtures {

    private final UniversityRepository universities;
    private final UserRepository users;
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> universityIds = new ArrayList<>();

    RecordFixtures(
            UniversityRepository universities,
            UserRepository users,
            JdbcTemplate jdbc,
            StringRedisTemplate redis) {
        this.universities = universities;
        this.users = users;
        this.jdbc = jdbc;
        this.redis = redis;
    }

    University school(String name) {
        University university =
                universities.save(
                        University.builder()
                                .name(name + UUID.randomUUID().toString().substring(0, 6))
                                .shortName(name)
                                .primaryColor("#112233")
                                .active(true)
                                .build());
        universityIds.add(university.getId());
        return university;
    }

    /** ACTIVE 회원. {@code university}가 null이면 학교 없는 계정이다. */
    User member(String prefix, University university) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User user =
                users.save(
                        User.builder()
                                .email(prefix + suffix + "@test.local")
                                .passwordHash("x")
                                .nickname(prefix + suffix)
                                .build());
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ? WHERE id = ?",
                university == null ? null : university.getId(),
                user.getId());
        userIds.add(user.getId());
        return users.findById(user.getId()).orElseThrow();
    }

    void cleanUp() {
        jdbc.update("DELETE FROM game_move");
        jdbc.update("DELETE FROM game_player");
        jdbc.update("DELETE FROM game");
        jdbc.update("DELETE FROM university_score");
        jdbc.update("DELETE FROM season");
        for (long id : userIds) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        for (long id : universityIds) {
            jdbc.update("DELETE FROM university WHERE id = ?", id);
        }
        userIds.clear();
        universityIds.clear();
        redis.delete(FinishedGames.KEY);
    }
}
