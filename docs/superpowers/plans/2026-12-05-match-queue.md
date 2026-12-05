# 빠른 대전 매칭 큐 구현 계획 (#28)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 다른 학교의 두 사람을 MMR이 비슷하게 짝지어(오래 기다릴수록 범위가 넓어짐) 1:1 판을 바로 만들고, 둘에게 `MATCH_FOUND`를 보내며, `POST`/`DELETE`/`GET /api/matches/queue`로 줄에 서고 빼고 확인하게 한다.

**Architecture:** Redis에 줄(`match:queue` 정렬 집합 + 유효 시간이 있는 `match:entry:{회원}` 해시)을 두고, 순수 Java `MatchPlanner`가 짝을 정하고, 스크립트 한 번(claim)이 두 사람을 원자적으로 가져와 짝을 확정한다. 모든 서버가 1초마다 훑고(줄에 선 직후에도 한 번), 판은 `GameSessionService.create`로만 만든다. 한 사람이 한 판에만 있도록 "회원 → 판" 키(`ActiveGames`)를 쓴다. 연결을 들고 있는 서버가 줄 항목을 늘려 주고, 연결이 끊기면 뺀다.

**Tech Stack:** Spring Boot 4(Spring 7, Jackson 3 `tools.jackson`), `StringRedisTemplate`·Lua 스크립트, `@Scheduled`, `java.time.Clock`, Spring Data JPA(`UserRepository`), JUnit 5, #25의 `RawStompClient`, Testcontainers(MySQL·Redis·S3Mock)

**Spec:** `docs/superpowers/specs/2026-12-05-match-queue-design.md`

## Global Constraints

- 판은 `GameSessionService.create(List<Long> playerIds, int firstSeat)`로만 만든다(저장·마감 색인·이탈 마감이 한 길). 새 의존성 없음. Redis Cluster 미지원. DB 마이그레이션 없음(`users.mmr`·`users.university_id`가 이미 있다).
- 시간은 `java.time.Clock` 빈(`auth/token/JwtConfig.clock()`, 테스트에서는 `TestClock`)으로 읽는다. 줄 항목의 유효 시간은 Redis(`PEXPIRE`)가 센다.
- 이 API는 ACTIVE 회원만 쓴다(새 `/api/**`는 기본이 ACTIVE 필요 — `SecurityConfig`를 건드리지 않는다). 응답은 `ApiResponse.ok(...)`, 오류는 `ErrorCode`(`GameErrorCode` 모양)로 낸다.
- 설정 `ubnori.match.*` 기본값: `initial-range=100`, `range-step=50`, `range-step-interval=10s`, `max-range=500`, `allow-same-school=false`, `queue-ttl=30s`, `refresh=10s`, `scan-interval=1s`, `scan-limit=500`. 잘못된 값이면 서버가 뜨지 않는다(검증은 Task 1).
- 허용 범위 = `min(max-range, initial-range + floor(기다린 시간 ÷ range-step-interval) × range-step)`. 기다린 시간이 음수면 0으로 본다.
- 짝짓기 규칙(spec 4.3): 오래 기다린 사람부터(같으면 회원 번호 작은 쪽) 차례로 상대를 찾고, 상대 후보 = 아직 짝 없는 다른 사람 중 `|MMR 차이| ≤ 차례를 맡은 사람의 허용 범위`이고 (`allow-same-school`이 꺼져 있으면) 다른 학교. 후보가 여럿이면 MMR 차이가 작은 사람 → 오래 기다린 사람 → 회원 번호가 작은 사람. 한 계획에서 사람은 최대 한 번.
- 짝을 확정하는 길은 `claim`(두 회원의 `entry`와 정렬 집합 멤버가 모두 있을 때만 둘 다 지우고 성공) 하나뿐이다. 판 생성이 예외를 던지면 두 사람을 **원래 `since`로** 줄에 되돌린다(보상).
- 판을 만들 때 `user:{회원}:game`(유효 시간 `game.state.active-ttl`)을 두 사람 모두에게 쓰고, 읽을 때(`find`) 판이 없거나 끝났으면 키를 지우고 비어 있다. 이미 판이 있는 회원은 줄에 못 선다(409 `MATCH_ALREADY_IN_GAME`).
- 메시지 모양(spec 4.5~4.6): `MATCH_FOUND`는 `/user/queue/match`로 `{type, gameId, mySeat, firstSeat, opponent{nickname, university{id,name,shortName,primaryColor}, mascot{name,imageUrl,pieceSpriteUrl}|null}}`. 상태 응답은 `{status: NONE|WAITING|MATCHED, waitedSeconds, match}`이고 `match`에는 **`firstSeat`가 없다**(판이 진행된 뒤에는 알 수 없고 `SNAPSHOT`이 상태를 주므로 불필요 — spec 4.6의 "선공"은 `MATCH_FOUND`에만 해당, Task 7에서 spec을 맞춘다).
- 자리 순서와 선공은 `java.util.random.RandomGenerator`로 정한다(주입 가능).
- 기존 테스트(834개)가 모두 통과한다. 포맷은 `./gradlew spotlessApply`. 커밋 메시지는 한국어, 끝에 `(#28)`, **`Co-Authored-By` 줄을 쓰지 않는다**. 새 오류·설정이 있으면 README에 적는다.

## Review Focus

1. **한 사람 두 판 / 한 사람 두 상대**: 검사기를 동시에 여러 번 돌려도, `POST`를 두 번 눌러도, 같은 사람이 두 짝에 끼는 일이 없고 판은 한 번만 만들어진다. → Task 3·4·5
2. **유령 항목**: 유효 시간이 지난 항목은 정렬 집합에 남아 있어도 짝지어지지 않고 청소된다. 늘리기가 지워진 항목을 되살리지 않는다. 연결이 끊기면(마지막 연결) 바로 빠진다. → Task 3·6
3. **사라지는 사람**: 판 생성이 실패해도 두 사람이 줄에서 사라지지 않고, `MATCH_FOUND`를 못 보내도 `GET`으로 같은 판을 찾을 수 있다. → Task 4·5
4. **안 맞는 줄**: 홀수 인원, 모두 같은 학교, MMR이 너무 벌어진 둘, 범위 경계(`≤`)와 상한에서 에러 없이 기다리고, 시간이 지나면 범위가 넓어져 짝지어진다. → Task 1·4
5. **판 중인 사람**: 이미 판에 있는 사람은 줄에 못 서고(끝난 판이면 선다), `DELETE`가 짝이 지어진 뒤에 오면 `MATCHED`를 돌려받는다. 줄에 없는 사람의 `DELETE`/`GET`은 오류 없이 `NONE`. → Task 2·5

## File Structure

| 파일 | 책임 |
| --- | --- |
| `match/MatchProperties.java` | 설정 + 검증 + `rangeFor(Duration)` |
| `match/Waiter.java`, `match/MatchPlanner.java` | 줄에 선 사람, 순수 짝짓기 |
| `match/MatchQueue.java` | Redis 줄(서기·빼기·늘리기·읽기·claim·되돌리기) |
| `game/state/ActiveGames.java` | `user:{회원}:game`(쓰기·읽을 때 정리) |
| `game/state/GameSessionService.java` | `create`가 `ActiveGames`를 쓴다(생성자에 `ActiveGames` 추가) |
| `match/MatchService.java`, `match/MatchView.java`, `match/MatchFoundEvent.java`, `match/MatchStatus.java` | 서기·취소·상태·`matchOnce()`, 알림 이벤트 |
| `match/MatchScanner.java`, `match/MatchController.java`, `match/MatchErrorCode.java` | 검사기, API, 오류 |
| `realtime/MatchBroadcaster.java`, `realtime/MatchConnectionTracker.java`, `realtime/GameMessages.java`(또는 `MatchMessages`) | `MATCH_FOUND` 보내기, 연결 추적 |
| `src/test/resources/application.properties` | 테스트에서 검사기·갱신 주기를 1시간으로 |
| `README.md`, spec §8 | 문서 |

---

### Task 1: 설정과 짝짓기 규칙 (순수 Java)

**Files:**
- Create: `src/main/java/com/ubnori/match/MatchProperties.java`, `Waiter.java`, `MatchPlanner.java`
- Test: `src/test/java/com/ubnori/match/MatchPropertiesTest.java`, `MatchPlannerTest.java`
- Modify: `src/main/java/com/ubnori/game/GameConfig.java` 또는 새 `match/MatchConfig.java`(`@EnableConfigurationProperties(MatchProperties.class)`, `RandomGenerator` 빈 `RandomGenerator.getDefault()`)

**Interfaces:**
- Produces:
  - `@ConfigurationProperties("ubnori.match") record MatchProperties(@DefaultValue("100") int initialRange, @DefaultValue("50") int rangeStep, @DefaultValue("10s") Duration rangeStepInterval, @DefaultValue("500") int maxRange, @DefaultValue("false") boolean allowSameSchool, @DefaultValue("30s") Duration queueTtl, @DefaultValue("10s") Duration refresh, @DefaultValue("1s") Duration scanInterval, @DefaultValue("500") int scanLimit)`, 메서드 `int rangeFor(Duration waited)`.
  - `record Waiter(long userId, long universityId, int mmr, Instant since)`.
  - `final class MatchPlanner` — `static List<Pair> plan(List<Waiter> waiters, Instant now, MatchProperties properties)`, `record Pair(Waiter first, Waiter second)`(`first`가 먼저 차례를 맡은, 오래 기다린 사람).

- [ ] **Step 1: 실패하는 테스트.** `MatchPropertiesTest`: ① 기본값 전부 ② `rangeFor`: 0초→100, 9.999초→100, 10초→150, 80초→500, 1000초→500(상한), 음수→100 ③ 잘못된 값이면 `IllegalArgumentException`: `initialRange < 0`, `rangeStep < 0`, `rangeStepInterval < 1ms`, `maxRange < initialRange`, `queueTtl < 1s`, `refresh < 1ms`, `refresh ≥ queueTtl`, `scanInterval < 1ms`, `scanLimit < 2`. `MatchPlannerTest`(`since`는 기준 시각에서 빼서 만든 `Waiter`로): ① MMR 차이가 범위 안(경계 포함 `==`)이면 짝, 1 넘으면 짝 없음 ② 같은 학교는 `allowSameSchool=false`면 짝 없음, `true`면 짝 ③ 오래 기다린 사람이 먼저 차례를 맡고 그 사람의 범위가 적용된다(새로 온 사람 범위로는 안 닿고 오래 기다린 사람 범위로는 닿는 둘 → 짝) ④ 후보가 여럿이면 MMR 차이가 가장 작은 사람, 같으면 오래 기다린 사람, 그래도 같으면 회원 번호가 작은 사람 ⑤ 네 명이면 두 짝이고 한 사람은 한 번만 ⑥ 홀수면 한 명이 남는다 ⑦ 빈 줄·한 명은 빈 목록 ⑧ 모두 같은 학교면 빈 목록 ⑨ 줄이 입력과 다른 순서로 와도 같은 결과.
- [ ] **Step 2:** `./gradlew test --tests '*MatchPropertiesTest' --tests '*MatchPlannerTest'` — 컴파일 실패/실패를 확인한다. Expected: FAIL(클래스 없음).
- [ ] **Step 3: 구현.** `MatchProperties`는 `GameTurnProperties`와 같은 모양(검증은 compact constructor). `MatchPlanner.plan`: 입력을 `since` 오름차순·회원 번호 오름차순으로 정렬한 복사본에서, 짝이 없는 사람마다 위 규칙으로 후보를 고른다(순서가 정한 규칙이 곧 결정 규칙이라 정렬 후 단순 이중 반복이면 된다). 순수 Java: 스프링 import 없음.
- [ ] **Step 4:** 같은 명령 — Expected: PASS.
- [ ] **Step 5: 커밋** `./gradlew spotlessApply` 후 `git add src && git commit -m "feat: 매칭 설정과 짝짓기 규칙을 추가한다 (#28)"`.

---

### Task 2: 회원 → 판 대응 (`ActiveGames`)

**Files:**
- Create: `src/main/java/com/ubnori/game/state/ActiveGames.java`
- Modify: `GameSessionService.java`(생성자에 `ActiveGames` 추가, `create`가 두 사람의 키를 쓴다), `src/test/.../GameSessionServiceTest.java`, `GameSessionServiceTimerTest.java`(두 곳), `GameTimerScannerTest.java`의 `new GameSessionService(` 호출 4곳
- Test: `src/test/java/com/ubnori/game/state/ActiveGamesTest.java`, `GameSessionServiceTest.java`에 케이스 추가

**Interfaces:**
- Consumes: `GameStateStore.find(String): Optional<GameSession>`(같은 패키지), `GameStateProperties.activeTtl()`.
- Produces: `@Component public class ActiveGames` — `void set(String gameId, List<Long> playerIds)`(각 회원의 `user:{id}:game`을 `activeTtl`로 쓴다), `Optional<String> find(long userId)`(가리키는 판이 있고 끝나지 않았을 때만; 아니면 키를 지우고 비어 있다).

- [ ] **Step 1: 실패하는 테스트.** `ActiveGamesTest`(실제 Redis, 판은 `GameStateStore.create`로 넣는다): ① `set` 뒤 두 회원 모두 `find`가 판 번호 ② 키가 없으면 빈 값 ③ 판이 끝났으면 빈 값이고 키가 지워진다(`redis.hasKey` false) ④ 판 상태가 사라졌으면(`redis.delete(state key)`) 빈 값이고 키가 지워진다 ⑤ 키의 남은 유효 시간이 0보다 크고 `activeTtl` 이하. `GameSessionServiceTest`: `create` 뒤 두 회원의 `activeGames.find`가 만든 판 번호.
- [ ] **Step 2:** `./gradlew test --tests '*ActiveGamesTest' --tests '*GameSessionServiceTest'` — Expected: FAIL(컴파일 오류: `ActiveGames` 없음).
- [ ] **Step 3: 구현.** `ActiveGames`는 `StringRedisTemplate`과 `GameStateStore`, `GameStateProperties`를 받는다(키 `user:{id}:game`). `GameSessionService.create`는 `store.create(...)` 성공 뒤 `activeGames.set(session.gameId(), playerIds)`를 부른다(생성자 마지막 인자로 `ActiveGames` 추가). 기존 테스트의 `new GameSessionService(...)` 4곳에 `new ActiveGames(redis, store, stateProperties)`(테스트가 쓰는 변수에 맞춰)를 넘기게 고친다.
- [ ] **Step 4:** `./gradlew test --tests 'com.ubnori.game.state.*'` — Expected: PASS(기존 상태 테스트 포함).
- [ ] **Step 5: 커밋** `feat: 회원이 어느 판에 있는지 기억한다 (#28)`.

---

### Task 3: 줄 (`MatchQueue`)

**Files:**
- Create: `src/main/java/com/ubnori/match/MatchQueue.java`
- Test: `src/test/java/com/ubnori/match/MatchQueueTest.java`

**Interfaces:**
- Consumes: `Waiter`, `MatchProperties.queueTtl()`.
- Produces: `@Component class MatchQueue`(package-private) — `Waiter enqueue(Waiter w)`(이미 줄에 있으면 **기존** `Waiter`를 돌려주고 유효 시간만 늘린다. 없으면 `w`를 쓰고 돌려준다), `boolean leave(long userId)`(있었으면 true), `boolean refresh(long userId)`(항목이 있을 때만 유효 시간을 다시 맞추고 true), `Optional<Waiter> find(long userId)`, `List<Waiter> waiters(int limit)`(오래 기다린 순·회원 번호 순, 정렬 집합에 있으나 `entry`가 없는 멤버는 지우고 건너뛴다), `boolean claim(long a, long b)`, `void restore(Waiter w)`(원래 `since` 그대로 다시 쓴다 = `enqueue`와 같다). 키: `match:queue`(점수 MMR, 멤버 회원 번호), `match:entry:{회원}`(해시 `mmr`·`universityId`·`since`(epoch ms)).

- [ ] **Step 1: 실패하는 테스트**(실제 Redis, 테스트 앞뒤로 `match:*` 키 삭제): ① `enqueue` 두 번은 한 항목이고 두 번째가 첫 번째의 `since`를 돌려준다 ② `leave` 두 번(true, false) ③ `entry`를 지우면(= 만료) `waiters`가 그 멤버를 건너뛰고 정렬 집합에서도 지운다 ④ `refresh`는 지워진 항목을 되살리지 않는다(false, `find` 비어 있음), 있는 항목은 `PTTL`이 다시 `queueTtl` 근처 ⑤ `waiters(limit)`가 오래 기다린 순(같으면 회원 번호 순)이고 `limit`개로 자른다 ⑥ `claim(a,b)`는 둘 다 있으면 true이고 둘 다 줄에서 사라진다 ⑦ 한 명이라도 없으면 false이고 **남은 한 명은 그대로** ⑧ 같은 둘에 `claim`을 여러 스레드에서 동시에 불러도 true는 정확히 하나 ⑨ 두 짝이 한 사람을 공유(`claim(a,b)`, `claim(b,c)`)하면 하나만 성공 ⑩ `restore`한 항목은 원래 `since`로 읽힌다.
- [ ] **Step 2:** `./gradlew test --tests '*MatchQueueTest'` — Expected: FAIL.
- [ ] **Step 3: 구현.** 서기·늘리기·claim은 각각 Lua 스크립트 하나(`GamePresence`처럼 `RedisScript`). `waiters`는 `ZRANGE 0 -1`로 멤버를 읽고 항목을 읽어(멤버가 많지 않은 규모, 파이프라인은 선택) 정렬한다. 점수는 정수 MMR.
- [ ] **Step 4:** 같은 명령 — Expected: PASS.
- [ ] **Step 5: 커밋** `feat: 매칭 줄을 Redis에 둔다 (#28)`.

---

### Task 4: 짝 지어 판 만들고 알리기 (`MatchService.matchOnce`)

**Files:**
- Create: `src/main/java/com/ubnori/match/MatchService.java`, `MatchView.java`, `MatchFoundEvent.java`, `MatchStatus.java`
- Test: `src/test/java/com/ubnori/match/MatchServiceTest.java`

**Interfaces:**
- Consumes: `MatchQueue`, `MatchPlanner`, `MatchProperties`, `GameSessionService.create`, `ActiveGames`, `UserRepository`(회원 → 닉네임·학교·MMR), `MascotRepository.findByUniversityIdInOrderByIdAsc`, `ApplicationEventPublisher`, `Clock`, `RandomGenerator`.
- Produces:
  - `record MatchView(String gameId, int mySeat, Opponent opponent)`, `record Opponent(String nickname, UniversityView university, MascotView mascot)`(`MascotView`은 학교의 첫 마스코트, 없으면 `null`), `record MatchFoundEvent(long userId, MatchView match, int firstSeat)`.
  - `@Service class MatchService`의 `int matchOnce()`: 줄을 읽고(`scanLimit`) → `MatchPlanner.plan` → 각 짝마다 `claim` → 성공하면 자리 순서를 섞고 선공을 무작위로 정해 `GameSessionService.create(..)` → 두 사람 각각에게 `MatchFoundEvent`를 `ApplicationEventPublisher`로 낸다. 만든 판 수를 돌려준다. `claim`이 실패한 짝은 건너뛴다. `create`가 예외를 던지면 두 사람을 `restore`하고 경고 로그를 남기고 계속한다. 이벤트 발행 예외는 삼키고 로그(판은 이미 만들어졌다).
  - 공용 `MatchView view(long userId, String gameId)`(내 자리·상대 정보 만들기; Task 5의 `GET`이 쓴다).

- [ ] **Step 1: 실패하는 테스트**(`@SpringBootTest` + 실제 DB·Redis. 회원은 `VerificationTestSupport.signupAndLoginWithoutConsent` + `jdbc.update`로 `account_status='ACTIVE'`, `university_id`, `mmr`를 정한다. 학교는 `university`에 직접 넣는다. `MatchService`는 `RandomGenerator`를 고정한 것으로 직접 생성하거나 `@Primary` 테스트 빈): ① 다른 학교·MMR 차이 안인 둘이 줄에 있으면 `matchOnce()`가 1을 돌려주고 판이 하나 생기고(`GameSessionService.get`으로 두 회원 모두 읽힘) 두 사람이 줄에서 사라지고 `ActiveGames.find`가 판 번호 ② `MatchFoundEvent`가 두 번 나가고(수신 목록), `mySeat`가 서로 다르고 `opponent`가 서로의 닉네임·학교·마스코트다 ③ 선공 `firstSeat`가 두 이벤트에서 같고 판의 `currentSeat`과 같다 ④ 같은 학교 둘은 짝이 안 되고 줄에 그대로 있다(`allowSameSchool` 켜면 짝) ⑤ MMR이 범위 밖이면 짝이 안 되다가, `TestClock`을 10초씩 움직이면 범위가 넓어져 짝이 된다 ⑥ 세 명이면 한 쌍이 되고 한 명은 줄에 남는다 ⑦ **`matchOnce()`를 여러 스레드에서 동시에 불러도 판은 하나**이고 이벤트는 둘뿐 ⑧ `GameSessionService.create`가 예외를 던지게 한 경우(대신 쓰는 테스트용 서비스/목) 두 사람이 **원래 `since`로** 줄에 돌아오고 예외가 밖으로 나오지 않는다 ⑨ 이벤트 수신자가 예외를 던져도 판은 만들어져 있다 ⑩ 마스코트가 없는 학교는 `mascot`이 `null`.
- [ ] **Step 2:** `./gradlew test --tests '*MatchServiceTest'` — Expected: FAIL.
- [ ] **Step 3: 구현.** 자리 순서는 `RandomGenerator.nextBoolean()`으로 두 사람의 순서를 뒤집을지, 선공은 `nextInt(2)`로 정한다. 상대 정보는 `claim`한 두 회원을 `UserRepository.findAllById`로 읽어 만든다(학교 지연 로딩이므로 트랜잭션 안에서 읽거나 필요한 값만 조회). `MatchPlanner`에는 현재 시각(`Clock`)을 넘긴다.
- [ ] **Step 4:** 같은 명령 — Expected: PASS.
- [ ] **Step 5: 커밋** `feat: 짝지어 판을 만들고 알린다 (#28)`.

---

### Task 5: 서기·취소·상태, API, 검사기

**Files:**
- Modify: `MatchService.java`(서기·취소·상태·`refresh`·`disconnected`)
- Create: `src/main/java/com/ubnori/match/MatchController.java`, `MatchErrorCode.java`, `MatchScanner.java`, `dto/MatchStatusResponse.java`(모양은 spec 4.6), `src/test/resources/application.properties`에 `ubnori.match.scan-interval=1h`, `ubnori.match.refresh=1h` 추가
- Test: `MatchServiceTest.java`(추가), `MatchControllerTest.java`, `MatchScannerTest.java`

**Interfaces:**
- Consumes: Task 3·4.
- Produces:
  - `MatchService`: `MatchStatus enqueue(long userId)`(`ActiveGames.find`가 있으면 `BusinessException(MatchErrorCode.MATCH_ALREADY_IN_GAME)`; 회원의 MMR·학교를 DB에서 읽어 `MatchQueue.enqueue`; 이어서 `matchOnce()`를 한 번 시도하되 예외는 삼키고 로그; 그 뒤 `status`), `MatchStatus cancel(long userId)`(`MatchQueue.leave` 뒤 `status`), `MatchStatus status(long userId)`(판이 있으면 `MATCHED`+`match`, 아니면 줄에 있으면 `WAITING`+`waitedSeconds`, 아니면 `NONE`), `void keepAlive(long userId)`(= `MatchQueue.refresh`), `void disconnected(long userId)`(= `MatchQueue.leave`).
  - `enum MatchErrorCode implements ErrorCode { MATCH_ALREADY_IN_GAME(CONFLICT, "이미 진행 중인 대전이 있습니다.") }`.
  - `MatchController`: `@RequestMapping("/api/matches/queue")` — `@PostMapping`, `@DeleteMapping`, `@GetMapping`, 모두 `ApiResponse<MatchStatusResponse>`, 회원 번호는 `@AuthenticationPrincipal Jwt`의 `subject`(다른 컨트롤러와 같다).
  - `MatchScanner`: `@Scheduled(fixedDelayString = "${ubnori.match.scan-interval:1s}") void scan()`(예외를 삼켜 다음 주기에 다시) + `public int scanOnce()`(= `matchOnce()`).

- [ ] **Step 1: 실패하는 테스트.** `MatchServiceTest`: ① `enqueue`는 `WAITING`이고 두 번 눌러도 한 항목(`waitedSeconds`가 이어짐) ② 판에 있는 회원은 `MATCH_ALREADY_IN_GAME`이고 줄에 서지 않는다 ③ **끝난 판**의 회원은 설 수 있다(`ActiveGames.find` 정리) ④ 짝이 바로 맞으면 `enqueue`가 `MATCHED`를 돌려준다(두 번째로 선 사람) ⑤ `matchOnce`가 예외를 던져도 `enqueue`는 성공한다(`MatchQueue`를 깨뜨려 보거나 사용자 조회 실패를 흉내) ⑥ `cancel`: 줄에 있으면 `NONE`, 없어도 `NONE`(오류 없음), **짝이 이미 지어졌다면 `MATCHED`** ⑦ `status`: 세 상태 ⑧ `MATCHED`의 `match`에는 내 자리·판 번호·상대, `firstSeat`는 없다 ⑨ `disconnected`가 줄에서 빼고 `keepAlive`는 빠진 항목을 되살리지 않는다. `MatchControllerTest`(MockMvc, 토큰 있는 ACTIVE 회원): `POST` 200 `WAITING`, `GET`, `DELETE`, 판에 있으면 409와 코드 `MATCH_ALREADY_IN_GAME`, 토큰 없으면 401, 비ACTIVE(예: `PENDING_VERIFICATION`)면 403. `MatchScannerTest`: `scanOnce()`가 줄의 짝을 지어 판을 만들고 개수를 돌려주며, 줄이 비면 0.
- [ ] **Step 2:** `./gradlew test --tests '*MatchServiceTest' --tests '*MatchControllerTest' --tests '*MatchScannerTest'` — Expected: FAIL.
- [ ] **Step 3: 구현.** 상태의 `waitedSeconds`는 `Clock`의 지금과 `since`의 차이(초, 음수면 0). 컨트롤러 설명은 `@Operation`(springdoc)을 다른 컨트롤러와 같은 수준으로 붙인다.
- [ ] **Step 4:** 같은 명령 + `./gradlew test --tests 'com.ubnori.match.*'` — Expected: PASS.
- [ ] **Step 5: 커밋** `feat: 매칭 큐 API와 검사기를 추가한다 (#28)`.

---

### Task 6: 실시간: `MATCH_FOUND`와 연결 추적

**Files:**
- Create: `src/main/java/com/ubnori/realtime/MatchBroadcaster.java`, `MatchConnectionTracker.java`; `GameMessages.java`에 `MatchFoundMessage`(또는 새 `MatchMessages.java`)
- Test: `src/test/java/com/ubnori/realtime/MatchMessagesTest.java`, `MatchConnectionTrackerTest.java`, `MatchIntegrationTest.java`

**Interfaces:**
- Consumes: `MatchFoundEvent`, `MatchService.keepAlive/disconnected`, `SimpMessagingTemplate`, `MatchProperties.refresh()`.
- Produces:
  - `MatchFoundMessage.of(MatchFoundEvent)` — JSON 글자 그대로: `{"type":"MATCH_FOUND","gameId":"…","mySeat":0,"firstSeat":1,"opponent":{"nickname":"…","university":{"id":3,"name":"…","shortName":"…","primaryColor":"#…"},"mascot":{"name":"…","imageUrl":"…","pieceSpriteUrl":"…"}}}`(마스코트 없으면 `"mascot":null`).
  - `MatchBroadcaster`: `@EventListener void on(MatchFoundEvent)` → `template.convertAndSendToUser(String.valueOf(userId), "/queue/match", message)`, 예외는 삼키고 경고 로그.
  - `MatchConnectionTracker`: `SessionConnectedEvent`로 회원 번호 → 연결 번호 집합을 서버 메모리에 둔다(`event.getUser().getName()` = 회원 번호). `SessionDisconnectEvent`에서 그 회원의 **마지막** 연결이면 `matches.disconnected(userId)`. `@Scheduled(fixedDelayString = "${ubnori.match.refresh:10s}") void refreshAll()`이 연결된 회원마다 `matches.keepAlive(userId)`(한 회원이 실패해도 나머지는 계속). 처리 중 예외는 삼키고 로그(연결 처리를 막지 않는다).
- `/user/queue/match` 구독은 `StompDestinationRules`의 기존 `/user/queue/<이름>` 허용 규칙으로 되는지 확인하고, 안 되면 규칙을 고친다.

- [ ] **Step 1: 실패하는 테스트.** `MatchMessagesTest`: 위 JSON을 글자 그대로 고정(마스코트 있음/없음 두 경우). `MatchConnectionTrackerTest`(목 `MatchService`): ① 연결 두 개(같은 회원)에서 하나만 끊기면 `disconnected` 안 불린다 ② 마지막 연결이 끊기면 한 번 불린다 ③ `refreshAll`이 연결된 회원마다 `keepAlive` ④ `keepAlive`가 한 회원에서 예외를 던져도 다음 회원을 처리한다 ⑤ 연결이 없던 회원의 끊김 이벤트는 아무 일도 없다. `MatchIntegrationTest`(실제 서버 `RANDOM_PORT`, `RawStompClient`, 회원 3명 + 학교 2개, `ubnori.cors.allowed-origins` 설정은 `GameTimerIntegrationTest`처럼): ① 서로 다른 학교 두 사람이 연결·`/user/queue/match` 구독·`POST` 하면 둘 다 같은 `gameId`의 `MATCH_FOUND`를 받고 `mySeat`가 다르며 상대 정보가 서로 맞다 ② `GET`이 `MATCHED`와 같은 `gameId` ③ 줄에 선 사람의 연결을 닫으면 줄에서 빠진다(`GET`이 `NONE`) ④ 같은 학교 둘은 `MATCH_FOUND`를 못 받고 `WAITING` ⑤ 구독 없이 `POST`한 사람도 짝이 지어지면 `GET`으로 `MATCHED`를 본다(메시지는 못 받아도). 통합 테스트의 프레임 읽기는 `GameTimerIntegrationTest`의 도우미 방식(JSON이 아닌 본문은 `null`)을 따른다.
- [ ] **Step 2:** `./gradlew test --tests '*MatchMessagesTest' --tests '*MatchConnectionTrackerTest' --tests '*MatchIntegrationTest'` — Expected: FAIL.
- [ ] **Step 3: 구현.** 위 인터페이스대로. 기존 `PresenceTracker`의 방식(이벤트 리스너, 예외 삼키기, 서버 메모리 맵)을 따른다.
- [ ] **Step 4:** 같은 명령 + 기존 실시간 테스트 `./gradlew test --tests 'com.ubnori.realtime.*'` — Expected: PASS.
- [ ] **Step 5: 커밋** `feat: 매칭 알림과 연결 추적을 연결한다 (#28)`.

---

### Task 7: 규칙 깨 보기, 문서, 실제 서버 확인

**Files:** Modify `README.md`, spec §8 · 필요하면 테스트 보강

- [ ] **Step 1: 규칙을 일부러 깬다**(각각 하나만 바꾸고 관련 테스트가 **실패하는지** 확인한 뒤 되돌린다. 살아남은 변경은 테스트를 보강한다. 변경 직후 실제로 적용됐는지 확인한다): ① 범위 비교 `≤`를 `<`로 ② 같은 학교 제외 생략 ③ 후보가 여럿일 때 가장 가까운 사람 대신 첫 사람 ④ 오래 기다린 사람부터가 아니라 입력 순서대로 ⑤ `claim`이 한쪽만 확인 ⑥ `claim`이 둘 중 하나만 지움 ⑦ 판 생성 실패 때 되돌리기 생략 ⑧ 되돌릴 때 `since`를 지금으로 ⑨ `ActiveGames.find`가 끝난 판을 판으로 인정 ⑩ `enqueue`가 이미 있는 항목의 `since`를 덮어씀 ⑪ `refresh`가 지워진 항목을 되살림 ⑫ `waiters`가 `entry` 없는 멤버를 안 지움 ⑬ 연결이 끊겨도 줄에서 안 뺌 ⑭ 한 회원의 마지막이 아닌 연결 종료에도 뺌 ⑮ `DELETE`가 짝이 지어진 뒤에도 `NONE` ⑯ 허용 범위가 시간이 지나도 안 넓어짐 ⑰ 자리 순서를 섞지 않음.
- [ ] **Step 2:** README — 새 절 "빠른 대전 매칭": 짝짓기 규칙(허용 범위, 같은 학교 제외와 설정), API 세 개와 상태 응답, `MATCH_FOUND` 모양, **클라이언트 순서(연결 → `/user/queue/match` 구독 → `POST`)**, 놓쳤을 때 `GET` 확인(몇 초마다), 설정 표, 유령 방지(30초·10초·끊기면 즉시), 한계(여러 서버의 개인 메시지는 #37, 서버 둘에 탭이 나뉜 경우, `claim`과 판 생성 사이에 서버가 죽으면 줄에서 사라짐 → `GET`이 `NONE`이면 다시 선다), Redis Cluster 미지원. spec §4.6의 "선공"을 "`MATCH_FOUND`에만"으로 맞추고 §8 "구현 중 확인한 것"과 규칙 깨 보기 결과를 적는다.
- [ ] **Step 3:** 전체 확인: `./gradlew spotlessCheck test` → 834 + 새 테스트 모두 통과.
- [ ] **Step 4: 실제 서버 확인**(`docker compose up -d --wait`, `SPRING_PROFILES_ACTIVE=local ./gradlew bootRun`, 짧은 설정은 환경 변수로): 가짜 회원 4명(학교 둘, MMR 다르게)과 학교 둘을 DB에 직접 넣고 ① STOMP 연결·구독 후 `POST`한 두 사람이 `MATCH_FOUND`를 받고 판이 Redis에 있다 ② 같은 학교 둘은 짝이 안 되고 `allow-same-school`을 켜면 된다 ③ MMR이 벌어진 둘이 기다리면 범위가 넓어져 짝이 된다(짧은 간격 설정) ④ 줄에 선 연결을 닫으면 `GET`이 `NONE` ⑤ 판에 있는 사람의 `POST`는 409. 만든 회원·학교·키는 모두 지우고 서버를 끈다. 확인하지 못한 것은 PR에 적는다.
- [ ] **Step 5:** 커밋 `docs: 빠른 대전 매칭 문서화 (#28)`.
