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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** 친선전 방 API를 실제 보안 설정과 DB·Redis로 확인한다. DB는 테스트가 끝나면 되돌아가고, Redis는 직접 지운다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RoomControllerTest {

    private static final String API = "/api/rooms";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired UniversityRepository universities;
    @Autowired StringRedisTemplate redis;

    private final List<String> gameIds = new ArrayList<>();
    private University school;

    @BeforeEach
    void setUp() {
        clearRedis();
        school =
                universities.save(
                        University.builder()
                                .name("방컨대")
                                .shortName("방컨대")
                                .primaryColor("#123456")
                                .active(true)
                                .build());
        em.flush();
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
        for (String pattern : List.of("match:*", "user:*:game", "room:*", "user:*:room")) {
            var keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
    }

    private Member active(String prefix) throws Exception {
        Member member = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, prefix);
        em.flush();
        jdbc.update(
                "UPDATE users SET account_status = 'ACTIVE', university_id = ?, mmr = 1000 WHERE id = ?",
                school.getId(),
                member.id());
        em.clear();
        return member;
    }

    private ResultActions call(org.springframework.test.web.servlet.RequestBuilder builder)
            throws Exception {
        return mvc.perform(builder);
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder b, Member m) {
        return b.header("Authorization", "Bearer " + m.accessToken());
    }

    private String createRoom(Member host) throws Exception {
        String body =
                call(auth(post(API), host))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return JsonPath.read(body, "$.data.code");
    }

    private String nicknameOf(Member member) {
        return jdbc.queryForObject(
                "SELECT nickname FROM users WHERE id = ?", String.class, member.id());
    }

    @Test
    void 방을_만들면_코드가_돌아온다() throws Exception {
        Member host = active("rcA");

        call(auth(post(API), host))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(
                        jsonPath("$.data.code")
                                .value(org.hamcrest.Matchers.matchesPattern("[A-Z2-9]{6}")))
                .andExpect(jsonPath("$.data.expiresInSeconds").value(600))
                .andExpect(jsonPath("$.data.match").doesNotExist());
    }

    @Test
    void 방장은_방을_조회하고_취소할_수_있다() throws Exception {
        Member host = active("rcB");
        call(auth(get(API + "/mine"), host)).andExpect(jsonPath("$.data.status").value("NONE"));
        String code = createRoom(host);

        call(auth(get(API + "/mine"), host))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.code").value(code));
        call(auth(delete(API + "/mine"), host))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NONE"));
        call(auth(get(API + "/mine"), host)).andExpect(jsonPath("$.data.status").value("NONE"));
        call(auth(delete(API + "/mine"), host))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NONE"));
    }

    @Test
    void 손님이_입장하면_둘_다_같은_판을_본다() throws Exception {
        Member host = active("rcC");
        Member guest = active("rcD");
        String code = createRoom(host);

        String body =
                call(auth(post(API + "/" + code + "/join"), guest))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("MATCHED"))
                        .andExpect(
                                jsonPath("$.data.match.opponent.nickname").value(nicknameOf(host)))
                        .andExpect(jsonPath("$.data.code").doesNotExist())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String gameId = JsonPath.read(body, "$.data.match.gameId");
        gameIds.add(gameId);

        call(auth(get(API + "/mine"), host))
                .andExpect(jsonPath("$.data.status").value("MATCHED"))
                .andExpect(jsonPath("$.data.match.gameId").value(gameId))
                .andExpect(jsonPath("$.data.match.opponent.nickname").value(nicknameOf(guest)));
    }

    @Test
    void 소문자로_써도_입장된다() throws Exception {
        Member host = active("rcE");
        Member guest = active("rcF");
        String code = createRoom(host);

        String body =
                call(auth(post(API + "/" + code.toLowerCase() + "/join"), guest))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("MATCHED"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        gameIds.add(JsonPath.read(body, "$.data.match.gameId"));
    }

    @Test
    void 없는_코드와_이상한_코드는_404_ROOM_NOT_FOUND다() throws Exception {
        Member guest = active("rcG");
        String longCode = "A".repeat(200);

        for (String code : List.of("ZZZZZZ", "zzzzzz", "ab", longCode, "한글한글한글", "A B C")) {
            call(auth(post(API + "/{code}/join", code), guest))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("ROOM_NOT_FOUND"));
        }
    }

    @Test
    void 판에_있는_회원이_방을_만들면_409다() throws Exception {
        Member host = active("rcH");
        Member guest = active("rcI");
        String code = createRoom(host);
        String body =
                call(auth(post(API + "/" + code + "/join"), guest))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        gameIds.add(JsonPath.read(body, "$.data.match.gameId"));

        call(auth(post(API), host))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ROOM_ALREADY_IN_GAME"));
    }

    @Test
    void 방이_있는_회원이_줄에_서면_409다() throws Exception {
        Member host = active("rcJ");
        createRoom(host);

        call(auth(post("/api/matches/queue"), host))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("MATCH_HAS_ROOM"));
    }

    @Test
    void 자기_방에_입장하면_409다() throws Exception {
        Member host = active("rcK");
        String code = createRoom(host);

        call(auth(post(API + "/" + code + "/join"), host))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ROOM_OWN_ROOM"));
    }

    @Test
    void 토큰이_없으면_401_ACTIVE가_아니면_403이다() throws Exception {
        call(post(API)).andExpect(status().isUnauthorized());
        call(post(API + "/ABCDEF/join")).andExpect(status().isUnauthorized());
        call(get(API + "/mine")).andExpect(status().isUnauthorized());
        call(delete(API + "/mine")).andExpect(status().isUnauthorized());

        Member pending = VerificationTestSupport.signupAndLoginWithoutConsent(mvc, "rcL");
        call(auth(post(API), pending)).andExpect(status().isForbidden());
        call(auth(post(API + "/ABCDEF/join"), pending)).andExpect(status().isForbidden());
        call(auth(get(API + "/mine"), pending)).andExpect(status().isForbidden());
        call(auth(delete(API + "/mine"), pending)).andExpect(status().isForbidden());
    }
}
