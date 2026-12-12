package com.ubnori.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.university.University;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

class UserSanctionTest {

    private static User user(AccountStatus status) {
        User user = User.builder().email("a@example.test").passwordHash("x").nickname("가나").build();
        ReflectionTestUtils.setField(user, "accountStatus", status);
        return user;
    }

    @ParameterizedTest
    @EnumSource(
            value = AccountStatus.class,
            names = {"ACTIVE", "UNDER_REVIEW", "PENDING_VERIFICATION", "REJECTED"})
    void 정지를_풀면_정지_전_상태로_돌아온다(AccountStatus before) {
        User user = user(before);

        assertThat(user.suspend()).isTrue();
        assertThat(user.getAccountStatus()).isEqualTo(AccountStatus.SUSPENDED);
        user.unsuspend();

        assertThat(user.getAccountStatus()).isEqualTo(before);
        assertThat(user.getStatusBeforeSuspension()).isNull();
    }

    @Test
    void 이미_정지된_회원을_또_정지해도_돌려놓을_상태는_바뀌지_않는다() {
        User user = user(AccountStatus.UNDER_REVIEW);
        user.suspend();

        assertThat(user.suspend()).isFalse();
        user.unsuspend();

        assertThat(user.getAccountStatus()).isEqualTo(AccountStatus.UNDER_REVIEW);
    }

    @Test
    void 정지되지_않은_회원은_해제할_수_없다() {
        User user = user(AccountStatus.ACTIVE);

        assertThatThrownBy(user::unsuspend).isInstanceOf(IllegalStateException.class);
        assertThat(user.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void 돌려놓을_상태가_없으면_학교가_있을_때만_ACTIVE가_된다() {
        User withSchool = user(AccountStatus.SUSPENDED);
        ReflectionTestUtils.setField(
                withSchool,
                "university",
                University.builder()
                        .name("해제대학교")
                        .shortName("해제")
                        .primaryColor("#14213D")
                        .active(true)
                        .build());
        User withoutSchool = user(AccountStatus.SUSPENDED);

        withSchool.unsuspend();
        withoutSchool.unsuspend();

        assertThat(withSchool.getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(withoutSchool.getAccountStatus()).isEqualTo(AccountStatus.PENDING_VERIFICATION);
    }
}
