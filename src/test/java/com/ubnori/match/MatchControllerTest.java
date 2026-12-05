package com.ubnori.match;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.TestcontainersConfiguration;
import com.ubnori.university.University;
import com.ubnori.university.UniversityRepository;
import com.ubnori.verification.VerificationTestSupport;
import com.ubnori.verification.VerificationTestSupport.Member;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 매칭 줄 API를 실제 보안 설정과 DB·Redis로 확인한다. DB는 테스트가 끝나면 되돌아가고, Redis는 직접 지운다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MatchControllerTest {

    private static final String API = "/api/matches/queue";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired UniversityRepository universities;
    @Autowired StringRedisTemplate redis;

    private final List<String> gameIds = new ArrayList<>();
    private University schoolA;
    private University schoolB;

    @BeforeEach
    void setUp() {
        clearRedis();
        schoolA = schoolOf("컨가대");
        schoolB = schoolOf("컨나대");
    }

    @AfterEach
    void tearDown() {
        for (String id : gameIds) {
            redis.delete("game:{" + id + "}:state");
            redis.opsForZSet()
                    .remove(
                            "game:deadlines",
                            "TURN:" + id,
                            "ABSENT:" + id + ":0",
                            "ABSENT:" + id + ":1");
        }
        clearRedis();
    }

    private void clearRedis() {
        for (String pattern : List.of("match:*", "user:*:game")) {
            var keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
    }

    private University schoolOf(String name) {
        University u =
                universities.save(
                        University.builder()
                                .name(name)
                                .shortName(name)
                                .primaryColor("#123456")
                                .active(true)
                                .build());
        em.flush();
        return u;
    }

    private Member active(String prefix, University school, int mmr) throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, prefix);
        em.flush();
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ?, mmr = ? WHERE id = ?",
                school.getId(),
                mmr,
                member.id());
        em.clear();
        return member;
    }

    private ResultActions call(org.springframework.test.web.servlet.RequestBuilder builder)
            throws Exception {
        return mvc.perform(builder);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder auth(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b,
            Member m) {
        return b.header("Authorization", "Bearer " + m.accessToken());
    }

    @Test
    void 줄에_서고_상태를_보고_나오면_NONE() throws Exception {
        Member a = active("ctrlA", schoolA, 1000);

        call(auth(get(API), a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NONE"));
        call(auth(post(API), a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("WAITING"));
        call(auth(get(API), a)).andExpect(jsonPath("$.data.status").value("WAITING"));
        call(auth(delete(API), a)).andExpect(jsonPath("$.data.status").value("NONE"));
        call(auth(delete(API), a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NONE"));
    }

    @Test
    void 다른_학교_둘이_서면_둘째는_바로_MATCHED이고_첫째도_조회로_본다() throws Exception {
        Member a = active("ctrlB", schoolA, 1000);
        Member b = active("ctrlC", schoolB, 1000);
        call(auth(post(API), a)).andExpect(jsonPath("$.data.status").value("WAITING"));

        String body =
                call(auth(post(API), b))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("MATCHED"))
                        .andExpect(
                                jsonPath("$.data.match.opponent.university.id")
                                        .value(schoolA.getId()))
                        .andExpect(jsonPath("$.data.match.firstSeat").doesNotExist())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String gameId = JsonPath.read(body, "$.data.match.gameId");
        gameIds.add(gameId);

        call(auth(get(API), a))
                .andExpect(jsonPath("$.data.status").value("MATCHED"))
                .andExpect(jsonPath("$.data.match.gameId").value(gameId));
        call(auth(delete(API), a)).andExpect(jsonPath("$.data.status").value("MATCHED"));
    }

    @Test
    void 판에_있는_회원이_다시_서면_409() throws Exception {
        Member a = active("ctrlD", schoolA, 1000);
        Member b = active("ctrlE", schoolB, 1000);
        call(auth(post(API), a));
        String body = call(auth(post(API), b)).andReturn().getResponse().getContentAsString();
        gameIds.add(JsonPath.read(body, "$.data.match.gameId"));

        call(auth(post(API), a))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MATCH_ALREADY_IN_GAME"));
    }

    @Test
    void 토큰이_없으면_401_ACTIVE가_아니면_403() throws Exception {
        call(post(API)).andExpect(status().isUnauthorized());

        Member pending = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "ctrlF");
        call(auth(post(API), pending)).andExpect(status().isForbidden());
        call(auth(get(API), pending)).andExpect(status().isForbidden());
        call(auth(delete(API), pending)).andExpect(status().isForbidden());
    }
}
