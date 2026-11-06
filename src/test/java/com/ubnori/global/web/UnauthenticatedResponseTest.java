package com.ubnori.global.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.auth.mfa.AdminTotpRepository;
import com.ubnori.auth.token.JwtConfig;
import com.ubnori.global.config.SecurityConfig;
import com.ubnori.global.exception.GlobalExceptionHandler;
import com.ubnori.global.logging.RequestLoggingFilter;
import com.ubnori.global.security.RestAccessDeniedHandler;
import com.ubnori.global.security.RestAuthenticationEntryPoint;
import com.ubnori.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 로그인하지 않은 요청은 보호된 경로에서 공통 형식의 401을 받는다. */
@WebMvcTest(controllers = WebFoundationTest.ProbeController.class)
@Import({
    GlobalExceptionHandler.class,
    SecurityConfig.class,
    JwtConfig.class,
    RestAuthenticationEntryPoint.class,
    RestAccessDeniedHandler.class,
    RequestLoggingFilter.class,
    WebFoundationTest.ProbeController.class
})
class UnauthenticatedResponseTest {

    @Autowired MockMvc mvc;

    @MockitoBean UserRepository userRepository;
    @MockitoBean AdminTotpRepository adminTotpRepository;

    @Test
    void 로그인하지_않으면_401을_공통_형식으로_받는다() throws Exception {
        mvc.perform(get("/probe/ok"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.error.message").value("로그인이 필요합니다."));
    }

    @Test
    void 인증에_실패한_요청에도_요청ID가_붙는다() throws Exception {
        mvc.perform(get("/probe/ok")).andExpect(header().exists("X-Request-Id"));
    }
}
