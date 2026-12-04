# 대전 이벤트 처리(throw / move / emote) 구현 계획 (#26)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 두 참가자가 `/app/games/{id}/throw|move|emote`로 한 판을 두고, 서버가 결과를 정해 그 판의 두 사람에게 똑같이 방송하며, 실패는 요청한 사람에게만 `/user/queue/errors`로 알린다.

**Architecture:** `com.ubnori.realtime`에 처리기(`@Controller` + `@MessageMapping`) 하나를 더한다. 처리기는 요청 본문을 **바이트로 받아 직접 읽고**(그래서 본문 오류도 처리기 안에서 오류 메시지가 된다), 계정 상태를 DB에서 다시 확인한 뒤 `GameSessionService`에 맡긴다. 결과(`Applied`의 이벤트들)는 엔진 클래스가 아니라 따로 정한 메시지 모양(행동 1번 = 메시지 1개)으로 바꿔 `/topic/games/{id}`로 보낸다. 이모티콘은 고정 목록 + Redis 쿨다운.

**Tech Stack:** Spring Boot 4(Spring 7, Jackson 3 `tools.jackson`), 기존 `GameSessionService`·`SimpMessagingTemplate`, Redis(`StringRedisTemplate`), JUnit 5, #25의 `RawStompClient`, Testcontainers(MySQL·Redis)

**Spec:** `docs/superpowers/specs/2026-12-03-game-events-design.md`

## Global Constraints

- 새 규칙을 만들지 않는다. 행동은 `GameSessionService.throwSticks / move`만 부른다. 새 의존성 없음.
- 요청 주소(앱 접두사 `/app`): `/games/{gameId}/throw`(`{"seq"}`), `/move`(`{"seq","result","pieceId"}`), `/emote`(`{"emote"}`). 모든 필드 필수. 빠졌거나 형식이 틀리면 `INVALID_INPUT`(숫자 필드가 빠졌다고 0으로 읽지 않는다). 모르는 필드는 무시한다.
- 방송 `/topic/games/{gameId}`: `{"type":"ACTION","gameId","seq","events":[…]}` 또는 `{"type":"EMOTED","gameId","seq","seat","emote"}`. 이벤트는 `THROWN{seat,result,turn}`, `MOVED{seat,step{pieceIds,result,from,path,to,finished,returnedToWaiting,stackedWith},turn}`, `CAPTURED{seat,capturedSeat,pieceIds,node}`, `GRADE_UP{seat,finishedCount,grade,graduated}`, `TURN_CHANGED{seat}`, `GAME_OVER{winnerSeat}`. `turn`은 `{pending,throwsLeft,bonusThrows}`. `null` 값(예: `step.to`)도 필드를 빼지 않고 `null`로 낸다. `ACTION.seq`는 행동을 반영한 뒤의 번호, `EMOTED.seq`는 올리지 않은 지금 번호.
- 오류 `/user/queue/errors`: `{"type":"ERROR","gameId","action":"THROW|MOVE|EMOTE","error":{"code","message"}}`, 요청한 사람의 연결에만. STOMP `ERROR` 프레임은 쓰지 않고 연결은 닫지 않는다. 코드: `INVALID_INPUT`, `UNAUTHORIZED`, `ACCOUNT_SUSPENDED`, `VERIFICATION_REQUIRED`, `GAME_NOT_FOUND`, `NOT_GAME_PLAYER`, `GAME_STATE_STALE`, `GAME_BUSY`, `GAME_OVER`, `NOT_YOUR_TURN`, `NOT_THROW_PHASE`, `NOT_MOVE_PHASE`, `RESULT_NOT_PENDING`, `PIECE_CANNOT_MOVE`, `EMOTE_COOLDOWN`, `INTERNAL_ERROR`. 모르는 예외는 `INTERNAL_ERROR`로 알리고 로그에는 예외 종류만(메시지·본문을 로그에 찍지 않는다).
- 이모티콘 목록(코드): `GOOD_LUCK, NICE, WOW, OOPS, THANKS, SORRY, CHEER, GG`. 쿨다운 기본 2초(`ubnori.game.emote.cooldown`, 1ms 이상). Redis 키 `game:{gameId}:emote:{회원}`.
- 전송 허용 목록을 `/app/games/{소문자 UUID}/(throw|move|emote)` 세 모양으로 좁힌다. 그 밖의 `/app/**`는 지금처럼 ERROR 프레임으로 거절.
- 기존 테스트(672개)가 모두 통과한다. 포맷은 `./gradlew spotlessApply`. 커밋 메시지는 한국어, 끝에 `(#26)`, **attribution 줄 없음**. 검사와 커밋은 `if ./gradlew build; then git commit …; fi`처럼 묶는다.
- 웹소켓 통합 테스트는 #25와 같다: `@SpringBootTest(webEnvironment = RANDOM_PORT)` + `@AutoConfigureMockMvc` + `TestcontainersConfiguration`, `@Transactional` 없음, 회원은 `VerificationTestSupport.signupAndLoginWithoutConsent(mvc, 접두사)` 뒤 `JdbcTemplate`으로 ACTIVE로 바꾼다, 연결은 `RawStompClient`.

## Review Focus

1. **결과는 두 참가자에게 한 번씩, 오류는 요청자에게만**: 던지기·이동의 `ACTION`을 두 사람이 정확히 한 번씩 받고, 오류는 요청자에게만 가며 상대·제3자 연결에는 아무것도 안 간다. → Task 4
2. **못 하는 사람이 상태를 못 바꾼다**: 차례 아닌 사람, 비참가자, 연결 뒤 정지된 회원의 요청은 거절되고 `seq`가 그대로여서 이어서 올바른 요청이 처리된다. → Task 4
3. **같은 요청 두 번**(두 탭·연타): 같은 `seq`로 동시에 두 번 보내도 상태는 한 번만 바뀌고 `ACTION`은 한 번만 나간다. → Task 4
4. **이상한 본문에도 연결이 산다**: 빈 본문, `null`, 배열, 숫자 자리에 글자, 필드 빠짐, 모르는 결과·이모티콘, 말 번호 밖(−1, 4, 아주 큰 수), 깨진 JSON → 모두 오류 메시지(`INVALID_INPUT` 또는 `PIECE_CANNOT_MOVE`)이고 연결은 열려 있다. → Task 4
5. **이모티콘 오남용**: 쿨다운은 판·회원별이고, 비참가자 요청은 Redis 키를 만들지 않으며, 이모티콘은 `seq`를 올리지 않는다. 클라이언트가 보낸 값(이모티콘 코드, 말 번호)은 방송에 그대로 실리지 않고 목록·엔진을 거친다. → Task 3·4

## File Structure

| 파일 | 책임 |
| --- | --- |
| `global/security/AccountAccess.java` | 계정 상태만으로 ACTIVE 판정하는 `activeDenial(AccountStatus)` 추가 |
| `realtime/PlayerAccountCheck.java` (새) | 요청마다 DB에서 계정 상태를 읽어 ACTIVE가 아니면 거절 |
| `realtime/Emote.java`, `GameActionErrorCode.java` (새) | 이모티콘 목록, 규칙 위반·쿨다운 오류 코드 |
| `realtime/GameMessages.java` (새) | 방송·오류 메시지 모양과 `GameEvent` → 메시지 변환 |
| `realtime/EmoteCooldown.java`, `GameEmoteProperties.java` (새) | Redis 쿨다운, `ubnori.game.emote.*` 설정 |
| `realtime/GameEventController.java` (새) | 세 요청 처리, 방송, 오류 메시지 |
| `realtime/StompDestinationRules.java` | 전송 허용 목록을 세 모양으로 좁힘 |
| `src/test/.../game/state/GameSeeder*.java` (새, 테스트) | 끝나기 직전 같은 판을 미리 넣는 도우미 |
| `README.md` | "실시간 연결"에 대전 이벤트 절 |

## 준비

- [ ] 브랜치 `feat/game-events`(이미 만들어 둠). `./gradlew build` 통과, 테스트 개수 672 확인. 설계 문서와 이 계획을 커밋한다: `docs: 대전 이벤트 설계와 구현 계획 (#26)`

---

### Task 1: 계정 재확인

**Files:** Modify `global/security/AccountAccess.java` · Create `realtime/PlayerAccountCheck.java` · Test `global/security/AccountAccessTest.java`, `realtime/PlayerAccountCheckTest.java`(새, `@SpringBootTest`)

**Interfaces:** Produces: `public static Optional<ErrorCode> AccountAccess.activeDenial(AccountStatus status)` — SUSPENDED → `AuthErrorCode.ACCOUNT_SUSPENDED`, ACTIVE가 아닌 나머지 → `AuthErrorCode.VERIFICATION_REQUIRED`, ACTIVE → 비어 있음(기존 `Authentication` 판정과 같은 결과). `@Component class PlayerAccountCheck { void requireActive(long userId) }` — 회원이 없으면 `BusinessException(CommonErrorCode.UNAUTHORIZED)`, 아니면 위 판정이 거부하면 그 코드로 `BusinessException`. `UserRepository.findAuthInfoById`로 읽는다.

- [ ] **Step 1: 실패하는 테스트**: `AccountAccessTest`에 상태별 — ACTIVE 비어 있음, PENDING_VERIFICATION·UNDER_REVIEW·REJECTED `VERIFICATION_REQUIRED`, SUSPENDED `ACCOUNT_SUSPENDED`(`Authentication` 판정과 같은 결과임을 모든 상태에서 대조). `PlayerAccountCheckTest`: 가입한 회원을 `JdbcTemplate`으로 ACTIVE로 → 통과, 같은 회원을 SUSPENDED로 바꾸면 다음 호출이 `ACCOUNT_SUSPENDED`, 인증 전 상태는 `VERIFICATION_REQUIRED`, 없는 회원 번호는 `UNAUTHORIZED`.
- [ ] **Step 2:** `./gradlew test --tests '*AccountAccessTest' --tests '*PlayerAccountCheckTest'` → FAIL
- [ ] **Step 3:** `activeDenial(AccountStatus)`를 만들고 기존 private 판정과 로직을 하나로 합친다(복사 금지, 기존 거부 코드·순서 그대로). `PlayerAccountCheck` 구현.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 요청마다 계정 상태를 다시 확인하는 판정 추가 (#26)`

---

### Task 2: 메시지 모양, 이모티콘 목록, 오류 코드

**Files:** Create `realtime/Emote.java`, `realtime/GameActionErrorCode.java`, `realtime/GameMessages.java` · Test `realtime/GameMessagesTest.java`(새, 스프링 없이 `ObjectMapper`만), `realtime/GameActionErrorCodeTest.java`

**Interfaces:**
- Consumes: `GameEvent`(엔진), `GameSessionService.Applied(GameSession session, List<GameEvent> events)`, `GameRuleException.Reason`, `ApiResponse.ErrorBody(code, message, details)`, `ErrorCode`.
- Produces:
  - `enum Emote { GOOD_LUCK, NICE, WOW, OOPS, THANKS, SORRY, CHEER, GG }`
  - `enum GameActionErrorCode implements ErrorCode` — `GAME_OVER, NOT_YOUR_TURN, NOT_THROW_PHASE, NOT_MOVE_PHASE, RESULT_NOT_PENDING, PIECE_CANNOT_MOVE`(409), `EMOTE_COOLDOWN`(429), 각각 한국어 메시지, `code()`는 `name()`. `static GameActionErrorCode of(GameRuleException.Reason reason)`(모든 사유를 같은 이름으로 옮긴다).
  - `final class GameMessages` 안의 레코드: `ActionMessage(String type, String gameId, long seq, List<EventMessage> events)` + `static ActionMessage of(String gameId, GameSessionService.Applied applied)`(`seq`는 `applied.session().seq()`), `sealed interface EventMessage`와 여섯 구현 레코드 + `static EventMessage from(GameEvent event)`, `EmotedMessage(String type, String gameId, long seq, int seat, Emote emote)`, `ErrorMessage(String type, String gameId, String action, ApiResponse.ErrorBody error)` + `static ErrorMessage of(String gameId, String action, ErrorCode code)`. 각 레코드의 첫 필드가 `type`(고정 문자열)이고 JSON 필드 순서는 Global Constraints와 같다.

- [ ] **Step 1: 실패하는 테스트**: `GameMessagesTest` — 엔진 이벤트를 직접 만들어(`Moved`, `Captured`, `GradeUp`, `TurnChanged`, `GameOver`, `Thrown`) `ActionMessage.of`로 바꾼 뒤 **JSON 글자 그대로** 확인한다(여섯 이벤트 모두, `step.to`가 `null`인 경우 필드가 `"to":null`로 남는 것, `GRADE_UP`의 `grade`와 `graduated`가 엔진의 `grade()`·`graduated()` 값, 한 행동의 이벤트가 입력 순서대로 `events`에 담기는 것, `seq`가 `applied.session().seq()`). `EmotedMessage`·`ErrorMessage`도 글자 그대로. `GameActionErrorCodeTest` — `Reason`의 모든 값이 같은 이름의 코드로 옮겨지고 빠진 값이 없다(`Reason.values()`를 돌린다).
- [ ] **Step 2:** `./gradlew test --tests '*GameMessagesTest' --tests '*GameActionErrorCodeTest'` → FAIL
- [ ] **Step 3:** 구현. 이벤트 → 메시지는 `switch` 패턴 매칭으로(새 이벤트가 생기면 컴파일이 깨지게 `default`를 두지 않는다).
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 대전 방송·오류 메시지 모양과 이모티콘 목록 (#26)`

---

### Task 3: 이모티콘 쿨다운

**Files:** Create `realtime/GameEmoteProperties.java`, `realtime/EmoteCooldown.java` · Modify `realtime/WebSocketConfig.java`(`@EnableConfigurationProperties`에 `GameEmoteProperties` 추가) · Test `realtime/GameEmotePropertiesTest.java`, `realtime/EmoteCooldownTest.java`(Redis 통합, `GameLockTest` 방식)

**Interfaces:** Produces: `@ConfigurationProperties("ubnori.game.emote") record GameEmoteProperties(@DefaultValue("2s") Duration cooldown)`(1ms 미만이면 서버가 뜨지 않게 검증). `@Component class EmoteCooldown { boolean tryAcquire(String gameId, long userId) }` — `StringRedisTemplate.opsForValue().setIfAbsent("game:{" + gameId + "}:emote:" + userId, "1", cooldown)`이 참이면 `true`.

- [ ] **Step 1: 실패하는 테스트**: 같은 판·같은 회원의 두 번째 호출은 쿨다운 안에서 `false`, 쿨다운(테스트용 짧은 값)이 지나면 `true`. 다른 회원, 다른 판은 서로 영향이 없다. 설정: 기본값 2초, 0·음수·1ms 미만은 생성 예외.
- [ ] **Step 2:** `./gradlew test --tests '*EmoteCooldownTest' --tests '*GameEmotePropertiesTest'` → FAIL
- [ ] **Step 3:** 구현. 키는 `GameLock`처럼 `{gameId}` 해시 태그로 같은 판의 키가 한 노드에 놓이게 한다. 테스트가 만든 키만 정리한다.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` → 커밋 `feat: 이모티콘 쿨다운 (#26)`

---

### Task 4: 처리기와 허용 목록, 통합 테스트

**Files:** Create `realtime/GameEventController.java`, 테스트 도우미 `src/test/java/com/ubnori/game/state/GameSeeder.java`(public 함수형 인터페이스 `void seed(GameSession session)`)와 `GameSeederConfig.java`(`@TestConfiguration public`, `GameStateStore`를 받아 `store.create`로 넣는 빈 — `GameStateStore`가 패키지 전용이라 같은 패키지에 둔다), `realtime/ScriptedThrower.java`(테스트: `Thrower` 구현 + `@TestConfiguration`의 `@Primary` 빈, `script(YutResult… results)`로 다음 결과들을 정해 준다. 비면 `IllegalStateException`) · Modify `realtime/StompDestinationRules.java`, `StompDestinationIntegrationTest.java`(전송 허용 목록이 좁아진 만큼) · Test `realtime/GameEventIntegrationTest.java`(새)

**Interfaces:**
- Consumes: Task 1 `PlayerAccountCheck.requireActive(long)`, Task 2 메시지·`Emote`·`GameActionErrorCode.of`, Task 3 `EmoteCooldown.tryAcquire`, `GameSessionService.throwSticks(String gameId, long userId, long expectedSeq)` / `move(String gameId, long userId, long expectedSeq, YutResult result, int pieceId)` / `get(String gameId, long userId)`(`GameSession.seatOf(long)`로 자리), `SimpMessagingTemplate`, 스프링이 만든 `ObjectMapper`.
- Produces: `@Controller class GameEventController` — 세 `@MessageMapping("/games/{gameId}/throw|move|emote")`, 인자 `(@DestinationVariable String gameId, Principal principal, @Payload byte[] body)`(본문을 바이트로 받아 직접 읽는다: 스프링의 본문 변환 실패가 처리기 밖에서 로그로만 사라지지 않게). 모든 처리는 한 메서드 안에서 `try/catch`로 감싸 **어떤 예외도 밖으로 던지지 않고** `ErrorMessage`로 바꿔 `convertAndSendToUser(principal.getName(), "/queue/errors", …)` 한다. 예외 → 코드: `BusinessException` → 그 코드, `GameRuleException` → `GameActionErrorCode.of(reason)`, 본문 오류(파싱 실패·필드 없음·모르는 enum 값·`int` 범위를 넘는 숫자) → `INVALID_INPUT`(말 번호가 0~3 밖이면 형식은 맞으므로 엔진이 `PIECE_CANNOT_MOVE`로 가른다), 그 밖 → `INTERNAL_ERROR`. 허용 목록: `checkSend`는 `/app/games/{소문자 UUID}/(throw|move|emote)`만 통과.

- [ ] **Step 1: 실패하는 테스트**(`GameEventIntegrationTest`, `ScriptedThrower`와 `GameSeeder`를 끼워서. 회원 A·B·C를 ACTIVE로 만들고 `GameSessionService.create(List.of(A, B), 0)`으로 판을 만들어 A·B가 `/topic/games/{id}`와 `/user/queue/errors`를 구독한다. 구독이 자리 잡을 때까지의 대기는 #25 테스트의 `awaitMessage` 방식):
  - **흐름**: A가 `[DO]`로 던진다 → A·B 모두 `ACTION`(`seq`=1, `THROWN` 하나) 한 개씩만 받는다. A가 `{seq:1, result:DO, pieceId:0}`로 이동 → 둘 다 `ACTION`(`seq`=2, `MOVED`, `TURN_CHANGED{seat:1}`) 한 개씩, JSON 글자 그대로 확인한다.
  - **잡기**: 이어서 B가 `[DO]`로 던지고 말 0을 같은 칸으로 이동 → `MOVED`, `CAPTURED`가 한 메시지에 순서대로, `TURN_CHANGED`는 없다(추가 던지기).
  - **졸업**: `GameSeeder`로 자리 0의 말 3개가 이미 날고 네 번째가 한 번에 날 수 있는 판(`GameTest`의 방식으로 `Game`을 만든다)을 넣고, 던지기 → 이동으로 한 `ACTION`에 `MOVED`, `GRADE_UP{graduated:true}`, `GAME_OVER`가 순서대로 온다. 끝난 판에 던지면 `GAME_OVER` 오류.
  - **오류(요청자에게만, 연결 유지)**: 차례 아닌 B의 던지기 → B만 `NOT_YOUR_TURN`을 받고 A에는 아무것도 안 온다(`QUIET`만큼 기다려 확인). 이어서 올바른 요청이 처리된다. 같은 방식으로 `NOT_THROW_PHASE`(쌓인 결과가 있을 때 던지기), `NOT_MOVE_PHASE`(던지기 전에 이동), `RESULT_NOT_PENDING`, `PIECE_CANNOT_MOVE`, 오래된 `seq` → `GAME_STATE_STALE`, 없는 판 → `GAME_NOT_FOUND`, 제3자 C의 요청 → `NOT_GAME_PLAYER`(C만 받는다), 연결한 뒤 DB에서 A를 정지로 바꾸면 A의 다음 요청 → `ACCOUNT_SUSPENDED`이고 `seq`는 그대로.
  - **본문 이상**(Review Focus 4): 빈 본문, `null`, `[]`, `{"seq":"x"}`, 필드 빠짐(`seq` 없음 포함, 새 판에서 `seq` 없이 보내도 던져지지 않는다), `result:"WRONG"`, 깨진 JSON, 바이너리 본문, `pieceId` `2147483648`, `emote:"nope"` → 각각 `INVALID_INPUT`이고, `pieceId` −1·4는 `PIECE_CANNOT_MOVE`다. 어느 경우든 요청자 연결은 열려 있어 바로 올바른 요청이 된다. 서버 로그(`OutputCaptureExtension`)에 본문 내용이 없다.
  - **같은 요청 두 번**(Review Focus 3): 같은 `seq`의 던지기를 두 탭에서 연달아(가능하면 동시에) 보낸다 → `ACTION`은 한 번만, 다른 쪽은 `GAME_STATE_STALE` 또는 `GAME_BUSY`이고, 판의 `seq`는 1만 늘었다.
  - **이모티콘**: A가 `GG` → A·B 모두 `EMOTED`(`seat`=0, `seq`=현재 번호 그대로). 쿨다운 안의 두 번째는 A만 `EMOTE_COOLDOWN`(쿨다운은 테스트용 짧은 값으로 설정: `properties = "ubnori.game.emote.cooldown=700ms"`), 지나면 다시 된다. B의 이모티콘은 A의 쿨다운과 무관. 이모티콘 뒤에도 같은 `seq`로 던지기가 된다. C의 이모티콘은 `NOT_GAME_PLAYER`이고 Redis에 C의 쿨다운 키가 없다. 두 판의 쿨다운은 서로 영향이 없다.
  - **허용 목록**: `/app/games/{UUID}/throw|move|emote`는 통과하고, 대문자 UUID, 끝 슬래시, `/app/games/{id}/other`, `/app/games/{id}`, `/app/x`, `/app/games/../x`는 ERROR 프레임으로 거절된다. #25의 `StompDestinationIntegrationTest`는 이 변화에 맞게 고친다(`/app/anything`은 이제 거절되는 쪽으로).
- [ ] **Step 2:** `./gradlew test --tests '*GameEventIntegrationTest' --tests '*StompDestinationIntegrationTest'` → FAIL(처리기 없음, 허용 목록 그대로)
- [ ] **Step 3:** 처리기와 `checkSend` 구현. 이모티콘 순서: 본문 → `PlayerAccountCheck` → `games.get`(참가자 확인과 자리·현재 `seq`) → `EmoteCooldown` → 방송. 던지기·이동 순서: 본문 → `PlayerAccountCheck` → `GameSessionService` → 방송(잠금을 푼 뒤). 방송이 실패하면(예외) 경고 로그만 남기고 요청자에게 오류를 보내지 않는다(상태는 이미 저장됐다). 방송은 `template.convertAndSend("/topic/games/" + gameId, 메시지)`이고 JSON 글자가 약속과 같은지는 위 테스트가 지킨다(필요하면 `Content-Type: application/json`을 확실히 한다).
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` 통과 → 커밋 `feat: 대전 이벤트(던지기·이동·이모티콘) 처리 (#26)`

---

### Task 5: 규칙 깨 보기, 문서, 실제 서버 확인

**Files:** Modify `README.md`, `docs/superpowers/specs/2026-12-03-game-events-design.md`(구현 중 확인한 것을 8절로)

- [ ] **Step 1: 규칙을 일부러 깨 보기**(하나씩 깨고 `GameEventIntegrationTest`가 실패하는지 확인한 뒤 복원): ① 처리기가 `seq`를 `GameSessionService`에 넘기지 않고 현재 값을 쓴다 ② `PlayerAccountCheck` 호출을 뺀다 ③ 오류 메시지를 `convertAndSendToUser` 대신 `/topic/games/{id}`로 보낸다 ④ `EmoteCooldown`을 건너뛴다 ⑤ 이모티콘을 참가자 확인 전에 쿨다운부터 센다 ⑥ `checkSend`를 예전처럼 `/app/**` 전부 허용으로 되돌린다 ⑦ 본문에서 `seq`가 없을 때 0으로 읽게 한다. 실패한 테스트 개수를 적고, 안 깨지는 것이 있으면 테스트를 보강한다.
- [ ] **Step 2: 문서**: README "실시간 연결" 절에 대전 이벤트를 더한다 — 요청 주소·본문 표, 방송·오류 메시지 모양(예시 JSON), 오류 코드 표, 이모티콘 목록·쿨다운 설정, **클라이언트가 지킬 약속**(결과는 방송으로만 받는다 / `seq` 순서대로 적용하고 번호가 건너뛰면 멈춘다 / 오류가 와도 연결은 유지 / 이모티콘은 서버 목록의 코드만), 알아 둘 점(방송 실패 시 상태만 저장됨, 재동기화는 #27, 게임이 끝났을 때의 후속 처리(#30·#31)가 붙을 자리, 기존 "처리기는 #26이 더한다" 문구를 현재형으로). 설계 문서 8절에 구현 중 확인한 스프링 동작(처리기에서 던진 예외의 흐름 등)을 적는다.
- [ ] **Step 3: 전체 확인**: `./gradlew spotlessCheck test`가 통과하고 테스트 개수를 적는다(672에서 늘어난 만큼).
- [ ] **Step 4: 실제 서버 확인**: `docker compose up -d --wait`와 `./gradlew bootRun`(local 프로파일, 출처 `http://localhost:5173`)을 띄우고 프런트 서버(5173)의 브라우저 탭에서 라이브러리 없이 `WebSocket`으로 STOMP 프레임을 직접 보내 확인한다: 회원 둘(확인용으로 만들고 ACTIVE로) 연결·구독 → 던지기·이동의 `ACTION`을 둘 다 받는다, 차례 아닌 쪽의 오류가 그쪽에만 간다, 이모티콘과 쿨다운, 깨진 본문 뒤에도 연결 유지. 판은 `GameSessionService`를 부를 방법이 없으므로(매칭은 #28) **확인용으로 Redis에 판을 직접 넣을 수단**(테스트 프로파일 한정 임시 코드나 `redis-cli`로 상태 JSON)을 쓰고, 쓴 수단·판·회원·로그인 토큰·`game:*` 키를 모두 지운다(만들지 않은 키는 건드리지 않는다). 확인하지 못한 것은 PR에 그대로 적는다.
- [ ] **Step 5:** 서버를 끄고 `./gradlew build` 통과 → 커밋 `docs: 대전 이벤트 문서화 (#26)`
