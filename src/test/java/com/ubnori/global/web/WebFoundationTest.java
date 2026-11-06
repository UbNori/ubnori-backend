package com.ubnori.global.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.auth.mfa.AdminTotpRepository;
import com.ubnori.auth.token.JwtConfig;
import com.ubnori.global.config.SecurityConfig;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.ErrorCode;
import com.ubnori.global.exception.GlobalExceptionHandler;
import com.ubnori.global.logging.RequestLoggingFilter;
import com.ubnori.global.response.ApiResponse;
import com.ubnori.global.security.RestAccessDeniedHandler;
import com.ubnori.global.security.RestAuthenticationEntryPoint;
import com.ubnori.user.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 공통 응답, 전역 예외 처리, 보안 응답, 요청 로깅 필터를 가짜 컨트롤러로 검증한다. */
@WebMvcTest(
        controllers = {
            WebFoundationTest.ProbeController.class,
            WebFoundationTest.BuiltInValidationController.class
        })
@Import({
    GlobalExceptionHandler.class,
    SecurityConfig.class,
    JwtConfig.class,
    RestAuthenticationEntryPoint.class,
    RestAccessDeniedHandler.class,
    RequestLoggingFilter.class,
    WebFoundationTest.ProbeController.class,
    WebFoundationTest.BuiltInValidationController.class
})
@WithMockUser(authorities = {"ROLE_USER", "STATUS_ACTIVE"})
class WebFoundationTest {

    @Autowired MockMvc mvc;

    /** 보안 설정이 요청마다 회원을 조회하므로 저장소를 대역으로 둔다. 이 테스트는 이미 로그인한 것으로 가정한다. */
    @MockitoBean UserRepository userRepository;

    @MockitoBean AdminTotpRepository adminTotpRepository;

    enum ProbeError implements ErrorCode {
        PROBE_CONFLICT_CASE;

        @Override
        public String code() {
            return "PROBE_CONFLICT";
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.CONFLICT;
        }

        @Override
        public String message() {
            return "기본 메시지";
        }
    }

    record Body(@NotBlank(message = "이름은 필수입니다.") String name) {}

    /** {@code @Validated}가 없으면 스프링 내장 메서드 검증(HandlerMethodValidationException)이 동작한다. */
    @RestController
    static class BuiltInValidationController {

        @GetMapping("/probe/page")
        ApiResponse<Void> page(@RequestParam @Min(value = 1, message = "1 이상이어야 합니다.") int page) {
            return ApiResponse.ok();
        }
    }

    /** {@code @Validated}가 있으면 AOP 검증(ConstraintViolationException)이 동작한다. */
    @Validated
    @RestController
    static class ProbeController {

        @GetMapping("/probe/aop-page")
        ApiResponse<Void> aopPage(
                @RequestParam @Min(value = 1, message = "1 이상이어야 합니다.") int page) {
            return ApiResponse.ok();
        }

        @GetMapping("/probe/ok")
        ApiResponse<Map<String, String>> ok() {
            return ApiResponse.ok(Map.of("hello", "윱놀이"));
        }

        @PostMapping("/probe/body")
        ApiResponse<Void> body(@Valid @RequestBody Body body) {
            return ApiResponse.ok();
        }

        @GetMapping("/probe/business")
        ApiResponse<Void> business() {
            throw new BusinessException(ProbeError.PROBE_CONFLICT_CASE);
        }

        @GetMapping("/probe/business-message")
        ApiResponse<Void> businessWithMessage() {
            throw new BusinessException(ProbeError.PROBE_CONFLICT_CASE, "직접 지정한 메시지");
        }

        @GetMapping("/probe/denied")
        ApiResponse<Void> denied() {
            throw new AccessDeniedException("secret reason");
        }

        @GetMapping("/probe/boom")
        ApiResponse<Void> boom() {
            throw new IllegalStateException("db password is hunter2");
        }

        @GetMapping("/probe/number")
        ApiResponse<Void> number(@RequestParam long id) {
            return ApiResponse.ok();
        }
    }

    @Test
    void 성공_응답은_success와_data만_내려간다() throws Exception {
        mvc.perform(get("/probe/ok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.hello").value("윱놀이"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    void 본문_검증에_실패하면_필드별_사유가_details에_담긴다() throws Exception {
        mvc.perform(
                        post("/probe/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.details", hasSize(1)))
                .andExpect(jsonPath("$.error.details[0].field").value("name"))
                .andExpect(jsonPath("$.error.details[0].reason").value("이름은 필수입니다."))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void 요청_파라미터_검증에_실패하면_파라미터_이름이_details에_담긴다_내장_검증() throws Exception {
        mvc.perform(get("/probe/page").param("page", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.details[0].field").value("page"))
                .andExpect(jsonPath("$.error.details[0].reason").value("1 이상이어야 합니다."));
    }

    @Test
    void 요청_파라미터_검증에_실패하면_파라미터_이름이_details에_담긴다_AOP_검증() throws Exception {
        mvc.perform(get("/probe/aop-page").param("page", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.details[0].field").value("page"))
                .andExpect(jsonPath("$.error.details[0].reason").value("1 이상이어야 합니다."));
    }

    @Test
    void 깨진_JSON은_MALFORMED_REQUEST로_응답한다() throws Exception {
        mvc.perform(
                        post("/probe/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void 타입이_맞지_않는_파라미터는_INVALID_INPUT이다() throws Exception {
        mvc.perform(get("/probe/number").param("id", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    void 필수_파라미터가_없으면_INVALID_INPUT이다() throws Exception {
        mvc.perform(get("/probe/number"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    void 업무_예외는_에러_코드의_상태와_기본_메시지를_쓴다() throws Exception {
        mvc.perform(get("/probe/business"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PROBE_CONFLICT"))
                .andExpect(jsonPath("$.error.message").value("기본 메시지"))
                .andExpect(jsonPath("$.error.details").doesNotExist());
    }

    @Test
    void 업무_예외에_메시지를_직접_주면_그_메시지를_쓴다() throws Exception {
        mvc.perform(get("/probe/business-message"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value("직접 지정한 메시지"));
    }

    @Test
    void 없는_경로는_404_NOT_FOUND다() throws Exception {
        mvc.perform(get("/probe/nothing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    void 지원하지_않는_메서드는_405다() throws Exception {
        mvc.perform(post("/probe/ok"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void 지원하지_않는_요청_형식은_415다() throws Exception {
        mvc.perform(post("/probe/body").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    void 권한_예외는_403이고_내부_사유를_노출하지_않는다() throws Exception {
        mvc.perform(get("/probe/denied"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"))
                .andExpect(content().string(not(containsString("secret reason"))));
    }

    @Test
    void 예상하지_못한_예외는_500이고_내부_정보를_노출하지_않는다() throws Exception {
        mvc.perform(get("/probe/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("hunter2"))));
    }

    @Test
    void 요청ID를_보내면_그대로_돌려주고_없으면_새로_만든다() throws Exception {
        mvc.perform(get("/probe/ok").header("X-Request-Id", "trace-abc_123"))
                .andExpect(header().string("X-Request-Id", "trace-abc_123"));
        mvc.perform(get("/probe/ok"))
                .andExpect(
                        header().string(
                                        "X-Request-Id",
                                        matchesPattern(
                                                "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")));
    }

    @Test
    void 안전하지_않은_요청ID는_버리고_새로_만든다() throws Exception {
        mvc.perform(get("/probe/ok").header("X-Request-Id", "bad id with spaces"))
                .andExpect(header().string("X-Request-Id", not("bad id with spaces")))
                .andExpect(header().exists("X-Request-Id"));
    }
}
