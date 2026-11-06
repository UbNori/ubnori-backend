package com.ubnori.verification;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ubnori.auth.mfa.Totp;
import com.ubnori.consent.ConsentPolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** 인증 신청 테스트가 함께 쓰는 도우미: 회원 만들기, 발급받은 URL로 실제로 S3Mock에 파일 올리기. */
public final class VerificationTestSupport {

    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private VerificationTestSupport() {}

    public record Member(long id, String accessToken) {}

    /** 가입·로그인하고 필수 약관에도 동의한 회원. 학적 인증 신청 테스트는 대부분 이 회원으로 시작한다. */
    public static Member signupAndLogin(MockMvc mvc, String prefix) throws Exception {
        Member member = signupAndLoginWithoutConsent(mvc, prefix);
        agreeToAll(mvc, member);
        return member;
    }

    /** 현재 버전의 필수 약관 3종에 모두 동의한다(실제 API로). */
    public static void agreeToAll(MockMvc mvc, Member member) throws Exception {
        String items =
                ConsentPolicy.CURRENT_VERSIONS.entrySet().stream()
                        .map(
                                e ->
                                        "{\"type\":\"%s\",\"version\":\"%s\"}"
                                                .formatted(e.getKey(), e.getValue()))
                        .collect(Collectors.joining(","));
        mvc.perform(
                        post("/api/consents")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + member.accessToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"items\":[" + items + "]}"))
                .andExpect(status().isOk());
    }

    /** 가입·로그인만 한 회원(약관 동의 전). */
    public static Member signupAndLoginWithoutConsent(MockMvc mvc, String prefix) throws Exception {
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

    /** 2단계 인증을 등록하고 코드까지 입력해 얻은 토큰과, 이후 코드를 만들 때 쓸 비밀키. */
    public record Mfa(String accessToken, byte[] secret) {}

    /**
     * 관리자가 2단계 인증을 실제 API로 등록해(setup → enable) 2단계 인증을 마친 토큰을 얻는다. 관리자 API를 부르는 테스트의 준비 단계다. 호출하기
     * 전에 회원이 ACTIVE 관리자여야 한다.
     */
    public static Mfa enrollMfa(MockMvc mvc, String accessToken) throws Exception {
        String setup =
                mvc.perform(
                                post("/api/auth/mfa/setup")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        byte[] secret = Totp.fromBase32(JsonPath.read(setup, "$.data.secret"));
        String code = Totp.codeAt(secret, Totp.stepAt(Instant.now()));
        String enabled =
                mvc.perform(
                                post("/api/auth/mfa/enable")
                                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"code\":\"%s\"}".formatted(code)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return new Mfa(JsonPath.read(enabled, "$.data.accessToken"), secret);
    }

    /** {@link #enrollMfa(MockMvc, String)}를 회원 객체로 부른다. 2단계 인증을 마친 토큰을 가진 같은 회원을 돌려준다. */
    public static Member enrollMfa(MockMvc mvc, Member member) throws Exception {
        return new Member(member.id(), enrollMfa(mvc, member.accessToken()).accessToken());
    }
}
