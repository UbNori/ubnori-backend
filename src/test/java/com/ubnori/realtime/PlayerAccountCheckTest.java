package com.ubnori.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.auth.AuthErrorCode;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.CommonErrorCode;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.Role;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** 요청마다 DB에서 계정 상태를 다시 읽는지 확인한다(연결할 때의 값을 믿지 않는다). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class PlayerAccountCheckTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlayerAccountCheck check;

    private Member member(AccountStatus status) throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "pac");
        setStatus(member, status);
        return member;
    }

    private void setStatus(Member member, AccountStatus status) {
        jdbc.update(
                "UPDATE users SET role = ?, account_status = ? WHERE id = ?",
                Role.USER.name(),
                status.name(),
                member.id());
    }

    @Test
    void ACTIVE_회원은_통과한다() throws Exception {
        Member member = member(AccountStatus.ACTIVE);

        assertThatCode(() -> check.requireActive(member.id())).doesNotThrowAnyException();
    }

    @Test
    void 통과한_회원도_정지되면_다음_호출에서_거절된다() throws Exception {
        Member member = member(AccountStatus.ACTIVE);
        check.requireActive(member.id());

        setStatus(member, AccountStatus.SUSPENDED);

        assertThatThrownBy(() -> check.requireActive(member.id()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e ->
                                assertThat(e.getErrorCode())
                                        .isEqualTo(AuthErrorCode.ACCOUNT_SUSPENDED));
    }

    @Test
    void 학적_인증_전_회원은_VERIFICATION_REQUIRED로_거절된다() throws Exception {
        Member member = member(AccountStatus.UNDER_REVIEW);

        assertThatThrownBy(() -> check.requireActive(member.id()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e ->
                                assertThat(e.getErrorCode())
                                        .isEqualTo(AuthErrorCode.VERIFICATION_REQUIRED));
    }

    @Test
    void 없는_회원은_UNAUTHORIZED로_거절된다() {
        assertThatThrownBy(() -> check.requireActive(Long.MAX_VALUE))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.UNAUTHORIZED));
    }
}
