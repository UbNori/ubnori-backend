package com.ubnori.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ubnori.auth.dto.LoginRequest;
import com.ubnori.auth.dto.LoginResponse;
import com.ubnori.auth.dto.SignupRequest;
import com.ubnori.auth.dto.SignupResponse;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.user.AccountStatus;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    // 테스트가 느려지지 않도록 비용을 최소(4)로 둔다.
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @Mock UserRepository userRepository;

    AuthService service;

    @BeforeEach
    void setUp() {
        service = new AuthService(userRepository, encoder);
    }

    private static SignupRequest signup(String email, String nickname) {
        return new SignupRequest(email, "password1", nickname);
    }

    private User storedUser(String rawPassword, AccountStatus status) {
        User user =
                User.builder()
                        .email("user@example.com")
                        .passwordHash(rawPassword == null ? null : encoder.encode(rawPassword))
                        .nickname("닉네임")
                        .build();
        ReflectionTestUtils.setField(user, "id", 7L);
        ReflectionTestUtils.setField(user, "accountStatus", status);
        return user;
    }

    @Test
    void 가입하면_비밀번호는_해시로_저장되고_이메일은_소문자로_정규화된다() {
        when(userRepository.saveAndFlush(any(User.class)))
                .thenAnswer(
                        inv -> {
                            User saved = inv.getArgument(0);
                            ReflectionTestUtils.setField(saved, "id", 1L);
                            return saved;
                        });

        SignupResponse response = service.signup(signup("  Hello@Example.COM ", "닉네임"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(captor.capture());
        User saved = captor.getValue();
        assertThat(saved.getEmail()).isEqualTo("hello@example.com");
        assertThat(saved.getPasswordHash()).isNotEqualTo("password1").startsWith("$2");
        assertThat(encoder.matches("password1", saved.getPasswordHash())).isTrue();
        assertThat(saved.getAccountStatus()).isEqualTo(AccountStatus.PENDING_VERIFICATION);
        assertThat(response.userId()).isEqualTo(1L);
        assertThat(response.email()).isEqualTo("hello@example.com");
    }

    @Test
    void 이미_가입된_이메일이면_저장하지_않고_실패한다() {
        when(userRepository.existsByEmail("a@example.com")).thenReturn(true);

        assertThatThrownBy(() -> service.signup(signup("A@example.com", "닉네임")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e ->
                                assertThat(e.getErrorCode())
                                        .isEqualTo(AuthErrorCode.EMAIL_ALREADY_EXISTS));
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void 이미_사용_중인_닉네임이면_저장하지_않고_실패한다() {
        when(userRepository.existsByNickname("닉네임")).thenReturn(true);

        assertThatThrownBy(() -> service.signup(signup("a@example.com", "닉네임")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e ->
                                assertThat(e.getErrorCode())
                                        .isEqualTo(AuthErrorCode.NICKNAME_ALREADY_EXISTS));
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void 동시_가입으로_저장이_실패하면_중복_오류로_바꿔_알려준다() {
        when(userRepository.saveAndFlush(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("Duplicate entry"));
        // 첫 확인에서는 없었지만, 저장 실패 뒤에는 다른 요청이 넣은 이메일이 보인다.
        when(userRepository.existsByEmail("a@example.com")).thenReturn(false, true);

        assertThatThrownBy(() -> service.signup(signup("a@example.com", "닉네임")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e ->
                                assertThat(e.getErrorCode())
                                        .isEqualTo(AuthErrorCode.EMAIL_ALREADY_EXISTS));
    }

    @Test
    void 중복이_아닌_저장_실패는_그대로_던진다() {
        when(userRepository.saveAndFlush(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("other"));

        assertThatThrownBy(() -> service.signup(signup("a@example.com", "닉네임")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 올바른_정보로_로그인하면_회원_요약을_돌려준다() {
        when(userRepository.findByEmail("user@example.com"))
                .thenReturn(Optional.of(storedUser("password1", AccountStatus.ACTIVE)));

        LoginResponse response = service.login(new LoginRequest(" User@Example.com ", "password1"));

        assertThat(response.userId()).isEqualTo(7L);
        assertThat(response.accountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void 인증_전_계정도_로그인할_수_있다() {
        when(userRepository.findByEmail("user@example.com"))
                .thenReturn(
                        Optional.of(storedUser("password1", AccountStatus.PENDING_VERIFICATION)));

        LoginResponse response = service.login(new LoginRequest("user@example.com", "password1"));

        assertThat(response.accountStatus()).isEqualTo(AccountStatus.PENDING_VERIFICATION);
    }

    @Test
    void 비밀번호가_틀리면_이메일이_없을_때와_같은_오류를_준다() {
        when(userRepository.findByEmail("user@example.com"))
                .thenReturn(Optional.of(storedUser("password1", AccountStatus.ACTIVE)));
        when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        BusinessException wrongPassword =
                catchBusiness(
                        () -> service.login(new LoginRequest("user@example.com", "wrong-pw1")));
        BusinessException unknownEmail =
                catchBusiness(
                        () -> service.login(new LoginRequest("nobody@example.com", "password1")));

        assertThat(wrongPassword.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_CREDENTIALS);
        assertThat(unknownEmail.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_CREDENTIALS);
        assertThat(wrongPassword.getMessage()).isEqualTo(unknownEmail.getMessage());
    }

    @Test
    void 소셜_전용_계정은_비밀번호로_로그인할_수_없다() {
        when(userRepository.findByEmail("user@example.com"))
                .thenReturn(Optional.of(storedUser(null, AccountStatus.ACTIVE)));

        assertThat(
                        catchBusiness(
                                        () ->
                                                service.login(
                                                        new LoginRequest(
                                                                "user@example.com", "password1")))
                                .getErrorCode())
                .isEqualTo(AuthErrorCode.INVALID_CREDENTIALS);
    }

    @Test
    void 정지된_계정은_비밀번호가_맞아도_로그인할_수_없다() {
        when(userRepository.findByEmail("user@example.com"))
                .thenReturn(Optional.of(storedUser("password1", AccountStatus.SUSPENDED)));

        assertThat(
                        catchBusiness(
                                        () ->
                                                service.login(
                                                        new LoginRequest(
                                                                "user@example.com", "password1")))
                                .getErrorCode())
                .isEqualTo(AuthErrorCode.ACCOUNT_SUSPENDED);
    }

    @Test
    void 비밀번호가_72바이트를_넘으면_조회하지_않고_실패한다() {
        String tooLong = "가".repeat(30); // 한글 한 글자 3바이트 x 30 = 90바이트

        assertThat(
                        catchBusiness(
                                        () ->
                                                service.login(
                                                        new LoginRequest(
                                                                "user@example.com", tooLong)))
                                .getErrorCode())
                .isEqualTo(AuthErrorCode.INVALID_CREDENTIALS);
        verify(userRepository, never()).findByEmail(any());
    }

    private static BusinessException catchBusiness(Runnable action) {
        try {
            action.run();
        } catch (BusinessException e) {
            return e;
        }
        throw new AssertionError("BusinessException이 발생해야 한다");
    }
}
