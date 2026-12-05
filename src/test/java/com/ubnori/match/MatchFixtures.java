package com.ubnori.match;

import com.ubnori.university.Mascot;
import com.ubnori.university.MascotRepository;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** 매칭 테스트가 쓰는 학교·마스코트·회원을 만들고 끝나면 지운다(테스트가 트랜잭션이 아니라 직접 지워야 한다). */
final class MatchFixtures {

    private final UniversityRepository universities;
    private final MascotRepository mascots;
    private final UserRepository users;
    private final JdbcTemplate jdbc;
    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> universityIds = new ArrayList<>();

    MatchFixtures(
            UniversityRepository universities,
            MascotRepository mascots,
            UserRepository users,
            JdbcTemplate jdbc) {
        this.universities = universities;
        this.mascots = mascots;
        this.users = users;
        this.jdbc = jdbc;
    }

    University school(String name, boolean withMascot) {
        University university =
                universities.save(
                        University.builder()
                                .name(name + UUID.randomUUID().toString().substring(0, 6))
                                .shortName(name)
                                .primaryColor("#112233")
                                .active(true)
                                .build());
        universityIds.add(university.getId());
        if (withMascot) {
            mascots.save(
                    Mascot.builder()
                            .university(university)
                            .name(name + " 마스코트")
                            .imageUrl("https://img/" + name + ".png")
                            .pieceSpriteUrl("https://img/" + name + "-piece.png")
                            .build());
        }
        return university;
    }

    /** ACTIVE 회원. 학교와 MMR을 직접 정한다. */
    User member(String prefix, University university, int mmr) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User user =
                users.save(
                        User.builder()
                                .email(prefix + suffix + "@test.local")
                                .passwordHash("x")
                                .nickname(prefix + suffix)
                                .build());
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ?, mmr = ? WHERE id = ?",
                university.getId(),
                mmr,
                user.getId());
        userIds.add(user.getId());
        return users.findById(user.getId()).orElseThrow();
    }

    void cleanUp() {
        for (long id : userIds) {
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
        for (long id : universityIds) {
            jdbc.update("DELETE FROM mascot WHERE university_id = ?", id);
            jdbc.update("DELETE FROM university WHERE id = ?", id);
        }
        userIds.clear();
        universityIds.clear();
    }
}
