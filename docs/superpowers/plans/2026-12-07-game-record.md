# 게임 결과 저장·조회 (#30) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 끝난 판의 결과와 수 기록을 MySQL에 남기고, 참가자가 상세와 내 전적을 조회한다.

**Architecture:** 행동을 저장하는 Redis 스크립트가 수 기록(`game:{id}:log`)을 함께 쌓고, 판이 끝나면 `game:unsaved`에 올린다. 전용 스레드의 저장기가 이를 꺼내 한 트랜잭션으로 MySQL에 넣는다. Redis 쪽은 `game.state`, DB와 API는 새 패키지 `game.record`가 맡는다.

**Tech Stack:** Java 21, Spring Boot 4.1.2, Spring Data JPA(`ddl-auto: validate`), Flyway, MySQL 8.4, Redis 7(Lua), JUnit 5 + Testcontainers.

**Spec:** `docs/superpowers/specs/2026-12-07-game-record-design.md`

## 계획 단계에서 정한 것

- 수 기록 항목에는 `START`·`THROW`·`MOVE`·`FORFEIT` 네 종류를 남긴다. 끝난 시각을 마지막 항목에서 얻기 위해서다. DB `game_move`에는 `THROW`·`MOVE`만 넣는다.
- DB 접근은 JPA. 말 번호 목록은 `"0,1"` 문자열로 저장한다.
- 기존 테이블처럼 외래 키를 건다(`users`, `university`, `game`). 지금은 회원을 지우는 기능이 없다.
- "이미 저장한 판"은 저장이 실패했을 때 `game_key`가 있는지 확인해 가린다(다른 무결성 오류를 성공으로 보지 않는다).
- 저장기는 `@Scheduled(scheduler = "gameRecordScheduler")`로 돌고, 첫 실행은 한 주기 뒤다.
- 끝난 판의 Redis 상태 보관을 확인하는 기존 테스트의 기대값은 10분에서 7일로 바뀐다(저장하면 10분).

## Global Constraints

- 설정: `ubnori.game.record.scan-interval` 500ms, `retry-delay` 5s, `unsaved-ttl` 7d.
- Redis 키: `game:{id}:log`(목록), `game:unsaved`(정렬 집합, 점수 = 다음에 시도할 시각 ms).
- 스키마는 `db/migration/V8__game_record.sql`로만 바꾼다. 앞 버전 파일은 고치지 않는다.
- DB 시각(`LocalDateTime`)은 서울 시각, API는 UTC `Instant`(`Times`).
- API는 `ApiResponse`로 감싼다. 남의 판·없는 판·진행 중인 판은 모두 404 `GAME_NOT_FOUND`. `size` 최대 50.
- 게임 행동 경로에서는 DB를 읽거나 쓰지 않는다.
- 전체 확인: `./gradlew spotlessApply` 뒤 `TZ=UTC ./gradlew cleanTest build`.
- 커밋 메시지는 한국어, `(#30)`으로 끝낸다. `Co-Authored-By`·"Generated with" 줄을 넣지 않는다.
- 로컬 3306의 MySQL은 건드리지 않는다. 심볼 이미지는 커밋하지 않는다.
- 테스트 이름은 한국어이고 숫자로 시작하지 않는다.

## Review Focus

1. 아무도 들어오지 않아 수 0개로 끝난 판 → 저장되고 `moves`는 빈 목록, `startedAt ≤ endedAt` (Task 3).
2. 학교가 없는 계정이 낀 판 → 저장이 실패하지 않고 API의 `university`는 `null` (Task 2, 4).
3. 배포 순간 진행 중이던 판(수 기록에 `START`가 없다) → 있는 만큼 저장하고 `startedAt = endedAt` (Task 2).
4. 업은 말 이동·잡기·빽도로 대기 복귀 → 말 번호와 잡힌 말이 맞고 `toNode`는 `null` (Task 1).
5. 끝난 시각이 같은 판들 → 목록 순서가 고정되고 페이지 사이에 겹치거나 빠지지 않는다 (Task 4).

---

### Task 1: 수 기록과 끝난 판 목록 (Redis)

**Files:**
- Create: `src/main/java/com/ubnori/game/state/{GameLogEntry,FinishedGame,FinishedGames,GameRecordProperties}.java`
- Modify: `game/state/{GameStateStore,GameStateCodec,GameSessionService}.java`, `game/GameConfig.java`, `src/main/resources/application.yml`
- Test: `src/test/java/com/ubnori/game/state/{GameLogEntryTest,FinishedGamesTest}.java`
- Modify(테스트): `GameStateStoreTest`(2인자 `create`·`saveIfLocked` 호출, 146행 부근 보관 기대값), `GamePresenceTest:185`(`saveIfLocked` 호출), `GameSessionServiceTest:451,454`(보관 기대값)

**Interfaces — Produces:**

```java
public record GameLogEntry(long seq, Kind kind, Integer seat, boolean auto, Instant at,
        YutResult result, List<Integer> pieceIds, Integer fromNode, Integer toNode,
        boolean finished, List<Integer> capturedPieceIds) {
    public enum Kind { START, THROW, MOVE, FORFEIT }
    static GameLogEntry start(Instant at);                       // seq 0, seat null
    static GameLogEntry of(long seq, boolean auto, Instant at, List<GameEvent> events);
}
public record FinishedGame(GameSession session, List<GameLogEntry> log) {}

@Component public class FinishedGames {
    public static final String KEY = "game:unsaved";
    public List<String> due(Instant now, int limit);             // 점수 <= now, 이른 순
    public Optional<FinishedGame> find(String gameId);           // 상태가 없으면 empty
    public void markSaved(String gameId);                        // 한 스크립트: log 삭제, 상태 보관 finishedTtl, zrem
    public void postpone(String gameId, Instant at);             // 목록에 있을 때만(ZADD XX)
    public void drop(String gameId);
}
@ConfigurationProperties("ubnori.game.record")
public record GameRecordProperties(Duration scanInterval, Duration retryDelay, Duration unsavedTtl) {}  // 500ms, 5s, 7d. 셋 다 1ms 이상

// GameStateStore
static String logKey(String gameId);                             // "game:{id}:log"
boolean create(GameSession session, Instant absentDue, GameLogEntry start);   // 기존 2인자 create를 대체
boolean create(GameSession session);                             // 유지(START 없이)
boolean saveIfLocked(GameSession session, String lockToken, GameLogEntry entry);
```

- [ ] **Step 1: 실패하는 테스트 쓰기**

`GameLogEntryTest` (Spring 없이, 이벤트를 직접 만든다):

```java
@Test void 던지기는_결과만_담는다()      // Thrown(1, MO, turn) → kind THROW, seat 1, result MO, pieceIds 빈 목록, fromNode null
@Test void 업은_말의_이동과_잡기를_담는다() // Moved(step pieceIds [0,2], from 3, to 5) + Captured(pieceIds [1,3]) → pieceIds [0,2], fromNode 3, toNode 5, capturedPieceIds [1,3]
@Test void 대기로_돌아가거나_난_이동은_도착_칸이_비어_있다() // returnedToWaiting → toNode null, finished false / finished → toNode null, finished true
@Test void 말을_낸_마지막_이동은_기권이_아니라_이동이다()      // [Moved, GradeUp, GameOver] → MOVE
@Test void 기권은_진_자리로_남는다()      // [GameOver(0, IDLE_FORFEIT)] → kind FORFEIT, seat 1
```

`FinishedGamesTest` (`@Import(TestcontainersConfiguration.class) @SpringBootTest`, 앞뒤로 `redis.delete(FinishedGames.KEY)`):

```java
@Test void 행동마다_수_기록이_상태_번호_순서로_쌓인다()
//  create → throw(DO) → move : log의 kind = [START, THROW, MOVE], seq = [0,1,2], auto 모두 false,
//  log의 TTL ≈ activeTtl
@Test void 서버가_대신_한_행동은_표시된다()                 // runTurnTimeout(id, now+1h) → 마지막 항목 auto true
@Test void 거절된_행동은_남지_않는다()
//  낡은 seq, 남의 차례, 남의 토큰으로 saveIfLocked → log 크기 그대로
@Test void 끝난_판은_목록에_오르고_상태와_기록을_길게_보관한다()
//  runAbsence → due(끝난 시각, 10)이 [id], 상태·log TTL ≈ 7d, log 마지막 kind FORFEIT, find(id)가 최종 상태를 돌려준다
@Test void 진행_중인_판은_목록에_없다()
@Test void 저장_처리하면_기록을_지우고_상태는_짧게_보관한다() // markSaved → log 없음, 상태 TTL ≈ finishedTtl, due 비어 있음. 두 번 불러도 같다
@Test void 미루기는_목록에_없는_판을_되살리지_않는다()
```

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests 'com.ubnori.game.state.*'` → 컴파일 실패(`GameLogEntry` 없음).

- [ ] **Step 3: 구현**

- `GameLogEntry.of`: 이벤트에서 `Thrown` → `Moved`(+모든 `Captured`의 말) → `GameOver` 순으로 종류를 정한다.
- 저장 스크립트: 기존 확인 뒤 `RPUSH log entry` + `PEXPIRE log ttl`(상태와 같은 ttl). 끝났으면 `ZADD game:unsaved <entry.at ms> <gameId>`. `ttl`은 끝났으면 `unsavedTtl`.
- 만들기 스크립트: `START`가 있으면 같은 방식으로 `RPUSH`. 보관 기간은 지금 그대로.
- `GameStateCodec`에 `String encodeLog(GameLogEntry)`, `GameLogEntry decodeLog(String)`.
- `GameSessionService.commit`에 `Instant at`을 넘겨 `reflect`에 쓴 시각과 같은 값을 항목에 담는다. `create`는 `GameLogEntry.start(now)`.
- `GameConfig`에 `GameRecordProperties` 등록, `application.yml`의 `ubnori.game`에 `record:` 블록.

- [ ] **Step 4: 통과 확인** — `./gradlew test --tests 'com.ubnori.game.*' --tests 'com.ubnori.realtime.*' --tests 'com.ubnori.match.*'` → BUILD SUCCESSFUL.

- [ ] **Step 5: 커밋** — `feat: 게임 중 수 기록을 Redis에 쌓고 끝난 판을 저장 대기 목록에 올리기 (#30)`

---

### Task 2: 테이블과 저장 (MySQL)

**Files:**
- Create: `src/main/resources/db/migration/V8__game_record.sql`
- Create: `src/main/java/com/ubnori/game/record/{GameRecord,GamePlayerRecord,GameMoveRecord,GameResult,PieceIdsConverter,GameRecordRepository,GamePlayerRecordRepository,GameMoveRecordRepository,GameRecorder,package-info}.java`
- Modify: `global/time/Times.java`
- Test: `src/test/java/com/ubnori/game/record/{GameRecorderTest,RecordFixtures}.java`
- Modify(테스트): `global/migration/SchemaMigrationTest.java`(테이블 3개와 `"8"` 추가)

**Interfaces:**
- Consumes: Task 1의 `FinishedGame`, `GameLogEntry`.
- Produces:

```java
// Times
public static LocalDateTime toSeoul(Instant instant);
// GameRecorder
@Transactional public void save(FinishedGame finished);
// 저장소
boolean GameRecordRepository.existsByGameKey(String gameKey);
Optional<GameRecord> GameRecordRepository.findByGameKey(String gameKey);
List<GamePlayerRecord> GamePlayerRecordRepository.findByGameIdInOrderBySeat(Collection<Long> gameIds);
List<GameMoveRecord> GameMoveRecordRepository.findByGameIdOrderBySeq(Long gameId);
public enum GameResult { WIN, LOSE }
```

열(스펙 4.3 그대로, 시각은 `DATETIME(6)`, 정수는 `INT`, `seq`·id는 `BIGINT`):

- `game`: `game_key VARCHAR(36)` 유일, `mode VARCHAR(20)`, `end_reason VARCHAR(30)`, `winner_user_id` FK users, `started_at`, `ended_at`. 모두 NOT NULL.
- `game_player`: `game_id` FK, `user_id` FK, `university_id` NULL FK, `seat`, `finished_pieces`, `result VARCHAR(10)`. 유일 `(game_id, seat)`, 색인 `(user_id, game_id)`.
- `game_move`: `game_id` FK, `seq`, `seat`, `type VARCHAR(10)`, `throw_result VARCHAR(10)` NOT NULL, `piece_ids VARCHAR(20)` NULL, `from_node` NULL, `to_node` NULL, `finished BOOLEAN`, `captured_piece_ids VARCHAR(20)` NULL, `auto BOOLEAN`, `created_at`. 유일 `(game_id, seq)`.

- [ ] **Step 1: 실패하는 테스트 쓰기**

`RecordFixtures`: `MatchFixtures`처럼 학교와 ACTIVE 회원을 만든다(학교 없는 회원 포함). `cleanup()`은 `game_move` → `game_player` → `game` → 회원 → 학교 순으로 지우고 `FinishedGames.KEY`를 지운다.

`GameRecorderTest` (손으로 만든 `FinishedGame`을 넣는다):

```java
@Test void 판과_두_사람과_수를_저장한다()
//  FRIENDLY, COMPLETED, 자리 1 승(말 4개 FINISHED), 자리 0은 1개 FINISHED
//  log = START(t0), THROW(t1), MOVE(t2)
//  → game: game_key, FRIENDLY, COMPLETED, winner = 자리 1 회원, startedAt = toSeoul(t0), endedAt = toSeoul(t2)
//  → player: seat/user/university_id/finishedPieces(1,4)/result(LOSE,WIN)
//  → move: 2건(START 제외), seq·seat·type·result·pieceIds·from·to·finished·captured·auto·createdAt이 항목과 같다
@Test void 학교가_없는_회원은_학교를_비운다()
@Test void 시작_항목이_없으면_시작_시각에_끝난_시각을_쓴다()   // log = MOVE, FORFEIT → 이동 1건, startedAt == endedAt
@Test void 같은_판을_두_번_저장하면_실패하고_한_벌만_남는다() // DataIntegrityViolationException, 행 수 1/2/n
@Test void 중간에_실패하면_아무것도_남지_않는다()           // 같은 seq 항목 둘 → 예외, game 행 0
```

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests 'com.ubnori.game.record.*'` → 컴파일 실패.

- [ ] **Step 3: 구현**

엔티티는 연관 대신 `Long` id 열로 두고 `BaseTimeEntity`를 상속하지 않는다. `type`은 `GameLogEntry.Kind`를 문자열로 저장한다. `PieceIdsConverter`는 빈 목록 ↔ `null`. `save`는 `game`을 먼저 넣고(중복이 여기서 걸린다), 학교는 저장 시점의 `users.university`를 읽는다. 수 기록이 통째로 비었으면 `Clock`의 지금을 끝난 시각으로 쓴다.

- [ ] **Step 4: 통과 확인** — `./gradlew test --tests 'com.ubnori.game.record.*' --tests 'com.ubnori.global.migration.*'` → BUILD SUCCESSFUL.

- [ ] **Step 5: 커밋** — `feat: 게임 기록 테이블과 끝난 판 저장 (#30)`

---

### Task 3: 저장기

**Files:**
- Create: `src/main/java/com/ubnori/game/record/{GameRecordScanner,GameRecordConfig}.java`
- Modify: `src/test/resources/application.properties`(`ubnori.game.record.scan-interval=1h`)
- Test: `src/test/java/com/ubnori/game/record/{GameRecordScannerTest,GameRecordThreadTest}.java`

**Interfaces:**
- Consumes: `FinishedGames`, `GameRecorder.save`, `GameRecordRepository.existsByGameKey`, `GameRecordProperties`.
- Produces: `public int GameRecordScanner.saveOnce()`(목록에서 정리한 판 수), 빈 `gameRecordScheduler`(스레드 1개, 이름 접두사 `game-record-`).

- [ ] **Step 1: 실패하는 테스트 쓰기**

`GameRecordScannerTest` (실제 `GameSessionService`로 판을 둔다. `playToEnd`: 던지기 차례면 `throwSticks`, 아니면 `game().suggestMove()`로 `move`):

```java
@Test void 끝까지_둔_판의_수를_다시_적용하면_마지막_말_위치와_같다()
//  playToEnd → saveOnce() == 1. Game.start(0)에 저장된 수를 순서대로 적용
//  (THROW: throwSticks(seat, () -> result), MOVE: move(seat, result, pieceIds.get(0)))
//  → sides·winnerSeat가 최종 상태와 같다. seq는 1..최종 seq 연속. end_reason COMPLETED
@Test void 친선전은_친선전으로_남는다()
@Test void 방치_기권은_대신_둔_수와_함께_남는다()   // runTurnTimeout을 1시간씩 늦춰 끝까지 → IDLE_FORFEIT, 모든 수 auto
@Test void 아무도_들어오지_않은_판도_남는다()       // runAbsence → ABSENT_FORFEIT, moves 0, startedAt <= endedAt, 승자 = 자리 1
@Test void 저장한_뒤에는_Redis를_정리한다()        // log 없음, 상태 TTL ≈ 10m, 목록 비어 있음
@Test void 저장에_실패하면_미뤘다가_다시_저장한다()
//  @MockitoSpyBean GameRecorder가 한 번 예외 → saveOnce() == 0, 점수 ≈ now+5s, 상태·log 남음
//  점수를 과거로 바꾸고 다시 → 저장됨
@Test void 한_판의_실패가_다른_판을_막지_않는다()
@Test void 이미_저장된_판은_정리만_한다()          // 저장 뒤 같은 id를 목록에 다시 넣고 saveOnce() == 1, 행은 한 벌
@Test void 두_저장기가_같은_판을_집어도_한_번만_저장된다() // 스레드 둘에서 동시에 saveOnce() → 행 1/2/n, 목록 비어 있음
@Test void 상태가_사라진_판은_목록에서_뺀다()
```

`GameRecordThreadTest` (`properties = "ubnori.game.record.scan-interval=100ms"`, `@DirtiesContext`):

```java
@Test void 저장이_멈춰도_공용_예약_스레드는_일한다()
//  spy GameRecorder.save가 latch에서 기다린다 → 판을 끝낸다 → save가 불린 스레드 이름이 "game-record-"로 시작하고,
//  그동안 taskScheduler.submit(() -> {}).get(2, SECONDS)가 성공하고 다른 판의 throwSticks도 성공한다 → latch를 연다
```

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests 'com.ubnori.game.record.*'` → 컴파일 실패.

- [ ] **Step 3: 구현**

`@Scheduled(scheduler = "gameRecordScheduler", initialDelayString/fixedDelayString = "${ubnori.game.record.scan-interval:500ms}")`. 한 번에 50건. 판마다: `find`가 비면 `drop` + `log.error`; `save` 성공이면 `markSaved`; `RuntimeException`이면 `existsByGameKey`가 참일 때 `markSaved`, 아니면 `postpone(now + retryDelay)` + `log.warn`(이 확인 자체가 실패해도 미룬다). 시각은 주입한 `Clock`. 훑기 전체의 예외도 삼켜 예약이 끊기지 않게 한다(`GameTimerScanner`와 같은 방식).

- [ ] **Step 4: 통과 확인** — `./gradlew test --tests 'com.ubnori.game.record.*'` → BUILD SUCCESSFUL.

- [ ] **Step 5: 커밋** — `feat: 끝난 판을 전용 스레드에서 저장하고 실패하면 다시 시도 (#30)`

---

### Task 4: 조회 API

**Files:**
- Create: `src/main/java/com/ubnori/game/record/{GameRecordController,GameRecordQueryService}.java`, `game/record/dto/{GameDetailResponse,GameSummaryResponse,GameSchool}.java`
- Modify: `GameRecordRepository`
- Test: `src/test/java/com/ubnori/game/record/GameRecordControllerTest.java`(기존 `MatchControllerTest`의 인증 방식)

**Interfaces — Produces:**

```java
// GET /api/games/{gameId} → ApiResponse<GameDetailResponse>
record GameDetailResponse(String gameId, GameMode mode, GameEvent.GameOver.Reason endReason,
        Instant startedAt, Instant endedAt, int mySeat, List<Player> players, List<Move> moves)
record Player(int seat, String nickname, GameSchool university, int finishedPieces, GameResult result)
record Move(long seq, int seat, GameLogEntry.Kind type, YutResult throwResult, List<Integer> pieceIds,
        Integer fromNode, Integer toNode, boolean finished, List<Integer> capturedPieceIds,
        boolean auto, Instant createdAt)
// GET /api/games/me?page=0&size=20 → ApiResponse<PageResponse<GameSummaryResponse>>
record GameSummaryResponse(String gameId, GameMode mode, GameResult result,
        GameEvent.GameOver.Reason endReason, int finishedPieces, Opponent opponent, Instant endedAt)
record Opponent(String nickname, GameSchool university, int finishedPieces)
record GameSchool(Long id, String name, String shortName, String primaryColor, String symbolUrl)
```

- [ ] **Step 1: 실패하는 테스트 쓰기** (`GameRecorder.save`로 판을 심는다)

```java
@Test void 참가자는_결과와_수를_상태_번호_순서로_본다()   // 두 참가자 각각 mySeat 0/1, 시각은 UTC Instant, THROW의 pieceIds는 []
@Test void 남의_판과_없는_판과_진행_중인_판은_같은_404다() // 셋 모두 404 GAME_NOT_FOUND, 본문이 같다. "abc" 같은 번호도 404
@Test void 로그인하지_않거나_인증_전_회원은_거절된다()     // 401, 403
@Test void 내_전적은_최근에_끝난_판부터다()               // 남의 판 제외. result·finishedPieces·opponent가 내 기준
@Test void 끝난_시각이_같아도_페이지가_겹치거나_빠지지_않는다() // 같은 endedAt 3판, size=1로 3쪽 → gameId 셋이 모두 다르다
@Test void 닉네임은_지금_것_학교는_저장해_둔_것이다()
@Test void 학교가_없는_상대는_null이다()
@Test void 차단한_학교의_심볼은_null이다()               // symbol_key 있고 symbol_blocked = true
@Test void 잘못된_페이지_값은_400이다()                  // page=-1, size=0, size=51
```

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests 'com.ubnori.game.record.GameRecordControllerTest'` → 404/컴파일 실패.

- [ ] **Step 3: 구현**

목록 쿼리(정렬 고정):

```java
@Query("""
        select g from GameRecord g
        where exists (select 1 from GamePlayerRecord p where p.gameId = g.id and p.userId = :userId)
        order by g.endedAt desc, g.id desc
        """)
Page<GameRecord> findMine(long userId, Pageable pageable);
```

한 페이지의 참가자·회원·학교는 각각 한 번에 읽는다(판 수만큼 조회하지 않는다). 서비스는 `@Transactional(readOnly = true)`. 컨트롤러의 `page`·`size` 검증과 `@AuthenticationPrincipal Jwt`는 기존 관리자 목록·`MatchController`와 같게 한다.

- [ ] **Step 4: 통과 확인** — `./gradlew test --tests 'com.ubnori.game.record.*' --tests 'com.ubnori.global.*'` → BUILD SUCCESSFUL.

- [ ] **Step 5: 커밋** — `feat: 게임 상세와 내 전적 조회 API (#30)`

---

### Task 5: 문서와 전체 확인

**Files:** Modify: `README.md`(패키지 구조, "게임 기록" 절: 저장 흐름, 설정 3개, API 2개, 7일 한계, 끝난 직후 잠깐 404)

- [ ] **Step 1:** README를 쓴다.
- [ ] **Step 2:** `./gradlew spotlessApply` → `TZ=UTC ./gradlew cleanTest build` → BUILD SUCCESSFUL. `build/test-results/test/*.xml`에서 실패 0, 총 개수를 기록한다.
- [ ] **Step 3: 실제 서버 확인** — compose의 MySQL(3307)에 임시 DB를 만들고 `.claude/launch.json`에 임시 설정을 더해 `preview_start`로 띄운다. 두 계정으로 친선전 방을 만들어 WebSocket으로 끝까지 두고(또는 방치 기권), 두 API를 두 계정과 제3의 계정으로 부른다. 확인 뒤 서버를 끄고 임시 DB·Redis 키·`launch.json`을 되돌린다.
- [ ] **Step 4: 커밋** — `docs: 게임 기록 저장·조회 설명 (#30)`
