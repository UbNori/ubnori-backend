package com.ubnori.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ubnori.university.University;
import com.ubnori.user.AcademicStatus;
import com.ubnori.user.User;
import com.ubnori.verification.RejectReason;
import com.ubnori.verification.VerificationRequest;
import com.ubnori.verification.VerificationType;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class VerificationResultMailComposerTest {

    private final MailProperties properties =
            new MailProperties(
                    MailProvider.LOG,
                    "no-reply@ubnori.example",
                    "ap-northeast-2",
                    "https://ubnori.example/",
                    new MailProperties.Retry(3, java.time.Duration.ofSeconds(2), 5));
    private final VerificationResultMailComposer composer =
            new VerificationResultMailComposer(new MailTemplates(), properties);

    private final User applicant =
            User.builder().email("applicant@example.com").nickname("윷꾼").build();
    private final User admin = User.builder().email("admin@example.com").nickname("관리자").build();
    private final University university =
            University.builder()
                    .name("샘플대학교")
                    .shortName("샘플")
                    .primaryColor("#14213D")
                    .active(true)
                    .build();

    private VerificationRequest request() {
        return VerificationRequest.builder()
                .user(applicant)
                .university(university)
                .academicStatus(AcademicStatus.ENROLLED)
                .build();
    }

    @Test
    void 링크_주소의_끝_슬래시는_정리된다() {
        assertThat(properties.appUrl()).isEqualTo("https://ubnori.example");
    }

    @Test
    void 승인_메일은_신청자에게_닉네임_학교_시작_링크를_담아_간다() {
        VerificationRequest request = request();
        request.approve(admin, LocalDateTime.now());

        MailMessage mail = composer.compose(request);

        assertThat(mail.to()).isEqualTo("applicant@example.com");
        assertThat(mail.subject()).isEqualTo("[윱놀이] 학적 인증이 승인되었어요");
        assertThat(mail.body())
                .contains("윷꾼님")
                .contains("샘플대학교")
                .contains("https://ubnori.example/lobby")
                .doesNotContain("{{");
    }

    @ParameterizedTest
    @EnumSource(RejectReason.class)
    void 반려_메일은_사유마다_안내_문구와_다시_신청_링크를_담는다(RejectReason reason) {
        VerificationRequest request = request();
        request.reject(admin, reason, "서류가 잘렸어요", LocalDateTime.now());

        MailMessage mail = composer.compose(request);

        assertThat(mail.to()).isEqualTo("applicant@example.com");
        assertThat(mail.subject()).isEqualTo("[윱놀이] 학적 인증이 반려되었어요");
        assertThat(mail.body())
                .contains(VerificationResultMailComposer.describe(reason))
                .contains("관리자 안내: 서류가 잘렸어요")
                .contains("https://ubnori.example/onboarding")
                .doesNotContain("{{");
    }

    @Test
    void 메모가_없으면_안내_줄을_넣지_않는다() {
        VerificationRequest request = request();
        request.reject(admin, RejectReason.UNREADABLE, null, LocalDateTime.now());

        assertThat(composer.compose(request).body()).doesNotContain("관리자 안내");
    }

    @Test
    void 메모의_앞뒤_공백은_정리하고_내용은_본문에_그대로_글자로_들어간다() {
        VerificationRequest request = request();
        request.reject(admin, RejectReason.OTHER, "  <b>굵게</b> & 링크  ", LocalDateTime.now());

        // 본문은 일반 텍스트로 보내므로 메모가 마크업으로 해석되지 않는다.
        assertThat(composer.compose(request).body()).contains("관리자 안내: <b>굵게</b> & 링크\n");
    }

    @Test
    void 아직_처리되지_않은_신청에는_결과_메일을_만들_수_없다() {
        assertThatThrownBy(() -> composer.compose(request()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private VerificationRequest changeRequest() {
        return VerificationRequest.builder()
                .user(applicant)
                .university(university)
                .academicStatus(AcademicStatus.ON_LEAVE)
                .type(VerificationType.STATUS_CHANGE)
                .build();
    }

    @Test
    void 변경_승인_메일은_바뀐_상태와_마이페이지_링크를_담는다() {
        VerificationRequest request = changeRequest();
        request.approve(admin, LocalDateTime.now());

        MailMessage mail = composer.compose(request);

        assertThat(mail.to()).isEqualTo("applicant@example.com");
        assertThat(mail.subject()).isEqualTo("[윱놀이] 학적 상태 변경이 승인되었어요");
        assertThat(mail.body())
                .contains("윷꾼님")
                .contains("휴학")
                .contains("https://ubnori.example/me")
                .doesNotContain("/lobby")
                .doesNotContain("{{");
    }

    @Test
    void 변경_반려_메일은_사유와_마이페이지_링크를_담는다() {
        VerificationRequest request = changeRequest();
        request.reject(admin, RejectReason.UNREADABLE, "흐릿해요", LocalDateTime.now());

        MailMessage mail = composer.compose(request);

        assertThat(mail.subject()).isEqualTo("[윱놀이] 학적 상태 변경이 반려되었어요");
        assertThat(mail.body())
                .contains(VerificationResultMailComposer.describe(RejectReason.UNREADABLE))
                .contains("관리자 안내: 흐릿해요")
                .contains("기존 학적 상태는 그대로")
                .contains("https://ubnori.example/me")
                .doesNotContain("/onboarding")
                .doesNotContain("{{");
    }
}
