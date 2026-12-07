package com.ubnori.university;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.global.storage.StorageProperties;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** 학교 심볼 이미지 API를 실제 MySQL·S3Mock으로 확인한다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UniversitySymbolApiTest {

    /** 내용은 아무 바이트면 된다. 서버는 저장된 것을 그대로 내려준다. */
    private static final byte[] IMAGE = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired S3Client s3;
    @Autowired StorageProperties storage;

    private final String key = "symbols/" + UUID.randomUUID().toString().replace("-", "") + ".png";

    @AfterEach
    void deleteObject() {
        s3.deleteObject(r -> r.bucket(storage.bucket()).key(key));
    }

    private University school(String symbolKey) {
        University university =
                University.builder()
                        .name("심볼" + UUID.randomUUID())
                        .shortName("심볼")
                        .primaryColor("#111111")
                        .active(true)
                        .build();
        university.changeSymbol(symbolKey);
        em.persist(university);
        em.flush();
        em.clear();
        return university;
    }

    private University schoolWithStoredSymbol() {
        s3.putObject(r -> r.bucket(storage.bucket()).key(key), RequestBody.fromBytes(IMAGE));
        return school(key);
    }

    @Test
    void 로그인_없이_심볼_PNG를_받는다() throws Exception {
        University university = schoolWithStoredSymbol();

        mvc.perform(get("/api/universities/{id}/symbol", university.getId()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "image/png"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "public, max-age=86400"))
                .andExpect(content().bytes(IMAGE));
    }

    @Test
    void 낡은_토큰이_있어도_받는다() throws Exception {
        University university = schoolWithStoredSymbol();

        mvc.perform(
                        get("/api/universities/{id}/symbol", university.getId())
                                .header(HttpHeaders.AUTHORIZATION, "Bearer garbage"))
                .andExpect(status().isOk());
    }

    @Test
    void 심볼이_없는_학교와_없는_학교는_404_SYMBOL_NOT_FOUND다() throws Exception {
        University university = school(null);

        for (long id : new long[] {university.getId(), 999_999_999L}) {
            mvc.perform(get("/api/universities/{id}/symbol", id))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("SYMBOL_NOT_FOUND"));
        }
    }

    @Test
    void 키는_있는데_객체가_없으면_404다() throws Exception {
        University university = school(key);

        mvc.perform(get("/api/universities/{id}/symbol", university.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("SYMBOL_NOT_FOUND"));
    }

    @Test
    void 차단한_학교의_심볼은_파일이_있어도_404다() throws Exception {
        University university = schoolWithStoredSymbol();
        em.createNativeQuery("UPDATE university SET symbol_blocked = TRUE WHERE id = :id")
                .setParameter("id", university.getId())
                .executeUpdate();

        mvc.perform(get("/api/universities/{id}/symbol", university.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("SYMBOL_NOT_FOUND"));
    }

    @Test
    void GET이_아니면_공개가_아니다() throws Exception {
        mvc.perform(post("/api/universities/{id}/symbol", 1)).andExpect(status().isUnauthorized());
    }
}
