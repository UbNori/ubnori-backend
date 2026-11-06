package com.ubnori.consent;

import static com.ubnori.verification.VerificationTestSupport.agreeToAll;
import static com.ubnori.verification.VerificationTestSupport.signupAndLoginWithoutConsent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 약관 동의 API를 실제 보안 설정과 MySQL로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ConsentApiTest {

    private static final String V =
            ConsentPolicy.CURRENT_VERSIONS.get(ConsentType.TERMS_OF_SERVICE);

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    private static String item(String type, String version) {
        return "{\"type\":\"%s\",\"version\":\"%s\"}".formatted(type, version);
    }

    private static String all(String version) {
        return "{\"items\":[%s,%s,%s]}"
                .formatted(
                        item("TERMS_OF_SERVICE", version),
                        item("PRIVACY_POLICY", version),
                        item("DOCUMENT_COLLECTION", version));
    }

    private ResultActions agree(Member member, String body) throws Exception {
        var request = post("/api/consents").contentType(MediaType.APPLICATION_JSON).content(body);
        if (member != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken());
        }
        return mvc.perform(request);
    }

    private ResultActions mine(Member member) throws Exception {
        return mvc.perform(
                get("/api/consents/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken()));
    }

    private int rows(Member member) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_consent WHERE user_id = ?", Integer.class, member.id());
    }

    @Test
    void 가입_직후에는_모두_미동의이고_현재_버전을_알려_준다() throws Exception {
        Member m = signupAndLoginWithoutConsent(mvc, "consent");
        mine(m).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allAgreed").value(false))
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[0].type").value("TERMS_OF_SERVICE"))
                .andExpect(jsonPath("$.data.items[0].version").value(V))
                .andExpect(jsonPath("$.data.items[0].agreed").value(false))
                .andExpect(jsonPath("$.data.items[0].agreedAt").doesNotExist());
    }

    @Test
    void 필수_항목을_모두_현재_버전으로_보내면_저장된다() throws Exception {
        Member m = signupAndLoginWithoutConsent(mvc, "consent");
        agree(m, all(V))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allAgreed").value(true))
                .andExpect(jsonPath("$.data.items[2].type").value("DOCUMENT_COLLECTION"))
                .andExpect(jsonPath("$.data.items[2].agreed").value(true))
                .andExpect(jsonPath("$.data.items[2].agreedAt").isNotEmpty());
        assertThat(rows(m)).isEqualTo(3);
        mine(m).andExpect(jsonPath("$.data.allAgreed").value(true));
    }

    @Test
    void 다시_보내도_기록이_늘지_않고_처음_동의_시각이_남는다() throws Exception {
        Member m = signupAndLoginWithoutConsent(mvc, "consent");
        agree(m, all(V)).andExpect(status().isOk());
        jdbc.update(
                "UPDATE user_consent SET consented_at = '2026-01-01 00:00:00' WHERE user_id = ?",
                m.id());
        agree(m, all(V)).andExpect(status().isOk());
        assertThat(rows(m)).isEqualTo(3);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM user_consent WHERE user_id = ? AND consented_at = '2026-01-01 00:00:00'",
                                Integer.class,
                                m.id()))
                .isEqualTo(3);
    }

    @Test
    void 항목이_빠지면_거절하고_아무것도_저장하지_않는다() throws Exception {
        Member m = signupAndLoginWithoutConsent(mvc, "consent");
        agree(
                        m,
                        "{\"items\":[%s,%s]}"
                                .formatted(item("TERMS_OF_SERVICE", V), item("PRIVACY_POLICY", V)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_CONSENT"));
        assertThat(rows(m)).isZero();
    }

    @Test
    void 같은_종류를_두_번_보내거나_모르는_종류면_거절한다() throws Exception {
        Member m = signupAndLoginWithoutConsent(mvc, "consent");
        agree(
                        m,
                        "{\"items\":[%s,%s,%s]}"
                                .formatted(
                                        item("TERMS_OF_SERVICE", V),
                                        item("TERMS_OF_SERVICE", V),
                                        item("PRIVACY_POLICY", V)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_CONSENT"));
        agree(m, "{\"items\":[%s]}".formatted(item("MARKETING", V)))
                .andExpect(status().isBadRequest());
        assertThat(rows(m)).isZero();
    }

    @Test
    void 옛_버전으로_동의하면_거절한다() throws Exception {
        Member m = signupAndLoginWithoutConsent(mvc, "consent");
        agree(m, all("1999-01-01"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_CONSENT"));
        assertThat(rows(m)).isZero();
    }

    @Test
    void 문서_버전이_올라가면_그_문서만_다시_미동의가_된다() throws Exception {
        Member m = signupAndLoginWithoutConsent(mvc, "consent");
        agreeToAll(mvc, m);
        // 개인정보처리방침만 옛 버전에 동의한 상태로 만든다(현재 버전이 올라간 것과 같은 상황)
        em.flush();
        jdbc.update(
                "UPDATE user_consent SET version = '1999-01-01' WHERE user_id = ? AND consent_type = 'PRIVACY_POLICY'",
                m.id());
        em.clear(); // 테스트가 한 트랜잭션이라 JDBC로 바꾼 값이 캐시에 가려지지 않게 한다
        mine(m).andExpect(jsonPath("$.data.allAgreed").value(false))
                .andExpect(jsonPath("$.data.items[0].agreed").value(true))
                .andExpect(jsonPath("$.data.items[1].type").value("PRIVACY_POLICY"))
                .andExpect(jsonPath("$.data.items[1].agreed").value(false));
        // 다시 동의하면 옛 기록은 남기고 새 기록을 더한다
        agree(m, all(V))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allAgreed").value(true));
        assertThat(rows(m)).isEqualTo(4);
    }

    @Test
    void 남의_동의는_보이지_않는다() throws Exception {
        Member a = signupAndLoginWithoutConsent(mvc, "consent");
        Member b = signupAndLoginWithoutConsent(mvc, "consent");
        agreeToAll(mvc, a);
        mine(b).andExpect(jsonPath("$.data.allAgreed").value(false));
    }

    @Test
    void 로그인하지_않으면_401() throws Exception {
        agree(null, all(V)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/consents/me")).andExpect(status().isUnauthorized());
    }
}
