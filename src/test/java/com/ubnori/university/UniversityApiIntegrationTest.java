package com.ubnori.university;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 학교 조회 API를 실제 MySQL로 확인한다. 테스트에는 개발용 임시 학교가 없어서 이 테스트가 만든 학교만 있다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UniversityApiIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;

    private University school(String name, String shortName, String color, boolean active) {
        University university =
                University.builder()
                        .name(name)
                        .shortName(shortName)
                        .domain("ac.example.kr")
                        .primaryColor(color)
                        .active(active)
                        .build();
        em.persist(university);
        return university;
    }

    private Mascot mascot(University university, String name) {
        Mascot mascot =
                Mascot.builder()
                        .university(university)
                        .name(name)
                        .imageUrl("/mascots/" + name + ".svg")
                        .pieceSpriteUrl("/mascots/" + name + "-piece.svg")
                        .build();
        em.persist(mascot);
        return mascot;
    }

    private ResultActions list(String query) throws Exception {
        var request = get("/api/universities");
        if (query != null) {
            request.param("query", query);
        }
        em.flush();
        em.clear();
        return mvc.perform(request);
    }

    @Test
    void 로그인하지_않아도_이름순으로_학교와_컬러_마스코트를_받는다() throws Exception {
        University b = school("나나대학교", "나나", "#1D4ED8", true);
        University a = school("가가대학교", "가가", "#C1272D", true);
        mascot(a, "호랑이");
        mascot(b, "부엉이");

        list(null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[*].name", contains("가가대학교", "나나대학교")))
                .andExpect(jsonPath("$.data[0].shortName").value("가가"))
                .andExpect(jsonPath("$.data[0].primaryColor").value("#C1272D"))
                .andExpect(jsonPath("$.data[0].mascot.name").value("호랑이"))
                .andExpect(jsonPath("$.data[0].mascot.imageUrl").value("/mascots/호랑이.svg"))
                .andExpect(
                        jsonPath("$.data[0].mascot.pieceSpriteUrl")
                                .value("/mascots/호랑이-piece.svg"));
    }

    @Test
    void 학교_이메일_도메인은_내보내지_않는다() throws Exception {
        school("도메인대학교", "도메인", "#000000", true);

        list(null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].domain").doesNotExist())
                .andExpect(
                        content()
                                .string(
                                        org.hamcrest.Matchers.not(
                                                org.hamcrest.Matchers.containsString(
                                                        "ac.example.kr"))));
    }

    @Test
    void 비활성_학교는_목록에서_빠진다() throws Exception {
        school("참여대학교", "참여", "#111111", true);
        school("종료대학교", "종료", "#222222", false);

        list(null)
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].name").value("참여대학교"));
    }

    @Test
    void 이름이나_약칭에_검색어가_들어간_학교만_찾는다() throws Exception {
        school("서울샘플대학교", "서울샘플", "#111111", true);
        school("부산샘플대학교", "부산샘플", "#222222", true);
        school("Hanul University", "HANUL", "#333333", true);

        list("서울").andExpect(jsonPath("$.data[*].name", contains("서울샘플대학교")));
        list("샘플").andExpect(jsonPath("$.data", hasSize(2)));
        // 약칭으로도 찾고, 영문은 대소문자를 구분하지 않는다.
        list("hanul").andExpect(jsonPath("$.data[*].name", contains("Hanul University")));
        list("없는학교").andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void 검색어의_앞뒤_공백은_무시하고_비어_있으면_전체를_준다() throws Exception {
        school("공백대학교", "공백", "#111111", true);
        school("전체대학교", "전체", "#222222", true);

        list("  공백  ").andExpect(jsonPath("$.data[*].name", contains("공백대학교")));
        list("   ").andExpect(jsonPath("$.data", hasSize(2)));
        list("").andExpect(jsonPath("$.data", hasSize(2)));
    }

    @Test
    void 검색어의_와일드카드_문자는_문자_그대로_찾는다() throws Exception {
        school("가나대학교", "가나", "#111111", true);
        school("100%대학교", "백퍼", "#222222", true);

        // %나 _가 와일드카드로 해석되면 전부 나온다. 문자 그대로 찾으면 해당하는 학교만 나온다.
        list("%").andExpect(jsonPath("$.data[*].name", contains("100%대학교")));
        list("_").andExpect(jsonPath("$.data", hasSize(0)));
        list("가_").andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void 마스코트가_없는_학교는_mascot이_null이고_여러_개면_먼저_등록한_것을_준다() throws Exception {
        school("마스코트없음대학교", "없음", "#111111", true);
        University two = school("마스코트둘대학교", "둘", "#222222", true);
        mascot(two, "첫째");
        mascot(two, "둘째");

        list(null)
                .andExpect(jsonPath("$.data[?(@.name=='마스코트없음대학교')].mascot", contains(nullValue())))
                .andExpect(jsonPath("$.data[?(@.name=='마스코트둘대학교')].mascot.name", contains("첫째")));
    }

    @Test
    void 심볼이_있으면_symbolUrl이_오고_없으면_null이다() throws Exception {
        University with = school("가심볼대학교", "가심볼", "#111111", true);
        school("나심볼대학교", "나심볼", "#222222", true);
        with.changeSymbol("symbols/" + "a".repeat(64) + ".png");

        list(null)
                .andExpect(
                        jsonPath("$.data[0].symbolUrl")
                                .value(
                                        "/api/universities/"
                                                + with.getId()
                                                + "/symbol?v=aaaaaaaaaaaa"))
                .andExpect(jsonPath("$.data[?(@.name=='나심볼대학교')].symbolUrl", contains(nullValue())))
                .andExpect(jsonPath("$.data[0].symbolKey").doesNotExist());
    }

    @Test
    void 심볼을_차단한_학교는_키가_있어도_symbolUrl이_null이다() throws Exception {
        University blocked = school("차단대학교", "차단", "#111111", true);
        blocked.changeSymbol("symbols/" + "c".repeat(64) + ".png");
        em.flush();
        // 운영자가 쓰는 SQL 그대로(README)
        em.createNativeQuery("UPDATE university SET symbol_blocked = TRUE WHERE name = '차단대학교'")
                .executeUpdate();

        list(null).andExpect(jsonPath("$.data[0].symbolUrl").value(nullValue()));
    }

    @Test
    void 결과는_최대_300개까지만_준다() throws Exception {
        for (int i = 0; i < 301; i++) {
            school("대량%03d대학교".formatted(i), "대량" + i, "#111111", true);
        }

        list(null).andExpect(jsonPath("$.data", hasSize(300)));
        list("대량").andExpect(jsonPath("$.data", hasSize(300)));
    }

    @Test
    void 검색어가_31자_이상이면_400이다() throws Exception {
        list("가".repeat(31))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.details[0].field").value("query"));
        list("가".repeat(30)).andExpect(status().isOk());
    }

    @Test
    void 낡은_Authorization_헤더가_있어도_조회된다() throws Exception {
        school("헤더대학교", "헤더", "#111111", true);
        em.flush();
        em.clear();

        mvc.perform(
                        get("/api/universities")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer expired-or-garbage"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("헤더대학교"));
    }

    @Test
    void 조회는_GET으로만_공개되어_있다() throws Exception {
        mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/api/universities"))
                .andExpect(status().isUnauthorized());
    }
}
