# 회원 탈퇴 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 회원이 비밀번호를 다시 입력해 탈퇴하면 개인정보를 그 자리에서 익명화·파기하고, 탈퇴한 계정은 어떤 토큰으로도 들어오지 못하게 한다.

**Architecture:** 회원 행은 지우지 않고 `User.withdraw()`로 익명화한 뒤 `AccountStatus.WITHDRAWN`으로 둔다. 탈퇴 서비스는 `auth` 패키지에서 회원 행을 잠그고 한 트랜잭션으로 처리하며, 커밋 뒤 대기열·방 정리(`match`)와 증명서 파기(`verification`)는 이벤트 리스너가 맡는다(정지 때와 같은 방식).

**Tech Stack:** Java 21, Spring Boot, JPA, MySQL, Redis, S3Mock, JUnit + Mockito + Testcontainers, spotless(AOSP).

**Spec:** `docs/superpowers/specs/2026-12-18-withdrawal-design.md`

## Global Constraints

- 오류는 `BusinessException(ErrorCode)`, 응답은 `ApiResponse`. 새 오류 코드는 `AuthErrorCode`에 둔다.
- 회원 상태를 바꿀 때는 `UserRepository.findByIdForUpdate`로 잠그고, 잠그기 전에 그 `User`를 읽지 않는다.
- DB 시각은 `Times.now()`.
- 탈퇴한 회원의 값(스펙 그대로): `email` = `withdrawn:{id}`, `nickname` = `탈퇴한 회원 {id}`, `password_hash`·`university`·`academic_status`·`status_before_suspension` = null, 상태 `WITHDRAWN`. `role`·`mmr`·`ratedGames`는 그대로.
- 테스트 메서드 이름은 한국어(숫자로 시작하지 않는다). 커밋 메시지는 한국어, `(#74)`로 끝내고 `Co-Authored-By` 줄을 넣지 않는다.
- 커밋 전에 `./gradlew spotlessApply`. 새 마이그레이션은 없다(상태 열은 문자열).

## Review Focus

1. 탈퇴 직후 이미 받은 접근 토큰이나 다른 기기의 재발급 토큰으로 다시 들어온다. 기대: 접근 토큰은 401 `UNAUTHORIZED`, 재발급은 `INVALID_REFRESH_TOKEN`. → Task 2
2. 탈퇴 요청을 동시에 두 번 보내 500이거나 둘 다 성공한다. 기대: 하나만 처리되고 나머지는 401. → Task 3
3. 탈퇴한 회원의 이메일·닉네임이 새 가입과 겹쳐 유일 제약 오류가 난다. 기대: 가입 형식을 통과하지 못하는 값이라 겹치지 않는다. → Task 1
4. 증명서 S3 삭제가 실패하면 탈퇴가 실패하거나 파일이 영영 남는다. 기대: 탈퇴는 성공하고 파일은 `purge_at`이 지금으로 당겨져 다음 배치가 지운다. → Task 4
5. 심사 대기 신청이 남아 관리자 목록에 탈퇴자가 보이고 승인하면 실패한다. 기대: `REJECTED`로 닫혀 대기 목록에서 빠진다. → Task 3

---

### Task 1: 도메인 (익명화와 증명서 잊기)

**Files:**
- Modify: `src/main/java/com/ubnori/user/AccountStatus.java`, `src/main/java/com/ubnori/user/User.java`, `src/main/java/com/ubnori/verification/VerificationDocument.java`
- Test: `src/test/java/com/ubnori/user/UserWithdrawTest.java`, `src/test/java/com/ubnori/verification/VerificationDocumentForgetTest.java`

**Interfaces:**
- Produces:
  ```java
  // AccountStatus: 마지막 값으로 WITHDRAWN 추가
  // User
  void withdraw();   // 이미 WITHDRAWN이면 IllegalStateException. id가 없으면 IllegalStateException
  // VerificationDocument
  void forget(LocalDateTime now); // sha256 = null. purgedAt이 null이면 purgeAt = now (이미 지운 문서의 purgeAt·purgedAt은 그대로)
  ```

- [ ] **Step 1: 실패하는 테스트를 쓴다.** `UserWithdrawTest`(순수 단위, id는 `ReflectionTestUtils.setField(user, "id", 5L)`로 둔다)
  - `탈퇴하면_개인정보가_지워지고_상태가_WITHDRAWN이_된다`: 학교·학적 상태·정지 전 상태·비밀번호 해시가 있는 회원이 `withdraw()` 뒤 `email == "withdrawn:5"`, `nickname == "탈퇴한 회원 5"`, `passwordHash`·`university`·`academicStatus`·`statusBeforeSuspension` null, `accountStatus == WITHDRAWN`, `role`·`mmr`·`ratedGames` 그대로.
  - `탈퇴한_이메일과_닉네임은_가입_형식을_통과하지_못한다`: 위 결과 이메일이 `SignupRequest`의 `@Email` 검사(`Validation.buildDefaultValidatorFactory().getValidator()`로 이메일 필드만)에 위반으로 나오고, 닉네임이 `^[가-힣a-zA-Z0-9_]{2,12}$`에 맞지 않는다.
  - `이미_탈퇴한_회원은_다시_탈퇴할_수_없다`: `IllegalStateException`.
  - `VerificationDocumentForgetTest`: `파기_전_문서는_해시를_지우고_파기_시각을_지금으로_당긴다`, `이미_파기한_문서는_해시만_지우고_파기_시각은_그대로_둔다`.
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --tests '*UserWithdrawTest' --tests '*VerificationDocumentForgetTest'` → 컴파일 실패(`withdraw`·`forget`·`WITHDRAWN` 없음).
- [ ] **Step 3: 구현한다.** `User.withdraw()`가 위 값 표대로 바꾸고, 정지 상태여도 그대로 `WITHDRAWN`이 된다. `VerificationDocument.forget`은 시그니처대로.
- [ ] **Step 4: 통과를 확인한다.** 같은 명령 → PASS.
- [ ] **Step 5: 커밋.** `git add -A && git commit -m "feat: 회원 탈퇴 익명화와 증명서 잊기 도메인 (#74)"`

### Task 2: 탈퇴한 계정 막기

**Files:**
- Modify: `src/main/java/com/ubnori/global/security/AccountAuthenticationConverter.java`, `src/main/java/com/ubnori/auth/AuthService.java`
- Test: `src/test/java/com/ubnori/global/security/AccountAuthenticationConverterTest.java`, `src/test/java/com/ubnori/auth/AuthServiceTest.java` (둘 다 기존 파일에 추가)

**Interfaces:**
- Consumes: `AccountStatus.WITHDRAWN` (Task 1)

- [ ] **Step 1: 실패하는 테스트를 추가한다.**
  - 변환기: `탈퇴한_회원의_토큰은_없는_회원처럼_거부한다` — `findAuthInfoById(7L)`이 `Info(Role.USER, WITHDRAWN)`을 돌려주면 `convert(jwt("7","USER"))`가 `InvalidBearerTokenException`(기존 `없는_회원의_토큰은_거부한다`와 같은 모양).
  - `AuthServiceTest`: `탈퇴한_계정은_재발급할_수_없다` — 기존 `정지된_계정은_재발급할_수_없다`를 본뜨되 상태 `WITHDRAWN`, 기대 `AuthErrorCode.INVALID_REFRESH_TOKEN`, 새 토큰을 발급하지 않는다.
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --tests '*AccountAuthenticationConverterTest' --tests '*AuthServiceTest'` → 두 새 테스트만 FAIL.
- [ ] **Step 3: 구현한다.** 변환기는 `WITHDRAWN`이면 존재하지 않는 회원과 같은 `invalidToken(...)`을 던진다(HTTP·웹소켓이 같은 변환기를 쓴다). `AuthService.refresh`는 `WITHDRAWN`이면 `INVALID_REFRESH_TOKEN`.
- [ ] **Step 4: 통과를 확인한다.** 같은 명령 → PASS.
- [ ] **Step 5: 커밋.** `git add -A && git commit -m "feat: 탈퇴한 계정의 접근·재발급 막기 (#74)"`

### Task 3: 탈퇴 API

**Files:**
- Create: `src/main/java/com/ubnori/auth/WithdrawalService.java`, `src/main/java/com/ubnori/auth/dto/WithdrawRequest.java`, `src/main/java/com/ubnori/user/UserWithdrawnEvent.java`
- Modify: `src/main/java/com/ubnori/auth/AuthController.java`, `src/main/java/com/ubnori/auth/AuthErrorCode.java`, `src/main/java/com/ubnori/global/config/SecurityConfig.java`, `src/main/java/com/ubnori/verification/VerificationRequestRepository.java`, `src/main/java/com/ubnori/verification/VerificationDocumentRepository.java`
- Test: `src/test/java/com/ubnori/auth/WithdrawalApiTest.java`, `src/test/java/com/ubnori/auth/WithdrawalConcurrencyTest.java`

**Interfaces:**
- Consumes: `User.withdraw()`, `VerificationDocument.forget(LocalDateTime)` (Task 1)
- Produces:
  ```java
  record WithdrawRequest(@NotBlank @Size(max = 64) String password)   // toString은 비밀번호를 가린다(LoginRequest처럼)
  record UserWithdrawnEvent(long userId)                              // user 패키지
  // AuthErrorCode 추가: WITHDRAW_PASSWORD_MISMATCH(400), WITHDRAW_ADMIN_NOT_ALLOWED(409), WITHDRAW_GAME_IN_PROGRESS(409)
  // WithdrawalService (auth 패키지)
  @Transactional void withdraw(long userId, String password)
  // VerificationRequestRepository
  Optional<VerificationRequest> findByUserIdAndStatus(Long userId, VerificationStatus status)
  // VerificationDocumentRepository
  List<VerificationDocument> findByVerificationRequestUserId(Long userId)
  // AuthController: POST /api/auth/withdraw {password} → 200 ApiResponse.ok(), 쿠키의 Refresh 토큰을 폐기하고 쿠키를 지운다
  ```

- [ ] **Step 1: 실패하는 테스트를 쓴다.** `WithdrawalApiTest`(`@SpringBootTest` + `@AutoConfigureMockMvc`, 트랜잭션 없이 돌리고 만든 회원은 `@AfterEach`에서 `SuspensionCleanupIntegrationTest`처럼 직접 지운다. 회원은 `VerificationTestSupport.signupAndLogin`, 비밀번호는 `password1`). 진행 중인 판은 `@MockitoSpyBean ActiveGames`로 `doReturn(Optional.of("g1")).when(activeGames).find(id)`.
  - `비밀번호를_다시_입력하면_탈퇴하고_개인정보가_지워진다`: 200, DB의 `email`·`nickname`·`password_hash`·`account_status`가 Global Constraints 값, 응답에 `refresh_token` 쿠키 삭제(`Max-Age=0`).
  - `탈퇴하면_받아둔_접근_토큰과_재발급_토큰이_더_이상_통하지_않는다`: 같은 접근 토큰으로 `GET /api/consents/me` → 401 `UNAUTHORIZED`, 탈퇴 전에 받아 둔 쿠키로 `POST /api/auth/refresh` → `INVALID_REFRESH_TOKEN`, 옛 이메일·비밀번호 로그인 → `INVALID_CREDENTIALS`. (로그인 응답의 `Set-Cookie`에서 `refresh_token` 값을 꺼낸다.)
  - `탈퇴한_이메일로_다시_가입할_수_있다`: 같은 이메일·다른 닉네임으로 가입 201.
  - `비밀번호가_틀리면_400이고_아무것도_바뀌지_않는다`: `WITHDRAW_PASSWORD_MISMATCH`, 상태 그대로.
  - `비밀번호를_비우면_400이다`.
  - `관리자는_탈퇴할_수_없다`: `role='ADMIN'`, `ACTIVE`로 바꾸고 `enrollMfa` 없이 일반 토큰으로 호출해도 `WITHDRAW_ADMIN_NOT_ALLOWED`(409)이고 상태 그대로.
  - `진행_중인_판이_있으면_탈퇴할_수_없다`: `WITHDRAW_GAME_IN_PROGRESS`(409).
  - `학적_인증_전이거나_정지_전_상태_회원도_탈퇴할_수_있다`: 가입 직후(`PENDING_VERIFICATION`) 회원 200. 정지된 회원은 접근 규칙이 먼저 막아 403 `ACCOUNT_SUSPENDED`이고 상태 그대로.
  - `심사_대기_신청은_탈퇴하면_반려로_닫힌다`: `UNDER_REVIEW` 회원과 `SUBMITTED` 신청(학교·`ENROLLED`, 증명서 행 하나 포함)을 직접 넣고 탈퇴 → 신청 `status='REJECTED'`, `reject_reason_code='OTHER'`, `reject_reason_memo='회원 탈퇴'`, `reviewed_by` null, 증명서 행의 `sha256` null·`purge_at`이 채워짐. `GET /api/admin/verifications?status=SUBMITTED`(관리자 토큰)에 그 신청이 없다.
  - `WithdrawalConcurrencyTest`: `비밀번호가_맞는_탈퇴_요청을_동시에_두_번_보내면_하나만_성공한다` — 스레드 2개로 같은 토큰 호출, 상태 코드 집합이 `{200, 401}`이고 상태는 `WITHDRAWN`.
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --tests '*WithdrawalApiTest' --tests '*WithdrawalConcurrencyTest'` → 404/컴파일 실패.
- [ ] **Step 3: 구현한다.**
  - `WithdrawalService.withdraw`: `findByIdForUpdate`로 잠근 뒤 → `WITHDRAWN`이면 `BusinessException(CommonErrorCode.UNAUTHORIZED)` → 비밀번호 검사(72바이트 초과·해시 없음·불일치는 모두 `WITHDRAW_PASSWORD_MISMATCH`; `PasswordEncoder.matches`) → `ADMIN`이면 `WITHDRAW_ADMIN_NOT_ALLOWED` → `ActiveGames.find(id)`가 있으면 `WITHDRAW_GAME_IN_PROGRESS` → 심사 대기 신청이 있으면 `reject(null, RejectReason.OTHER, "회원 탈퇴", now)` → 그 회원의 모든 증명서에 `forget(now)` → `user.withdraw()` → `UserWithdrawnEvent` 발행.
  - 컨트롤러는 `refreshTokenStore.revoke`(쿠키 값)와 쿠키 삭제를 `logout`처럼. `SecurityConfig`는 `/api/auth/withdraw`를 로그인한 회원 규칙(`signedIn`) 경로에 넣는다(기존 `ONBOARDING_PATHS`와 같은 규칙이니 이름·주석을 맞춘다).
- [ ] **Step 4: 통과를 확인한다.** 같은 명령 → PASS. `./gradlew test --tests '*Auth*' --tests '*AccessControl*'`로 기존 접근 규칙 테스트가 그대로 통과하는지도 본다.
- [ ] **Step 5: 커밋.** `git add -A && git commit -m "feat: 회원 탈퇴 API (#74)"`

### Task 4: 탈퇴한 뒤 정리 (대기열·방·증명서 파일)

**Files:**
- Modify: `src/main/java/com/ubnori/match/SuspensionListener.java`, `src/main/java/com/ubnori/auth/WithdrawalService.java`
- Test: `src/test/java/com/ubnori/match/SuspensionListenerTest.java` (추가), `src/test/java/com/ubnori/verification/WithdrawalPurgeIntegrationTest.java`

**Interfaces:**
- Consumes: `UserWithdrawnEvent` (Task 3), `DocumentPurger.purgeDue(LocalDateTime)`
- Produces:
  ```java
  // SuspensionListener: 이름은 그대로 두고 두 번째 이벤트도 받는다 (대기열·친선전 방 정리를 정지 때와 같은 private 메서드로)
  @TransactionalEventListener(phase = AFTER_COMMIT) void on(UserWithdrawnEvent event)
  // WithdrawalService.withdraw: 메서드 전체의 @Transactional을 걷고, 본 처리만 TransactionTemplate으로 묶은 뒤
  // 커밋이 끝나면 purger.purgeDue(Times.now())를 부른다(RuntimeException은 삼키고 경고 로그).
  ```
  (처음 계획은 파기를 AFTER_COMMIT 리스너에 두는 것이었으나, 그 자리에서는 파기 배치의 트랜잭션이 이미 끝난 트랜잭션에 합쳐져 행 잠금이 실패해 서비스로 옮겼다. Ruling은 장부에 있다.)

- [ ] **Step 1: 실패하는 테스트를 쓴다.**
  - `SuspensionListenerTest`: `탈퇴하면_대기열에서_빠지고_열어_둔_방이_없어진다` — 기존 정지 테스트를 본떠 `listener.on(new UserWithdrawnEvent(id))`.
  - `WithdrawalPurgeIntegrationTest`(`DocumentPurgerTest`처럼 `@SpringBootTest` + `@MockitoSpyBean S3Client`, 트랜잭션 없이):
    - `탈퇴하면_증명서_파일이_S3에서_바로_지워진다`: S3Mock에 실제로 올린 파일로 신청을 만들고 `POST /api/auth/withdraw` → S3에서 사라지고 `purged_at`이 찍힘.
    - `S3_삭제가_실패해도_탈퇴는_성공하고_파일은_다음_배치가_지운다`: 삭제를 실패시킨 채 탈퇴 200, `purged_at` null, 스파이를 풀고 `purger.purgeDue(Times.now())` → 파일이 사라지고 `purged_at` 찍힘.
- [ ] **Step 2: 실패를 확인한다.** `./gradlew test --tests '*SuspensionListenerTest' --tests '*WithdrawalPurgeIntegrationTest'` → 새 테스트 FAIL.
- [ ] **Step 3: 구현한다.** 시그니처대로. 정지 때처럼 정리 실패는 경고만 남기고 탈퇴는 유지한다.
- [ ] **Step 4: 통과를 확인한다.** 같은 명령 → PASS. 정지 정리 테스트(`*SuspensionCleanupIntegrationTest`)도 통과해야 한다.
- [ ] **Step 5: 커밋.** `git add -A && git commit -m "feat: 탈퇴 뒤 대기열·방·증명서 파일 정리 (#74)"`

### Task 5: 문서와 전체 확인

**Files:**
- Modify: `README.md` (API 표의 `/api/auth/logout` 줄 아래에 `POST /api/auth/withdraw` 추가, 접근 규칙 표(`/api/auth/signup, login, ...` 줄 근처)에 "로그인한 모든 회원" 규칙으로 `/api/auth/withdraw` 추가, 탈퇴 동작 한 문단: 익명화 값·증명서 즉시 파기·정지/관리자/진행 중인 판 거절·같은 이메일 재가입), 필요하면 `src/main/resources/db/migration`의 `users.account_status` 주석은 그대로 둔다(주석만 바꾸는 마이그레이션은 만들지 않는다)

- [ ] **Step 1: README를 고친다.**
- [ ] **Step 2: 전체 빌드.** `TZ=UTC ./gradlew build` → 성공, 테스트 수와 실패 0을 기록한다.
- [ ] **Step 3: 커밋.** `git add -A && git commit -m "docs: 회원 탈퇴 API 문서 (#74)"`
