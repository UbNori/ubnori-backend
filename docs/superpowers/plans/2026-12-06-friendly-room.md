# 친선전 방 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 방장이 초대 코드를 받고 친구가 그 코드로 입장하면 그 순간 친선전 판이 만들어져 둘에게 `MATCH_FOUND`가 가게 한다.

**Architecture:** 방은 Redis(`room:{코드}` 해시 + `user:{방장}:room`)에 두고 입장은 Lua 스크립트 하나로 "방 소비 + 두 사람에게 '짝 확정 중' 표식"을 한다. 판은 빠른 대전과 같은 `GameSessionService.create`로 만들고(판 종류 `GameMode` 추가), 판 시작 부분(자리·선공·상대 정보·`MATCH_FOUND`)을 `GameStarter`로 뽑아 두 기능이 같이 쓴다.

**Tech Stack:** Spring Boot 4.1 / Spring 7, Java 21, Redis(Lua, `StringRedisTemplate`), STOMP, Jackson 3(`tools.jackson`), JUnit5·AssertJ·Mockito·Testcontainers, Gradle + Spotless.

**Spec:** `docs/superpowers/specs/2026-12-06-friendly-room-design.md` (이하 "설계서"). 바탕: `docs/superpowers/specs/2026-12-05-match-queue-design.md`.

## Global Constraints

- 브랜치 `feat/friendly-room`. 커밋 메시지는 `feat:`/`docs:`/`test:` 접두 + 한국어 제목 + 끝에 ` (#29)`. **`Co-Authored-By` 줄을 넣지 않는다**(사용자 규칙). 커밋 전에 `./gradlew spotlessApply`.
- 판은 `GameSessionService.create`로만 만든다. 새 판 만드는 길을 따로 만들지 않는다.
- 상태는 Redis에만 둔다. 서버 메모리 상태에 기대지 않는다. Redis Cluster는 지원하지 않는다(스크립트가 키 이름을 이어 붙여 쓴다).
- 방: `room:{코드}` 해시(`hostId`, `createdAt` epoch ms), `user:{회원}:room` = 방장의 코드. **둘은 같은 스크립트에서 같은 유효 시간으로 쓰고 함께 지운다.** 기본 유효 시간 `ubnori.room.ttl`=`10m`, `ubnori.room.code-length`=`6`.
- 코드 글자 집합(정확히 31자): `ABCDEFGHJKMNPQRSTUVWXYZ23456789`. 난수는 주입된 `RandomGenerator`(운영은 `SecureRandom`). 입력은 앞뒤 공백을 자르고 `Locale.ROOT`로 대문자화. 형식이 틀리면 없는 코드와 같다.
- "짝 확정 중" 표식은 #28의 `match:pending:{회원}`(`MatchQueue.pendingKey`, 유효 10초)을 그대로 쓴다. 표식을 쓰는 사람은 판·줄·방을 새로 얻지 못한다.
- 입장이 거절돼도 방은 그대로. 판 생성이 실패하면 표식을 지우고 방을 **남은 유효 시간 그대로** 되살린다.
- 오류(`BusinessException`): `ROOM_NOT_FOUND` 404(없음·만료·이미 시작됨·형식 오류·방장 회원이 ACTIVE가 아님), `ROOM_OWN_ROOM` 409, `ROOM_ALREADY_IN_GAME` 409, `ROOM_IN_QUEUE` 409(줄에 있음 또는 짝 확정 중), `ROOM_HAS_ROOM` 409(입장하려는 사람에게 자기 방이 있음), `MatchErrorCode.MATCH_HAS_ROOM` 409(방이 있는 사람이 줄에 서려 함).
- API는 ACTIVE 회원만(`/api/**` 기본 규칙). 응답은 `ApiResponse`(null 필드는 응답에서 빠진다).
- `GameSession`의 저장 형식 버전을 3으로 올리고 버전 1·2는 계속 읽는다(`mode` 없음 → `QUICK`).
- 취소가 "판이 만들어지는 중"을 기다리는 최대 시간은 2초(기존 `MatchService.PAIRING_WAIT`과 같다).
- 테스트가 쓰는 Redis·DB 값은 테스트가 지운다. `application.properties`(테스트)의 매칭 설정(`scan-interval=1h`, `refresh=1h`, `queue-ttl=2h`)은 그대로 둔다.

## Review Focus

설계서가 낳지만 어느 작업의 본 테스트도 따로 겨냥하지 않을 수 있는 입력·상태. 각 줄의 테스트는 괄호의 작업에 들어 있다.

1. **방장 회원이 사라졌거나 ACTIVE가 아니다**(탈퇴·정지)인 방에 입장 → 500이 반복되지 않고 404로 답하며 그 방은 지워진다. (Task 5)
2. **방 키와 방장 키가 어긋난다**(한쪽만 남음) → 읽기에서 정리하고, 어긋난 방장 키가 빠른 대전 줄 서기를 막지 않는다. (Task 4, 5)
3. **이상한 코드 입력**(소문자, 앞뒤 공백, 전각 문자, 한글, 특수문자·경로 구분자, 아주 긴 문자열, 빈 문자열) → 예외·500이 아니라 `ROOM_NOT_FOUND`. (Task 3, 6)
4. **판을 만드는 중(표식)에 방장이 줄 서기·새 방 만들기·취소**를 하는 경우 → 줄 서기·방 만들기는 거절, 취소는 판이 만들어지길 기다렸다 `MATCHED`. (Task 5)
5. **방장이 접속하지 않은 방에 입장**(브라우저를 닫음) → 방은 만료까지 남아 있고, 입장하면 판이 만들어지며 이탈 마감이 올라가 #27이 정리한다. (Task 5, 7)

---

### Task 1: 판 종류(`GameMode`)와 저장 형식 3

**Files:**
- Create: `src/main/java/com/ubnori/game/state/GameMode.java`
- Modify: `src/main/java/com/ubnori/game/state/GameSession.java`, `GameStateCodec.java`, `GameSessionService.java`
- Test: `src/test/java/com/ubnori/game/state/GameSessionTest.java`, `GameStateCodecTest.java`, `GameSessionServiceTest.java`

**Interfaces:**
- Produces: `public enum GameMode { QUICK, FRIENDLY; public boolean countsForRanking() }` — `QUICK`만 `true`. `GameSession`의 **마지막** 구성요소 `GameMode mode`(null 불가). 기존 4인자 생성자와 7인자 생성자는 `mode = QUICK`으로 남긴다(테스트 36곳을 건드리지 않으려는 것). `GameSession.mode()`, `next(...)`는 `mode`를 이어받는다. `GameSessionService.create(List<Long> playerIds, int firstSeat, GameMode mode)` 신설; 기존 `create(List<Long>, int)`는 `QUICK`으로 위임하는 오버로드로 남긴다.
- Consumes: 없음.

- [ ] **Step 1: 실패하는 테스트를 쓴다**
  - `GameSessionTest`: `판_종류를_정하지_않으면_빠른_대전이다`(4인자 생성자 → `mode()`가 `QUICK`), `판_종류는_비워_둘_수_없다`(8인자에 `null` → `NullPointerException`), `다음_상태도_판_종류를_이어받는다`(`FRIENDLY` 세션의 `next(Game.start(0), null, List.of(0, 0), null).mode()`가 `FRIENDLY`), `친선전만_랭킹에_반영하지_않는다`(`QUICK.countsForRanking()` true, `FRIENDLY` false).
  - `GameStateCodecTest`: `판_종류가_저장되고_읽힌다`(`FRIENDLY` 세션 encode→decode가 같음), `버전_2_저장물은_빠른_대전으로_읽는다`(기존 버전 1 저장물 테스트와 같은 방식으로 `"version":2` 이고 `mode` 필드가 없는 JSON 문자열을 직접 써서 decode → `mode()`가 `QUICK`). 기존 `저장할_때는_형식_버전을_적는다`는 `"version":3`을, `모르는_형식_버전은_읽지_않는다`는 `"version":3`→`"version":4` 치환과 메시지에 `4` 포함을 기대하도록 고친다.
  - `GameSessionServiceTest`: `친선전으로_만든_판은_종류가_남는다`(`create(List.of(ZERO, ONE), 0, GameMode.FRIENDLY)`의 `mode()`와 `get(...)`으로 다시 읽은 `mode()`가 모두 `FRIENDLY`), `종류를_안_정하고_만든_판은_빠른_대전이다`(2인자 `create` → `QUICK`).
- [ ] **Step 2: 실패를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.game.state.GameSessionTest' --tests 'com.ubnori.game.state.GameStateCodecTest' --tests 'com.ubnori.game.state.GameSessionServiceTest'`
  Expected: 컴파일 오류(`GameMode` 없음)로 FAIL.
- [ ] **Step 3: 구현한다**
  - `GameMode` 신설. `GameSession` 구성요소와 보조 생성자, `next`. `GameStateCodec`: `FORMAT_VERSION = 3`, `Stored`에 `String mode`를 **마지막**에 추가(`from`은 `mode().name()`, `toSession`은 `mode == null ? QUICK : GameMode.valueOf(mode)`), 읽을 수 있는 최소 버전은 1 그대로, 클래스 주석의 버전 설명에 3을 적는다. `GameSessionService.create`는 만든 `GameSession`에 `mode`를 넣는다.
- [ ] **Step 4: 통과를 확인한다**
  Run: 위와 같은 명령, 그리고 `./gradlew test --tests 'com.ubnori.game.*'`
  Expected: PASS(`BUILD SUCCESSFUL`, 실패 0).
- [ ] **Step 5: 커밋**
  ```bash
  ./gradlew spotlessApply
  git add src/main/java/com/ubnori/game src/test/java/com/ubnori/game
  git commit -m "feat: 판 종류(GameMode)와 게임 저장 형식 3 (#29)"
  ```

---

### Task 2: 판 시작 부분 추출(`GameStarter`)과 `MATCH_FOUND`의 `mode`

**Files:**
- Create: `src/main/java/com/ubnori/match/GameStarter.java`
- Modify: `match/MatchService.java`, `match/MatchFoundEvent.java`, `realtime/MatchMessages.java`
- Test: `src/test/java/com/ubnori/match/GameStarterTest.java`(신설), `match/MatchServiceTest.java`, `realtime/MatchMessagesTest.java`

**Interfaces:**
- Consumes: Task 1의 `GameMode`, `GameSessionService.create(List<Long>, int, GameMode)`.
- Produces:
  ```java
  @Component class GameStarter {            // package-private, com.ubnori.match
      GameStarter(GameSessionService games, UserRepository users, MascotRepository mascots,
                  ApplicationEventPublisher events, RandomGenerator random)
      Started start(List<Long> userIds, GameMode mode)   // 두 사람. 자리 순서·선공을 정하고 판을 만든다. 실패하면 RuntimeException, 이때 판은 만들어지지 않는다
      void announce(Started started)                     // 이벤트마다 발행, 예외는 삼키고 경고만
      MatchView viewOf(long me, GameSession session)     // 상태 조회용(선공 없음)
      record Started(GameSession session, List<MatchFoundEvent> events) {
          MatchFoundEvent eventFor(long userId)
      }
  }
  record MatchFoundEvent(long userId, MatchView match, int firstSeat, GameMode mode)
  record MatchFoundMessage(String type, String gameId, int mySeat, int firstSeat, GameMode mode, MatchView.Opponent opponent)
  ```
  `MatchService`의 **생성자 서명은 그대로 둔다**(`MatchServiceTest`가 7곳에서 `new MatchService(...)`로 만든다). `MatchService`는 받은 협력자로 `GameStarter`를 내부에서 만들어 쓴다(상태가 없는 객체라 같은 동작이다). `RoomService`는 `GameStarter`를 빈으로 받는다.

- [ ] **Step 1: 실패하는 테스트를 쓴다**
  - `GameStarterTest`(`@SpringBootTest` + `TestcontainersConfiguration`, `MatchFixtures` 사용, 난수는 `MatchServiceTest`의 `fixed`와 같은 고정값): `두_사람의_판을_종류와_함께_만들고_알림_둘을_돌려준다`(`start(List.of(a, b), FRIENDLY)` → `session().mode()` `FRIENDLY`, 이벤트 2개, `mySeat`가 서로 다르고 상대 닉네임이 서로 맞음, 두 이벤트의 `mode`·`firstSeat`가 같음, `ActiveGames.find`가 둘 다 판 번호), `회원이_없으면_판을_만들지_않는다`(없는 회원 번호 포함 → `IllegalStateException`이고 존재하는 쪽의 `ActiveGames.find`가 비어 있음), `알림을_못_보내도_예외가_나가지_않는다`(발행기가 던지게 한 `GameStarter`로 `announce` → 예외 없음).
  - `MatchServiceTest`: `빠른_대전으로_만든_판은_QUICK이다`(`matchOnce` 뒤 `session.mode()`와 이벤트 `mode()`가 `QUICK`).
  - `MatchMessagesTest`: `MATCH_FOUND`에 `mode`가 `"QUICK"`/`"FRIENDLY"`로 실린다(기존 단언은 그대로 두고 필드 하나 추가).
- [ ] **Step 2: 실패를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.match.GameStarterTest' --tests 'com.ubnori.match.MatchServiceTest' --tests 'com.ubnori.realtime.MatchMessagesTest'`
  Expected: 컴파일 오류로 FAIL.
- [ ] **Step 3: 구현한다**
  - `MatchService.matchPair`의 "자리·선공 정하기 → 회원·마스코트 읽기 → `games.create` → 이벤트 만들기"와 `finishPair`를 제외한 발행 부분, `viewOf`, `loadUsers`/`loadMascots`/`opponentOf`를 `GameStarter`로 **옮긴다**(동작 보존: 난수 호출 순서는 `nextBoolean()` 다음 `nextInt(2)`, 실패 시 보상 처리와 로그는 `MatchService`에 그대로). `MatchService`는 `starter.start(List.of(a, b), GameMode.QUICK)`, `starter.announce`, `starter.viewOf`를 부른다. `MatchFoundEvent`·`MatchFoundMessage`에 `mode`를 더하고 `MatchFoundMessage.of`를 맞춘다.
- [ ] **Step 4: 통과를 확인한다**
  Run: 위 명령, 그리고 `./gradlew test --tests 'com.ubnori.match.*' --tests 'com.ubnori.realtime.*'`
  Expected: PASS. 기존 빠른 대전 테스트가 하나도 깨지지 않는다.
- [ ] **Step 5: 커밋**
  ```bash
  ./gradlew spotlessApply
  git add src/main src/test
  git commit -m "refactor: 판 시작을 GameStarter로 뽑고 MATCH_FOUND에 mode 추가 (#29)"
  ```

---

### Task 3: 방 설정(`RoomProperties`)과 초대 코드(`RoomCodes`)

**Files:**
- Create: `src/main/java/com/ubnori/match/RoomProperties.java`, `RoomCodes.java`
- Modify: `match/MatchConfig.java`(`@EnableConfigurationProperties({MatchProperties.class, RoomProperties.class})`)
- Test: `src/test/java/com/ubnori/match/RoomPropertiesTest.java`, `RoomCodesTest.java`

**Interfaces:**
- Produces:
  ```java
  @ConfigurationProperties("ubnori.room")
  public record RoomProperties(@DefaultValue("10m") Duration ttl, @DefaultValue("6") int codeLength) // ttl ≥ 1s, 4 ≤ codeLength ≤ 16, 아니면 IllegalArgumentException(메시지에 "ubnori.room.ttl"/"ubnori.room.code-length")
  final class RoomCodes {
      static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
      static String generate(RandomGenerator random, int length)        // random.nextInt(ALPHABET.length())를 length번
      static Optional<String> normalize(String raw, int length)         // trim + 대문자(Locale.ROOT); 길이·글자 집합이 틀리거나 null이면 empty
  }
  ```

- [ ] **Step 1: 실패하는 테스트를 쓴다**
  - `RoomPropertiesTest`(`MatchPropertiesTest` 방식): 기본값(`10m`, `6`), `ttl`이 1초 미만이면 거절, `codeLength`가 3·17이면 거절(4·16은 통과).
  - `RoomCodesTest`: `ALPHABET`은 31자이고 `0 O 1 I L`이 없다; `nextInt`가 항상 0인 난수로 `generate(r, 6)` → `"AAAAAA"`, 항상 30이면 `"999999"`; `SecureRandom`으로 2000개를 만들어 모두 길이 6·집합 안; `normalize("  k7m2xq ", 6)` → `Optional.of("K7M2XQ")`; **거절**(모두 `Optional.empty()`이고 예외가 없다): `null`, `""`, `"K7M2X"`(짧음), `"K7M2XQ1"`(김), `"K7M2XO"`(뺀 글자), `"ｋ7m2xq"`(전각), `"한글한글한글"`, `"K7M2/Q"`, `"K7M2XQ\n"` 안의 공백(중간 공백 `"K7M 2XQ"`), 10000자 문자열.
- [ ] **Step 2: 실패를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.match.RoomPropertiesTest' --tests 'com.ubnori.match.RoomCodesTest'`
  Expected: 컴파일 오류로 FAIL.
- [ ] **Step 3: 구현한다** — 위 서명 그대로. `normalize`는 길이를 먼저 보고 긴 문자열을 대문자화하기 전에 버린다(10000자도 싸게).
- [ ] **Step 4: 통과를 확인한다**
  Run: 위 명령. Expected: PASS.
- [ ] **Step 5: 커밋**
  ```bash
  ./gradlew spotlessApply
  git add src/main src/test
  git commit -m "feat: 친선전 방 설정과 초대 코드 (#29)"
  ```

---

### Task 4: 방 저장소(`RoomStore`, Redis)

**Files:**
- Create: `src/main/java/com/ubnori/match/RoomStore.java`
- Modify: `match/MatchQueue.java`(`PENDING_TTL_MS`를 package-private으로)
- Test: `src/test/java/com/ubnori/match/RoomStoreTest.java`

**Interfaces:**
- Consumes: `RoomProperties`(Task 3), `MatchQueue.entryKey/pendingKey`, `ActiveGames.key`.
- Produces:
  ```java
  @Component class RoomStore {               // package-private
      RoomStore(StringRedisTemplate redis, RoomProperties properties)
      static String roomKey(String code)     // "room:" + code
      static String hostKey(long userId)     // "user:" + userId + ":room"
      record Room(String code, long hostId, Instant createdAt, Duration remaining)
      enum Created { CREATED, CODE_TAKEN, IN_GAME, IN_QUEUE }
      Created create(long hostId, String code, Instant createdAt)
      Optional<Room> find(String code)
      Optional<Room> findByHost(long hostId)   // 방장 키가 가리키는 방이 없으면 방장 키를 지우고 empty
      enum JoinStatus { JOINED, NOT_FOUND, OWN_ROOM, IN_GAME, IN_QUEUE, HAS_ROOM }
      record Joined(JoinStatus status, Room room)   // room은 JOINED일 때만(remaining = 소비 순간 남은 시간)
      Joined join(String code, long guestId)
      boolean restore(Room room)
      boolean cancel(long hostId)
  }
  ```
  - `create`(Lua): 코드 키가 이미 있으면 아무것도 건드리지 않고 `CODE_TAKEN`; 방장에게 판 기록이 있으면 `IN_GAME`; 줄 항목(`match:entry:`)이나 표식이 있으면 `IN_QUEUE`; 아니면 방장에게 이전 방이 있으면 그 방 키를 지우고, 새 방 해시와 방장 키를 같은 `PX`(`properties.ttl()`)로 쓴다.
  - `join`(Lua, 한 번에): 방이 없으면 `NOT_FOUND`; 방장이 손님이면 `OWN_ROOM`; 손님에게 판 기록 `IN_GAME`; 손님의 줄 항목·표식 `IN_QUEUE`; 손님의 방장 키 `HAS_ROOM`; 모두 통과하면 `pttl`과 `hostId`·`createdAt`을 읽고 방 키와 방장 키를 지우고 **방장과 손님 모두에게** `match:pending:{회원}`을 `PX MatchQueue.PENDING_TTL_MS`로 쓴다. 거절 경로는 아무것도 쓰지 않는다.
  - `restore`: 남은 시간이 0 이하이거나 방 키가 이미 있거나 방장에게 다른 방이 있으면 아무것도 쓰지 않고 `false`; 아니면 해시와 방장 키를 `remaining`을 `PX`로 되살리고 `true`.
  - `cancel`: 방장 키가 가리키는 방 키와 방장 키를 지워 `true`, 없으면 `false`.

- [ ] **Step 1: 실패하는 테스트를 쓴다** (`@SpringBootTest` + `TestcontainersConfiguration`; 회원 번호는 임의의 long, 판·줄 상태는 Redis 키를 직접 써서 만든다; 끝나면 `room:*`, `user:*:room`, `match:*`, `user:*:game`을 지운다)
  - `방을_만들면_두_키가_함께_생기고_유효_시간이_있다`(`CREATED`, `find`·`findByHost`가 같은 방, `remaining`이 `(ttl-5s, ttl]`, 두 키의 `getExpire`가 양수).
  - `같은_방장이_다시_만들면_이전_방이_사라진다`; `코드가_겹치면_CODE_TAKEN이고_먼저_있던_방은_그대로다`.
  - `판에_있거나_줄에_있거나_짝_확정_중이면_방을_만들지_못하고_아무것도_쓰지_않는다`(판 키 → `IN_GAME`, 항목 키·표식 키 → `IN_QUEUE`, 각 경우 `room:*`와 방장 키가 없음).
  - `입장하면_방이_사라지고_둘에게_표식이_쓰인다`(`JOINED`, `room.hostId`, 두 키 없음, 두 사람의 표식이 있고 유효 시간 ≤ 10초); `같은_코드로_두_번째_입장은_NOT_FOUND`.
  - `거절된_입장은_방과_표식을_건드리지_않는다`(자기 방 `OWN_ROOM`, 손님의 판 `IN_GAME`, 손님의 항목 `IN_QUEUE`, 손님의 표식 `IN_QUEUE`, 손님의 방 `HAS_ROOM` — 각각 거절 뒤 `find(code)`가 그대로 있고 손님·방장 표식이 없음).
  - `같은_코드로_16명이_동시에_입장하면_한_명만_된다`(스레드 16개 + 래치 → `JOINED` 정확히 1, 나머지 `NOT_FOUND`).
  - `같은_방장이_동시에_여러_번_만들어도_방은_하나만_남는다`(스레드 8개, 서로 다른 코드 → 끝난 뒤 `room:*` 키가 정확히 1개이고 방장 키가 가리키는 방이 존재).
  - `되살리기는_남은_시간을_지키고_방장에게_다른_방이_있으면_하지_않는다`(`join` 뒤 `restore(room)` → true, `find`의 `remaining` ≤ 원래 값; 방장이 새 방을 만든 뒤 `restore` → false이고 새 방이 그대로; `remaining`이 0인 `Room` → false).
  - `취소는_두_키를_지우고_두_번째는_false`; `없는_방장은_false`.
  - `방_키가_사라지고_방장_키만_남으면_findByHost가_정리한다`(방 키를 직접 삭제 → `findByHost` empty이고 방장 키도 사라짐)(Review Focus 2).
  - `유효_시간이_지나면_두_키가_모두_사라진다`(`ttl`이 1초인 `RoomProperties`로 만든 `RoomStore`, `Thread.sleep(1300)` 뒤 `find`·`findByHost` empty).
- [ ] **Step 2: 실패를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.match.RoomStoreTest'`
  Expected: 컴파일 오류로 FAIL.
- [ ] **Step 3: 구현한다** — Lua 스크립트는 `MatchQueue`와 같은 방식(`RedisScript.of`, 키는 `KEYS`, 나머지는 `ARGV`, 문자열 이어 붙이기 허용). 결과 코드는 정수로 돌려 자바 enum에 매핑한다. `find`는 `HGETALL`+`PTTL`.
- [ ] **Step 4: 통과를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.match.RoomStoreTest' --tests 'com.ubnori.match.MatchQueueTest'`
  Expected: PASS.
- [ ] **Step 5: 커밋**
  ```bash
  ./gradlew spotlessApply
  git add src/main src/test
  git commit -m "feat: 친선전 방 Redis 저장소 (#29)"
  ```

---

### Task 5: 방 서비스(`RoomService`)와 줄·방 상호 배타

**Files:**
- Create: `match/RoomService.java`, `match/RoomErrorCode.java`, `match/RoomStatus.java`
- Modify: `match/MatchQueue.java`, `match/MatchService.java`, `match/MatchErrorCode.java`
- Test: `src/test/java/com/ubnori/match/RoomServiceTest.java`(신설), `match/MatchServiceTest.java`, `match/MatchQueueTest.java`

**Interfaces:**
- Consumes: `RoomStore`(Task 4), `GameStarter`(Task 2), `RoomCodes`·`RoomProperties`(Task 3), `MatchQueue.isPending/clearPending`, `ActiveGames.find`, `UserRepository`, `User.getAccountStatus()`.
- Produces:
  ```java
  public record RoomStatus(State status, String code, Long expiresInSeconds, MatchView match) {
      public enum State { NONE, OPEN, MATCHED }
      static RoomStatus none(); static RoomStatus open(String code, long expiresInSeconds); static RoomStatus matched(MatchView match)
  }
  public enum RoomErrorCode implements ErrorCode { ROOM_NOT_FOUND, ROOM_OWN_ROOM, ROOM_ALREADY_IN_GAME, ROOM_IN_QUEUE, ROOM_HAS_ROOM }  // 상태는 Global Constraints
  @Service public class RoomService {
      RoomService(RoomStore rooms, RoomProperties properties, MatchQueue queue, GameSessionService games,
                  ActiveGames activeGames, UserRepository users, GameStarter starter, Clock clock, RandomGenerator random)
      public RoomStatus create(long hostId)
      public RoomStatus join(long guestId, String rawCode)
      public RoomStatus cancel(long hostId)
      public RoomStatus status(long userId)
  }
  MatchErrorCode.MATCH_HAS_ROOM   // 409, "만들어 둔 친선전 방이 있어 줄에 설 수 없습니다."
  MatchQueue: boolean hasRoom(long userId)                       // 방장 키가 가리키는 방이 있을 때만 true
              void awaitNotPending(long userId, Duration max)    // 25ms마다 표식을 보며 최대 max까지 기다림(MatchService.awaitPairing을 옮김)
  ```
  `RoomStatus.open(null, 0)`은 "판을 만드는 중"(방은 이미 소비됨)을 뜻한다. 동작:
  - `create`: 코드를 `RoomCodes.generate`로 뽑고 `rooms.create`; `CODE_TAKEN`이면 최대 5번 다시 뽑고 그래도 안 되면 `IllegalStateException`; `IN_GAME`→`ROOM_ALREADY_IN_GAME`, `IN_QUEUE`→`ROOM_IN_QUEUE`. 성공하면 `open(code, ttl 초)`.
  - `join`: `RoomCodes.normalize` 실패→`ROOM_NOT_FOUND`; 방을 `find`해 방장 회원을 `users`에서 읽어 **없거나 `ACTIVE`가 아니면 그 방을 `cancel`하고 `ROOM_NOT_FOUND`**; `rooms.join` 결과를 오류로 매핑(`NOT_FOUND`/`OWN_ROOM`/`IN_GAME`/`IN_QUEUE`/`HAS_ROOM`); `JOINED`면 `starter.start(List.of(hostId, guestId), FRIENDLY)`. 실패하면 두 사람의 표식을 지우고 `rooms.restore(room)`(되살리지 못하면 경고) 뒤 예외를 그대로 던진다. 성공하면 표식을 지우고 `starter.announce`, 손님에게 `matched(손님의 이벤트의 match)`를 돌려준다.
  - `cancel`: `rooms.cancel` → `queue.awaitNotPending(hostId, 2초)` → `status(hostId)`.
  - `status`: 판이 있으면 `matched`(조회 중 판이 사라지면 아래로) → 표식이 있으면 `open(null, 0)` → `rooms.findByHost`가 있으면 `open(code, 남은 초)` → `none()`.
  - `MatchQueue` ENQUEUE 스크립트에 방장 키 검사를 더한다(키가 가리키는 방 키가 **실제로 있을 때만** 막고 `{}`를 돌려준다). `MatchService.enqueue`는 `enqueue`가 비었을 때 `queue.hasRoom(userId)`면 `MATCH_HAS_ROOM`, 아니면 기존 `MATCH_ALREADY_IN_GAME`을 던진다. `MatchService.cancel`은 `awaitNotPending`을 쓰도록 바꾼다.

- [ ] **Step 1: 실패하는 테스트를 쓴다** (`RoomServiceTest`는 `MatchServiceTest`와 같은 설정: `@SpringBootTest` + `TestcontainersConfiguration` + `TestClockConfig`, `MatchFixtures`, 발행기는 이벤트를 모으는 람다, 난수는 고정값. `RoomService`는 테스트가 직접 `new`로 만든다)
  - 만들기: `방을_만들면_코드와_남은_시간이_돌아온다`(`OPEN`, 코드 길이 6, `expiresInSeconds`가 ttl 초); `판에_있으면_ROOM_ALREADY_IN_GAME`; `줄에_있으면_ROOM_IN_QUEUE`; `짝_확정_중이면_ROOM_IN_QUEUE`(표식 키 직접 씀); `이미_방이_있으면_새_코드로_바꾼다`(이전 코드로 입장 → `ROOM_NOT_FOUND`); `코드가_겹치면_다시_뽑는다`(난수가 처음 6번은 0, 다음 6번은 1을 돌려 `AAAAAA`가 이미 있으면 `BBBBBB`); `계속_겹치면_IllegalStateException`(5번 모두 겹침).
  - 입장: `입장하면_판이_친선전으로_만들어지고_둘에게_알려진다`(손님 응답 `MATCHED`·`match.gameId`, `games.get(gameId, 방장).mode()` `FRIENDLY`, 두 사람의 `ActiveGames.find`, 방·표식 없음, `MATCH_FOUND` 이벤트 2개 `mode` `FRIENDLY`·`mySeat` 서로 다름·상대 정보 맞음); `같은_학교끼리도_입장된다`; `소문자와_공백이_섞인_코드로도_입장된다`; `거절은_오류_코드로_답하고_방은_남는다`(없는 코드, 형식이 틀린 코드(`""`, `"!!"`, 10000자) → `ROOM_NOT_FOUND`; 내 방 `ROOM_OWN_ROOM`; 판 `ROOM_ALREADY_IN_GAME`; 줄 `ROOM_IN_QUEUE`; 내 방 보유 `ROOM_HAS_ROOM` — 각 경우 `rooms.find`가 그대로, 표식 없음)(Review Focus 3); **`방장_회원이_사라졌거나_ACTIVE가_아니면_404이고_방이_지워진다`**(방장 행을 `jdbc`로 지우거나 `account_status`를 정지 값으로 바꾼 두 경우 → `ROOM_NOT_FOUND`, `rooms.find` empty, 방장 키 없음, 판 없음)(Review Focus 1); `판_생성이_실패하면_방이_남은_시간_그대로_되살아난다`(`games`를 `spy`로 두고 `create`가 던지게 → 예외가 손님에게 전달, `rooms.find` 있고 `remaining`≤원래, 표식 없음, 손님·방장 `ActiveGames.find` 비어 있음, 이어서 정상 `GameSessionService`로 다시 입장하면 성공); `알림을_못_보내도_입장은_성공한다`(발행기가 던짐); **`방장이_접속하지_않아도_입장하면_판과_이탈_마감이_만들어진다`**(`game:deadlines` 정렬 집합에 `ABSENT:{gameId}:0`·`:1`이 있음)(Review Focus 5); `두_손님이_동시에_입장하면_한_명만_된다`(스레드 2개 → 하나는 `MATCHED`, 하나는 `ROOM_NOT_FOUND`, 판은 하나).
  - 취소·조회: `방장이_취소하면_NONE이고_이후_입장은_404`; `방이_없어도_취소는_NONE`; **`취소는_판_만드는_중이면_끝나길_기다려_MATCHED를_돌려준다`**(표식 키를 쓰고, 다른 스레드가 200ms 뒤 `games.create`로 판을 만들고 표식을 지움 → `cancel`이 `MATCHED`이고 150ms 이상 걸림)(Review Focus 4); `상태는_판_표식_방_없음_순서로_본다`(`MATCHED`, `OPEN`(코드 없음), `OPEN`(코드·남은 초), `NONE`); **`방_키가_없고_방장_키만_남으면_상태는_NONE이고_키가_정리된다`**(Review Focus 2).
  - `MatchServiceTest`에 추가: `방이_있는_회원이_줄에_서면_MATCH_HAS_ROOM`(`RoomStore.create`로 방을 만든 뒤 `enqueue` → `BusinessException` 코드 `MATCH_HAS_ROOM`, 줄에 항목 없음); **`방_키가_사라져_방장_키만_남았으면_줄_서기를_막지_않는다`**(방 키만 직접 삭제 → `enqueue`가 정상)(Review Focus 2); `방이_없으면_줄_서기는_그대로`. `MatchQueueTest`에 `awaitNotPending`: 표식이 없으면 곧바로 돌아오고, 표식이 150ms 뒤 사라지면 그때 돌아오며, 계속 있으면 `max`에서 돌아온다.
- [ ] **Step 2: 실패를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.match.RoomServiceTest' --tests 'com.ubnori.match.MatchServiceTest' --tests 'com.ubnori.match.MatchQueueTest'`
  Expected: 컴파일 오류로 FAIL.
- [ ] **Step 3: 구현한다** — 위 동작 그대로. 로그에 회원 번호와 예외 클래스 이름만 남긴다(코드·토큰 원문은 남기지 않는다).
- [ ] **Step 4: 통과를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.match.*'`
  Expected: PASS(기존 매칭 테스트 포함).
- [ ] **Step 5: 커밋**
  ```bash
  ./gradlew spotlessApply
  git add src/main src/test
  git commit -m "feat: 친선전 방 서비스와 줄·방 상호 배타 (#29)"
  ```

---

### Task 6: 방 API(`RoomController`)

**Files:**
- Create: `src/main/java/com/ubnori/match/RoomController.java`
- Test: `src/test/java/com/ubnori/match/RoomControllerTest.java`

**Interfaces:**
- Consumes: `RoomService`(Task 5), `ApiResponse.ok(...)`.
- Produces: `/api/rooms` — `POST`(방 만들기), `POST /{code}/join`, `DELETE /mine`, `GET /mine`. `@Tag(name = "친선전 방")`, 각 메서드에 `@Operation`(요약·설명은 설계서 4.6과 클라이언트 순서를 담는다), 컨트롤러는 `@AuthenticationPrincipal Jwt jwt`로 `Long.valueOf(jwt.getSubject())`를 `MatchController`와 같이 쓴다.

- [ ] **Step 1: 실패하는 테스트를 쓴다** (`MatchControllerTest`와 같은 설정: `@Import(TestcontainersConfiguration.class)`, `@SpringBootTest`, `@AutoConfigureMockMvc`, `@Transactional`, 토큰·회원 만드는 도우미와 Redis 정리도 같은 방식)
  - `방을_만들면_코드가_돌아온다`(200, `data.status` `OPEN`, `data.code` 길이 6, `data.expiresInSeconds` 600, `match` 필드 없음).
  - `방장은_방을_조회하고_취소할_수_있다`(`GET /mine` → `OPEN`+같은 코드, `DELETE /mine` → `NONE`, 다시 `GET` → `NONE`).
  - `손님이_입장하면_둘_다_같은_판을_본다`(손님 `POST …/join` → `MATCHED`, `data.match.gameId`, `data.match.opponent.nickname`이 방장 닉네임; 방장 `GET /mine` → `MATCHED`와 같은 `gameId`).
  - `없는_코드와_이상한_코드는_404_ROOM_NOT_FOUND`(`ZZZZZZ`, 소문자 `K7m2xq`가 없는 방일 때, 200자 코드, 한글 코드 — 모두 404와 `ROOM_NOT_FOUND`)(Review Focus 3).
  - `소문자로_써도_입장된다`(`code.toLowerCase()`로 입장 → 200).
  - `판에_있는_회원이_방을_만들면_409`(`ROOM_ALREADY_IN_GAME`), `방이_있는_회원이_줄에_서면_409`(`/api/matches/queue` `POST` → `MATCH_HAS_ROOM`), `자기_방에_입장하면_409`(`ROOM_OWN_ROOM`).
  - `토큰이_없으면_401_ACTIVE가_아니면_403`(네 경로 모두).
- [ ] **Step 2: 실패를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.match.RoomControllerTest'`
  Expected: 컴파일은 되지만 404/매핑 없음으로 FAIL.
- [ ] **Step 3: 구현한다** — `MatchController`를 본보기로 한다. 경로 변수 `{code}`는 그대로 서비스에 넘긴다(정리는 서비스가 한다).
- [ ] **Step 4: 통과를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.match.RoomControllerTest' --tests 'com.ubnori.match.MatchControllerTest'`
  Expected: PASS.
- [ ] **Step 5: 커밋**
  ```bash
  ./gradlew spotlessApply
  git add src/main src/test
  git commit -m "feat: 친선전 방 API (#29)"
  ```

---

### Task 7: 실제 서버(STOMP) 통합 테스트와 문서

**Files:**
- Create: `src/test/java/com/ubnori/realtime/RoomIntegrationTest.java`
- Modify: `README.md`(새 "## 친선전 방" 절을 "## 빠른 대전 매칭" 뒤, "## 패키지 구조" 앞에), `docs/superpowers/specs/2026-12-06-friendly-room-design.md`(8장 "구현 중 확인한 것" 추가)

**Interfaces:**
- Consumes: Task 6의 API와 `MATCH_FOUND`, `MatchIntegrationTest`가 쓰는 STOMP 도우미(같은 방식으로 연결·구독·프레임 읽기를 한다. 도우미가 그 클래스 안에 있으면 같은 모양으로 새 클래스에 둔다).
- Produces: 없음(검증과 문서).

- [ ] **Step 1: 실패하는 테스트를 쓴다** (`MatchIntegrationTest`와 같은 설정: `RANDOM_PORT`, `PER_CLASS`, 회원 만들기·토큰·정리)
  - `입장하면_둘_다_같은_판의_MATCH_FOUND를_받는다`(방장이 연결·`/user/queue/match` 구독·`POST /api/rooms`, 손님이 연결·구독·`POST …/join` → 두 연결 모두 `type` `MATCH_FOUND`, 같은 `gameId`, `mode` `FRIENDLY`, `mySeat`가 서로 다름, 같은 `firstSeat`).
  - `방장이_취소한_뒤_입장하면_404`.
  - **`방장의_연결이_끊겨도_방은_남는다`**(방장 연결을 닫은 뒤 `GET /api/rooms/mine` → `OPEN`+같은 코드; 이어서 손님이 입장하면 `MATCHED`)(Review Focus 5).
  - `줄에_선_회원은_방을_만들_수_없고_방장은_줄에_설_수_없다`(409 두 방향).
- [ ] **Step 2: 실패를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.realtime.RoomIntegrationTest'`
  Expected: 먼저 이 테스트가 작업 1~6의 코드 위에서 **통과하는지**를 본다. 하나라도 실패하면 원인을 찾아 이전 작업의 코드를 고친다(테스트를 약하게 하지 않는다).
- [ ] **Step 3: 문서를 쓴다** — README "친선전 방" 절: 규칙(코드 형식·10분 만료·방 하나·상호 배타·바로 시작), API 네 개와 응답, `MATCH_FOUND`의 `mode`, 클라이언트 순서(연결 → 구독 → 방 만들기, 방장은 `MATCH_FOUND` 또는 `GET`), 오류 코드 표, 설정(`ubnori.room.*`), 한계(서버 여러 대의 개인 메시지는 #37 전까지 `GET`으로 확인, 코드 추측 제한은 #35, Redis Cluster 미지원, 방장이 자리를 비운 방에 입장하면 이탈 유예 60초). 설계서 8장은 구현 중 확인한 사실과 남긴 숙제를 적는다.
- [ ] **Step 4: 통과를 확인한다**
  Run: `./gradlew test --tests 'com.ubnori.realtime.*' --tests 'com.ubnori.match.*'`
  Expected: PASS.
- [ ] **Step 5: 커밋**
  ```bash
  ./gradlew spotlessApply
  git add src/test README.md docs
  git commit -m "docs: 친선전 방 통합 테스트와 README (#29)"
  ```

---

### Task 8: 규칙 깨 보기, 실제 서버 확인, 전체 테스트

**Files:**
- Create(스크래치패드, 커밋하지 않음): `mutate_room.py`(기존 `mutate_match.py`와 같은 방식 — 소스를 한 군데 망가뜨리고 지정한 테스트가 **깨지는지** 본 뒤 원상 복구), `live_room.py`(실서버 시나리오)
- Modify: 설계서 8장(결과 기록)

**Interfaces:** 없음(검증).

- [ ] **Step 1: 깨 보기 — 각 변형이 지정 테스트를 깨뜨려야 한다**
  | # | 변형 | 깨져야 하는 테스트 |
  |---|---|---|
  | 1 | `join` 스크립트가 방 키만 지우고 방장 키를 남김 | `RoomStoreTest` 입장 |
  | 2 | `join`이 방장의 표식을 쓰지 않음 | `RoomStoreTest`, `RoomServiceTest` 취소 대기 |
  | 3 | 거절 경로(`OWN_ROOM`)가 방을 먼저 지움 | `RoomStoreTest` 거절 |
  | 4 | `join`이 손님의 방 보유(`HAS_ROOM`) 검사를 생략 | `RoomStoreTest`·`RoomServiceTest` |
  | 5 | `create`가 이전 방을 지우지 않음 | `RoomStoreTest` 같은 방장 |
  | 6 | `create`가 줄 항목(`IN_QUEUE`)을 보지 않음 | `RoomStoreTest`, `RoomServiceTest` |
  | 7 | `restore`가 남은 시간 대신 전체 `ttl`로 되살림 | `RoomStoreTest` 되살리기, `RoomServiceTest` 실패 복원 |
  | 8 | 판 생성 실패 때 `restore` 생략 | `RoomServiceTest` 실패 복원 |
  | 9 | `normalize`가 대문자화 생략 | `RoomCodesTest`, `RoomControllerTest` |
  | 10 | 방 키·방장 키의 `PX`가 서로 다름 | `RoomStoreTest` |
  | 11 | `ENQUEUE`가 방장 키만 보고 방 키 존재는 보지 않음 | `MatchServiceTest` 어긋남 |
  | 12 | 방장 `ACTIVE` 검사 생략 | `RoomServiceTest` 방장 정지·삭제 |
  | 13 | `GameStateCodec`이 `mode`를 저장하지 않음 | `GameStateCodecTest`, `GameSessionServiceTest` |
  | 14 | 취소가 대기(`awaitNotPending`)를 생략 | `RoomServiceTest` 취소 대기 |
  | 15 | `MATCH_FOUND`에 `mode`를 싣지 않음 | `MatchMessagesTest`, `RoomIntegrationTest` |
  | 16 | `GameStarter`가 자리 순서를 섞지 않음(난수 무시) | `GameStarterTest`·`MatchServiceTest`의 기존 자리 테스트 |
  살아남는 변형이 있으면 그 변형을 잡는 테스트를 더하고 다시 돌린다. 결과(몇 개 중 몇 개 killed)를 설계서 8장에 적는다.
- [ ] **Step 2: 실제 서버로 직접 확인한다** — 로컬 compose(MySQL 3307, Redis 6379)로 서버를 띄우고(`3306`의 로컬 MySQL은 건드리지 않는다) 회원 두 명을 만든다. 시나리오: ① 방장이 STOMP 연결·구독·방 만들기 → 코드 ② 손님이 연결·구독·입장 → 둘 다 `MATCH_FOUND`(`FRIENDLY`) ③ 방 만들고 취소 → 입장 404 ④ 방장 연결을 끊어도 `GET /api/rooms/mine`이 `OPEN` ⑤ 방이 있는 회원의 빠른 대전 줄 서기 409 ⑥ 같은 코드로 동시 입장 두 명(한 명만 성공). 끝나면 만든 회원·키(`room:*`, `user:*:room`, `user:*:game`, `match:*`, 판 키)를 지우고 서버를 끈다. **서버 2대, 서버 재시작은 확인하지 못한다고 PR에 적는다.**
- [ ] **Step 3: 전체 테스트** — 오래 걸려 백그라운드로 돌린다.
  Run: `./gradlew spotlessApply && ./gradlew test > <스크래치패드>/full-room.log 2>&1; echo EXIT=$? >> <스크래치패드>/full-room.log`
  Expected: `EXIT=0`, 실패 0. 개수는 기준 908개 + 새 테스트(결과에서 센다). 이미 알던 불안정 테스트(`StompConnectIntegrationTest`의 ERROR 프레임 유실, #82)가 실패하면 그 테스트만 다시 돌려 보고 PR에 적는다.
- [ ] **Step 4: 커밋**
  ```bash
  git add docs
  git commit -m "docs: 친선전 방 검증 결과 (#29)"
  ```
