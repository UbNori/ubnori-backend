package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.user.UserSuspendedEvent;
import com.ubnori.user.UserWithdrawnEvent;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SuspensionListenerTest {

    private static final long QUEUED = 9001;
    private static final long HOST = 9002;

    @Autowired MatchQueue queue;
    @Autowired RoomStore rooms;
    @Autowired SuspensionListener listener;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    @AfterEach
    void clearRedis() {
        for (String pattern : List.of("match:*", "room:*", "user:*:room")) {
            var keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
    }

    private void queueUp(long userId) {
        assertThat(queue.enqueue(new Waiter(userId, 1L, 1000, Instant.now()))).isPresent();
    }

    private void openRoom(long hostId) {
        rooms.create(hostId, "ABCD23", Instant.now());
        assertThat(rooms.findByHost(hostId)).isPresent();
    }

    @Test
    void 정지한_회원은_대기열에서_빠진다() {
        queueUp(QUEUED);

        listener.on(new UserSuspendedEvent(QUEUED));

        assertThat(queue.find(QUEUED)).isEmpty();
        assertThat(queue.waiters(100)).isEmpty();
    }

    @Test
    void 정지한_방장의_방은_없어진다() {
        openRoom(HOST);

        listener.on(new UserSuspendedEvent(HOST));

        assertThat(rooms.findByHost(HOST)).isEmpty();
    }

    @Test
    void 탈퇴하면_대기열에서_빠지고_열어_둔_방이_없어진다() {
        queueUp(QUEUED);
        openRoom(HOST);

        listener.on(new UserWithdrawnEvent(QUEUED));
        listener.on(new UserWithdrawnEvent(HOST));

        assertThat(queue.find(QUEUED)).isEmpty();
        assertThat(rooms.findByHost(HOST)).isEmpty();
    }

    @Test
    void 줄도_방도_없어도_조용히_끝난다() {
        assertThatCode(() -> listener.on(new UserSuspendedEvent(QUEUED)))
                .doesNotThrowAnyException();
    }

    @Test
    void 대기열_정리가_실패해도_방은_지운다() {
        openRoom(HOST);
        MatchQueue broken = mock(MatchQueue.class);
        when(broken.leave(HOST)).thenThrow(new IllegalStateException("redis down"));

        assertThatCode(() -> new SuspensionListener(broken, rooms).on(new UserSuspendedEvent(HOST)))
                .doesNotThrowAnyException();

        assertThat(rooms.findByHost(HOST)).isEmpty();
    }
}
