# 학적 상태 변경 신청 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 인증을 마친 회원이 `ACTIVE`를 유지한 채 새 증명서로 학적 상태를 바꾼다.

**Architecture:** 기존 인증 신청에 종류(`INITIAL`/`STATUS_CHANGE`)를 저장한다. 업로드·심사·파기·중복 탐지는 그대로 쓰고, 신청·승인·반려·메일만 종류에 따라 갈라진다.

**Tech Stack:** Java 21, Spring Boot, Spring Data JPA, Flyway(MySQL), JUnit 5, MockMvc, S3Mock

**Spec:** `docs/superpowers/specs/2026-12-24-status-change-design.md`

## Global Constraints

- 학적 상태만 바꾼다. 학교는 바꾸지 않는다.
- 변경 신청은 계정 상태를 바꾸지 않는다(신청·승인·반려 모두).
- 요청 모양 `POST /api/verifications`는 그대로. 응답은 필드를 더하기만 한다.
- 오류: `UNIVERSITY_CHANGE_NOT_ALLOWED`(400), `SAME_ACADEMIC_STATUS`(400), 대기 중복 `VERIFICATION_IN_REVIEW`(409), 학교 없는 `ACTIVE`는 `ALREADY_VERIFIED`(409).
- 학적 상태 표시 문구: 재학 · 휴학 · 졸업.
- 문서·커밋 메시지·테스트 이름은 한국어. 커밋 메시지는 `(#75)`로 끝내고 attribution 줄을 넣지 않는다.
- 적용된 마이그레이션은 고치지 않는다. 새 파일은 `V12`.
- 테스트는 `TZ=UTC ./gradlew test`(Docker 필요). 커밋 전 `./gradlew spotlessApply`.

## Review Focus

1. 변경 심사 중에 게임·랭킹 API가 막힌다. 기대: 그대로 쓸 수 있다. → Task 1
2. 신청 버튼을 연달아 눌러 두 요청이 겹친다. 기대: 한 건만 저장, 다른 하나는 409. → Task 1
3. 비활성화된 학교의 회원이 졸업 처리를 신청한다. 기대: 받아 준다. → Task 1
4. 정지된 회원의 대기 변경 신청을 관리자가 처리한다. 기대: 409, 정지를 풀면 처리된다. → Task 3
5. 변경 심사 중에 탈퇴한다. 기대: 신청이 닫히고 관리자 대기 목록에 남지 않는다. → Task 3

---

### Task 1: 신청 종류와 변경 신청

**Files:**
- Create: `src/main/resources/db/migration/V12__verification_request_type.sql`
- Create: `src/main/java/com/ubnori/verification/VerificationType.java`
- Create: `src/test/java/com/ubnori/verification/VerificationStatusChangeApiTest.java`
- Modify: `verification/VerificationRequest.java`, `verification/VerificationService.java`, `verification/VerificationErrorCode.java`, `verification/VerificationController.java`(설명 문구)
- Test: `src/test/java/com/ubnori/verification/VerificationConcurrencyTest.java`

**Interfaces:**
- Produces: `enum VerificationType { INITIAL, STATUS_CHANGE }`; `VerificationRequest#getType()`; 빌더의 `.type(VerificationType)`(생략하면 `INITIAL`).

- [ ] **Step 1: 실패하는 테스트를 쓴다** (`VerificationStatusChangeApiTest`; 회원은 가입 뒤 SQL로 `account_status='ACTIVE', university_id=?, academic_status='ENROLLED'`)

```java
변경_신청은_계정을_ACTIVE로_둔_채_심사_대기가_된다
  // 201, $.data.accountStatus=ACTIVE, $.data.request.status=SUBMITTED, academicStatus=ON_LEAVE
  // DB: request_type=STATUS_CHANGE, users.account_status=ACTIVE, users.academic_status=ENROLLED
최초_인증_신청의_종류는_INITIAL이다
다른_학교로는_신청할_수_없다            // 400 UNIVERSITY_CHANGE_NOT_ALLOWED, 신청 0건
지금과_같은_상태로는_신청할_수_없다      // 400 SAME_ACADEMIC_STATUS, 신청 0건
변경_대기_중에_또_신청하면_거절한다      // 409 VERIFICATION_IN_REVIEW, 신청 1건
비활성_학교의_회원도_변경을_신청할_수_있다 // university.active=false → 201
변경_심사_중에도_랭킹_API를_쓸_수_있다    // GET /api/rankings/users 200
```
`VerificationConcurrencyTest`에 `동시에_두_번_변경을_신청해도_한_건만_저장된다`(기존 동시 신청 테스트와 같은 방식, 201 하나·409 `VERIFICATION_IN_REVIEW` 하나)를 더한다.

- [ ] **Step 2: 실패를 확인한다**

Run: `TZ=UTC ./gradlew test --tests '*VerificationStatusChangeApiTest' --tests '*VerificationConcurrencyTest'`
Expected: 새 테스트가 409 `ALREADY_VERIFIED` 또는 `request_type` 열 없음으로 FAIL

- [ ] **Step 3: 구현한다**

- V12: `request_type VARCHAR(20) NOT NULL DEFAULT 'INITIAL'`, `academic_status` 뒤, 주석 `INITIAL, STATUS_CHANGE`.
- 오류 문구: `"학교는 바꿀 수 없습니다. 지금 학교의 증명서를 올려 주세요."`, `"지금 학적 상태와 같습니다."`
- `VerificationService`: `requireCanApply(User user, VerificationApplyRequest request)`가 종류를 돌려준다. S3를 읽기 전(`findById`)과 잠근 뒤(`findByIdForUpdate`) 두 번 부른다. 변경이면 대기 신청 존재(`findByUserIdAndStatus`) → 학교 일치 → 상태 다름 순으로 확인하고, 학교는 회원의 학교를 그대로 쓰며 `isActive`를 거르지 않는다. 변경이면 `user.submitVerification()`을 부르지 않는다.

- [ ] **Step 4: 통과를 확인한다** — Step 2 명령에 `--tests '*VerificationApplyApiTest'`를 더해 PASS
- [ ] **Step 5: 커밋** `feat: 인증을 마친 회원의 학적 상태 변경 신청 (#75)`

### Task 2: 현황 응답의 `current`와 종류

**Files:**
- Modify: `verification/dto/VerificationStatusResponse.java`, `verification/VerificationService.java`, `verification/VerificationController.java`(설명 문구)
- Test: `VerificationStatusChangeApiTest`

**Interfaces:**
- Consumes: `VerificationRequest#getType()`
- Produces: `VerificationStatusResponse(AccountStatus accountStatus, CurrentInfo current, RequestInfo request)`; `CurrentInfo(Long universityId, String universityName, AcademicStatus academicStatus)`; `RequestInfo`의 `id` 다음에 `VerificationType type`; `static of(User user, VerificationRequest request)`.

- [ ] **Step 1: 실패하는 테스트**

```java
변경_대기_중에도_현황은_지금_학교와_상태를_준다
  // $.data.current.universityName=학교, current.academicStatus=ENROLLED
  // $.data.request.type=STATUS_CHANGE, request.academicStatus=ON_LEAVE
인증_전_회원의_current는_null이다   // 신청 전과 최초 신청 뒤 모두
```

- [ ] **Step 2: 실패 확인** — `--tests '*VerificationStatusChangeApiTest'`, Expected: `No value at JSON path "$.data.current.universityName"`
- [ ] **Step 3: 구현** — `current`는 `user.getUniversity() != null`일 때만. `myStatus`는 읽기 전용 트랜잭션에서 회원을 읽는다(`findById`, 없으면 `UNAUTHORIZED`).
- [ ] **Step 4: 통과 확인** — `--tests 'com.ubnori.verification.*'`, Expected: PASS
- [ ] **Step 5: 커밋** `feat: 인증 현황에 지금 학교·학적 상태와 신청 종류 추가 (#75)`

### Task 3: 변경 신청 심사

**Files:**
- Modify: `user/User.java`, `user/AcademicStatus.java`, `admin/AdminReviewService.java`, `admin/dto/AdminVerificationSummary.java`, `admin/dto/AdminVerificationDetail.java`
- Create: `src/test/java/com/ubnori/admin/AdminStatusChangeReviewApiTest.java`

**Interfaces:**
- Consumes: `VerificationRequest#getType()`
- Produces: `User#changeAcademicStatus(AcademicStatus)`(`ACTIVE`가 아니면 `IllegalStateException`); `AcademicStatus#label()` → `재학`/`휴학`/`졸업`; 요약·상세의 `VerificationType type`(`status` 다음); 상세 `Applicant`의 `AcademicStatus academicStatus`(지금 값, 마지막 필드).

- [ ] **Step 1: 실패하는 테스트** (준비는 `AdminReviewApiTest`와 같고, 신청자는 SQL로 `ACTIVE`·`ENROLLED`로 만든 뒤 `ON_LEAVE`를 신청)

```java
변경을_승인하면_학적_상태만_바뀐다
  // users: account_status=ACTIVE, university_id 그대로, academic_status=ON_LEAVE
  // admin_audit_log.detail="승인: 재학 → 휴학", 증명서 purge_at not null
변경을_반려하면_회원은_그대로이고_다시_신청할_수_있다
목록과_상세는_종류와_지금_상태를_알려준다   // $.data.content[0].type, $.data.type, $.data.applicant.academicStatus
정지된_회원의_변경_신청은_풀릴_때까지_처리할_수_없다
  // SUSPENDED(status_before_suspension=ACTIVE) → 409 APPLICANT_NOT_UNDER_REVIEW, ACTIVE로 되돌리면 200
변경_대기_중에_탈퇴하면_신청이_닫힌다
  // POST /api/auth/withdraw {password:"password1"} 200, status=REJECTED, 대기 목록 0건
```

- [ ] **Step 2: 실패 확인** — `--tests '*AdminStatusChangeReviewApiTest'`, Expected: 승인·반려가 409 `APPLICANT_NOT_UNDER_REVIEW`로 FAIL (탈퇴 테스트는 이미 PASS)
- [ ] **Step 3: 구현** — `lockForReview`가 요구하는 상태는 종류로 정한다(`INITIAL`→`UNDER_REVIEW`, `STATUS_CHANGE`→`ACTIVE`). 감사 기록의 이전 값은 바꾸기 전에 읽는다. 변경 반려는 회원을 건드리지 않는다.
- [ ] **Step 4: 통과 확인** — `--tests 'com.ubnori.admin.*'`, Expected: PASS
- [ ] **Step 5: 커밋** `feat: 학적 상태 변경 신청의 승인·반려 (#75)`

### Task 4: 결과 메일과 README

**Files:**
- Create: `src/main/resources/mail/verification-change-approved.txt`, `verification-change-rejected.txt`
- Modify: `notification/VerificationResultMailComposer.java`, `README.md`
- Test: `src/test/java/com/ubnori/notification/VerificationResultMailComposerTest.java`

**Interfaces:**
- Consumes: `VerificationRequest#getType()`, `AcademicStatus#label()`
- Produces: 없음

- [ ] **Step 1: 실패하는 테스트**

```java
변경_승인_메일은_바뀐_상태와_마이페이지_링크를_담는다
  // 제목 "[윱놀이] 학적 상태 변경이 승인되었어요", 본문 contains "휴학", ".../me", not contains "/lobby", "{{"
변경_반려_메일은_사유와_마이페이지_링크를_담는다
  // 제목 "[윱놀이] 학적 상태 변경이 반려되었어요", contains describe(reason), ".../me", not contains "/onboarding"
```

- [ ] **Step 2: 실패 확인** — `--tests '*VerificationResultMailComposerTest'`, Expected: 제목 불일치로 FAIL
- [ ] **Step 3: 구현** — 템플릿 값: 승인 `{nickname, status, appUrl}`, 반려 `{nickname, reason, memoLine, appUrl}`. 말투는 기존 템플릿과 같게. 반려 문구에 "기존 학적 상태는 그대로예요"를 넣는다.
- [ ] **Step 4: README** — "학적 인증 API"(변경 신청 조건, `current`·`type`), 오류 코드 두 개, `V12`.
- [ ] **Step 5: 전체 확인** — `TZ=UTC ./gradlew build`, Expected: BUILD SUCCESSFUL, 실패 0
- [ ] **Step 6: 커밋** `feat: 학적 상태 변경 결과 메일과 README (#75)`
