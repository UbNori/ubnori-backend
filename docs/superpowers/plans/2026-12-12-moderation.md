# 신고 접수·처리와 회원 정지 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 같이 둔 상대를 신고하고, 관리자가 신고를 처리(정지·닉네임 변경·기각)하고 정지를 해제할 수 있게 한다.

**Architecture:** 신고 도메인과 회원용 API는 새 `moderation` 패키지, 관리자 API는 기존 `admin` 패키지(학적 심사와 같은 모양: 행 잠금 + 감사 로그). 정지하면 `UserSuspendedEvent`를 내고 `match` 패키지가 커밋 뒤에 대기열·방을 정리한다.

**Tech Stack:** Java 21, Spring Boot, JPA, Flyway, MySQL, Redis, JUnit + Testcontainers, spotless(AOSP).

**Spec:** `docs/superpowers/specs/2026-12-12-moderation-design.md`

## Global Constraints

- 오류는 `BusinessException(ErrorCode)`, 응답은 `ApiResponse`, 목록은 `PageResponse`(page 0부터, size 1~50 기본 20, page 상한 100000).
- 회원의 상태·닉네임을 바꿀 때는 `UserRepository.findByIdForUpdate`로 잠그고, 잠그기 전에 그 `User`를 읽지 않는다.
- DB 시각은 `Times.now()`(서울), 응답 시각은 `Times.toInstant`.
- `/api/admin/**`은 2단계 인증까지 마친 ACTIVE 관리자, `/api/reports`는 ACTIVE 회원(보안 설정 변경 없음).
- 테스트 메서드 이름은 한국어(숫자로 시작하지 않는다). 커밋 메시지는 한국어, `(#33)`으로 끝내고 `Co-Authored-By` 줄을 넣지 않는다.
- 커밋 전에 `./gradlew spotlessApply`.

## Review Focus

1. 정지가 같은 때의 다른 저장(게임 결과의 MMR, 학적 신청)에 덮여 풀린다. 기대: 잠금을 기다려 둘 다 남는다. → Task 4.
2. 같은 판 신고를 두 번(동시에) 누르면 500. 기대: 하나만 저장되고 나머지는 409. → Task 2.
3. 심사 중·인증 전 회원의 정지를 해제하면 ACTIVE가 되어 학적 인증을 건너뛴다. 기대: 정지 전 상태로. → Task 4.
4. 임시 닉네임이 이미 있는 닉네임과 겹쳐 500. 기대: 다시 뽑는다. → Task 1.
5. 정지 직후에도 대기열에 남아 짝지어진다. 기대: 빠진다. → Task 5.

---

### Task 1: 데이터와 도메인

**Files:**
- Create: `src/main/resources/db/migration/V11__report.sql`
- Create: `src/main/java/com/ubnori/moderation/{Report,ReportRepository,ReportReason,ReportStatus,ReportAction,package-info}.java`
- Create: `src/main/java/com/ubnori/user/TemporaryNickname.java`
- Modify: `src/main/java/com/ubnori/user/User.java`
- Test: `src/test/java/com/ubnori/user/{UserSanctionTest,TemporaryNicknameTest}.java`, `src/test/java/com/ubnori/moderation/ReportTest.java`, `src/test/java/com/ubnori/global/migration/SchemaMigrationTest.java`

**Interfaces:**
- Produces:
  ```java
  // User
  AccountStatus getStatusBeforeSuspension();
  boolean suspend();      // 이미 SUSPENDED면 false, 아무것도 바꾸지 않는다
  void unsuspend();       // SUSPENDED가 아니면 IllegalStateException
  void resetNickname(String nickname);
  // TemporaryNickname
  public static String next(RandomGenerator random, Predicate<String> taken); // "이용자" + 6자리, 20번 겹치면 IllegalStateException
  // moderation
  enum ReportReason { OFFENSIVE_NICKNAME, BAD_MANNERS, CHEATING, IMPERSONATION, OTHER }
  enum ReportStatus { OPEN, RESOLVED, DISMISSED }
  enum ReportAction { SUSPEND, RESET_NICKNAME }
  Report.builder().reporterId(Long).targetUserId(Long).gameKey(String).reason(ReportReason).memo(String).build(); // status OPEN
  void resolve(ReportAction action, Long adminId, LocalDateTime now); // RESOLVED, OPEN이 아니면 IllegalStateException
  void dismiss(Long adminId, LocalDateTime now);                      // DISMISSED, 위와 같음
  // ReportRepository extends JpaRepository<Report, Long>
  Optional<Report> findByIdForUpdate(Long id);   // PESSIMISTIC_WRITE
  boolean existsByReporterIdAndGameKey(Long reporterId, String gameKey);
  Page<Report> findByStatus(ReportStatus status, Pageable pageable);
  long countByTargetUserId(Long targetUserId);
  ```
  `Report`는 `BaseTimeEntity`를 잇고, 회원은 객체가 아니라 번호(`Long`)로 가진다.

V11:
```sql
ALTER TABLE users
    ADD COLUMN status_before_suspension VARCHAR(30) NULL COMMENT '정지를 해제할 때 돌려놓을 상태';

CREATE TABLE report (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    reporter_id    BIGINT       NOT NULL,
    target_user_id BIGINT       NOT NULL,
    game_key       VARCHAR(36)  NOT NULL,
    reason         VARCHAR(30)  NOT NULL,
    memo           VARCHAR(500) NULL,
    status         VARCHAR(20)  NOT NULL,
    action         VARCHAR(30)  NULL,
    handled_by     BIGINT       NULL,
    handled_at     DATETIME(6)  NULL,
    created_at     DATETIME(6)  NOT NULL,
    updated_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_report_reporter_game UNIQUE (reporter_id, game_key),
    KEY idx_report_status_created (status, created_at),
    KEY idx_report_target (target_user_id),
    CONSTRAINT fk_report_reporter FOREIGN KEY (reporter_id) REFERENCES users (id),
    CONSTRAINT fk_report_target FOREIGN KEY (target_user_id) REFERENCES users (id),
    CONSTRAINT fk_report_handler FOREIGN KEY (handled_by) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
```

- [ ] **Step 1: 실패하는 테스트를 쓴다.**
  - `UserSanctionTest`: ACTIVE·UNDER_REVIEW·PENDING_VERIFICATION 각각 `suspend()`→`SUSPENDED`, `unsuspend()`→원래 상태이고 `statusBeforeSuspension`은 null; 두 번째 `suspend()`는 false이고 저장해 둔 상태가 안 바뀐다; 정지 아닌 `unsuspend()`는 `IllegalStateException`; 저장해 둔 상태가 null인 SUSPENDED(리플렉션으로 만든다)는 학교가 있으면 ACTIVE, 없으면 PENDING_VERIFICATION.
  - `TemporaryNicknameTest`: 결과가 `^이용자\d{6}$`; `nextInt`가 7, 7, 8을 내고 `taken`이 `이용자000007`에 true면 `이용자000008`; 항상 true면 `IllegalStateException`.
  - `ReportTest`: 새 신고는 OPEN·action null; `resolve`→RESOLVED·처리자·시각; `dismiss`→DISMISSED·action null; 처리한 신고를 다시 처리하면 `IllegalStateException`.
  - `SchemaMigrationTest`: 테이블 목록에 `report`, 버전 목록 끝에 `"11"`.
- [ ] **Step 2: 실패를 확인한다.** Run: `./gradlew test --tests 'com.ubnori.user.*' --tests 'com.ubnori.moderation.*' --tests '*SchemaMigrationTest'` → Expected: 컴파일 실패.
- [ ] **Step 3: 구현한다.**
- [ ] **Step 4: 통과를 확인한다.** Run: 같은 명령 → PASS.
- [ ] **Step 5: 커밋한다.** `git add src && git commit -m "feat: 신고 테이블과 회원 정지·닉네임 변경 도메인 (#33)"`

---

### Task 2: 신고 API

**Files:**
- Create: `src/main/java/com/ubnori/moderation/{ReportController,ReportService,ModerationErrorCode}.java`, `moderation/dto/{CreateReportRequest,MemoRequiredForOtherReport,ReportCreatedResponse}.java`
- Test: `src/test/java/com/ubnori/moderation/{ReportApiTest,ReportConcurrencyTest}.java`

**Interfaces:**
- Consumes: Task 1, `GameRecordRepository.findByGameKey`, `GamePlayerRecordRepository.findByGameIdInOrderBySeat(List<Long>)`.
- Produces: `POST /api/reports` `{gameId, reason, memo?}` → 201 `{id}`.
  ```java
  record CreateReportRequest(@NotBlank String gameId, @NotNull ReportReason reason, @Size(max = 500) String memo)
  long ReportService.submit(long reporterId, CreateReportRequest request)
  enum ModerationErrorCode implements ErrorCode {
    REPORT_GAME_NOT_FOUND, // 404 "신고할 수 있는 판을 찾을 수 없습니다. 판이 방금 끝났다면 잠시 뒤 다시 시도해 주세요."
    REPORT_ALREADY_SUBMITTED, // 409 "이미 이 판의 상대를 신고했습니다."
    REPORT_NOT_FOUND, // 404 "신고를 찾을 수 없습니다."
    REPORT_ALREADY_HANDLED, // 409 "이미 처리된 신고입니다."
    CANNOT_SANCTION_ADMIN, // 409 "관리자는 제재할 수 없습니다."
    USER_NOT_FOUND, // 404 "회원을 찾을 수 없습니다."
    USER_NOT_SUSPENDED // 409 "정지된 회원이 아닙니다."
  }
  ```
  메모는 앞뒤 공백을 떼고, 비면 null. `OTHER`인데 메모가 없으면 `memo` 필드 오류(`admin.dto.MemoRequiredForOther`와 같은 모양, 문구 "사유가 '기타'일 때는 설명을 적어 주세요."). 중복은 미리 확인하고, 저장은 `saveAndFlush`로 해 `DataIntegrityViolationException`도 409로 바꾼다.

- [ ] **Step 1: 실패하는 테스트를 쓴다.** 판은 `GameRecord`·`GamePlayerRecord`를 직접 저장해 만든다.
  - `ReportApiTest`(`AdminReviewApiTest`와 같은 `@SpringBootTest` 설정): 참가자가 신고 → 201, DB의 `target_user_id`가 상대, status OPEN, 메모 공백 제거; 상대도 같은 판으로 나를 신고할 수 있다; 없는 판·남의 판 → 404 `REPORT_GAME_NOT_FOUND`(응답이 서로 같다); 두 번째 → 409 `REPORT_ALREADY_SUBMITTED`; `OTHER`+메모 없음/공백 → 400 `memo` 필드; `reason` 없음·`gameId` 빈 값·501자 메모 → 400; 모르는 `reason` 문자열 → 400; 로그인 없이 401, ACTIVE가 아니면 403 `VERIFICATION_REQUIRED`, 정지 회원 403 `ACCOUNT_SUSPENDED`.
  - `ReportConcurrencyTest`(`AdminReviewConcurrencyTest`처럼 트랜잭션 없이, 끝나면 지운다): 같은 신고를 8개 동시에 → 201 하나, 나머지 409, 행 1개.
- [ ] **Step 2: 실패를 확인한다.** Run: `./gradlew test --tests 'com.ubnori.moderation.*'` → Expected: FAIL.
- [ ] **Step 3: 구현한다.**
- [ ] **Step 4: 통과를 확인한다.** Run: 같은 명령 → PASS.
- [ ] **Step 5: 커밋한다.** `git add src && git commit -m "feat: 상대 신고 API (#33)"`

---

### Task 3: 관리자 신고 목록·상세

**Files:**
- Create: `src/main/java/com/ubnori/admin/{AdminReportController,AdminReportService}.java`, `admin/dto/{AdminReportSummary,AdminReportDetail,ReportedUser,ReportedGame}.java`
- Test: `src/test/java/com/ubnori/admin/AdminReportApiTest.java`

**Interfaces:**
- Consumes: `ReportRepository`, `UserRepository.findAllWithUniversityByIdIn`, `GameRecordRepository.findByGameKey`.
- Produces:
  ```java
  record ReportedUser(Long userId, String nickname, AccountStatus accountStatus)
  record AdminReportSummary(Long id, ReportReason reason, ReportStatus status, ReportAction action,
      String reporterNickname, ReportedUser target, Instant createdAt)
  record ReportedGame(String gameId, GameMode mode, GameEvent.GameOver.Reason endReason, Instant startedAt, Instant endedAt)
  record AdminReportDetail(Long id, ReportReason reason, String memo, ReportStatus status, ReportAction action,
      String reporterNickname, ReportedUser target, String targetSchool, long targetReportCount,
      ReportedGame game, String handledByNickname, Instant handledAt, Instant createdAt)
  PageResponse<AdminReportSummary> AdminReportService.list(ReportStatus status, int page, int size)
  AdminReportDetail AdminReportService.detail(Long id)
  ```
  `GET /api/admin/reports?status=OPEN&page=0&size=20`, `GET /api/admin/reports/{id}`. 목록은 `createdAt, id` 오름차순, 회원은 한 페이지를 한 번에 읽는다.

- [ ] **Step 1: 실패하는 테스트를 쓴다.** 관리자 준비는 `AdminReviewApiTest.setUp`과 같다(`signupAndLogin` → SQL로 ADMIN → `enrollMfa`).
  - 대기 신고가 오래된 것부터; `status=DISMISSED`로 거른다; `size=1&page=1`이 두 번째; `size=0`·`51`·`page=-1`·`status=ABC` → 400.
  - 상세: 메모, 판 정보, 대상 학교 이름, 대상이 받은 신고 수 2, 처리 전이라 처리자·시각 null; 없는 번호 → 404 `REPORT_NOT_FOUND`.
  - 일반 ACTIVE 회원 403 `FORBIDDEN`, 2단계 인증 전 관리자 403 `MFA_SETUP_REQUIRED`, 비로그인 401.
- [ ] **Step 2: 실패를 확인한다.** Run: `./gradlew test --tests '*AdminReportApiTest'` → Expected: FAIL.
- [ ] **Step 3: 구현한다.**
- [ ] **Step 4: 통과를 확인한다.** Run: 같은 명령 → PASS.
- [ ] **Step 5: 커밋한다.** `git add src && git commit -m "feat: 관리자 신고 목록·상세 (#33)"`

---

### Task 4: 처리와 정지 해제

**Files:**
- Create: `src/main/java/com/ubnori/admin/{AdminSanctionService,AdminUserController}.java`, `admin/dto/{ResolveReportRequest,ResolveAction}.java`, `src/main/java/com/ubnori/user/UserSuspendedEvent.java`
- Modify: `admin/AdminReportController.java`, `admin/AuditAction.java`
- Test: `src/test/java/com/ubnori/admin/{AdminSanctionApiTest,AdminSanctionConcurrencyTest}.java`

**Interfaces:**
- Consumes: Task 1·3.
- Produces:
  ```java
  enum ResolveAction { SUSPEND, RESET_NICKNAME, DISMISS }
  record ResolveReportRequest(@NotNull ResolveAction action)
  record UserSuspendedEvent(long userId)
  AdminReportDetail AdminSanctionService.resolve(Long adminId, Long reportId, ResolveAction action, String ipAddress)
  ReportedUser AdminSanctionService.unsuspend(Long adminId, Long userId, String ipAddress)
  // AuditAction에 SUSPEND_USER, UNSUSPEND_USER, RESET_NICKNAME, DISMISS_REPORT
  ```
  `POST /api/admin/reports/{id}/resolve`, `POST /api/admin/users/{userId}/unsuspend`. 잠그는 순서는 신고 행 → 대상 회원 행. 대상이 관리자면 `SUSPEND`·`RESET_NICKNAME`은 409이고 `DISMISS`는 된다. 이미 정지된 대상의 `SUSPEND`는 신고만 RESOLVED(이벤트 없음). 감사 로그: 회원 조치는 targetType `USER`·targetId 회원 번호, 기각은 `REPORT`·신고 번호; detail `report=12`, 이미 정지면 `report=12 (이미 정지)`, 닉네임은 `report=12 nickname: 이전 → 새`, 해제는 detail 없음.

- [ ] **Step 1: 실패하는 테스트를 쓴다.**
  - `AdminSanctionApiTest`: `SUSPEND` → 대상 SUSPENDED, 신고 RESOLVED·SUSPEND, 감사 1건, 이벤트 1건, 대상의 `GET /api/games/me`가 403 `ACCOUNT_SUSPENDED`; `RESET_NICKNAME` → 닉네임이 `^이용자\d{6}$`, detail에 이전 닉네임; `DISMISS` → DISMISSED, 회원 변화 없음; 이미 처리 → 409 `REPORT_ALREADY_HANDLED`; 대상이 관리자 → 409 `CANNOT_SANCTION_ADMIN`(DISMISS는 200); 이미 정지된 대상 `SUSPEND` → 200, 이벤트 없음; `action` 없음 → 400; 해제: ACTIVE·UNDER_REVIEW·PENDING_VERIFICATION이 각각 원래대로, 감사 1건; 정지 아님 → 409 `USER_NOT_SUSPENDED`, 없는 회원 404 `USER_NOT_FOUND`; 일반 회원 403.
  - `AdminSanctionConcurrencyTest`(트랜잭션 없이): 네 관리자가 같은 신고를 `SUSPEND`/`DISMISS`로 동시에 → 200 하나, 나머지 409, 최종 상태가 이긴 쪽과 맞는다; `회원_행을_잠근_저장이_끝나기를_기다렸다가_정지해_서로의_변경을_덮지_않는다`: 다른 트랜잭션이 `findByIdForUpdate` 뒤 `applyRatedGame(16)`을 하고 잠금을 쥔 동안 `resolve(SUSPEND)`를 시작 → 500ms 안에는 끝나지 않고, 커밋 뒤 끝나며 `mmr == 1016`이고 `SUSPENDED`.
- [ ] **Step 2: 실패를 확인한다.** Run: `./gradlew test --tests '*AdminSanction*'` → Expected: FAIL.
- [ ] **Step 3: 구현한다.**
- [ ] **Step 4: 통과를 확인한다.** Run: 같은 명령 → PASS. 이어서 `findByIdForUpdate`를 `findById`로 잠깐 바꿔 잠금 테스트가 실패하는지 확인하고 되돌린다.
- [ ] **Step 5: 커밋한다.** `git add src && git commit -m "feat: 신고 처리와 회원 정지·해제 (#33)"`

---

### Task 5: 정지하면 대기열과 방에서 뺀다

**Files:**
- Create: `src/main/java/com/ubnori/match/SuspensionListener.java`
- Test: `src/test/java/com/ubnori/match/{SuspensionListenerTest,SuspensionCleanupIntegrationTest}.java`

**Interfaces:**
- Consumes: `UserSuspendedEvent`, `MatchQueue.leave(long)`, `RoomStore.cancel(long)`.
- Produces: `@TransactionalEventListener(phase = AFTER_COMMIT) void on(UserSuspendedEvent event)`. 줄과 방 정리는 각각 따로 감싸, 하나가 실패해도 다른 하나는 하고 경고만 남긴다.

- [ ] **Step 1: 실패하는 테스트를 쓴다.**
  - `SuspensionListenerTest`(`MatchServiceTest`와 같은 Redis 준비): 줄에 선 회원에게 `on` → `queue.find`가 비고 다음 `matchOnce()`가 0; 방장에게 `on` → `rooms.findByHost`가 빈다; 줄도 방도 없어도 조용하다; 줄 정리가 예외를 던져도(목) 방은 지운다.
  - `SuspensionCleanupIntegrationTest`(트랜잭션 없이): 대기열에 선 회원의 신고를 관리자가 `SUSPEND`로 처리하면 줄에서 빠진다.
- [ ] **Step 2: 실패를 확인한다.** Run: `./gradlew test --tests '*Suspension*'` → Expected: FAIL.
- [ ] **Step 3: 구현한다.**
- [ ] **Step 4: 통과를 확인한다.** Run: 같은 명령 → PASS.
- [ ] **Step 5: 커밋한다.** `git add src && git commit -m "feat: 정지한 회원을 대기열과 방에서 뺀다 (#33)"`

---

### Task 6: 전체 빌드와 실서버 확인

- [ ] `./gradlew --stop` 뒤 `TZ=UTC ./gradlew cleanTest build` → `BUILD SUCCESSFUL`, `build/test-results/test/*.xml`의 테스트 수를 센다.
- [ ] 임시 DB(docker MySQL 3307, 로컬 3306은 건드리지 않는다)로 `bootRun`하고 curl로: 판을 SQL로 넣은 두 회원 → 신고 → 관리자(2단계 인증) 목록·상세 → `SUSPEND` → 대상 로그인·API가 `ACCOUNT_SUSPENDED` → 해제 → 다시 됨 → `RESET_NICKNAME` → 랭킹·전적의 닉네임이 바뀜. 대기열에 선 회원을 정지하면 빠진다.
- [ ] 만든 DB·Redis 키(시작 전 목록과 비교)·프로세스·임시 파일·컨테이너를 정리한다.
