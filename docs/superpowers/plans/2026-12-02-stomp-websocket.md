# 실시간 연결(STOMP WebSocket)과 JWT 인증 구현 계획 (#25)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 브라우저가 `/ws`(순정 웹소켓)로 STOMP 연결을 열고, CONNECT 때 로그인 토큰으로 회원을 확인해 ACTIVE 회원만 들어오게 하며, 구독·전송은 허용 목록으로만 열어 둔다.

**Architecture:** 새 패키지 `com.ubnori.realtime`. STOMP 메시지가 들어오는 채널(`clientInboundChannel`)에 확인기(`ChannelInterceptor`) 하나를 건다. 확인기는 CONNECT에서 기존 `JwtDecoder`·`AccountAuthenticationConverter`와 ACTIVE 판정(`AccountAccess`에서 뽑아낸 함수)을 재사용하고, 그 밖의 프레임은 주소 허용 목록(`/user/queue/**`, 판 참가자의 `/topic/games/{id}`, `/app/**` 전송)만 통과시킨다. 중계는 서버 한 대의 기본 중계기다.

**Tech Stack:** Spring Boot 4(Spring 7), Spring Security, `spring-boot-starter-websocket`(이미 있음), JUnit 5, `WebSocketStompClient`, Testcontainers(MySQL·Redis)

**Spec:** `docs/superpowers/specs/2026-12-02-stomp-websocket-design.md`

## Global Constraints

- 새 의존성을 더하지 않는다. 토큰 검증과 회원 상태 판정은 HTTP API와 **같은 코드**를 쓴다(복사 금지). 역할·계정 상태는 토큰이 아니라 DB에서 읽는다.
- 에러 프레임: `ERROR`의 `message` 헤더 = 에러 코드 문자열(`UNAUTHORIZED`, `ACCOUNT_SUSPENDED`, `VERIFICATION_REQUIRED`, `FORBIDDEN`, `GAME_NOT_FOUND`, `NOT_GAME_PLAYER` …), 본문 = `ApiResponse.fail(코드)` JSON(UTF-8). **토큰 값은 오류 메시지·로그·프레임 어디에도 남기지 않는다.**
- 인증 실패와 CONNECT 없이 온 프레임은 연결을 닫는다. 규칙에 어긋난 구독·전송은 가능하면 닫지 않는다(스프링 기본 동작이 닫으면 따르고 README에 적는다).
- 기본값: 연결 뒤 첫 메시지 제한 10초, 메시지 크기 64KB, 하트비트 10초. 설정은 `ubnori.websocket.*`(검증 포함, 잘못된 값은 서버가 뜨지 않게).
- 접속 허용 출처 = `ubnori.cors.allowed-origins`. 없는 출처는 거절.
- 기존 테스트(600개 이상)가 모두 통과한다. 코드 포맷은 `./gradlew spotlessApply`. 커밋 메시지는 한국어, 끝에 `(#25)`, attribution 줄 없음. 검사와 커밋은 `if ./gradlew build; then git commit …; fi`처럼 묶는다.
- 웹소켓 통합 테스트는 `@SpringBootTest(webEnvironment = RANDOM_PORT)` + `TestcontainersConfiguration`. 실제 서버 스레드는 테스트 트랜잭션을 못 보므로 `@Transactional`을 쓰지 않고, 회원은 `VerificationTestSupport.signupAndLoginWithoutConsent(mvc, 접두사)`(`@AutoConfigureMockMvc`)로 만든 뒤 `JdbcTemplate`으로 역할·상태를 바꾼다(`AccessControlIntegrationTest` 방식, 이메일은 시퀀스로 겹치지 않게).

## Review Focus

1. **토큰이 어디에도 남지 않는다**: 실패한 CONNECT의 ERROR 프레임·서버 로그(`OutputCaptureExtension`)에 토큰 문자열이 없다. → Task 2
2. **연결이 자원을 잡거나 사용자를 바꾸지 못한다**: CONNECT 없이 가만히 있는 연결은 제한 시간에 끊긴다. 인증된 연결이 두 번째 CONNECT(다른 사람의 토큰)로 사용자를 바꾸려 하면 거절·종료된다. 클라이언트가 보낸 임의 헤더(`user-name`, `login`, `simpUser`, 또 `Authorization`)로 사용자가 바뀌지 않는다. → Task 2
3. **남의 판을 못 본다**: 비참가자·없는 판·`/topic/games/` 빈 번호·`/topic/games/{id}/x`·`/topic/games/*`·`..`·`//`·UUID 아닌 번호·대소문자만 다른 주소가 거절된다. → Task 3
4. **클라이언트가 방송하지 못한다**: `/topic/**`, `/queue/**`, `/user/{다른 회원}/queue/**`, `/app` 밖으로의 SEND가 거절되고 구독자에게 도착하지 않는다. → Task 3
5. **개인 길이 새지 않는다**: 서버가 회원 A에게 `/user/queue/...`로 보낸 메시지는 A의 모든 연결(탭 두 개)에만 오고 B에게는 가지 않는다. 직접 `/user/<A의 번호>/queue/...`를 구독해도 못 받는다. → Task 3

## File Structure

| 파일 | 책임 |
| --- | --- |
| `global/security/AccountAccess.java` | ACTIVE 판정을 함수로 뽑아 HTTP 규칙과 웹소켓이 같이 쓴다 |
| `global/security/AccountAuthenticationConverter.java`, `global/config/SecurityConfig.java` | 변환기를 스프링 빈으로, `/ws` 접속(GET)만 로그인 없이 통과 |
| `realtime/WebSocketProperties.java` (새) | `ubnori.websocket.*` 설정 |
| `realtime/WebSocketConfig.java` (새) | `/ws`, 허용 출처, 중계기, 하트비트, 첫 메시지 제한·크기 한도, 확인기 등록 |
| `realtime/StompAuthInterceptor.java`, `StompErrorHandler.java` (새) | CONNECT 인증, 프레임별 규칙 적용, ERROR 프레임 만들기 |
| `realtime/StompDestinationRules.java` (새) | 구독·전송 주소 허용 목록 |
| `src/test/.../realtime/*` (새) | 통합 테스트와 STOMP 테스트 도우미 |
| `README.md` | "실시간(STOMP)" 절, 패키지 구조에 `realtime` |

## 준비

- [ ] `git checkout main && git pull && git checkout -b feat/stomp-websocket`(이미 만들었으면 건너뜀)
- [ ] `./gradlew build` 통과, 테스트 개수를 적는다. 이 계획과 설계 문서를 커밋한다: `docs: STOMP WebSocket 설계와 구현 계획 (#25)`

---

### Task 1: 계정 판정 공유 준비

**Files:** Modify `global/security/AccountAccess.java`, `AccountAuthenticationConverter.java`, `global/config/SecurityConfig.java` · Test `src/test/java/com/ubnori/global/security/AccountAccessTest.java`(새)

**Interfaces:** Produces: `public static Optional<ErrorCode> AccountAccess.activeDenial(Authentication auth)` — 로그인 안 함(null·익명·인증 안 됨) → `CommonErrorCode.UNAUTHORIZED`, 정지 → `AuthErrorCode.ACCOUNT_SUSPENDED`(다른 모든 규칙보다 먼저), ACTIVE 아님 → `AuthErrorCode.VERIFICATION_REQUIRED`, 그 밖에는 비어 있음. `AccountAuthenticationConverter`는 `@Component`(생성자 주입)로 두고 `SecurityConfig`가 주입받아 쓴다.

- [ ] **Step 1: 실패하는 테스트**: 권한 문자열(`AccountAuthorities`)로 만든 `Authentication`으로 — `[ROLE_USER, STATUS_ACTIVE]`는 비어 있다, `[ROLE_ADMIN, STATUS_ACTIVE]`도 비어 있다, `[ROLE_USER, STATUS_UNDER_REVIEW]`·`PENDING_VERIFICATION`·`REJECTED`는 `VERIFICATION_REQUIRED`, `[ROLE_USER, STATUS_SUSPENDED]`는 `ACCOUNT_SUSPENDED`, null과 익명은 `UNAUTHORIZED`.
- [ ] **Step 2:** `./gradlew test --tests '*AccountAccessTest'` → FAIL(함수 없음)
- [ ] **Step 3:** `activeDenial`을 만들고 `AccountAccess.authorize`의 ACTIVE 분기가 그것을 쓰게 한다(기존 동작·거부 코드 그대로). 변환기를 빈으로 바꾼다.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` 통과(기존 접근 제어 테스트가 그대로 통과해야 한다) → 커밋 `refactor: ACTIVE 판정을 웹소켓과 공유할 수 있게 뽑음 (#25)`

---

### Task 2: 연결 틀과 CONNECT 인증

**Files:** Create `realtime/{WebSocketProperties,WebSocketConfig,StompAuthInterceptor,StompErrorHandler}.java`, `src/main/resources/application.yml`(기본값 주석) · Modify `SecurityConfig.java` · Test `src/test/java/com/ubnori/realtime/{StompTestSupport,StompConnectIntegrationTest}.java`

**Interfaces:** Consumes: Task 1의 `AccountAccess.activeDenial`, `AccountAuthenticationConverter` 빈, `JwtDecoder`, `CorsProperties`. Produces: 엔드포인트 `/ws`; 연결 사용자(`Principal`)의 이름 = 회원 번호 문자열; 위의 ERROR 프레임 약속; 이 작업이 끝난 상태에서 CONNECT 이후의 SUBSCRIBE·SEND는 **모두 `FORBIDDEN`으로 거절**(Task 3이 허용 목록을 더한다). `StompTestSupport`: 토큰을 실어 연결하고 CONNECTED/ERROR/종료를 기다려 주는 도우미.

- [ ] **Step 1: 실패하는 테스트**(`StompConnectIntegrationTest`):
  - ACTIVE 일반 회원·ACTIVE 관리자의 유효한 토큰으로 CONNECT → CONNECTED, 연결의 사용자 이름이 그 회원 번호. CONNECTED 프레임의 `heart-beat` 헤더가 `10000,10000`이다.
  - 토큰 없음, 서명이 틀린 토큰, 만료 토큰 → ERROR(`UNAUTHORIZED`) 뒤 연결 종료. 정지 회원 → `ACCOUNT_SUSPENDED`, 학적 인증 전·심사 중·반려 회원 → `VERIFICATION_REQUIRED`(각각 종료).
  - 허용 목록에 없는 출처(`Origin: http://evil.example`)의 핸드셰이크는 403. 허용된 출처는 성공.
  - CONNECT 없이 SUBSCRIBE 또는 SEND를 보내면 ERROR(`UNAUTHORIZED`)와 종료.
  - CONNECT를 안 보내고 가만히 있으면 제한 시간(테스트에서는 `ubnori.websocket.first-message-timeout=1s`) 안에 서버가 끊는다.
  - (Review Focus 2) 인증된 연결이 다른 회원의 토큰으로 두 번째 CONNECT를 보내면 거절·종료되고 사용자 이름이 바뀌지 않는다. CONNECT에 `user-name`·`login`·`simpUser`·`Authorization`을 이상하게 실은 헤더를 더해도 사용자 이름은 토큰의 회원 번호다.
  - (Review Focus 1) 실패한 CONNECT의 ERROR 프레임 본문·헤더와 서버 로그에 토큰 문자열이 없다.
  - 설정 검증: `ubnori.websocket.message-size-limit=0` 같은 잘못된 값이면 서버가 뜨지 않는다(`WebSocketPropertiesTest` 단위 테스트).
- [ ] **Step 2:** `./gradlew test --tests '*realtime*'` → FAIL(`/ws` 없음)
- [ ] **Step 3:** `WebSocketProperties`(`firstMessageTimeout` 10s, `messageSizeLimit` 64KB, `heartbeat` 10s; 0 이하·너무 큰 값 거부). `WebSocketConfig`: `/ws`에 순정 웹소켓(SockJS 없음)과 허용 출처, 중계기(`/topic`·`/queue`), 앱 접두사 `/app`, 사용자 접두사 `/user`, 하트비트(전용 스케줄러), 첫 메시지 제한·메시지 크기 한도, 확인기를 클라이언트 인바운드 채널에 등록. `SecurityConfig`: `GET /ws`(와 그 아래)만 `permitAll`이고 그 밖은 그대로(토큰 해석기가 `/ws`에서 헤더를 읽지 않게 공개 경로에 포함). `StompAuthInterceptor`: CONNECT는 `Authorization: Bearer`를 `JwtDecoder`로 검증 → 변환기로 권한 → `activeDenial`이 비어 있지 않으면 `BusinessException`처럼 코드를 담아 거절 → 성공하면 사용자를 `Principal`(이름 = `sub`)로 설정. 이미 사용자가 있는 연결의 CONNECT는 거절. 사용자가 없는 연결의 다른 프레임은 `UNAUTHORIZED`, 있는 연결의 다른 프레임은 `FORBIDDEN`(UNSUBSCRIBE·DISCONNECT·하트비트는 통과). `StompErrorHandler`: 위 ERROR 프레임을 만들고, 인증 실패는 연결을 닫는다. 로그에는 토큰을 남기지 않는다.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` 통과 → 커밋 `feat: STOMP WebSocket 연결과 JWT 인증 (#25)`

---

### Task 3: 구독·전송 허용 목록과 개인 메시지 길

**Files:** Create `realtime/StompDestinationRules.java` · Modify `StompAuthInterceptor.java` · Test `src/test/java/com/ubnori/realtime/StompDestinationIntegrationTest.java`

**Interfaces:** Consumes: Task 2의 확인기, `GameSessionService.get(String gameId, long userId)`(없는 판 `GAME_NOT_FOUND`, 참가자 아님 `NOT_GAME_PLAYER`을 `BusinessException`으로 던진다), `GameSessionService.create(List<Long> playerIds, int firstSeat)`(테스트에서 판 만들기), `SimpMessagingTemplate`(테스트에서 서버가 개인 메시지 보내기). Produces: 허용 목록 — SUBSCRIBE `/user/queue/*`(본인 연결), SUBSCRIBE `/topic/games/{UUID}`(참가자만), SEND `/app/**`(인증된 연결). 그 밖의 SUBSCRIBE·SEND는 `FORBIDDEN`(판 규칙은 `GAME_NOT_FOUND`·`NOT_GAME_PLAYER`).

- [ ] **Step 1: 실패하는 테스트**:
  - 판 참가자 두 명은 `/topic/games/{id}`를 구독할 수 있고, 제3의 회원은 `NOT_GAME_PLAYER`, 없는 판은 `GAME_NOT_FOUND`로 거절된다.
  - (Review Focus 3) 거절 표: `/topic/games/`, `/topic/games/{id}/x`, `/topic/games/*`, `/topic/games/..`, `/topic//games/{id}`, `/topic/games/{UUID 아닌 번호}`, `/TOPIC/games/{id}`, `/topic/other`, `/queue/errors`, 빈 주소 — 모두 거절(`FORBIDDEN`)이다.
  - (Review Focus 4) 클라이언트가 `/topic/games/{id}`, `/topic/anything`, `/queue/errors`, `/user/{다른 회원 번호}/queue/errors`, `/app` 밖 주소로 SEND하면 거절되고, 그 판을 구독 중인 다른 연결에 아무것도 도착하지 않는다. `/app/anything`으로의 SEND는 인증된 연결에서 거절되지 않는다(처리기가 아직 없어 무시된다).
  - (Review Focus 5) 회원 A가 연결 둘(탭 두 개), 회원 B가 연결 하나로 `/user/queue/errors`를 구독한 뒤 서버가 `convertAndSendToUser(A의 번호, "/queue/errors", 내용)`를 보내면 A의 두 연결에만 오고 B에는 오지 않는다. B가 `/user/<A의 번호>/queue/errors`를 구독하려 하면 거절되고 받지 못한다.
  - 거절된 뒤에도 같은 연결에서 올바른 구독이 되는지(연결이 닫혔다면 닫힌다고 README에 적는다)를 확인하고, 그 결과를 테스트가 그대로 지킨다.
- [ ] **Step 2:** `./gradlew test --tests '*StompDestinationIntegrationTest'` → FAIL(모두 `FORBIDDEN`)
- [ ] **Step 3:** `StompDestinationRules`는 주소를 정확히 해석한다: 접두사·구간을 문자열 비교로 가르고(대소문자 구분), `//`·`..`·`*`·공백·제어 문자가 든 주소는 거절, 번호는 UUID 형식(36자, 16진수와 `-`)만 인정한다. 판 구독은 인증된 사용자의 회원 번호로 `GameSessionService.get`을 부른다. 확인기가 SUBSCRIBE·SEND에서 이 규칙을 쓴다.
- [ ] **Step 4:** `./gradlew spotlessApply && ./gradlew build` 통과 → 커밋 `feat: STOMP 구독·전송 허용 목록과 개인 메시지 길 (#25)`

---

### Task 4: 문서와 실제 서버 확인

**Files:** Modify `README.md`, `docs/superpowers/specs/2026-12-02-stomp-websocket-design.md`(상태를 "구현됨"으로)

- [ ] **Step 1: 문서**: README에 "실시간(STOMP)" 절 — 접속 주소(`wss://…/ws`), STOMP CONNECT의 `Authorization: Bearer`, 연결마다 새 토큰을 쓸 것(토큰은 30분, 도중 만료로는 끊지 않음), ERROR 프레임 형식과 에러 코드 표, 허용 주소 표, 한 계정 여러 연결 허용, 설정(`ubnori.websocket.*`), Spring 7의 실제 동작으로 확인한 두 가지(연결 이후 Principal 유지, 거절 뒤 연결 유지 여부). 패키지 구조에 `realtime`을 더한다.
- [ ] **Step 2: 전체 확인**: `./gradlew spotlessCheck test`가 통과하고 테스트 개수를 적는다(시작 기준에서 늘어난 만큼).
- [ ] **Step 3: 실제 서버 확인**: Docker 컨테이너(`docker compose up -d --wait`)와 `./gradlew bootRun`(local 프로파일, 출처 `http://localhost:5173`)으로 띄우고, 프런트 개발·미리보기 서버(5173)의 브라우저 탭에서 **STOMP 프레임을 직접 쓰는 스크립트**(라이브러리 없이 `WebSocket`)로 확인한다: ACTIVE 회원의 유효 토큰으로 CONNECTED, 토큰 없음 ERROR, 남의 판 구독 거절, 허용 안 된 출처(다른 포트의 탭)의 접속 거절. 확인용 회원·판 데이터는 지운다. Redis의 판 키(`game:*`)는 만든 것만 지운다.
- [ ] **Step 4:** 서버를 끄고 `./gradlew build` 통과 → 커밋 `docs: 실시간(STOMP) 문서화 (#25)`
