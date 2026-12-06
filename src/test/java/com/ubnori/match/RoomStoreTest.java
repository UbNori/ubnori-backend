package com.ubnori.match;

import static org.assertj.core.api.Assertions.assertThat;

import com.ubnori.TestcontainersConfiguration;
import com.ubnori.game.state.ActiveGames;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 친선전 방 저장소를 실제 Redis로 확인한다. 회원 번호는 임의의 값이고 판·줄 상태는 키를 직접 써서 만든다. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RoomStoreTest {

    private static final Instant T0 = Instant.parse("2026-12-06T00:00:00Z");
    private static final long HOST = 910_001L;
    private static final long GUEST = 910_002L;
    private static final long OTHER = 910_003L;

    @Autowired RoomStore rooms;
    @Autowired RoomProperties properties;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    @AfterEach
    void clean() {
        for (String pattern : List.of("room:*", "user:*:room", "match:*", "user:*:game")) {
            var keys = redis.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redis.delete(keys);
            }
        }
    }

    private boolean hasKey(String key) {
        return Boolean.TRUE.equals(redis.hasKey(key));
    }

    private RoomStore.Room joinable(long host, String code) {
        assertThat(rooms.create(host, code, T0)).isEqualTo(RoomStore.Created.CREATED);
        return rooms.find(code).orElseThrow();
    }

    @Test
    void 방을_만들면_두_키가_함께_생기고_유효_시간이_있다() {
        assertThat(rooms.create(HOST, "K7M2XQ", T0)).isEqualTo(RoomStore.Created.CREATED);

        RoomStore.Room room = rooms.find("K7M2XQ").orElseThrow();
        assertThat(room.code()).isEqualTo("K7M2XQ");
        assertThat(room.hostId()).isEqualTo(HOST);
        assertThat(room.createdAt()).isEqualTo(T0);
        assertThat(room.remaining())
                .isLessThanOrEqualTo(properties.ttl())
                .isGreaterThan(properties.ttl().minusSeconds(5));
        assertThat(rooms.findByHost(HOST)).map(RoomStore.Room::code).contains("K7M2XQ");
        assertThat(redis.getExpire(RoomStore.roomKey("K7M2XQ"))).isPositive();
        assertThat(redis.getExpire(RoomStore.hostKey(HOST))).isPositive();
    }

    @Test
    void 방_키와_방장_키는_같은_시간에_만료된다() {
        rooms.create(HOST, "K7M2XQ", T0);

        long roomMs = redis.getExpire(RoomStore.roomKey("K7M2XQ"), TimeUnit.MILLISECONDS);
        long hostMs = redis.getExpire(RoomStore.hostKey(HOST), TimeUnit.MILLISECONDS);

        assertThat(Math.abs(roomMs - hostMs)).isLessThan(2_000);
        assertThat(hostMs).isLessThanOrEqualTo(properties.ttl().toMillis());
    }

    @Test
    void 같은_방장이_다시_만들면_이전_방이_사라진다() {
        rooms.create(HOST, "AAAAAA", T0);

        assertThat(rooms.create(HOST, "BBBBBB", T0)).isEqualTo(RoomStore.Created.CREATED);

        assertThat(rooms.find("AAAAAA")).isEmpty();
        assertThat(rooms.find("BBBBBB")).isPresent();
        assertThat(redis.opsForValue().get(RoomStore.hostKey(HOST))).isEqualTo("BBBBBB");
    }

    @Test
    void 코드가_겹치면_CODE_TAKEN이고_먼저_있던_방은_그대로다() {
        rooms.create(HOST, "AAAAAA", T0);

        assertThat(rooms.create(OTHER, "AAAAAA", T0)).isEqualTo(RoomStore.Created.CODE_TAKEN);

        assertThat(rooms.find("AAAAAA").orElseThrow().hostId()).isEqualTo(HOST);
        assertThat(rooms.findByHost(OTHER)).isEmpty();
        assertThat(hasKey(RoomStore.hostKey(OTHER))).isFalse();
    }

    @Test
    void 판에_있거나_줄에_있거나_짝_확정_중이면_방을_만들지_못하고_아무것도_쓰지_않는다() {
        redis.opsForValue().set(ActiveGames.key(HOST), "some-game");
        assertThat(rooms.create(HOST, "AAAAAA", T0)).isEqualTo(RoomStore.Created.IN_GAME);
        redis.delete(ActiveGames.key(HOST));

        redis.opsForHash().put(MatchQueue.entryKey(HOST), "mmr", "1000");
        assertThat(rooms.create(HOST, "AAAAAA", T0)).isEqualTo(RoomStore.Created.IN_QUEUE);
        redis.delete(MatchQueue.entryKey(HOST));

        redis.opsForValue().set(MatchQueue.pendingKey(HOST), "1");
        assertThat(rooms.create(HOST, "AAAAAA", T0)).isEqualTo(RoomStore.Created.IN_QUEUE);

        assertThat(redis.keys("room:*")).isEmpty();
        assertThat(hasKey(RoomStore.hostKey(HOST))).isFalse();
    }

    @Test
    void 입장하면_방이_사라지고_둘에게_표식이_쓰인다() {
        RoomStore.Room created = joinable(HOST, "K7M2XQ");

        RoomStore.Joined joined = rooms.join("K7M2XQ", GUEST);

        assertThat(joined.status()).isEqualTo(RoomStore.JoinStatus.JOINED);
        assertThat(joined.room().hostId()).isEqualTo(HOST);
        assertThat(joined.room().code()).isEqualTo("K7M2XQ");
        assertThat(joined.room().createdAt()).isEqualTo(created.createdAt());
        assertThat(joined.room().remaining()).isPositive();
        assertThat(hasKey(RoomStore.roomKey("K7M2XQ"))).isFalse();
        assertThat(hasKey(RoomStore.hostKey(HOST))).isFalse();
        for (long id : List.of(HOST, GUEST)) {
            assertThat(hasKey(MatchQueue.pendingKey(id))).isTrue();
            assertThat(redis.getExpire(MatchQueue.pendingKey(id), TimeUnit.MILLISECONDS))
                    .isBetween(1L, MatchQueue.PENDING_TTL_MS);
        }
        assertThat(rooms.join("K7M2XQ", OTHER).status()).isEqualTo(RoomStore.JoinStatus.NOT_FOUND);
    }

    @Test
    void 거절된_입장은_방과_표식을_건드리지_않는다() {
        joinable(HOST, "K7M2XQ");

        assertThat(rooms.join("K7M2XQ", HOST).status()).isEqualTo(RoomStore.JoinStatus.OWN_ROOM);
        assertRoomUntouched();

        redis.opsForValue().set(ActiveGames.key(GUEST), "some-game");
        assertThat(rooms.join("K7M2XQ", GUEST).status()).isEqualTo(RoomStore.JoinStatus.IN_GAME);
        redis.delete(ActiveGames.key(GUEST));
        assertRoomUntouched();

        redis.opsForHash().put(MatchQueue.entryKey(GUEST), "mmr", "1000");
        assertThat(rooms.join("K7M2XQ", GUEST).status()).isEqualTo(RoomStore.JoinStatus.IN_QUEUE);
        redis.delete(MatchQueue.entryKey(GUEST));
        assertRoomUntouched();

        redis.opsForValue().set(MatchQueue.pendingKey(GUEST), "1");
        assertThat(rooms.join("K7M2XQ", GUEST).status()).isEqualTo(RoomStore.JoinStatus.IN_QUEUE);
        redis.delete(MatchQueue.pendingKey(GUEST));
        assertRoomUntouched();

        rooms.create(GUEST, "GGGGGG", T0);
        assertThat(rooms.join("K7M2XQ", GUEST).status()).isEqualTo(RoomStore.JoinStatus.HAS_ROOM);
        assertRoomUntouched();
        assertThat(rooms.find("GGGGGG")).isPresent();
    }

    @Test
    void 방장_키가_이_방을_가리키지_않으면_입장할_수_없다() {
        joinable(HOST, "K7M2XQ");
        redis.delete(RoomStore.hostKey(HOST)); // 방 키만 남은 어긋난 상태

        assertThat(rooms.join("K7M2XQ", GUEST).status()).isEqualTo(RoomStore.JoinStatus.NOT_FOUND);
        assertThat(hasKey(MatchQueue.pendingKey(GUEST))).isFalse();
        assertThat(rooms.find("K7M2XQ")).isPresent();

        redis.opsForValue().set(RoomStore.hostKey(HOST), "ZZZZZZ");
        assertThat(rooms.join("K7M2XQ", GUEST).status()).isEqualTo(RoomStore.JoinStatus.NOT_FOUND);
        assertThat(hasKey(MatchQueue.pendingKey(GUEST))).isFalse();
    }

    @Test
    void 방장이_판이나_줄이나_확정_중이면_입장할_수_없다() {
        joinable(HOST, "K7M2XQ");

        for (String key :
                List.of(
                        ActiveGames.key(HOST),
                        MatchQueue.entryKey(HOST),
                        MatchQueue.pendingKey(HOST))) {
            redis.opsForValue().set(key, "x");
            assertThat(rooms.join("K7M2XQ", GUEST).status())
                    .isEqualTo(RoomStore.JoinStatus.NOT_FOUND);
            assertThat(hasKey(MatchQueue.pendingKey(GUEST))).isFalse();
            assertThat(rooms.find("K7M2XQ")).isPresent();
            redis.delete(key);
        }
        assertThat(rooms.join("K7M2XQ", GUEST).status()).isEqualTo(RoomStore.JoinStatus.JOINED);
    }

    /** 거절 뒤에도 방은 그대로이고 방장·손님 어느 쪽에도 표식이 없다. */
    private void assertRoomUntouched() {
        assertThat(rooms.find("K7M2XQ")).isPresent();
        assertThat(redis.opsForValue().get(RoomStore.hostKey(HOST))).isEqualTo("K7M2XQ");
        assertThat(hasKey(MatchQueue.pendingKey(HOST))).isFalse();
        assertThat(hasKey(MatchQueue.pendingKey(GUEST))).isFalse();
    }

    @Test
    void 같은_코드로_16명이_동시에_입장하면_한_명만_된다() throws Exception {
        joinable(HOST, "K7M2XQ");
        int guests = 16;
        ExecutorService pool = Executors.newFixedThreadPool(guests);
        CountDownLatch ready = new CountDownLatch(guests);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<RoomStore.JoinStatus>> results = new ArrayList<>();
        for (int i = 0; i < guests; i++) {
            long guest = 920_000L + i;
            results.add(
                    pool.submit(
                            () -> {
                                ready.countDown();
                                go.await();
                                return rooms.join("K7M2XQ", guest).status();
                            }));
        }
        ready.await(5, TimeUnit.SECONDS);
        go.countDown();

        List<RoomStore.JoinStatus> statuses = new ArrayList<>();
        for (Future<RoomStore.JoinStatus> result : results) {
            statuses.add(result.get(10, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertThat(statuses).filteredOn(s -> s == RoomStore.JoinStatus.JOINED).hasSize(1);
        assertThat(statuses)
                .filteredOn(s -> s == RoomStore.JoinStatus.NOT_FOUND)
                .hasSize(guests - 1);
    }

    @Test
    void 같은_방장이_동시에_여러_번_만들어도_방은_하나만_남는다() throws Exception {
        int attempts = 8;
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> results = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            String code = "CODE" + String.format("%02d", i);
            results.add(
                    pool.submit(
                            () -> {
                                go.await();
                                return rooms.create(HOST, code, T0);
                            }));
        }
        go.countDown();
        for (Future<?> result : results) {
            result.get(10, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertThat(redis.keys("room:*")).hasSize(1);
        String hosted = redis.opsForValue().get(RoomStore.hostKey(HOST));
        assertThat(rooms.find(hosted)).isPresent();
    }

    @Test
    void 되살리기는_남은_시간을_지키고_방장에게_다른_방이_있으면_하지_않는다() {
        joinable(HOST, "K7M2XQ");
        RoomStore.Room room = rooms.join("K7M2XQ", GUEST).room();

        assertThat(rooms.restore(room)).isTrue();

        RoomStore.Room restored = rooms.find("K7M2XQ").orElseThrow();
        assertThat(restored.hostId()).isEqualTo(HOST);
        assertThat(restored.createdAt()).isEqualTo(room.createdAt());
        assertThat(restored.remaining()).isLessThanOrEqualTo(room.remaining());
        assertThat(redis.opsForValue().get(RoomStore.hostKey(HOST))).isEqualTo("K7M2XQ");

        // 방장이 그사이 새 방을 만들었다면 덮어쓰지 않는다. (입장이 쓴 표식은 서비스가 판 생성이 실패하면 지운다.)
        rooms.cancel(HOST);
        redis.delete(MatchQueue.pendingKey(HOST));
        redis.delete(MatchQueue.pendingKey(GUEST));
        assertThat(rooms.create(HOST, "NEWNEW", T0)).isEqualTo(RoomStore.Created.CREATED);
        assertThat(rooms.restore(room)).isFalse();
        assertThat(rooms.find("K7M2XQ")).isEmpty();
        assertThat(rooms.find("NEWNEW")).isPresent();
    }

    @Test
    void 남은_시간이_없는_방은_되살리지_않는다() {
        RoomStore.Room expired = new RoomStore.Room("K7M2XQ", HOST, T0, Duration.ZERO);

        assertThat(rooms.restore(expired)).isFalse();
        assertThat(rooms.find("K7M2XQ")).isEmpty();
        assertThat(hasKey(RoomStore.hostKey(HOST))).isFalse();
    }

    @Test
    void 취소는_두_키를_지우고_두_번째는_false다() {
        joinable(HOST, "K7M2XQ");

        assertThat(rooms.cancel(HOST)).isTrue();
        assertThat(rooms.cancel(HOST)).isFalse();

        assertThat(rooms.find("K7M2XQ")).isEmpty();
        assertThat(hasKey(RoomStore.hostKey(HOST))).isFalse();
        assertThat(rooms.cancel(OTHER)).isFalse();
    }

    @Test
    void 방_키가_사라지고_방장_키만_남으면_findByHost가_정리한다() {
        joinable(HOST, "K7M2XQ");
        redis.delete(RoomStore.roomKey("K7M2XQ"));

        assertThat(rooms.findByHost(HOST)).isEmpty();

        assertThat(hasKey(RoomStore.hostKey(HOST))).isFalse();
    }

    @Test
    void 유효_시간이_지나면_두_키가_모두_사라진다() throws Exception {
        RoomStore shortLived = new RoomStore(redis, new RoomProperties(Duration.ofSeconds(1), 6));
        assertThat(shortLived.create(HOST, "K7M2XQ", T0)).isEqualTo(RoomStore.Created.CREATED);
        assertThat(shortLived.find("K7M2XQ")).isPresent();

        Thread.sleep(1300);

        assertThat(shortLived.find("K7M2XQ")).isEmpty();
        assertThat(shortLived.findByHost(HOST)).isEmpty();
        assertThat(hasKey(RoomStore.hostKey(HOST))).isFalse();
    }
}
