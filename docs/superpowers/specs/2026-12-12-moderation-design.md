# 신고 접수·처리와 회원 정지 설계 (#33)

## 의도
비매너 회원을 상대가 신고하고, 관리자가 신고를 보고 제재한다. 기획서의 "회원 제재: 신고 처리, 정지, 닉네임 변경"이다.

## 목표
- 같이 둔 상대를 신고할 수 있다.
- 관리자가 신고 목록과 상세를 보고 **정지·닉네임 변경·기각** 중 하나로 처리한다.
- 관리자가 정지를 해제할 수 있다.
- 관리자가 한 일은 감사 로그에 남는다.

## 하지 않는 것
- 화면(frontend #25), 감사 로그 조회(#76), 요청 횟수 제한(#35), 탈퇴(#74).
- 기간 정지, 정지 사유를 당사자에게 알리기, 신고자에게 결과 알리기.
- 회원 검색·목록(신고를 거치지 않는 제재).
- 진행 중인 판 신고, 판의 수순을 신고 상세에 붙이기.
- 회원이 닉네임을 직접 바꾸는 기능, 정지된 회원이 쌓은 학교 점수 되돌리기.

## 지금 코드에 있는 것
- `SUSPENDED` 상태와 차단: 로그인·재발급·HTTP API·웹소켓 연결·게임 행동이 요청마다 DB의 상태를 보고 막는다.
- 개인 랭킹은 `ACTIVE`만 올린다. 정지하면 저절로 빠진다.
- 학적 심사는 신청자가 `UNDER_REVIEW`가 아니면 승인·반려를 거절한다.
- 지난 판·랭킹의 닉네임은 `users`에서 지금 값을 읽는다.

## 접근
구조는 갈림이 없어 학적 심사와 같은 모양(관리자 API + 감사 로그 + 행 잠금)을 따른다. 갈린 것은 정지 방식이다.

| 방식 | 좋은 점 | 비용 |
|---|---|---|
| **기한 없이 정지 + 관리자 해제 (사용자 선택)** | 실수를 되돌릴 수 있고 작다 | 가벼운 비매너도 손으로 풀어야 한다 |
| 기간 정지 | 자동으로 풀린다 | 기간 저장과 만료 처리 |
| 해제 없는 정지 | 가장 작다 | 실수하면 DB를 직접 고친다 |

## 데이터 (V11)
- `report`: `id`, `reporter_id`, `target_user_id`, `game_key`, `reason`, `memo`(500자, 없을 수 있음), `status`, `action`(처리 결과), `handled_by`, `handled_at`, `created_at`, `updated_at`.
  - `(reporter_id, game_key)` 유일: 한 판에 한 번만 신고한다.
  - `(status, created_at)` 인덱스: 대기 목록.
- `users.status_before_suspension`: 해제할 때 돌려놓을 상태.

값:
- `reason`: `OFFENSIVE_NICKNAME`, `BAD_MANNERS`, `CHEATING`, `IMPERSONATION`(타교생·도용 의심), `OTHER`(memo 필수)
- `status`: `OPEN`, `RESOLVED`, `DISMISSED`
- `action`: `SUSPEND`, `RESET_NICKNAME`, 없음

## API
| 요청 | 누가 | 동작 |
|---|---|---|
| `POST /api/reports` `{gameId, reason, memo?}` | ACTIVE 회원 | 그 판의 상대를 신고. 201 `{id}` |
| `GET /api/admin/reports?status&page&size` | 관리자 | 오래된 것부터. status 기본 `OPEN`, size 1~50(기본 20) |
| `GET /api/admin/reports/{id}` | 관리자 | 신고 상세 |
| `POST /api/admin/reports/{id}/resolve` `{action}` | 관리자 | `SUSPEND`·`RESET_NICKNAME`·`DISMISS` |
| `POST /api/admin/users/{userId}/unsuspend` | 관리자 | 정지 해제 |

- 목록 한 줄: `id`, `reason`, `status`, `action`, 신고자 닉네임, 대상 `{userId, nickname, accountStatus}`, `createdAt`.
- 상세는 여기에 `memo`, 판(`gameId`, `mode`, `endReason`, `startedAt`, `endedAt`), 대상의 학교 이름, 대상이 받은 신고 수, 처리한 관리자·시각을 더한다.

## 동작
### 신고
- **끝나서 기록된 판만** 받는다. 상대는 서버가 판 기록에서 찾는다(화면은 회원 번호를 모른다).
- 없는 판, 아직 기록 전인 판, 내가 두지 않은 판은 모두 같은 404 `REPORT_GAME_NOT_FOUND`.
- 같은 판을 다시 신고하면 409 `REPORT_ALREADY_SUBMITTED`(동시에 눌러도 하나만 저장).

### 처리
- 신고 행과 대상 회원 행을 잠그고 한 트랜잭션에서 한다. 이미 처리된 신고는 409 `REPORT_ALREADY_HANDLED`.
- `SUSPEND`: 지금 상태를 `status_before_suspension`에 두고 `SUSPENDED`로. 이미 정지된 회원이면 상태는 두고 신고만 `RESOLVED`.
- `RESET_NICKNAME`: `이용자` + 무작위 숫자 6자리(겹치면 다시 뽑는다). 가입 닉네임 규칙(2~12자)에 맞는다.
- `DISMISS`: 신고만 `DISMISSED`.
- 대상이 관리자면 `SUSPEND`·`RESET_NICKNAME`은 409 `CANNOT_SANCTION_ADMIN`.

### 정지가 적용되면
- 커밋 뒤 **빠른 대전 줄에서 빼고, 열어 둔 친선전 방을 지운다.** 이 정리가 실패해도 정지는 유지하고 경고를 남긴다.
- 정리와 겹쳐 줄에 남을 수 있으므로, 빠른 대전은 **짝을 확정한 뒤 판을 만들기 직전에도 ACTIVE를 확인**한다. 아니면 그 사람은 버리고 상대만 줄에 되돌린다.
- 진행 중인 판은 건드리지 않는다. 정지된 쪽이 행동하지 못해 세 번 시간 초과하면 기권패가 된다.

### 해제
- `status_before_suspension`으로 돌린다. 값이 없으면(DB에서 직접 정지) 학교가 있으면 `ACTIVE`, 없으면 `PENDING_VERIFICATION`.
- 정지 상태가 아니면 409 `USER_NOT_SUSPENDED`, 없는 회원은 404.
- 관리자는 처리한 신고의 상세에서 대상의 `userId`와 상태를 본다.

## 감사 로그
`SUSPEND_USER`, `UNSUSPEND_USER`, `RESET_NICKNAME`(대상 회원), `DISMISS_REPORT`(대상 신고). detail에는 신고 번호를, 닉네임 변경은 `이전 → 새` 닉네임도 남긴다(되돌릴 근거). IP를 함께 남긴다.

## 확인할 것
- 정지 직후 대상의 API·로그인이 `ACCOUNT_SUSPENDED`이고, 해제하면 원래 상태로 돌아온다(ACTIVE, 심사 중 모두).
- 대기 중이던 회원을 정지하면 짝지어지지 않는다. 방도 없어진다.
- 일반 회원·2단계 인증 전 관리자는 관리자 API를 못 부른다.
- 두 관리자가 같은 신고를 동시에 처리하면 하나만 된다.
- 마이그레이션 테스트와 `TZ=UTC` 전체 빌드, 실서버 curl 확인.
