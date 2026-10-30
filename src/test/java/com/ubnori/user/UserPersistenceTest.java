package com.ubnori.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.auth.SocialAccount;
import com.ubnori.auth.SocialProvider;
import com.ubnori.university.Mascot;
import com.ubnori.university.University;
import jakarta.persistence.EntityManager;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class UserPersistenceTest {

    @Autowired EntityManager em;

    @Test
    void 학교_마스코트_회원_소셜계정을_저장하고_다시_읽는다() {
        University university = saveUniversity("가나다대학교");
        em.persist(
                Mascot.builder()
                        .university(university)
                        .name("가나다 호랑이")
                        .imageUrl("https://example.com/tiger.png")
                        .pieceSpriteUrl("https://example.com/tiger-piece.png")
                        .build());
        User user = saveUser("a@example.com", "닉네임A");
        em.persist(
                SocialAccount.builder()
                        .user(user)
                        .provider(SocialProvider.KAKAO)
                        .providerUserId("kakao-1")
                        .build());
        em.flush();
        em.clear();

        User found = em.find(User.class, user.getId());

        assertThat(found.getAccountStatus()).isEqualTo(AccountStatus.PENDING_VERIFICATION);
        assertThat(found.getRole()).isEqualTo(Role.USER);
        assertThat(found.getMmr()).isEqualTo(1000);
        assertThat(found.getUniversity()).isNull();
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isNotNull();
    }

    @Test
    void 이메일이_중복되면_저장할_수_없다() {
        saveUser("dup@example.com", "닉네임B");
        em.flush();

        assertThatThrownBy(
                        () -> {
                            saveUser("dup@example.com", "닉네임C");
                            em.flush();
                        })
                .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    void 같은_소셜_계정은_두_회원에_연결할_수_없다() {
        User first = saveUser("one@example.com", "닉네임D");
        User second = saveUser("two@example.com", "닉네임E");
        em.persist(socialOf(first, "same-id"));
        em.flush();

        assertThatThrownBy(
                        () -> {
                            em.persist(socialOf(second, "same-id"));
                            em.flush();
                        })
                .isInstanceOf(ConstraintViolationException.class);
    }

    private University saveUniversity(String name) {
        University university =
                University.builder()
                        .name(name)
                        .shortName(name.substring(0, 3))
                        .primaryColor("#14213D")
                        .active(true)
                        .build();
        em.persist(university);
        return university;
    }

    private User saveUser(String email, String nickname) {
        User user = User.builder().email(email).nickname(nickname).build();
        em.persist(user);
        return user;
    }

    private SocialAccount socialOf(User user, String providerUserId) {
        return SocialAccount.builder()
                .user(user)
                .provider(SocialProvider.GOOGLE)
                .providerUserId(providerUserId)
                .build();
    }
}
