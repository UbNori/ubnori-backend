package com.ubnori.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** 실제 MySQL까지 가는 가입 → 로그인 흐름. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AuthIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository userRepository;

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String signupBody(String email, String nickname) {
        return "{\"email\":\"%s\",\"password\":\"password1\",\"nickname\":\"%s\"}"
                .formatted(email, nickname);
    }

    @Test
    void 가입하면_해시와_소문자_이메일로_저장되고_그_정보로_로그인할_수_있다() throws Exception {
        send("/api/auth/signup", signupBody("Tester@Example.com", "테스터"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.email").value("tester@example.com"))
                .andExpect(jsonPath("$.data.accountStatus").value("PENDING_VERIFICATION"));

        User saved = userRepository.findByEmail("tester@example.com").orElseThrow();
        assertThat(saved.getPasswordHash())
                .startsWith("$2")
                .hasSize(60)
                .doesNotContain("password1");
        assertThat(saved.getAccountStatus()).isEqualTo(AccountStatus.PENDING_VERIFICATION);

        // 대소문자가 달라도 같은 계정으로 로그인된다.
        send("/api/auth/login", "{\"email\":\"TESTER@example.com\",\"password\":\"password1\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(saved.getId()))
                .andExpect(jsonPath("$.data.accountStatus").value("PENDING_VERIFICATION"));
    }

    @Test
    void 같은_이메일이나_닉네임으로_다시_가입할_수_없다() throws Exception {
        send("/api/auth/signup", signupBody("dup@example.com", "중복테스트"))
                .andExpect(status().isCreated());

        send("/api/auth/signup", signupBody("DUP@example.com", "다른닉네임"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("EMAIL_ALREADY_EXISTS"));
        send("/api/auth/signup", signupBody("other@example.com", "중복테스트"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("NICKNAME_ALREADY_EXISTS"));
    }

    @Test
    void 틀린_비밀번호와_없는_이메일은_같은_401이다() throws Exception {
        send("/api/auth/signup", signupBody("login@example.com", "로그인테스트"))
                .andExpect(status().isCreated());

        send("/api/auth/login", "{\"email\":\"login@example.com\",\"password\":\"wrong-pw1\"}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
        send("/api/auth/login", "{\"email\":\"nobody@example.com\",\"password\":\"password1\"}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }
}
