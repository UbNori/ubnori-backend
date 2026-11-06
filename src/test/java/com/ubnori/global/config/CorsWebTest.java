package com.ubnori.global.config;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalToIgnoringCase;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.auth.mfa.AdminTotpRepository;
import com.ubnori.auth.token.JwtConfig;
import com.ubnori.global.logging.RequestLoggingFilter;
import com.ubnori.global.response.ApiResponse;
import com.ubnori.global.security.RestAccessDeniedHandler;
import com.ubnori.global.security.RestAuthenticationEntryPoint;
import com.ubnori.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** 프런트(다른 출처)가 보내는 사전 요청과 실제 요청이 어떻게 처리되는지 확인한다. */
@WebMvcTest(
        controllers = CorsWebTest.ProbeController.class,
        properties = "ubnori.cors.allowed-origins=http://localhost:5173,https://app.example.com")
@Import({
    CorsConfig.class,
    SecurityConfig.class,
    JwtConfig.class,
    RestAuthenticationEntryPoint.class,
    RestAccessDeniedHandler.class,
    RequestLoggingFilter.class,
    CorsWebTest.ProbeController.class
})
class CorsWebTest {

    private static final String ALLOWED = "http://localhost:5173";
    private static final String OTHER = "https://evil.example.com";

    @Autowired MockMvc mvc;

    @MockitoBean UserRepository userRepository;
    @MockitoBean AdminTotpRepository adminTotpRepository;

    @RestController
    static class ProbeController {
        @GetMapping("/api/probe")
        ApiResponse<Void> api() {
            return ApiResponse.ok();
        }

        @PostMapping("/api/probe")
        ApiResponse<Void> post() {
            return ApiResponse.ok();
        }

        @GetMapping("/other/probe")
        ApiResponse<Void> other() {
            return ApiResponse.ok();
        }
    }

    @Test
    void 허용된_출처의_사전_요청은_로그인_없이_통과하고_허용_범위를_알려준다() throws Exception {
        mvc.perform(
                        options("/api/probe")
                                .header(HttpHeaders.ORIGIN, ALLOWED)
                                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                                .header(
                                        HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                                        "authorization,content-type,x-request-id"))
                .andExpect(status().isOk())
                // 와일드카드(*)가 아니라 요청한 출처 그대로 돌려준다.
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                .andExpect(
                        header().string(
                                        HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS,
                                        containsString("POST")))
                .andExpect(
                        header().string(
                                        HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
                                        equalToIgnoringCase(
                                                "Authorization, Content-Type, X-Request-Id")))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600"));
    }

    @Test
    void 허용되지_않은_출처의_사전_요청은_거부한다() throws Exception {
        mvc.perform(
                        options("/api/probe")
                                .header(HttpHeaders.ORIGIN, OTHER)
                                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    void 허용하지_않은_헤더나_메서드를_요청한_사전_요청은_거부한다() throws Exception {
        mvc.perform(
                        options("/api/probe")
                                .header(HttpHeaders.ORIGIN, ALLOWED)
                                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                                .header(
                                        HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                                        "x-custom-secret"))
                .andExpect(status().isForbidden());
        mvc.perform(
                        options("/api/probe")
                                .header(HttpHeaders.ORIGIN, ALLOWED)
                                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "TRACE"))
                .andExpect(status().isForbidden());
    }

    @Test
    void 로그인하지_않은_요청의_401에도_CORS_헤더가_붙어_프런트가_오류를_읽을_수_있다() throws Exception {
        mvc.perform(get("/api/probe").header(HttpHeaders.ORIGIN, ALLOWED))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ALLOWED))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                // 장애 때 요청을 추적하는 ID를 프런트가 읽을 수 있게 노출한다.
                .andExpect(
                        header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "X-Request-Id"))
                .andExpect(header().exists("X-Request-Id"));
    }

    @Test
    @WithMockUser(authorities = {"ROLE_USER", "STATUS_ACTIVE"})
    void 허용된_출처의_실제_요청은_성공하고_CORS_헤더가_붙는다() throws Exception {
        mvc.perform(get("/api/probe").header(HttpHeaders.ORIGIN, "https://app.example.com"))
                .andExpect(status().isOk())
                .andExpect(
                        header().string(
                                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN,
                                        "https://app.example.com"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    @Test
    @WithMockUser(authorities = {"ROLE_USER", "STATUS_ACTIVE"})
    void 허용되지_않은_출처의_실제_요청은_로그인한_상태여도_거부한다() throws Exception {
        mvc.perform(get("/api/probe").header(HttpHeaders.ORIGIN, OTHER))
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("Invalid CORS request")))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void 비슷하게_생긴_출처도_정확히_일치하지_않으면_거부한다() throws Exception {
        for (String origin :
                new String[] {
                    "http://localhost:5174", // 포트가 다르다
                    "https://localhost:5173", // 스킴이 다르다
                    "http://localhost:5173.evil.com", // 뒤에 붙인 도메인
                    "https://app.example.com.evil.com",
                    "null"
                }) {
            mvc.perform(
                            options("/api/probe")
                                    .header(HttpHeaders.ORIGIN, origin)
                                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    @WithMockUser(authorities = {"ROLE_USER", "STATUS_ACTIVE"})
    void Origin_헤더가_없는_요청과_같은_출처_요청에는_CORS_처리를_하지_않는다() throws Exception {
        // 서버 간 호출, curl 등은 Origin이 없다.
        mvc.perform(get("/api/probe"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        // Swagger UI처럼 같은 출처(여기서는 http://localhost)에서 부르는 요청은 CORS 검사 대상이 아니다.
        mvc.perform(get("/api/probe").header(HttpHeaders.ORIGIN, "http://localhost"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    @WithMockUser(authorities = {"ROLE_USER", "STATUS_ACTIVE"})
    void CORS는_api_경로에만_적용된다() throws Exception {
        mvc.perform(get("/other/probe").header(HttpHeaders.ORIGIN, ALLOWED))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }
}
