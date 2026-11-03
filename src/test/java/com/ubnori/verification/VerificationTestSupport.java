package com.ubnori.verification;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** 인증 신청 테스트가 함께 쓰는 도우미: 회원 만들기, 발급받은 URL로 실제로 S3Mock에 파일 올리기. */
public final class VerificationTestSupport {

    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private VerificationTestSupport() {}

    public record Member(long id, String accessToken) {}

    public static Member signupAndLogin(MockMvc mvc, String prefix) throws Exception {
        int n = SEQUENCE.incrementAndGet();
        String email = prefix + n + "@example.com";
        mvc.perform(
                        post("/api/auth/signup")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"%s\",\"password\":\"password1\",\"nickname\":\"%s%d\"}"
                                                .formatted(email, prefix, n)))
                .andExpect(status().isCreated());
        String body =
                mvc.perform(
                                post("/api/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\":\"%s\",\"password\":\"password1\"}"
                                                        .formatted(email)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return new Member(
                ((Number) JsonPath.read(body, "$.data.userId")).longValue(),
                JsonPath.read(body, "$.data.accessToken"));
    }

    /** 업로드 URL을 발급받아 그 URL과 헤더로 파일을 올리고, 파일 키를 돌려준다(실제 업로드 흐름과 같다). */
    public static String upload(MockMvc mvc, Member member, String contentType, byte[] content)
            throws Exception {
        String body =
                mvc.perform(
                                post("/api/verifications/upload-url")
                                        .header(
                                                HttpHeaders.AUTHORIZATION,
                                                "Bearer " + member.accessToken())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"contentType\":\"%s\",\"sizeBytes\":%d}"
                                                        .formatted(contentType, content.length)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        HttpRequest.Builder put =
                HttpRequest.newBuilder(URI.create(JsonPath.read(body, "$.data.uploadUrl")))
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(content));
        put.header("Content-Type", contentType);
        HttpResponse<String> response =
                HTTP.send(put.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("업로드 실패: " + response.statusCode());
        }
        return JsonPath.read(body, "$.data.key");
    }
}
