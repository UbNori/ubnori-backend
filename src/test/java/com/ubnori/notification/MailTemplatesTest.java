package com.ubnori.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class MailTemplatesTest {

    private final MailTemplates templates = new MailTemplates();

    @Test
    void 자리를_값으로_바꾼다() {
        String body =
                templates.render(
                        "verification-approved.txt",
                        Map.of(
                                "nickname",
                                "윷꾼",
                                "university",
                                "샘플대학교",
                                "appUrl",
                                "https://ubnori.example"));

        assertThat(body)
                .contains("윷꾼님")
                .contains("샘플대학교 학적 인증이 승인되었어요")
                .contains("https://ubnori.example/lobby")
                .doesNotContain("{{");
    }

    @Test
    void 값에_특수문자가_있어도_그대로_들어간다() {
        String body =
                templates.render(
                        "verification-approved.txt",
                        Map.of("nickname", "$1\\n{{x}}", "university", "학교", "appUrl", "http://a"));

        assertThat(body).contains("$1\\n{{x}}님");
    }

    @Test
    void 값이_빠진_자리가_있으면_빈칸으로_보내지_않고_오류를_낸다() {
        assertThatThrownBy(
                        () ->
                                templates.render(
                                        "verification-approved.txt", Map.of("nickname", "윷꾼")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("{{university}}");
    }

    @Test
    void 없는_템플릿은_오류() {
        assertThatThrownBy(() -> templates.render("none.txt", Map.of()))
                .isInstanceOf(RuntimeException.class);
    }
}
