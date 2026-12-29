package com.ubnori.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.auth.mfa.MfaSessions;
import com.ubnori.auth.token.JwtService;
import com.ubnori.auth.token.RefreshTokenStore;
import com.ubnori.global.exception.BusinessException;
import com.ubnori.user.User;
import com.ubnori.user.UserRepository;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

/** 재발급 중 DB 조회가 실패하는 경우. 토큰 저장소는 실제 Redis를 쓰고 회원 조회만 흉내 낸다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class AuthRefreshFailureTest {

    @Autowired RefreshTokenStore store;
    @Autowired JwtService jwtService;
    @Autowired MfaSessions mfaSessions;
    @Autowired PasswordEncoder passwordEncoder;

    private final UserRepository userRepository = mock(UserRepository.class);
    private AuthService service;
    private User user;

    @BeforeEach
    void setUp() {
        service = new AuthService(userRepository, passwordEncoder, jwtService, store, mfaSessions);
        user = User.builder().email("refresh@example.com").nickname("재발급").build();
        ReflectionTestUtils.setField(user, "id", 7L);
    }

    @Test
    void 회원_조회가_실패해도_같은_토큰으로_다시_재발급할_수_있다() {
        String token = store.issue(7L);
        when(userRepository.findById(7L))
                .thenThrow(new DataAccessResourceFailureException("DB에 연결할 수 없음"))
                .thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.refresh(token))
                .isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(service.refresh(token).refreshToken()).isNotEqualTo(token);
        // 성공한 뒤에는 여전히 한 번만 쓸 수 있다.
        assertThatThrownBy(() -> service.refresh(token)).isInstanceOf(BusinessException.class);
    }

    @Test
    void 같은_토큰으로_동시에_재발급하면_하나만_성공한다() throws Exception {
        String token = store.issue(7L);
        // 두 요청이 모두 회원 조회까지 온 뒤에 함께 넘어가게 한다.
        CountDownLatch bothLooking = new CountDownLatch(2);
        when(userRepository.findById(7L))
                .thenAnswer(
                        inv -> {
                            bothLooking.countDown();
                            bothLooking.await(2, TimeUnit.SECONDS);
                            return Optional.of(user);
                        });

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Boolean> first = pool.submit(() -> succeeds(token));
            Future<Boolean> second = pool.submit(() -> succeeds(token));

            assertThat(
                            new boolean[] {
                                first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)
                            })
                    .containsExactlyInAnyOrder(true, false);
        }
    }

    private boolean succeeds(String token) {
        try {
            service.refresh(token);
            return true;
        } catch (BusinessException e) {
            return false;
        }
    }
}
