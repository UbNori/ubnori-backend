package com.ubnori.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

class UserVerificationTransitionTest {

    private static User userIn(AccountStatus status) {
        User user = User.builder().email("a@example.com").nickname("전이").build();
        ReflectionTestUtils.setField(user, "accountStatus", status);
        return user;
    }

    @ParameterizedTest
    @EnumSource(
            value = AccountStatus.class,
            names = {"PENDING_VERIFICATION", "REJECTED"})
    void 인증_전이거나_반려된_회원은_신청하면_심사_중이_된다(AccountStatus from) {
        User user = userIn(from);

        user.submitVerification();

        assertThat(user.getAccountStatus()).isEqualTo(AccountStatus.UNDER_REVIEW);
    }

    @ParameterizedTest
    @EnumSource(
            value = AccountStatus.class,
            names = {"UNDER_REVIEW", "ACTIVE", "SUSPENDED"})
    void 그_밖의_상태에서는_신청할_수_없고_상태가_바뀌지_않는다(AccountStatus from) {
        User user = userIn(from);

        assertThatThrownBy(user::submitVerification).isInstanceOf(IllegalStateException.class);
        assertThat(user.getAccountStatus()).isEqualTo(from);
    }
}
