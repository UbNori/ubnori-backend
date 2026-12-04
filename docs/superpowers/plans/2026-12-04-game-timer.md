# 턴 타이머·자동 진행·이탈·재접속 구현 계획 (#27)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 던지기·이동마다 20초 마감이 지나면 서버가 대신 행동하고, 같은 사람이 연속 3번 시간 초과하거나 판의 연결이 모두 끊겨 60초가 지나면 기권패로 끝내며, 입장·재접속한 사람에게 지금 상태 전체를 내려준다.

**Architecture:** 마감 시각·연속 시간 초과·끝난 이유를 게임 상태(Redis)에 더하고, 마감 색인(`game:deadlines` 정렬 집합)을 상태 저장과 **같은 스크립트**로 갱신한다. 모든 서버가 0.5초마다 색인을 훑어 마감이 지난 판을 `GameSessionService`의 같은 길(잠금 → 다시 읽기 → 판정 → 저장)로 처리한다(색인은 힌트, 사실은 상태). 접속은 판 토픽을 구독한 연결의 Redis 기록(`game:{id}:presence`)으로 판단한다. 저장 직후 **잠금을 쥔 채** `GameActionApplied` 스프링 이벤트를 내고, `realtime`의 리스너가 방송해 순서를 `seq`와 맞춘다. 재접속은 `sync` 요청에 `SNAPSHOT`으로 답한다.

**Tech Stack:** Spring Boot 4(Spring 7, Jackson 3 `tools.jackson`), `StringRedisTemplate`·Lua 스크립트, `@Scheduled`, `java.time.Clock`, JUnit 5, #25의 `RawStompClient`, Testcontainers(MySQL·Redis·S3Mock)

**Spec:** `docs/superpowers/specs/2026-12-04-game-timer-design.md`

## Global Constraints

- 모든 상태 변경(사람·서버)은 `GameSessionService`의 같은 길을 지나고 `seq`를 1 올리며 `ACTION`으로 방송한다. 서버 메모리 타이머 금지. 새 의존성 없음. Redis Cluster 미지원(README에 적는다).
- 시간은 모두 `java.time.Clock` 빈으로 읽는다. **`Clock` 빈은 이미 `auth/token/JwtConfig.clock()`에 있다(새로 만들지 않고 그대로 주입한다).** 설정(`ubnori.game.*`)의 기본값은 다음과 같다: `turn.limit` 20s, `turn.slack` 1s, `turn.max-timeouts` 3, `presence.grace` 60s, `presence.ttl` 60s, `presence.refresh` 20s, `timer.scan-interval` 500ms. 모두 0 이하면 서버가 뜨지 않게 막는다(`maxTimeouts`는 1 이상).
- 마감 `turnDeadline = 행동이 반영된 시각 + turn.limit`(던지기·이동 모두, 끝난 판은 `null`). 자동 행동은 `마감 + slack`이 지나야 한다. 한 번에 행동 하나. **연속 시간 초과** 자리별 값: 자동 행동이면 +1, 그 자리 사람의 직접 행동이면 0. 값이 `max-timeouts`에 닿는 시간 초과는 자동 행동 대신 `IDLE_FORFEIT`.
- 자동으로 고르는 말: 결과를 쓸 수 있는 말(`Side.canUse(piece, result)`) 중 도착까지 남은 칸(`Board.route(칸).size() + 1`, 입학 대기 말은 출발점 0 기준)이 가장 적은 말, 같으면 번호가 작은 말. 결과는 `pending`의 먼저 쌓인 것.
- 기권: `Game.forfeit`은 차례와 상관없이 가능, 끝난 판이면 `GAME_OVER` 규칙 오류. `GameEvent.GameOver(winnerSeat, reason)`의 `reason` ∈ `COMPLETED`, `IDLE_FORFEIT`, `ABSENT_FORFEIT`. 상태에 `endReason`으로 저장.
- 접속 중 = 그 판 `/topic/games/{id}`를 구독한 연결 하나 이상. Redis `game:{id}:presence` 정렬 집합(멤버 `회원|연결`, 점수 만료 시각). 마지막 연결이 사라지면 `ABSENT:{id}:{seat}`(`now + grace`)를 색인에 올리고, 다시 구독하면 지운다. 새 게임은 두 자리 모두 `ABSENT`(`now + grace`)로 시작한다. 마감이 닿으면 잠금 안에서 접속을 다시 확인하고 그래도 없으면 `ABSENT_FORFEIT`. 두 자리 모두 없으면 마감이 빠른 쪽이 진다.
- 색인 `game:deadlines`: 멤버 `TURN:{id}`(점수 `마감+slack`)·`ABSENT:{id}:{seat}`. 상태 저장(`create`, `saveIfLocked`)과 같은 스크립트로 갱신, 끝난 판은 그 판의 항목을 모두 지운다. 검사기는 최대 50개씩 처리하고 `GAME_BUSY`면 그대로 두며 예상 못 한 예외는 경고 로그 후 그 항목을 5초 미룬다.
- 방송 모양(spec 4.6~4.7): `ACTION`에 `deadline`(epoch ms 또는 `null`)·`serverTime`·`auto`, `GAME_OVER`에 `reason`, 새 방송 `PRESENCE{type,gameId,seat,connected,graceDeadline}`(`seq` 없음), `SNAPSHOT{type,gameId,seq,serverTime,mySeat,currentSeat,winnerSeat,endReason,turn{pending,throwsLeft,bonusThrows},deadline,sides[[{id,state,node}]],connected[bool,bool]}`를 `/user/queue/snapshot`으로 요청자에게만. 전송 허용 목록에 `/app/games/{소문자 UUID}/sync` 추가. `sync` 본문은 없거나 `{}`.
- 저장 형식 버전 2, 버전 1도 읽는다(옛 형식은 마감 없음·연속 0·끝난 이유 없음).
- 방송은 저장 직후 잠금을 풀기 **전에** 낸다(`GameActionApplied` 이벤트, 방송 실패는 경고 로그만). 중계기에 `setPreservePublishOrder(true)`.
- 기존 테스트(722개)가 모두 통과한다(#26 방송 JSON 기대값은 새 필드에 맞게 고친다). 엔진은 스프링에 의존하지 않는다(`EnginePurityTest`). 포맷은 `./gradlew spotlessApply`. 커밋 메시지는 한국어, 끝에 `(#27)`, **attribution 줄 없음**. 검사와 커밋은 `if ./gradlew build; then git commit …; fi`처럼 묶는다. 로컬 전체 빌드는 이미 `build.gradle`의 컨텍스트 캐시 상한(3)이 적용돼 있다.
- 테스트는 `TestClock`(아래 Task 3)으로 시간을 직접 움직인다. `TestClock`은 **지금 시각에서 시작해 앞으로만** 움직인다(`@Primary`로 `JwtService`·MFA의 시계도 바꾸고, JWT 검증은 실제 시각을 쓰기 때문에 과거로 돌리면 방금 발급한 토큰이 거절된다). 검사기는 검사기는 `scanOnce()`를 직접 부른다(`ubnori.game.timer.scan-interval=1h`로 예약 실행은 사실상 끈다). 웹소켓 통합 테스트는 #25·#26과 같은 방식(`RANDOM_PORT`, `RawStompClient`, `ScriptedThrower`, `VerificationTestSupport`).

## Review Focus

1. **겹침**: 마감 직후 사람의 요청과 검사기가 같은 순간 겹치거나, 검사기가 두 번(서버 두 대) 동시에 돌아도 행동·방송은 한 번뿐이고 사람은 `GAME_STATE_STALE`을 받는다. → Task 5·6
2. **잘못된 기권패 금지**: 탭 두 개 중 하나만 닫음, 끊겼다 마감 직전에 다시 구독, 서버가 죽어 정리 못 한 낡은 기록, 이미 끝난 판, 접속 확인 사이에 돌아온 경우에 접속 중인 사람이 지지 않는다. → Task 4·5·7
3. **멈추지 않는 판**: 색인 점수가 낡았거나(상태의 마감과 어긋남) 서버가 재시작돼도 판이 마감 뒤 처리되고, 상태 저장과 색인은 항상 함께 바뀌며, 끝난 판의 항목은 남지 않는다. 옛 형식(버전 1) 판은 읽기에 실패하지 않고, 마감이 없어 타이머 대상이 아닐 뿐이다. → Task 2·3·5·6
4. **순서와 틈**: 사람 행동·자동 행동·기권을 빠르게 이어도 방송이 `seq` 순서로 도착하고, 구독 → `sync` 사이에 온 `ACTION`을 `seq`로 걸러 화면이 맞는다. → Task 5·7
5. **끝난 판 뒤처리**: 끝난 판에는 자동 행동이 없고, 끝난 판의 `sync`는 `winnerSeat`·`endReason`을 담으며, 비참가자·없는 판의 `sync`는 오류 메시지(`action:"SYNC"`)다. 연속 시간 초과 횟수는 상대 행동에 영향받지 않는다. → Task 5·7

## File Structure

| 파일 | 책임 |
| --- | --- |
| `game/engine/Game.java`, `GameEvent.java` | `forfeit`, `suggestMove`/`MoveChoice`, `GameOver.reason` |
| `game/state/GameSession.java`, `GameStateCodec.java` | 마감·연속 횟수·끝난 이유 필드, 형식 버전 2(+1 읽기) |
| `game/state/GameTurnProperties`, `GamePresenceProperties`, `GameTimerProperties` | 설정 3개(`Clock`은 기존 빈 사용) |
| `game/state/DeadlineIndex.java`, `GameStateStore.java` | 마감 색인, 저장과 색인을 한 스크립트로 |
| `game/state/GamePresence.java` | 접속 기록(Redis), 접속 변화에 따라 `ABSENT` 항목 관리 |
| `game/state/GameSessionService.java`, `GameActionApplied.java` | 마감·연속 횟수 유지, `runTurnTimeout`, `runAbsence`, 이벤트 발행 |
| `game/state/GameTimerScanner.java` | `@Scheduled` 검사기 + `scanOnce()` |
| `realtime/GameMessages.java`, `GameEventController.java` | 새 필드·메시지, `sync` 처리기, 방송은 리스너로 |
| `realtime/GameBroadcaster.java`, `PresenceTracker.java` | `GameActionApplied` → 방송, 구독·연결 종료 → 접속 기록과 `PRESENCE` |
| `realtime/StompDestinationRules.java`, `WebSocketConfig.java` | `sync` 허용, 새 설정 등록, 발행 순서 보존 |
| `README.md` | 새 절, #26 문구 세 군데 바로잡기 |

---

### Task 1: 엔진 — 기권, 자동 이동 제안, 끝난 이유

**Files:** Modify `game/engine/Game.java`, `GameEvent.java`, `realtime/GameMessages.java`(GAME_OVER에 `reason`만) · Test `game/engine/GameTest.java`, `realtime/GameMessagesTest.java`, 그 밖에 `GameOver` 생성자를 쓰는 기존 테스트

**Interfaces:**
- Produces:
  - `GameEvent.GameOver(int winnerSeat, GameOver.Reason reason)`, `enum GameEvent.GameOver.Reason { COMPLETED, IDLE_FORFEIT, ABSENT_FORFEIT }`. 졸업으로 끝나면 `COMPLETED`.
  - `Game.Update forfeit(int loserSeat, GameEvent.GameOver.Reason reason)` — `reason`이 `COMPLETED`면 `IllegalArgumentException`, 이미 끝났으면 `GameRuleException(GAME_OVER)`. 결과 게임은 `winnerSeat = 1 - loserSeat`, `currentSeat` 유지, 차례는 `new Turn(List.of(), 0, 0)`, 이벤트는 `GameOver` 하나.
  - `record Game.MoveChoice(YutResult result, int pieceId)`, `MoveChoice suggestMove()` — 현재 차례 자리에 대해: 끝난 판이면 `GAME_OVER`, 이동 단계가 아니면 `NOT_MOVE_PHASE` 규칙 오류. 선택 규칙은 Global Constraints.
- 방송 `GAME_OVER` JSON: `{"type":"GAME_OVER","winnerSeat":0,"reason":"COMPLETED"}`.

- [ ] **Step 1: 실패하는 테스트**: `GameTest` — `forfeit`(차례가 아닌 자리가 질 수 있다 / 승자·`GameOver` 이벤트·차례 비움 / 끝난 판은 `GAME_OVER` / `COMPLETED` 거부), `suggestMove`(판 위의 말이 대기 말보다 먼저 / 남은 칸이 더 적은 말 / 같으면 번호가 작은 말 / 쌓인 결과 중 먼저 쌓인 것 / 업힌 묶음은 가장 작은 번호 / 빽도는 판 위의 말만 / 던지기 단계와 끝난 판은 규칙 오류), 졸업의 `GameOver.reason == COMPLETED`. `GameMessagesTest`의 `GAME_OVER` 글자 기대값에 `reason`.
- [ ] **Step 2:** `./gradlew test --tests '*GameTest' --tests '*GameMessagesTest'` → FAIL(컴파일)
- [ ] **Step 3:** 구현. 남은 칸은 `Board.route(node).size() + 1`(대기 말은 `Board.START`). 엔진은 스프링에 의존하지 않는다. 기존 `GameOver(seat)` 호출을 모두 `reason`을 넣는 형태로 바꾼다.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 엔진에 기권과 자동 이동 제안, 끝난 이유를 더한다 (#27)`

---

### Task 2: 게임 상태에 마감·연속 횟수·끝난 이유, 저장 형식 2, 설정

**Files:** Modify `game/state/GameSession.java`, `GameStateCodec.java` · Create `GameTurnProperties.java`, `GamePresenceProperties.java`, `GameTimerProperties.java` · Test `GameStateCodecTest`, `GameStatePropertiesTest`와 같은 방식의 `GameTimerPropertiesTest`, `GameSessionTest`(새)

**Interfaces:**
- Produces:
  - `record GameSession(String gameId, List<Long> playerIds, long seq, Game game, Instant turnDeadline, List<Integer> timeoutStreaks, GameEvent.GameOver.Reason endReason)` — 검증: `timeoutStreaks` 길이 2·음수 없음. 네 인자 생성자 `GameSession(gameId, playerIds, seq, game)`는 `turnDeadline=null`, `timeoutStreaks=[0,0]`, `endReason=null`로 남긴다(기존 호출 보호).
  - 패키지 전용 `GameSession next(Game game, Instant deadline, List<Integer> streaks, GameEvent.GameOver.Reason endReason)` — `seq + 1`. 기존 `advance(Game)`는 지우거나 이것으로 대체한다.
  - `GameTurnProperties(@DefaultValue("20s") Duration limit, @DefaultValue("1s") Duration slack, @DefaultValue("3") int maxTimeouts)` — `@ConfigurationProperties("ubnori.game.turn")`. `GamePresenceProperties(grace 60s, ttl 60s, refresh 20s)` — `"ubnori.game.presence"`. `GameTimerProperties(@DefaultValue("500ms") Duration scanInterval)` — `"ubnori.game.timer"`. `GameStateProperties`와 같은 방식으로 등록한다.
  - 코덱: `FORMAT_VERSION = 2`. 저장 레코드에 `Long turnDeadlineMillis`, `List<Integer> timeoutStreaks`, `String endReason`. 버전 1 JSON을 읽으면 마감 `null`, 연속 `[0,0]`, 끝난 이유 `null`.
- [ ] **Step 1: 실패하는 테스트**: 코덱 왕복(마감 있음/없음, 연속 횟수, 끝난 이유), **버전 1 글자(실제 이전 형식 JSON)를 읽는다**, 알 수 없는 버전은 거부, `GameSession` 검증(연속 길이 1·음수 거부), 설정 기본값과 0 이하 거부(`maxTimeouts` 0 거부).
- [ ] **Step 2:** `./gradlew test --tests '*GameStateCodecTest' --tests '*GameSessionTest' --tests '*GameTimerPropertiesTest'` → FAIL
- [ ] **Step 3:** 구현. 새 `next`는 Task 3에서 쓴다. `GameSessionService.apply`는 일단 `session.next(update.game(), session.turnDeadline(), session.timeoutStreaks(), null)`로 바꿔 컴파일만 맞춘다(동작은 Task 3).
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 게임 상태에 마감·연속 시간 초과·끝난 이유와 설정을 더한다 (#27)`

---

### Task 3: 마감 색인, 저장과 한 스크립트, 사람 행동의 마감·연속 횟수 유지

**Files:** Create `game/state/DeadlineIndex.java`, `src/test/java/com/ubnori/game/state/TestClock.java`, `TestClockConfig.java` · Modify `GameStateStore.java`, `GameSessionService.java` · Test `DeadlineIndexTest`(Redis), `GameStateStoreTest`(새, 색인 갱신), `GameSessionServiceTest`(마감·연속 횟수)

**Interfaces:**
- Consumes: Task 2의 `GameSession`, 설정 3개, `Clock`.
- Produces:
  - `DeadlineIndex`(`@Component`, 패키지 전용): `static final String KEY = "game:deadlines"`, `static String turnMember(String gameId)`(`TURN:{id}`), `static String absentMember(String gameId, int seat)`(`ABSENT:{id}:{seat}`), `void add(String member, Instant due)`, `void remove(String member)`, `List<String> due(Instant now, int limit)`(점수가 `now` 이하, 점수 순), `void postpone(String member, Instant due)`.
  - `GameStateStore.create(GameSession session, Instant absentDue)`(서명은 시공자가 다듬어도 된다)가 상태를 `setIfAbsent`하며 **같은 스크립트로** `TURN`(점수 = `session.turnDeadline + slack`, 마감 `null`이면 넣지 않음)과 두 자리의 `ABSENT`(점수 = 호출한 쪽이 계산해 넘기는 `absentDue = now + grace`)를 올린다. 이미 있으면 아무것도 쓰지 않는다. `saveIfLocked`도 같은 스크립트로 `TURN`을 갱신하고, 끝난 판(`game.isOver()`)이면 `TURN`과 두 자리의 `ABSENT`를 지운다.
  - `GameSessionService`: 새 게임 `create`는 마감 `now + limit`, 연속 `[0,0]`, 두 자리 `ABSENT`(`now + grace`). 사람의 행동 반영: `streaks[seat] = 0`, 끝나지 않았으면 마감 `now + limit`, 끝났으면 마감 `null`·`endReason`은 `GameOver` 이벤트의 `reason`. 상대 자리의 연속 값은 그대로.
  - 테스트 도우미 `TestClock`(`Clock` 구현, 생성 시 `Instant.now()`에서 시작, `advance(Duration)`만 제공 — 과거로 못 돌린다), `TestClockConfig`(`@TestConfiguration`, `@Primary Clock`). 서비스·스캐너 단위/Redis 테스트는 `TestClock`을 직접 생성자에 넣는다.
- [ ] **Step 1: 실패하는 테스트**: 색인(추가·제거·`due`가 점수 순·`postpone`), **상태 저장과 색인이 함께**(`create` 뒤 `TURN`과 두 `ABSENT`가 있고, `saveIfLocked`가 `TURN` 점수를 새 마감으로 바꾸고, 잠금이 없으면 색인도 안 바뀌고, 끝난 판은 항목이 모두 사라진다), 서비스(만든 직후 마감·`ABSENT`, 던지기·이동 뒤 마감이 `now + limit`으로 갱신, 사람 행동이 자기 연속 값만 0으로, 졸업 시 마감 `null`과 `endReason COMPLETED`).
- [ ] **Step 2:** `./gradlew test --tests '*DeadlineIndexTest' --tests '*GameStateStoreTest' --tests '*GameSessionServiceTest'` → FAIL
- [ ] **Step 3:** 구현. Lua 스크립트는 기존 `SAVE_IF_LOCKED`를 확장한다(키: 잠금, 상태, 색인). 점수는 epoch 밀리초 문자열.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 마감 색인을 상태 저장과 함께 갱신하고 사람 행동이 마감을 새로 정한다 (#27)`

---

### Task 4: 접속 기록(`GamePresence`)

**Files:** Create `game/state/GamePresence.java` · Test `GamePresenceTest`(Redis)

**Interfaces:**
- Consumes: `GameStateStore.find`(자리 확인), `DeadlineIndex`, `GamePresenceProperties`, `GameStateProperties.activeTtl`, `Clock`.
- Produces: `public class GamePresence`(`@Component`)
  - `enum Change { NONE, JOINED, LEFT }`
  - `Change join(String gameId, long userId, String sessionId)` — 멤버 `userId|sessionId`를 점수 `now + ttl`로 넣는다. 이 회원이 **접속 중이 아니었다가 지금 접속 중**이면 `JOINED`(그 자리의 `ABSENT` 항목을 지운다). 게임이 없거나 끝났거나 참가자가 아니면 아무것도 쓰지 않고 `NONE`.
  - `Change leave(String gameId, long userId, String sessionId)` — 멤버 제거. 접속 중이던 회원이 **더는 접속 중이 아니면** `LEFT`(`ABSENT` 항목 `now + grace`를 올린다).
  - `void refresh(String gameId, long userId, String sessionId)` — 점수를 `now + ttl`로.
  - `boolean isPresent(String gameId, long userId)` — 만료되지 않은(`점수 > now`) 멤버가 하나 이상. `boolean[] connected(String gameId, List<Long> playerIds)` 편의.
  - 키 `game:{id}:presence`는 `activeTtl`로 만료를 갱신한다.
- [ ] **Step 1: 실패하는 테스트**: 첫 `join` → `JOINED`, 같은 회원의 두 번째 연결 `join` → `NONE`, 한 연결 `leave`(다른 연결이 남음) → `NONE`, 마지막 `leave` → `LEFT`와 `ABSENT` 항목이 `now + grace` 점수로 생김, 다시 `join` → `JOINED`와 `ABSENT` 항목 삭제, **만료**(시계를 `ttl` 넘겨 움직이면 `isPresent`가 거짓, 이어서 `refresh`하면 참), 비참가자·없는 판·끝난 판은 `NONE`이고 아무 키도 안 생긴다, 같은 `join`을 두 번 불러도 한 연결로 센다.
- [ ] **Step 2:** `./gradlew test --tests '*GamePresenceTest'` → FAIL
- [ ] **Step 3:** 구현. "접속 중이었는가" 판단과 변경은 경쟁이 적어야 하니 Redis 한 스크립트로 묶거나(권장), 최소한 만료되지 않은 멤버 수를 읽어 비교한다.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 판 접속 기록과 이탈 마감 관리를 추가한다 (#27)`

---

### Task 5: 서비스 — 시간 초과 처리, 이탈 기권, 잠금 안 방송 이벤트

**Files:** Create `game/state/GameActionApplied.java` · Modify `GameSessionService.java` · Test `GameSessionServiceTest`(시간 초과·이탈·이벤트), `GameSessionServiceTimerTest`(새, 경합)

**Interfaces:**
- Consumes: Task 1~4.
- Produces:
  - `public record GameActionApplied(String gameId, GameSessionService.Applied applied, boolean auto)` — 저장 직후 **잠금을 풀기 전에** `ApplicationEventPublisher`로 낸다(사람·자동·기권 모두). 리스너가 던진 예외는 잡아 경고 로그만 남기고 행동은 성공으로 둔다.
  - `public Optional<Applied> runTurnTimeout(String gameId, Instant now)` — 잠금 안에서 다시 읽고 확인한다. 상태가 없거나 끝났으면 `TURN` 항목을 지우고 비어 있음. `turnDeadline == null`이거나 `now < 마감 + slack`이면 비어 있음(색인이 낡은 것이면 `TURN` 점수를 `마감 + slack`으로 바로잡는다). 아니면 현재 차례 자리가 `timeoutStreaks + 1 >= maxTimeouts`면 `forfeit(seat, IDLE_FORFEIT)`, 아니면 던지기 단계는 `throwSticks`, 이동 단계는 `suggestMove`로 `move`. 반영 때 그 자리 연속 +1, 상대는 그대로, 새 마감 `now + limit`(끝나면 `null`·`endReason`), `auto=true`로 이벤트 발행. 잠금을 못 잡으면 `BusinessException(GAME_BUSY)`을 그대로 던진다.
  - `public Optional<Applied> runAbsence(String gameId, int seat, Instant now)` — 잠금 안에서: 상태 없음/끝남이면 그 판의 `ABSENT` 항목들을 지우고 비어 있음. 해당 회원이 `GamePresence.isPresent`면 `ABSENT:{id}:{seat}`만 지우고 비어 있음. 아니면 `forfeit(seat, ABSENT_FORFEIT)`, `auto=true`.
  - 기존 `throwSticks`·`move`도 같은 이벤트를 `auto=false`로 낸다.
- [ ] **Step 1: 실패하는 테스트**(`TestClock`, `ScriptedThrower`로 결과 고정, Redis): 마감 전에는 아무 일 없음 / 마감 + slack 뒤 던지기 단계에서 자동 던지기(`auto`, `seq` +1, 연속 +1, 새 마감) / 이동 단계에서 먼저 쌓인 결과를 가장 앞선 말로 / 첫째·둘째는 자동 행동·**셋째는 `IDLE_FORFEIT`**(승자는 상대, 끝난 판은 마감 `null`·색인 항목 없음·`endReason`) / 사이에 사람이 한 번 행동하면 처음부터 / 상대 행동이 내 연속 값을 안 바꾼다 / 끝난 판에는 아무 일 없고 `TURN`이 정리된다 / 낡은 색인(점수가 이르다)은 바로잡힌다 / `runAbsence`: 접속 중이면 기권 없음(그 항목만 정리), 접속이 없으면 `ABSENT_FORFEIT` / 두 자리 모두 접속이 없을 때 마감이 빠른 쪽이 진다 / **이벤트 발행**: 사람·자동·기권 모두 잠금을 쥔 채 불린다(리스너 안에서 잠금 키가 존재함을 확인) / 리스너가 예외를 던져도 행동은 성공이고 저장돼 있다 / **경합**(Review Focus 1): 마감 직후 `runTurnTimeout` 스레드 둘과 사람의 `throwSticks`를 동시에 → 상태는 `seq` +1 한 번, 이벤트 한 번 / 순서: 사람 행동 직후 자동 행동 직후 기권이 이벤트로 `seq` 순서대로 나간다.
- [ ] **Step 2:** `./gradlew test --tests '*GameSessionServiceTest' --tests '*GameSessionServiceTimerTest'` → FAIL
- [ ] **Step 3:** 구현. 기존 `apply`를 공용 함수로 키워 사람·자동·기권이 한 길(잠금 → 다시 읽기 → 판정 → `saveIfLocked` → 이벤트 발행 → 해제)을 쓰게 한다(복사 금지).
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 시간 초과 자동 진행과 이탈 기권을 처리하고 잠금 안에서 알린다 (#27)`

---

### Task 6: 마감 검사기

**Files:** Create `game/state/GameTimerScanner.java` · Test `GameTimerScannerTest`(Redis, `TestClock`)

**Interfaces:**
- Consumes: `DeadlineIndex.due/remove/postpone`, `GameSessionService.runTurnTimeout/runAbsence`, `GameTimerProperties`, `Clock`.
- Produces: `public class GameTimerScanner`(`@Component`): `@Scheduled(fixedDelayString = "${ubnori.game.timer.scan-interval:500ms}") public void scan()`가 `scanOnce()`를 부르고, `public int scanOnce()`는 `now = clock.instant()`로 `due(now, 50)`을 읽어 멤버 모양(`TURN:{id}` / `ABSENT:{id}:{seat}`)에 따라 서비스를 부르고 처리한 항목 수를 돌려준다. `BusinessException(GAME_BUSY)`면 두고, 그 밖의 예외는 경고 로그 후 `postpone(member, now + 5s)`. 모양이 이상한 멤버는 지운다. 한 항목의 실패가 다른 항목 처리를 막지 않는다.
- [ ] **Step 1: 실패하는 테스트**: 마감이 지난 `TURN`이 자동 행동으로 처리됨 / 아직 안 지난 것은 건드리지 않음 / `ABSENT`가 접속 확인 뒤 기권 / **서버 두 대**(스캔기를 두 스레드에서 동시에) → 반영 한 번 / **재시작**(새 `GameTimerScanner`·서비스 객체를 같은 Redis에 붙여도 처리됨, 상태에 마감이 있고 색인만 살아 있으면 처리) / **색인 누락은 복구하지 않는다**(저장이 색인을 같이 쓰므로 생기지 않는 상황 — Task 3의 "저장과 색인이 함께" 테스트가 그 보증이다) / 끝난 판·없는 판 항목 정리 / 이상한 멤버 정리 / **독 항목**(서비스가 예외를 던지게 한 판)이 다른 항목 처리를 막지 않고 5초 미뤄진다 / `GAME_BUSY`는 항목을 그대로 둔다 / 한 번에 50개까지만.
- [ ] **Step 2:** `./gradlew test --tests '*GameTimerScannerTest'` → FAIL
- [ ] **Step 3:** 구현.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 마감 검사기를 추가한다 (#27)`

---

### Task 7: 실시간 — 방송 새 필드, 접속 추적, `sync`/`SNAPSHOT`, 허용 목록

**Files:** Create `realtime/GameBroadcaster.java`, `realtime/PresenceTracker.java` · Modify `GameMessages.java`, `GameEventController.java`, `StompDestinationRules.java`, `WebSocketConfig.java` · Test `GameMessagesTest`(새 글자), `GameTimerIntegrationTest`(새), 수정: `GameEventIntegrationTest`(새 필드), `StompDestinationIntegrationTest`(`sync`)

**Interfaces:**
- Consumes: Task 1~6, `GamePresence`, `GameActionApplied`, `PlayerAccountCheck`, `Clock`.
- Produces:
  - `GameMessages.ActionMessage(type, gameId, seq, deadline, serverTime, auto, events)`(`deadline`은 `Long`, 끝났으면 `null`; JSON 필드 순서는 type, gameId, seq, deadline, serverTime, auto, events), `PresenceMessage(type, gameId, seat, connected, graceDeadline)`, `SnapshotMessage`(Global Constraints의 모양)과 `static of(...)`.
  - `GameBroadcaster`(`@Component`): `@EventListener(GameActionApplied)`로 `/topic/games/{id}`에 `ActionMessage` 방송(실패는 경고만). 컨트롤러의 `broadcastAction`은 지운다(서비스가 낸 이벤트가 유일한 방송 길).
  - `PresenceTracker`(`@Component`): `@EventListener`로 `SessionSubscribeEvent`(목적지 `/topic/games/{소문자 UUID}`일 때만, 사용자 이름 = 회원 번호), `SessionUnsubscribeEvent`, `SessionDisconnectEvent`를 받아 `GamePresence.join/leave`를 부르고 `JOINED`/`LEFT`면 `PRESENCE`를 `/topic/games/{id}`에 방송(`LEFT`는 `graceDeadline = now + grace`, `JOINED`는 `connected:true, graceDeadline:null`). 서버 안에 연결번호 → (구독번호 → 게임, 회원) 대응을 들고 있어 해제·종료를 처리한다. `@Scheduled(fixedDelayString="${ubnori.game.presence.refresh:20s}")`로 자기 연결들의 `refresh`.
  - `GameEventController`에 `@MessageMapping("/games/{gameId}/sync")`: 본문은 읽지 않는다(없거나 `{}`; 큰 본문은 크기 제한이 막는다). `accounts.requireActive` → `games.get(gameId, userId)`(참가자·존재) → `SnapshotMessage`를 `/user/queue/snapshot`으로 요청자에게만. 실패는 기존 `handle`로 `/user/queue/errors`(`action:"SYNC"`).
  - `StompDestinationRules`: `GAME_ACTION`을 `(throw|move|emote|sync)`로. (`/user/queue/snapshot` 구독은 이미 허용된 일반 개인 큐 규칙으로 통과한다.)
  - `WebSocketConfig`: 새 설정 3개 등록, 중계기 `setPreservePublishOrder(true)`.
- [ ] **Step 1: 실패하는 테스트**: (a) `GameMessagesTest` — `ACTION`(`deadline`·`serverTime`·`auto` 포함, 마감 `null` 포함), `GAME_OVER{reason}`, `PRESENCE`, `SNAPSHOT`을 **글자 그대로**. (b) `GameTimerIntegrationTest`(`TestClockConfig`, `ScriptedThrower.Config`, 짧은 설정): 자동 던지기·이동이 두 참가자에게 `auto:true`인 `ACTION`으로 / 새 `deadline` / 연속 3번 시간 초과에서 `GAME_OVER{reason:IDLE_FORFEIT}`(두 사람 모두 받음) / 한 연결이 판 토픽 구독을 끊거나 연결을 닫았을 때 `PRESENCE{connected:false}`가 상대에게(`LEFT`) 가고 `grace`가 지나 `scanOnce()` → `ABSENT_FORFEIT` / 같은 회원의 탭 둘 중 하나만 닫으면 `PRESENCE` 없음·기권 없음 / 마감 직전 다시 구독하면 `PRESENCE{connected:true}`와 기권 없음 / 두 사람 모두 입장하지 않은 새 판은 `grace` 뒤 마감이 빠른 쪽이 짐 / `sync`: 참가자만 `SNAPSHOT`(말 위치 `node`, `connected`, `deadline`, 끝난 판은 `winnerSeat`·`endReason`), 다른 사람에게는 가지 않고, 비참가자·없는 판은 `/user/queue/errors`의 `SYNC` 오류 / 구독 → `sync` 사이에 온 `ACTION`을 `seq`로 걸러 상태가 맞는 시나리오 / 사람 행동 → 자동 행동 → 기권을 빠르게 이어도 방송이 `seq` 순서 / 마감이 지나도 끝난 판에서는 아무 방송이 없다. (c) `GameEventIntegrationTest`의 `ACTION` 글자 기대값을 새 필드에 맞게 고친다(시계는 `TestClockConfig`로 고정). (d) `StompDestinationIntegrationTest`: `/app/games/{id}/sync`는 통과, `…/SYNC`는 거절.
- [ ] **Step 2:** `./gradlew test --tests '*GameMessagesTest' --tests '*GameTimerIntegrationTest' --tests '*GameEventIntegrationTest' --tests '*StompDestinationIntegrationTest'` → FAIL
- [ ] **Step 3:** 구현. `PresenceTracker`는 사용자 정보가 없거나 숫자가 아닌 이벤트는 무시한다. 방송 실패·접속 기록 실패(Redis 오류)는 경고 로그만 남기고 연결 처리를 막지 않는다.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 자동 진행·이탈 방송과 재접속 상태 내려주기를 연결한다 (#27)`

---

### Task 8: 규칙 깨 보기, 문서, 실제 서버 확인

**Files:** Modify `README.md`, spec §8 · 필요하면 테스트 보강

- [ ] **Step 1: 규칙을 일부러 깨 본다**(각각 하나만 바꾸고 관련 테스트가 **실패하는지** 확인한 뒤 되돌린다. 살아남은 변경은 테스트를 보강한다): ① 사람 행동이 마감을 안 새로 정함 ② 사람 행동이 자기 연속 값을 0으로 안 만듦 ③ 자동 행동이 연속 값을 안 올림 ④ `max-timeouts` 비교를 `>`로 ⑤ `runAbsence`가 접속 재확인을 생략 ⑥ `GamePresence.leave`가 다른 연결이 남아도 `LEFT` ⑦ 저장이 색인을 안 갱신(스크립트에서 빼기) ⑧ 끝난 판의 색인 항목을 안 지움 ⑨ 이벤트 발행을 잠금 해제 뒤로 이동 ⑩ 검사기가 한 항목의 예외로 멈춤 ⑪ `sync`가 참가자 확인 생략 ⑫ `ACTION`의 `auto`를 항상 `false`로 ⑬ 자동 이동이 가장 앞선 말 대신 첫 말 선택.
- [ ] **Step 2:** README — 새 절 "턴 타이머·이탈·재접속": 시간 규칙, `ACTION` 새 필드와 `PRESENCE`·`SNAPSHOT` 모양, `sync` 순서(구독 → `sync` → `seq` 큰 것만 적용 → 틈 생기면 다시 `sync`), 설정 표, Redis Cluster 미지원, 하트비트 때문에 끊김 감지가 늦을 수 있음. #26 절의 부정확한 문구 세 군데를 바로잡는다(방송 순서 보장, 더블클릭 때 `GAME_STATE_STALE`/`GAME_BUSY`가 본인 `ACTION`보다 먼저 올 수 있음, 방송 실패 처리는 중계기에 넘길 때의 실패만 잡음). spec §8에 "구현 중 확인한 것"을 적는다.
- [ ] **Step 3:** 전체 확인: `./gradlew spotlessCheck test` → 722 + 새 테스트 모두 통과.
- [ ] **Step 4: 실제 서버 확인**(`docker compose up -d --wait`, `bootRun --spring.profiles.active=local`, 짧은 설정은 환경 변수/인자로): 가짜 회원 3명, 판은 Redis에 직접(새 형식으로) 넣어 두 연결로 ① 아무것도 안 해서 자동 던지기·이동과 `IDLE_FORFEIT` ② 한 연결 끊기 → `PRESENCE`, 유예 뒤 `ABSENT_FORFEIT` ③ 다시 접속해 `sync`로 `SNAPSHOT` ④ 비참가자 `sync` 오류. 만든 회원·키는 모두 지우고 서버를 끈다. 확인하지 못한 것은 PR에 적는다.
- [ ] **Step 5:** 커밋 `docs: 턴 타이머·이탈·재접속 문서화 (#27)`
