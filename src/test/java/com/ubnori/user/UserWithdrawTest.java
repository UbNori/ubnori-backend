package com.ubnori.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.auth.dto.SignupRequest;
import com.ubnori.university.University;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class UserWithdrawTest {

    private static final Pattern SIGNUP_NICKNAME = Pattern.compile("^[가-힣a-zA-Z0-9_]{2,12}$");

    private static User savedUser(long id) {
        User user =
                User.builder()
                        .email("someone@example.com")
                        .passwordHash("$2a$10$hash")
                        .nickname("윷꾼")
                        .build();
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    @Test
    void 탈퇴하면_개인정보가_지워지고_상태가_WITHDRAWN이_된다() {
        User user = savedUser(5L);
        University university =
                University.builder()
                        .name("가나다대학교")
                        .shortName("가나다")
                        .primaryColor("#112233")
                        .active(true)
                        .build();
        ReflectionTestUtils.setField(user, "university", university);
        ReflectionTestUtils.setField(user, "academicStatus", AcademicStatus.ENROLLED);
        ReflectionTestUtils.setField(user, "accountStatus", AccountStatus.SUSPENDED);
        ReflectionTestUtils.setField(user, "statusBeforeSuspension", AccountStatus.ACTIVE);
        ReflectionTestUtils.setField(user, "mmr", 1234);
        ReflectionTestUtils.setField(user, "ratedGames", 7);

        user.withdraw();

        assertThat(user.getEmail()).isEqualTo("withdrawn:5");
        assertThat(user.getNickname()).isEqualTo("탈퇴한 회원 5");
        assertThat(user.getPasswordHash()).isNull();
        assertThat(user.getUniversity()).isNull();
        assertThat(user.getAcademicStatus()).isNull();
        assertThat(user.getStatusBeforeSuspension()).isNull();
        assertThat(user.getAccountStatus()).isEqualTo(AccountStatus.WITHDRAWN);
        assertThat(user.getRole()).isEqualTo(Role.USER);
        assertThat(user.getMmr()).isEqualTo(1234);
        assertThat(user.getRatedGames()).isEqualTo(7);
    }

    @Test
    void 탈퇴한_이메일과_닉네임은_가입_형식을_통과하지_못한다() {
        User user = savedUser(5L);

        user.withdraw();

        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        assertThat(validator.validateValue(SignupRequest.class, "email", user.getEmail()))
                .isNotEmpty();
        assertThat(SIGNUP_NICKNAME.matcher(user.getNickname()).matches()).isFalse();
    }

    @Test
    void 이미_탈퇴한_회원은_다시_탈퇴할_수_없다() {
        User user = savedUser(5L);
        user.withdraw();

        assertThatThrownBy(user::withdraw).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 탈퇴한_회원은_정지하거나_닉네임을_바꿀_수_없다() {
        User user = savedUser(5L);
        user.withdraw();

        assertThatThrownBy(user::suspend).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> user.resetNickname("이용자123456"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(user.getAccountStatus()).isEqualTo(AccountStatus.WITHDRAWN);
        assertThat(user.getNickname()).isEqualTo("탈퇴한 회원 5");
    }

    @Test
    void 저장되지_않은_회원은_탈퇴할_수_없다() {
        User user = User.builder().email("a@example.com").nickname("임시").build();

        assertThatThrownBy(user::withdraw).isInstanceOf(IllegalStateException.class);
    }
}
