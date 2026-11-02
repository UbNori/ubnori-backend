package com.ubnori.auth;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.auth.dto.LoginResponse;
import com.ubnori.auth.dto.SignupResponse;
import com.ubnori.global.config.SecurityConfig;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.global.exception.GlobalExceptionHandler;
import com.ubnori.global.security.RestAccessDeniedHandler;
import com.ubnori.global.security.RestAuthenticationEntryPoint;
import com.ubnori.user.AccountStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 로그인하지 않은 상태에서 호출되는 공개 API이므로 인증 없이 요청한다. */
@WebMvcTest(AuthController.class)
@Import({
    GlobalExceptionHandler.class,
    SecurityConfig.class,
    RestAuthenticationEntryPoint.class,
    RestAccessDeniedHandler.class
})
class AuthControllerTest {

    @Autowired MockMvc mvc;

    @MockitoBean AuthService authService;

    private ResultActions signup(String body) throws Exception {
        return mvc.perform(
                post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String signupBody(String email, String password, String nickname) {
        return "{\"email\":\"%s\",\"password\":\"%s\",\"nickname\":\"%s\"}"
                .formatted(email, password, nickname);
    }

    @Test
    void 가입에_성공하면_201과_회원_정보를_돌려주고_비밀번호는_내려가지_않는다() throws Exception {
        when(authService.signup(any()))
                .thenReturn(
                        new SignupResponse(
                                1L, "a@example.com", "닉네임", AccountStatus.PENDING_VERIFICATION));

        signup(signupBody("a@example.com", "password1", "닉네임"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.userId").value(1))
                .andExpect(jsonPath("$.data.accountStatus").value("PENDING_VERIFICATION"))
                .andExpect(content().string(not(containsString("password"))));
    }

    @Test
    void 이메일_형식이_틀리면_필드_사유와_함께_400이다() throws Exception {
        signup(signupBody("not-an-email", "password1", "닉네임"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.details[0].field").value("email"))
                .andExpect(jsonPath("$.error.details[0].reason").value("이메일 형식이 올바르지 않습니다."));
        verify(authService, never()).signup(any());
    }

    @Test
    void 비밀번호가_규칙에_맞지_않으면_400이다() throws Exception {
        // 8자 미만, 숫자 없음, 영문 없음, 한글 포함, 공백 포함, 65자
        for (String bad :
                new String[] {
                    "abc1234", "abcdefgh", "12345678", "비밀번호abc123", "pass word1", "a1".repeat(33)
                }) {
            signup(signupBody("a@example.com", bad, "닉네임"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.details[0].field").value("password"));
        }
        verify(authService, never()).signup(any());
    }

    @Test
    void 닉네임이_규칙에_맞지_않으면_400이다() throws Exception {
        // 1자, 13자, 공백 포함, 특수문자 포함
        for (String bad : new String[] {"가", "가나다라마바사아자차카타파", "닉 네임", "닉네임!"}) {
            signup(signupBody("a@example.com", "password1", bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.details[0].field").value("nickname"));
        }
    }

    @Test
    void 값이_비어_있으면_필드마다_사유가_나온다() throws Exception {
        signup("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details", hasSize(3)));
    }

    @Test
    void 이미_가입된_이메일이면_409다() throws Exception {
        when(authService.signup(any()))
                .thenThrow(new BusinessException(AuthErrorCode.EMAIL_ALREADY_EXISTS));

        signup(signupBody("a@example.com", "password1", "닉네임"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("EMAIL_ALREADY_EXISTS"));
    }

    @Test
    void 로그인에_성공하면_200이다() throws Exception {
        when(authService.login(any()))
                .thenReturn(new LoginResponse(1L, "닉네임", AccountStatus.ACTIVE));

        mvc.perform(
                        post("/api/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\"a@example.com\",\"password\":\"password1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("닉네임"))
                .andExpect(jsonPath("$.data.accountStatus").value("ACTIVE"));
    }

    @Test
    void 로그인_정보가_틀리면_401이다() throws Exception {
        when(authService.login(any()))
                .thenThrow(new BusinessException(AuthErrorCode.INVALID_CREDENTIALS));

        mvc.perform(
                        post("/api/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"email\":\"a@example.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void 로그인_요청에_값이_없으면_400이다() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details", hasSize(2)));
    }

    @Test
    void 요청_객체를_문자열로_바꿔도_비밀번호가_드러나지_않는다() {
        var signup = new com.ubnori.auth.dto.SignupRequest("a@example.com", "password1", "닉네임");
        var login = new com.ubnori.auth.dto.LoginRequest("a@example.com", "password1");

        org.assertj.core.api.Assertions.assertThat(signup.toString()).doesNotContain("password1");
        org.assertj.core.api.Assertions.assertThat(login.toString()).doesNotContain("password1");
    }
}
