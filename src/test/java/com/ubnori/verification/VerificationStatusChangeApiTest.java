package com.ubnori.verification;

import static com.ubnori.verification.VerificationTestSupport.signupAndLogin;
import static com.ubnori.verification.VerificationTestSupport.upload;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.University;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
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

/** 인증을 마친(ACTIVE) 회원의 학적 상태 변경 신청(#75). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class VerificationStatusChangeApiTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    private long universityId;
    private long otherUniversityId;

    @BeforeEach
    void setUp() {
        universityId = university("변경테스트대학교", "변경테");
        otherUniversityId = university("다른대학교", "다른");
    }

    private long university(String name, String shortName) {
        University university =
                University.builder()
                        .name(name)
                        .shortName(shortName)
                        .primaryColor("#14213D")
                        .active(true)
                        .build();
        em.persist(university);
        em.flush();
        return university.getId();
    }

    /** SQL로 바꾼 값을 Hibernate가 보게 하려고, 저장을 마치고 바꾼 뒤 캐시를 비운다(한 트랜잭션 테스트라서 필요하다). */
    private void changeDirectly(String sql, Object... args) {
        em.flush();
        jdbc.update(sql, args);
        em.clear();
    }

    /** 학적 인증을 마친 재학생. */
    private Member enrolledMember(String prefix) throws Exception {
        Member member = signupAndLogin(mvc, prefix);
        changeDirectly(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ?,"
                        + " academic_status = 'ENROLLED' WHERE id = ?",
                universityId,
                member.id());
        return member;
    }

    private ResultActions apply(Member member, long university, String academicStatus)
            throws Exception {
        String key =
                upload(
                        mvc,
                        member,
                        "application/pdf",
                        ("증명서 " + academicStatus).getBytes(StandardCharsets.UTF_8));
        return mvc.perform(
                post("/api/verifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"universityId\":%d,\"academicStatus\":\"%s\",\"documentKeys\":[\"%s\"]}"
                                        .formatted(university, academicStatus, key)));
    }

    private Map<String, Object> userRow(Member member) {
        em.flush();
        return jdbc.queryForMap(
                "SELECT account_status, academic_status FROM users WHERE id = ?", member.id());
    }

    private int requestCount(Member member) {
        em.flush();
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM verification_request WHERE user_id = ?",
                Integer.class,
                member.id());
    }

    private String requestType(Member member) {
        em.flush();
        return jdbc.queryForObject(
                "SELECT request_type FROM verification_request WHERE user_id = ?",
                String.class,
                member.id());
    }

    @Test
    void 변경_신청은_계정을_ACTIVE로_둔_채_심사_대기가_된다() throws Exception {
        Member member = enrolledMember("변경");

        apply(member, universityId, "ON_LEAVE")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.accountStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.request.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.data.request.academicStatus").value("ON_LEAVE"));

        assertThat(requestType(member)).isEqualTo("STATUS_CHANGE");
        assertThat(userRow(member))
                .containsEntry("account_status", "ACTIVE")
                .containsEntry("academic_status", "ENROLLED");
    }

    @Test
    void 최초_인증_신청의_종류는_INITIAL이다() throws Exception {
        Member member = signupAndLogin(mvc, "최초");

        apply(member, universityId, "ENROLLED").andExpect(status().isCreated());

        assertThat(requestType(member)).isEqualTo("INITIAL");
    }

    @Test
    void 다른_학교로는_신청할_수_없다() throws Exception {
        Member member = enrolledMember("편입");

        apply(member, otherUniversityId, "ON_LEAVE")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UNIVERSITY_CHANGE_NOT_ALLOWED"));

        assertThat(requestCount(member)).isZero();
    }

    @Test
    void 지금과_같은_상태로는_신청할_수_없다() throws Exception {
        Member member = enrolledMember("그대로");

        apply(member, universityId, "ENROLLED")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("SAME_ACADEMIC_STATUS"));

        assertThat(requestCount(member)).isZero();
    }

    @Test
    void 변경_대기_중에_또_신청하면_거절한다() throws Exception {
        Member member = enrolledMember("두번");
        apply(member, universityId, "ON_LEAVE").andExpect(status().isCreated());

        apply(member, universityId, "GRADUATED")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("VERIFICATION_IN_REVIEW"));

        assertThat(requestCount(member)).isEqualTo(1);
    }

    @Test
    void 비활성_학교의_회원도_변경을_신청할_수_있다() throws Exception {
        Member member = enrolledMember("폐지");
        changeDirectly("UPDATE university SET active = FALSE WHERE id = ?", universityId);

        apply(member, universityId, "GRADUATED").andExpect(status().isCreated());
    }

    @Test
    void 변경_심사_중에도_랭킹_API를_쓸_수_있다() throws Exception {
        Member member = enrolledMember("게임");
        apply(member, universityId, "ON_LEAVE").andExpect(status().isCreated());

        mvc.perform(
                        get("/api/rankings/users")
                                .header(
                                        HttpHeaders.AUTHORIZATION,
                                        "Bearer " + member.accessToken()))
                .andExpect(status().isOk());
    }

    @Test
    void 변경_대기_중에도_현황은_지금_학교와_상태를_준다() throws Exception {
        Member member = enrolledMember("현황");
        apply(member, universityId, "ON_LEAVE")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.current.academicStatus").value("ENROLLED"));

        me(member)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.current.universityId").value(universityId))
                .andExpect(jsonPath("$.data.current.universityName").value("변경테스트대학교"))
                .andExpect(jsonPath("$.data.current.academicStatus").value("ENROLLED"))
                .andExpect(jsonPath("$.data.request.type").value("STATUS_CHANGE"))
                .andExpect(jsonPath("$.data.request.academicStatus").value("ON_LEAVE"));
    }

    @Test
    void 인증_전_회원의_current는_null이다() throws Exception {
        Member member = signupAndLogin(mvc, "인증전");

        me(member).andExpect(jsonPath("$.data.current").value(nullValue()));
        apply(member, universityId, "ENROLLED")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.current").value(nullValue()))
                .andExpect(jsonPath("$.data.request.type").value("INITIAL"));
        me(member).andExpect(jsonPath("$.data.current").value(nullValue()));
    }

    private ResultActions me(Member member) throws Exception {
        return mvc.perform(
                get("/api/verifications/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken()));
    }
}
