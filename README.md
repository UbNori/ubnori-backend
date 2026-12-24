# ubnori-backend

![CI](https://github.com/UbNori/ubnori-backend/actions/workflows/ci.yml/badge.svg)

윱놀이 백엔드 · Spring Boot 4, Java 21, MySQL, Redis, STOMP WebSocket

## 요구 사항

- JDK 21
- Docker Desktop (로컬 MySQL, Redis 실행용)

## 자주 쓰는 명령

```bash
docker compose up -d --wait   # 로컬 MySQL(3307), Redis(6379), S3Mock(9090) 시작
docker compose down           # 중지 (데이터 유지)
docker compose down -v        # 중지 + 데이터 삭제
./gradlew build            # 포맷 검사 + 컴파일 + 테스트
./gradlew test             # 테스트 (Testcontainers MySQL, Docker 필요)
./gradlew spotlessApply    # 코드 포맷 자동 정리
./gradlew bootRun          # 로컬 실행 (local 프로파일)
```

## 로컬 DB

| 서비스 | 이미지 | 호스트 포트 | 접속 정보 |
| --- | --- | --- | --- |
| MySQL | `mysql:8.4` | **3307** | DB `ubnori`, 사용자·비밀번호 기본값 `ubnori` |
| Redis | `redis:7-alpine` | 6379 | 비밀번호 없음 |
| S3Mock | `adobe/s3mock:5` | 9090 | 버킷 `ubnori-local`(시작할 때 만든다), 키는 아무 값이나 된다 |

- MySQL은 컴퓨터에 이미 설치된 MySQL(3306)과 겹치지 않게 3307로 열었다. `DB_PORT` 환경변수로 바꿀 수 있다.
- 데이터는 Docker 볼륨(`mysql-data`, `redis-data`)에 남는다.
- 접속 정보를 바꾸려면 루트에 `.env`를 만들어 `DB_USERNAME`, `DB_PASSWORD`, `DB_ROOT_PASSWORD`, `DB_PORT`를 적는다 (커밋하지 않는다).
- S3Mock은 증명서 업로드용 S3 대체품이다. **서명을 검증하지 않고**(서명이 맞는지는 테스트로 확인한다), 올린 파일은 컨테이너를 지우면 사라진다. 브라우저(localhost:5173)에서 직접 올릴 수 있도록 CORS를 허용한다. 포트는 `S3_PORT`로 바꾼다.
- 서버 확인: `./gradlew bootRun` 후 `curl localhost:8080/actuator/health`

## 프로파일

| 프로파일 | 용도 | 접속 정보 |
| --- | --- | --- |
| `local` (기본) | 로컬 개발 | docker-compose의 MySQL(3307)·Redis(6379), `DB_USERNAME`/`DB_PASSWORD` 기본값 `ubnori` |
| `dev` | 개발 서버 | 환경변수 `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `REDIS_HOST`, `STORAGE_BUCKET`, `MFA_ENCRYPTION_KEY`, `MAIL_FROM`, `APP_URL` |
| `prod` | 운영 | 위와 동일, Redis TLS 사용 |

## CI

PR과 main 푸시마다 GitHub Actions(`.github/workflows/ci.yml`)가 `./gradlew build`(포맷 검사, 컴파일, 테스트)를 실행한다. 테스트가 쓰는 MySQL, Redis는 Testcontainers가 띄운다. 실패하면 테스트 리포트가 Actions 화면의 Artifacts(`test-reports`)로 올라온다. PR은 CI가 통과한 뒤에 머지한다.

## 데이터베이스 마이그레이션 (Flyway)

- 스키마는 `src/main/resources/db/migration/V{번호}__{설명}.sql`로만 바꾼다. **이미 적용된 파일은 수정하지 않고** 새 번호의 파일을 추가한다.
- 서버가 시작될 때 자동으로 적용된다. JPA는 `ddl-auto: validate`라서 엔티티와 테이블이 다르면 서버가 뜨지 않는다.
- 회원 테이블 이름은 예약어 충돌을 피하려고 `users`다.
- 학적 인증 테이블(`verification_request`, `verification_document`, `admin_audit_log`)은 V2다. 신청은 회원당 여러 건(반려 후 재제출 시 새 신청)이고, **회원당 심사 대기(SUBMITTED) 신청은 하나**만 DB가 허용한다(`pending_user_id` 생성 열의 유일 제약, MySQL에 조건부 유일 인덱스가 없어서). 신청의 종류(`request_type`: INITIAL/STATUS_CHANGE)는 V12에서 더했다.
- 테스트는 Testcontainers로 MySQL 8.4와 Redis 7을 띄워 같은 마이그레이션과 연동을 검증한다. 첫 실행은 이미지를 받느라 오래 걸린다.
- 로컬 DB를 처음 상태로 되돌리려면 `docker compose down -v` 후 다시 `docker compose up -d --wait`.

## API 규약

**응답 형식** — 모든 API는 `ApiResponse`로 감싸서 응답한다.

```json
{"success": true,  "data": {"...": "..."}}
{"success": false, "error": {"code": "INVALID_INPUT", "message": "입력값이 올바르지 않습니다.",
                             "details": [{"field": "name", "reason": "이름은 필수입니다."}]}}
```

- 컨트롤러는 `ApiResponse.ok(data)`를 반환한다. 실패는 `throw new BusinessException(에러코드)`로 던지면 `GlobalExceptionHandler`가 알맞은 HTTP 상태와 함께 바꿔 준다.
- 공통 에러 코드는 `CommonErrorCode`, 도메인별 코드는 각 패키지에서 `ErrorCode`를 구현한 enum으로 만든다 (예: `AuthErrorCode`). `code` 값은 클라이언트가 분기에 쓰므로 한 번 정하면 바꾸지 않는다.
- 예상하지 못한 예외는 `500 INTERNAL_ERROR`와 고정 문구만 내보내고, 원인은 로그에만 남긴다.
- 로그인하지 않은 요청은 `401 UNAUTHORIZED`, 권한이 없으면 `403 FORBIDDEN`을 같은 형식으로 받는다.

**요청 추적** — 모든 요청에 `requestId`가 붙어 로그(`[requestId]`)와 응답 헤더 `X-Request-Id`에 나온다. 클라이언트가 `X-Request-Id`를 보내면 (영문·숫자·`_`·`-` 64자 이하) 그대로 쓴다. 요청 로그는 메서드, 경로, 상태, 소요 시간만 남기고 쿼리 스트링·헤더·본문은 남기지 않는다.

**API 문서** — 서버를 띄우고 http://localhost:8080/swagger-ui.html 에서 볼 수 있다. 운영(`prod`)에서는 비활성화된다.

## 인증 API (이메일)

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| POST | `/api/auth/signup` | 이메일 회원가입. 성공하면 `201`, 계정 상태는 `PENDING_VERIFICATION` |
| POST | `/api/auth/login` | 이메일 로그인. Access 토큰은 본문, Refresh 토큰은 쿠키로 받는다 |
| POST | `/api/auth/refresh` | Refresh 쿠키로 새 Access·Refresh 토큰을 받는다. 새로고침 후 로그인 상태 복원에도 쓴다 |
| POST | `/api/auth/logout` | Refresh 토큰을 폐기하고 쿠키를 지운다 |
| POST | `/api/auth/withdraw` | 회원 탈퇴. 본문 `{password}`로 비밀번호를 다시 확인한다. 로그인한 회원이면 된다(아래 "회원 탈퇴") |

위 네 개(가입·로그인·재발급·로그아웃)만 로그인 없이 부를 수 있고, 나머지 API는 `Authorization: Bearer <Access 토큰>`이 필요하다.

- 이메일은 앞뒤 공백을 지우고 소문자로 바꿔 저장·비교한다.
- 비밀번호: 영문과 숫자를 포함한 8~64자 (영문·숫자·특수문자만). BCrypt로 해시해 저장하며 원문은 저장하거나 로그에 남기지 않는다.
- 닉네임: 한글·영문·숫자·`_` 2~12자. 이메일과 닉네임은 중복될 수 없다 (`409 EMAIL_ALREADY_EXISTS`, `409 NICKNAME_ALREADY_EXISTS`).
- 로그인 실패는 이메일이 없든 비밀번호가 틀리든 같은 `401 INVALID_CREDENTIALS`로 응답해 가입 여부를 알 수 없게 한다. 정지된 계정은 `403 ACCOUNT_SUSPENDED`.
- 학적 인증 전 계정(`PENDING_VERIFICATION` 등)도 로그인할 수 있다. 무엇을 쓸 수 있는지는 아래 "접근 제어"로 정해진다.

### 회원 탈퇴

탈퇴는 **즉시** 적용되고 되돌릴 수 없다. 회원 행은 지우지 않고 익명화한다(대전 기록·신고·감사 로그가 `users`를 참조하고, 상대의 지난 판이 깨지면 안 된다).

- 지워지는 것: 이메일(`withdrawn:{id}`), 비밀번호 해시, 닉네임(`탈퇴한 회원 {id}`), 학교·학적 상태. 상태는 `WITHDRAWN`. 이메일에는 `@`, 닉네임에는 공백이 있어 가입 형식 검사를 통과할 수 없으므로 새 가입과 겹치지 않는다.
- 증명서: 탈퇴 직후 S3에서 지운다. 지우지 못하면 탈퇴는 그대로 두고 다음 파기 배치(매일 새벽 4시)가 이어서 지운다. 파일 해시도 지운다. 심사 대기 신청은 `REJECTED`(사유 `OTHER`, 설명 `회원 탈퇴`)로 닫는다.
- 남는 것: 대전 기록(상대에게는 `탈퇴한 회원 {id}`로 보인다), 학교 점수, 신고, 약관 동의 기록, 감사 로그, 심사 이력. 개인 랭킹에서는 `ACTIVE`가 아니라서 저절로 빠진다.
- 탈퇴한 계정: 받아 둔 Access 토큰은 `401 UNAUTHORIZED`, 다른 기기의 Refresh 토큰은 `401 INVALID_REFRESH_TOKEN`, 같은 이메일·비밀번호 로그인은 `401 INVALID_CREDENTIALS`. 같은 이메일로 새로 가입할 수 있고 새 계정으로 본다.
- 거절: `400 WITHDRAW_PASSWORD_MISMATCH`(비밀번호 틀림. 401이 아니라 프런트가 로그인 만료로 읽지 않는다), `409 WITHDRAW_ADMIN_NOT_ALLOWED`(관리자), `409 WITHDRAW_GAME_IN_PROGRESS`(진행 중인 판). 정지된 회원은 접근 규칙이 먼저 막아 `403 ACCOUNT_SUSPENDED`다.
- 커밋 뒤에는 빠른 대전 대기열과 열어 둔 친선전 방도 정리한다(정지와 같은 방식).

### 토큰

| | Access 토큰 | Refresh 토큰 |
| --- | --- | --- |
| 형태 | JWT (HS256). `sub`=회원 ID, `role`=USER/ADMIN(화면 표시용 참고값, 권한 판단에는 쓰지 않는다). 이메일·닉네임·계정 상태는 넣지 않는다 | 무작위 문자열(43자), JWT 아님 |
| 유효 기간 | 30분 | 14일 |
| 전달 | 응답 본문 `accessToken`. 클라이언트는 메모리에만 보관한다 | `refresh_token` 쿠키 (`HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/auth`). 본문에는 없다 |
| 저장 | 서버에 저장하지 않는다 | Redis에 SHA-256 해시로만 저장 (`refresh:<해시>`) |

- **재발급할 때마다 교체한다.** Refresh 토큰은 한 번만 쓸 수 있다. 쓰는 순간(Redis `GETDEL`, 원자적) 폐기되고 새 토큰이 내려가므로, 같은 토큰으로 동시에 두 번 요청해도 한쪽만 성공한다. 쓸 수 없는 토큰으로 요청하면 `401 INVALID_REFRESH_TOKEN`과 함께 쿠키가 지워진다.
- **로그아웃해도 이미 발급된 Access 토큰은 만료(최대 30분)까지 유효하다.** 서버에 저장하지 않는 토큰이라 즉시 폐기할 수 없다. 로그아웃은 Refresh 토큰을 폐기해 더 이상 갱신하지 못하게 한다. 재발급 시점에 정지된 계정은 막힌다.
- 로그인 전 API(위 표)는 `Authorization` 헤더를 읽지 않는다. 만료된 토큰을 들고 있는 클라이언트도 로그인·재발급을 할 수 있어야 하기 때문이다.
- 클라이언트(브라우저)는 쿠키를 주고받도록 `credentials: 'include'`로 요청해야 한다.

### 접근 제어

권한은 토큰의 값이 아니라 **요청마다 DB에서 읽은 회원의 역할과 계정 상태**로 판단한다. 그래서 승인·정지·관리자 권한 회수가 토큰을 다시 받지 않아도 **바로** 반영된다. (요청당 기본키 조회 한 번. 부하가 문제가 되면 `AccountAuthenticationConverter`에 짧은 캐시를 둔다.)

| 경로 | 허용 | 거부될 때 |
| --- | --- | --- |
| `/api/auth/signup`, `login`, `refresh`, `logout` (POST), 문서, 헬스체크 | 누구나 | - |
| `/api/verifications/**` (학적 인증 신청·조회), `/api/consents/**` (약관 동의), `/api/auth/withdraw` (탈퇴) | 정지되지 않은 로그인 회원. 인증 전·심사 중·반려 상태도 포함 | 정지: `ACCOUNT_SUSPENDED` |
| `/api/admin/**` | **ACTIVE 상태의 관리자(ADMIN)** | 일반 회원·미인증 관리자: `FORBIDDEN`, 정지: `ACCOUNT_SUSPENDED` |
| **그 밖의 모든 `/api/**`** (게임, 매칭, 랭킹 등) | **학적 인증을 마친(ACTIVE) 회원** | 인증 전: `VERIFICATION_REQUIRED`, 정지: `ACCOUNT_SUSPENDED` |

| 에러 코드 | HTTP | 뜻 | 프런트 처리 |
| --- | --- | --- | --- |
| `UNAUTHORIZED` | 401 | 로그인하지 않았거나 토큰이 잘못·만료됨 | 재발급 시도 후 실패하면 로그인 화면 |
| `VERIFICATION_REQUIRED` | 403 | 학적 인증을 마치지 않음 (인증 전·심사 중·반려) | 인증 상태 화면으로 안내 |
| `ACCOUNT_SUSPENDED` | 403 | 정지된 계정 | 정지 안내 화면 |
| `FORBIDDEN` | 403 | 권한 없음 (예: 일반 회원이 관리자 API 호출) | 오류 안내 |

- **새 API는 기본적으로 ACTIVE 회원만 쓸 수 있다.** 목록에 없는 경로도 같다(인증 전 회원에게는 경로가 있는지 없는지도 알려주지 않고 먼저 막는다). 온보딩 중에도 필요한 API는 `SecurityConfig`의 `ONBOARDING_PATHS`에, 로그인 없이 열 API는 `permitAll` 규칙에 추가한다.
- 관리자 계정은 아직 만드는 API가 없다. DB에서 직접 `role = 'ADMIN'`, `account_status = 'ACTIVE'`로 지정한다.

### 환경변수

| 이름 | 용도 |
| --- | --- |
| `JWT_SECRET` | Access 토큰 서명 키. **32바이트 이상**, 없거나 짧으면 서버가 뜨지 않는다. `local` 프로파일에는 개발용 기본값이 있다. 개발·운영 서버는 따로 만든 값을 쓴다 |
| `GAME_FLAT_PROBABILITY` | 윷가락 하나의 평평한 면이 나올 확률(0 초과 1 미만, 기본 0.5). 올리면 윷·걸이 늘고 모가 줄어든다. 범위를 벗어나면 서버가 뜨지 않는다 (`ubnori.game.flat-probability`) |

```bash
openssl rand -base64 48   # 서버용 JWT_SECRET 만들기
```

키를 바꾸면 이미 발급된 Access 토큰이 모두 무효가 된다(Refresh 토큰은 영향 없음).

## CORS (프런트 연동)

프런트와 API는 주소(출처)가 달라서, 허용한 프런트 출처만 브라우저에서 `/api/**`를 부를 수 있게 한다. 쿠키(Refresh 토큰)를 주고받기 때문에 모든 출처를 허용(`*`)할 수 없고 출처를 정확히 나열한다.

| 환경변수 | 용도 |
| --- | --- |
| `CORS_ALLOWED_ORIGINS` | 허용할 프런트 출처. 쉼표로 여러 개 (`https://app.example.com,https://admin.example.com`). `local`은 기본값 `http://localhost:5173`(Vite 개발 서버). **개발·운영 서버는 반드시 지정한다.** 비어 있으면 다른 출처의 브라우저 요청이 모두 막힌다(서버는 경고 로그를 남긴다) |

- 출처는 `스킴://호스트[:포트]`만 적는다. 와일드카드(`*`, `https://*.example.com`), 끝 슬래시, 경로가 있으면 **서버가 뜨지 않는다.** 포트·스킴·도메인 하나라도 다르면 다른 출처다(`http://localhost:5174`, `https://localhost:5173`는 허용되지 않는다).
- 허용 범위: 메서드 `GET POST PUT PATCH DELETE OPTIONS`, 요청 헤더 `Authorization`, `Content-Type`, `X-Request-Id`, 쿠키 포함, 사전 요청 결과 1시간 캐시. 응답 헤더 `X-Request-Id`는 프런트가 읽을 수 있다. `/api/**`에만 적용된다.
- 로그인 전에 브라우저가 먼저 보내는 사전 요청(`OPTIONS`)은 인증 없이 통과하고, `401`·`403` 응답에도 CORS 헤더가 붙는다. 허용되지 않은 출처는 `403 Invalid CORS request`(JSON이 아닌 문장)로 막힌다.

**프런트 주의**
- 쿠키를 주고받도록 요청한다: `fetch(url, { credentials: 'include' })`, axios는 `withCredentials: true`.
- Refresh 쿠키는 `SameSite=Strict`라서 프런트와 API가 **같은 사이트**(예: `localhost` ↔ `localhost`, `app.ubnori.com` ↔ `api.ubnori.com`)일 때만 전송된다. 배포 도메인은 이 조건에 맞춘다.
- 배포 후 ALB 뒤에서 같은 출처 요청(예: 개발 서버의 Swagger UI)이 `403 Invalid CORS request`로 막히면, 서버가 `X-Forwarded-Proto`를 읽지 못해 스킴을 `http`로 오인한 것이다. 그때 인프라 쪽에서 전달 헤더 설정을 확인한다.

## 학적 인증 API

### 증명서 업로드 (S3)

증명서는 **서버를 거치지 않고** 브라우저가 S3에 직접 올린다. 서버는 서명된 업로드 URL만 만들어 준다.

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| POST | `/api/verifications/upload-url` | 업로드 URL 발급. 정지되지 않은 로그인 회원이면 된다(인증 전·심사 중·반려 포함) |

요청 `{"contentType": "application/pdf", "sizeBytes": 123456}` → 응답 `data`:

- `uploadUrl`: 이 주소로 `PUT` 요청을 보내 파일을 올린다. **5분간** 유효하다.
- `headers`: PUT 요청에 **그대로 실어야 하는** 헤더(`Content-Type`). 다르면 S3가 거절한다. `Content-Length`는 브라우저가 파일 크기로 자동으로 붙인다.
- `key`: 올린 파일의 저장 키(`verifications/{회원 번호}/{무작위 UUID}.{pdf|jpg|png}`). 인증 신청 때 서버에 알려 준다.
- `expiresAt`: URL 만료 시각.

- **PDF, JPG, PNG만, 10MB 이하.** 종류와 크기를 서명에 묶어서, 요청과 다른 파일을 올리면 S3가 거절한다. 검증에 실패하면 `400 INVALID_INPUT`과 필드별 사유(`contentType`, `sizeBytes`)가 내려간다.
- 설정: `STORAGE_BUCKET`(버킷 이름, **필수** — 없으면 서버가 뜨지 않는다. `local`은 `ubnori-local`), `STORAGE_REGION`(기본 `ap-northeast-2`). 개발·운영은 `endpoint`와 키 없이 AWS 기본 자격 증명(서버에 붙인 IAM 역할)으로 서명한다. 그 역할에는 이 버킷의 `s3:PutObject` 권한이 있어야 한다.
- **S3 버킷 쪽에서 해야 할 일(인프라)**: 브라우저가 직접 올리려면 버킷에 프런트 출처를 허용하는 CORS 설정(`PUT`, `Content-Type` 헤더)이 필요하고, 업로드만 하고 인증 신청을 하지 않은 파일이 쌓이지 않도록 `verifications/` 아래 오래된 객체를 지우는 수명 주기 규칙이 필요하다.

### 인증 신청과 현황

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| POST | `/api/verifications` | 학적 인증 신청, 학적 상태 변경 신청. 정지되지 않은 로그인 회원 |
| GET | `/api/verifications/me` | 내 학적 인증 현황 |

**신청** 요청 `{"universityId": 2, "academicStatus": "ENROLLED|ON_LEAVE|GRADUATED", "documentKeys": ["verifications/…pdf"]}` → `201`, 응답은 현황과 같은 형식. 흐름은 `업로드 URL 발급 → S3에 PUT → 신청` 이다.

- **최초 인증**: 인증 전(`PENDING_VERIFICATION`)이거나 반려(`REJECTED`)된 회원이 신청하면 계정이 **`UNDER_REVIEW`** 가 된다. 반려 후 재제출은 **새 신청**이 쌓이고 지난 신청은 기록으로 남는다. 회원당 심사 대기 신청은 하나뿐이다.
- **학적 상태 변경**: 인증을 마친(`ACTIVE`) 회원이 신청하면 **계정은 `ACTIVE` 그대로**라 심사하는 동안에도 게임을 할 수 있다. `universityId`는 **지금 학교**여야 하고(학교 변경은 지원하지 않는다), `academicStatus`는 지금과 달라야 한다. 학교가 비활성화돼도 그 학교 회원은 바꿀 수 있다. 약관 동의와 파일 검사는 최초 인증과 같다. 승인하면 학적 상태만 바뀌고, 반려하면 회원 정보는 바뀌지 않으며 다시 신청할 수 있다. 학교 없이 `ACTIVE`인 계정(관리자 등)은 `ALREADY_VERIFIED`.
- 파일 키(1~3개)는 클라이언트가 보낸 값이라 서버가 다시 확인한다: **이 회원의 업로드 경로인지**, S3에 실제로 있는지, PDF·JPG·PNG에 10MB 이하인지, 이미 다른 신청에 쓴 파일이 아닌지. **해시(SHA-256)는 서버가 S3에서 파일을 읽어 계산**해 저장한다(중복 증명서 탐지용).
- **서류 종류(재학·휴학·졸업증명서)가 학적 상태와 맞는지는 서버가 확인하지 않는다.** 파일 내용을 읽지 않기 때문이고, 관리자가 심사에서 확인해 맞지 않으면 `WRONG_DOCUMENT_TYPE`으로 반려한다.
- 신청하는 동안 회원 행을 잠가(`SELECT … FOR UPDATE`) 버튼을 두 번 눌러도 한 건만 저장된다. S3 확인·해시 계산은 트랜잭션 **밖**에서 먼저 해서 느린 S3가 DB 잠금을 붙들지 않는다.

**현황** 응답: `accountStatus`, 지금 인증된 학교·학적 상태 `current`(`universityId`, `universityName`, `academicStatus`; 인증 전이면 `null`. 변경 신청이 대기·반려여도 그대로이므로 화면은 이 값을 내 학교로 보여 준다), 가장 최근 신청 `request`(`id`, `type`: INITIAL/STATUS_CHANGE, `status`: SUBMITTED/APPROVED/REJECTED, `universityId`, `universityName`, `academicStatus`, `submittedAt`, `reviewedAt`, `rejectReason`, `rejectMemo`). 한 번도 신청하지 않았으면 `request`는 `null`. 시각은 UTC ISO-8601이다. 반려 사유(`rejectReason`: UNREADABLE, SCHOOL_MISMATCH, WRONG_DOCUMENT_TYPE, ISSUE_DATE_EXPIRED, SUSPECTED_FORGERY, OTHER)는 `REJECTED`일 때만 채워진다.

| 에러 코드 | 상태 | 뜻 |
| --- | --- | --- |
| `VERIFICATION_IN_REVIEW` | 409 | 이미 심사 중 |
| `ALREADY_VERIFIED` | 409 | 학교 없이 `ACTIVE`인 계정이라 바꿀 학적 정보가 없음 |
| `UNIVERSITY_CHANGE_NOT_ALLOWED` | 400 | 변경 신청의 학교가 지금 학교와 다름 |
| `SAME_ACADEMIC_STATUS` | 400 | 변경 신청의 학적 상태가 지금과 같음 |
| `CONSENT_REQUIRED` | 428 | 필수 약관에 동의하지 않음(또는 문서 버전이 올라 다시 동의해야 함). 동의 화면으로 안내 |
| `INVALID_UNIVERSITY` | 400 | 없거나 참여하지 않는 학교 |
| `INVALID_DOCUMENT` | 400 | 쓸 수 없는 파일(남의 파일, 올리지 않음, 종류·크기 위반, 이미 쓴 파일, 중복). 사유는 `message` |
| `STORAGE_UNAVAILABLE` | 503 | 파일 저장소에 연결하지 못함. 잠시 뒤 다시 시도 |
| `INVALID_INPUT` | 400 | 필수 값 누락, 파일 0개 또는 4개 이상 등(필드별 사유 포함) |

## 약관 동의 API

증명서(개인정보)를 받기 전에 필수 약관 3종(`TERMS_OF_SERVICE` 이용약관, `PRIVACY_POLICY` 개인정보처리방침, `DOCUMENT_COLLECTION` 증명서 수집·이용)에 동의해야 한다. 정지되지 않은 로그인 회원이 쓴다.

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/api/consents/me` | 동의 현황: `allAgreed`와 문서별 `{type, version, agreed, agreedAt}` |
| POST | `/api/consents` | 필수 3종을 **현재 버전 그대로** 보내 동의. `{"items":[{"type":"TERMS_OF_SERVICE","version":"2026-11-06"}, …]}` |

- 문서 버전은 서버가 정한다(`ConsentPolicy`). 화면은 `GET /me`의 `version`을 그대로 돌려보낸다. 항목이 빠지거나 중복이거나 버전이 현재와 다르면 `INVALID_CONSENT`(409)로 거절하고 아무것도 저장하지 않는다(옛 화면에서 한 동의를 막는다). 이때 현황을 다시 불러온다.
- 동의는 `user_consent`에 **쌓기만 한다**(수정·삭제 없음). 같은 회원·문서·버전은 한 건만 남고(`INSERT IGNORE`), 다시 보내도 안전하며 처음 동의 시각이 보존된다. 문서 버전을 올리면 그 문서는 다시 미동의가 되고, 다시 동의하면 새 행이 더해진다.
- **학적 인증 신청(`POST /api/verifications`)은 현재 버전 동의를 모두 마친 회원만** 할 수 있다. 아니면 `CONSENT_REQUIRED`(428). 증명서 업로드 URL 발급은 동의 여부를 따지지 않는다(신청 단계에서 막으며, 동의 화면이 업로드 화면보다 앞에 온다).

## 관리자 2단계 인증 (TOTP)

관리자 API(`/api/admin/**`)는 비밀번호 로그인만으로는 열리지 않는다. **관리자는 인증 앱(구글 OTP, Authy 등)의 6자리 코드(TOTP)를 한 번 더 입력해야** 한다. 일반 회원은 영향이 없다.

**흐름**

1. 관리자가 평소처럼 로그인한다(`POST /api/auth/login`). 이 토큰으로 `/api/admin/**`를 부르면 **403** — 등록 전이면 `MFA_SETUP_REQUIRED`, 등록했는데 이 로그인에서 코드를 입력하지 않았으면 `MFA_REQUIRED`. 프런트는 이 코드로 등록 화면과 코드 입력 화면 중 알맞은 곳으로 안내한다.
2. **처음 한 번 등록**: `POST /api/auth/mfa/setup` → `{secret, otpauthUri}`. `otpauthUri`를 QR로 그려 앱으로 읽게 하고(QR을 못 읽으면 `secret`을 직접 입력), 앱에 나온 코드를 `POST /api/auth/mfa/enable {"code":"123456"}`로 보내 등록을 끝낸다.
3. **그 뒤 로그인마다**: 로그인 후 `POST /api/auth/mfa/verify {"code":"123456"}`.
4. `enable`/`verify`가 성공하면 **새 Access 토큰(`mfa` 표시)과 Refresh 쿠키**를 받는다. 이 토큰으로 관리자 API가 열린다. 프런트는 받은 토큰으로 바꿔 쓴다.

| 메서드 | 경로 | 누가 | 설명 |
| --- | --- | --- | --- |
| POST | `/api/auth/mfa/setup` | 로그인한 ACTIVE 관리자 | 등록 시작. 비밀키를 새로 만든다(이미 등록을 마쳤으면 409 `MFA_ALREADY_ENABLED`) |
| POST | `/api/auth/mfa/enable` | 〃 | 코드를 확인해 등록을 마치고 인증 토큰을 받는다 |
| POST | `/api/auth/mfa/verify` | 〃 | 등록한 관리자가 코드를 입력해 인증 토큰을 받는다 |

| 에러 코드 | 상태 | 뜻 |
| --- | --- | --- |
| `MFA_SETUP_REQUIRED` | 403 | 2단계 인증을 아직 등록하지 않았다 |
| `MFA_REQUIRED` | 403 | 등록은 했지만 이 로그인에서 코드를 입력하지 않았다(또는 유효 시간이 지났다) |
| `INVALID_MFA_CODE` | 400 | 코드가 틀렸거나 이미 쓴 코드이다 |
| `MFA_LOCKED` | 429 | 코드를 여러 번 틀려 잠겼다. 잠금이 풀릴 때까지는 맞는 코드도 거절한다 |
| `MFA_ALREADY_ENABLED` | 409 | 이미 등록을 마쳤다 |
| `MFA_NOT_SET_UP` | 409 | 등록을 시작하지 않았다(`setup`을 먼저) |

**보안 규칙**

- **인증 표시는 토큰에 담기고 재발급에도 이어진다.** 코드를 입력한 시각을 Refresh 세션에 기록해 두고, 재발급(`/api/auth/refresh`)할 때 그 시각이 **12시간**(`ubnori.mfa.session-ttl`) 안이면 새 토큰에도 `mfa` 표시를 넣는다. 재발급해도 시각은 늘어나지 않으므로, 계속 쓰고 있어도 12시간이 지나면 코드를 다시 입력해야 한다. `enable`/`verify`는 지금 쓰던 Refresh 토큰을 폐기하고 새 것으로 바꾼다.
- **권한은 토큰의 표시만으로 정하지 않는다.** 등록 여부는 요청마다 DB로 읽는다. 토큰에 `mfa` 표시가 있어도 DB에 등록이 없으면(운영자가 초기화했으면) 인정하지 않아, **초기화하면 이미 받은 토큰도 바로 막힌다.** 관리자 역할도 기존처럼 요청마다 DB로 판단한다.
- **같은 코드는 한 번만 쓸 수 있다.** 마지막으로 인정한 시간 단위(30초)를 DB에 기록하고 그보다 앞서거나 같은 단위의 코드는 거절한다(가로챈 코드를 다시 보내는 공격). 한 번의 `UPDATE`로 처리해, 같은 코드를 동시에 여러 곳에서 보내도 한 번만 통과한다. 기기 시계가 조금 어긋나도 되도록 앞뒤 30초는 허용한다.
- **무차별 대입 제한**: 첫 실패부터 15분 안에 5번 틀리면(재사용 시도도 틀린 것으로 센다) 그 시간이 지날 때까지 잠근다. 성공하면 횟수를 지운다. 서버가 여러 대여도 Redis로 함께 센다. 6자리 코드는 100만 가지뿐이라 이 제한이 꼭 필요하다.
- **비밀키는 암호화해서 저장한다**(AES-256-GCM, 회원 번호를 묶어서 다른 관리자의 줄에 옮겨 붙여도 복호화되지 않는다). 키는 환경변수 **`MFA_ENCRYPTION_KEY`**(base64로 적은 32바이트)로만 받고, 없거나 길이가 틀리면 서버가 뜨지 않는다. `local`은 개발용 키가 있다. 만들기: `openssl rand -base64 32`. **이 키를 잃어버리거나 바꾸면 모든 관리자의 등록이 복호화되지 않아 전원이 다시 등록해야 한다.**
- 등록(`ENABLE_MFA`)과 코드 확인(`VERIFY_MFA`) 성공은 `admin_audit_log`에 남는다. 틀린 코드는 서버 로그(`WARN`)에만 남는다.
- 코드는 표준 TOTP(RFC 6238: HMAC-SHA1, 6자리, 30초)라서 구글 OTP, Authy, 1Password 등 어떤 인증 앱과도 호환된다. 외부 라이브러리 없이 직접 구현했고 표준 문서의 시험값으로 검증한다.

**인증 앱을 잃어버린 관리자 복구 (운영자 작업)**

복구 코드는 만들지 않았다. 앱을 잃어버리면 운영자가 DB에서 그 관리자의 등록을 지우고, 관리자가 로그인해 `setup`부터 다시 등록한다. 지우는 즉시 이미 받은 인증 토큰도 막힌다.

```sql
DELETE FROM admin_totp WHERE user_id = (SELECT id FROM users WHERE email = '관리자@example.com');
```

**알아둘 점**

- **첫 등록은 비밀번호 하나로 보호된다.** 관리자 계정을 만든 직후, 등록하기 전에는 비밀번호만 알면 누구든 자기 인증 앱을 등록할 수 있다. 관리자 계정은 만들자마자 바로 등록한다(이후에는 `setup`이 409로 막힌다).
- 로그인에 성공한 관리자의 일반 토큰(30분)으로도 `setup`/`enable`/`verify`는 부를 수 있다(이 API로 인증을 마치는 것이므로). 코드는 모르면 통과할 수 없다.
- 관리자가 아니거나 ACTIVE가 아닌 계정은 이 API를 쓸 수 없다(403, 정지된 계정은 `ACCOUNT_SUSPENDED`).

### 관리자: 심사 목록·상세

`/api/admin/**`이라 **ACTIVE 상태의 관리자만** 부를 수 있다(일반 회원 403 `FORBIDDEN`, 정지된 관리자 403 `ACCOUNT_SUSPENDED`).

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/api/admin/verifications?status=&page=&size=` | 신청 목록. **오래된 신청부터**(접수 시각, 같으면 번호 순) |
| GET | `/api/admin/verifications/{id}` | 신청 상세 |
| GET | `/api/admin/verifications/{id}/documents/{documentId}` | 증명서 열람 링크 발급(열람 기록이 남는다) |
| POST | `/api/admin/verifications/{id}/approve` | 승인 |
| POST | `/api/admin/verifications/{id}/reject` | 반려(사유 코드 + 메모) |

- 목록: `status`는 `SUBMITTED`(기본, 심사 대기)·`APPROVED`·`REJECTED`, `page`는 0부터, `size`는 1~50(기본 20). 응답 `data`는 `items`, `page`, `size`, `totalElements`, `totalPages`. 항목에는 신청 번호, 상태, 종류(`type`: INITIAL/STATUS_CHANGE), 학적 상태, 학교, 신청자 번호·닉네임, 접수 시각이 있다(이메일 같은 개인정보는 상세에만).
- 상세: 신청자(번호, 닉네임, **이메일**, 현재 계정 상태, 현재 학적 상태), 신청 종류(`type`), 학교, 학적 상태, 접수·심사 시각, 심사한 관리자 닉네임, 반려 사유, **증명서 목록**(`id`, `contentType`, `uploadedAt`, `purged`, `duplicates`). 파일 키(저장 위치)는 내려가지 않는다. 파일은 문서 번호로 열람용 URL(#15)을 받아 본다. `purged`가 true면 보관 기간이 지나 파기한 파일이다.
- 목록은 신청자와 학교를 한 번에 읽고(항목마다 조회하지 않는다), (상태, 접수 시각) 인덱스로 정렬 없이 읽는다.

### 관리자: 중복 증명서 경고

같은 증명서를 여러 계정이 돌려 쓰는 **대리 인증**을 심사자가 알아차리도록, 상세의 문서마다 `duplicates`에 **내용이 똑같은 파일(SHA-256 해시가 같은 파일)이 올라온 다른 신청**을 담는다. 이 정보는 승인·반려 응답에도 들어 있다.

- 항목: `requestId`, `documentId`, `applicantId`, `applicantNickname`, `status`(그 신청의 상태), `submittedAt`, **`sameApplicant`**. `sameApplicant: true`는 같은 회원의 다른 신청(예: 반려된 뒤 같은 파일을 다시 올림)이고, **`false`는 다른 회원이 같은 파일을 썼다는 뜻이라 더 주의해서 본다.** 최신 순이며 최대 50건까지 준다.
- **경고만 하고 막지 않는다.** 자동으로 신청을 거절하지 않고 심사자가 판단한다(같은 사람이 계정을 새로 만들어 정상적으로 다시 신청하는 경우가 있어서). 중복이 있어도 승인·반려는 그대로 된다.
- 해시는 신청할 때 서버가 S3에서 파일을 읽어 직접 계산한 값이다(클라이언트가 보낸 값이 아니다). **보관 기간이 지나 파일을 파기한 문서도 해시가 남아 있어** 함께 비교된다. 같은 신청 안에서 같은 파일을 두 번 붙인 것은 중복으로 보지 않는다.
- 조회는 신청당 쿼리 한 번이다((`sha256`) 인덱스를 쓴다).
- 한계: **내용이 한 바이트라도 다르면 못 잡는다.** 같은 증명서를 다시 스캔하거나 사진으로 다시 찍거나 PDF를 다시 저장한 것은 해시가 달라 중복으로 나오지 않는다. 이런 변형까지 잡으려면 이미지 유사도 같은 별도 기술이 필요하다.

### 관리자: 증명서 열람

증명서는 상세 응답의 문서 번호(`documents[].id`)로 **5분간 유효한 임시 링크**를 받아 본다(`ubnori.storage.view-url-ttl`). 응답 `data`: `url`(GET으로 파일이 열린다), `contentType`, `expiresAt`. 링크가 만료되면 다시 발급받는다.

- **발급할 때마다 `admin_audit_log`에 기록**한다: 관리자, 행동(`VIEW_DOCUMENT`), 대상(`VERIFICATION_DOCUMENT` + 문서 번호), 신청 번호(`detail`), **IP**(`ip_address`), 시각. 기록과 링크 발급은 **한 트랜잭션**이라, 링크 발급이 실패하면 기록도 남지 않고 기록이 저장되지 않으면 링크도 나가지 않는다. 파기·권한 오류·없는 문서처럼 링크가 나가지 않은 요청은 기록하지 않는다.
- 신청 번호와 문서 번호가 짝이 맞지 않으면 404, 이미 파기한 문서는 **410 `DOCUMENT_PURGED`**. 응답에는 `Cache-Control: no-store`가 붙는다.
- 링크는 파일이 스스로 밝히는 종류를 믿지 않고 우리가 아는 종류(`response-content-type`)로, 내려받기 대신 화면에서 보게(`inline`) 연다.
- **IP는 서버가 직접 받은 연결의 주소(`getRemoteAddr`)다.** ALB 같은 프록시 뒤에서는 프록시의 주소가 찍히므로, 배포할 때 톰캣의 전달 헤더 처리(`server.forward-headers-strategy=native`와 신뢰할 프록시 범위)를 켜야 실제 접속 IP가 남는다. 신뢰하지 않는 프록시가 보낸 `X-Forwarded-For`를 그대로 믿으면 IP를 속일 수 있어서 코드에서 헤더를 직접 읽지 않는다. (인프라 작업)

### 관리자: 승인·반려

| 처리 | 신청 | 신청자 계정 | 증명서 |
| --- | --- | --- | --- |
| 승인(최초) | `APPROVED`, 심사자·심사 시각 | **`ACTIVE`**, 신청한 학교·학적 상태가 `users.university_id`·`academic_status`로 확정 | 파기 예정 = 심사 시각 + 30일 |
| 반려(최초) | `REJECTED`, 사유 코드·메모 | **`REJECTED`**(학교·학적 상태는 확정하지 않음). 새 신청으로 다시 신청할 수 있다 | 파기 예정 = 심사 시각 + 30일 |
| 승인(학적 상태 변경) | `APPROVED`, 심사자·심사 시각 | `ACTIVE` 그대로, `users.academic_status`만 바뀜 | 파기 예정 = 심사 시각 + 30일 |
| 반려(학적 상태 변경) | `REJECTED`, 사유 코드·메모 | 바뀌지 않음. 다시 신청할 수 있다 | 파기 예정 = 심사 시각 + 30일 |

- 반려 요청: `{"reason": "...", "memo": "..."}`. `reason`은 `UNREADABLE`(판독 불가), `SCHOOL_MISMATCH`(학교 불일치), `WRONG_DOCUMENT_TYPE`(서류 종류 오류), `ISSUE_DATE_EXPIRED`(발급일 만료), `SUSPECTED_FORGERY`(위·변조 의심), `OTHER`(기타). **`OTHER`일 때 `memo`는 필수**(오류는 `memo` 칸에 붙는다), 메모는 500자 이하. 응답은 처리된 신청 상세(조회 API와 같은 형식).
- **한 번만 처리된다.** 같은 신청을 두 관리자가 동시에 승인·반려해도 신청 행을 잠가(`SELECT … FOR UPDATE`) 먼저 잠근 쪽만 처리하고, 나머지는 **409 `VERIFICATION_ALREADY_REVIEWED`**.
- 심사하는 사이에 신청자가 정지되는 등 계정 상태가 맞지 않게 되면(최초 인증은 `UNDER_REVIEW`, 변경 신청은 `ACTIVE`가 아니면) 승인·반려 모두 **409 `APPLICANT_NOT_UNDER_REVIEW`**(승인으로 정지를 풀어 버리지 않는다). 신청은 대기로 남는다.
- 처리할 때마다 `admin_audit_log`에 `APPROVE_VERIFICATION` / `REJECT_VERIFICATION`을 남긴다(대상은 신청 번호, 반려는 `detail`에 사유 코드, 학적 상태 변경 승인은 `승인: 재학 → 휴학`, IP 포함). 메모는 개인정보가 섞일 수 있어 감사 기록에 복사하지 않는다.
- 처리가 끝나면 **`VerificationReviewedEvent`**(신청 번호, 신청자, 결과, 반려 사유)가 같은 트랜잭션에서 발행된다. 결과 메일(#17, 변경 신청은 문구가 따로 있고 링크가 `/me`)은 `@TransactionalEventListener(AFTER_COMMIT)`로 받으면 커밋된 뒤에만 보낼 수 있다.
- 이 API는 관리자 2단계 인증(위 "관리자 2단계 인증")을 마친 로그인으로만 호출된다.

### 시각 기준

DB의 시각(`LocalDateTime`)은 **서버 JVM의 시간대와 상관없이 서울 시각**으로 저장한다(`Times.now()`, 생성·수정 시각도 같은 기준). API는 이를 UTC `Instant`로 바꿔 내린다. `LocalDateTime.now()`를 직접 쓰면 JVM이 UTC인 서버에서 9시간 어긋나므로, 시각을 만들 때는 항상 `Times.now()`를 쓴다.

## 증명서 자동 파기

심사가 끝난 증명서는 **30일 뒤 원본 파일을 지우고 메타데이터만 남긴다.** 파기 예정일(`purge_at`)은 승인·반려할 때 정해지고(심사 시각 + 30일), 정기 작업이 지난 문서를 S3에서 지운 뒤 `purged_at`을 기록한다.

- **실행 시각**: 매일 새벽 4시(서울 시각). `PURGE_CRON`(초 분 시 일 월 요일)으로 바꾸고, `-`로 두면 끈다. 이미 지나 있던 문서는 다음 실행에서 처리된다.
- **남는 것**: `s3_key`, 해시(`sha256`), `purge_at`, `purged_at`. 해시를 남기는 이유는 파기 뒤에도 같은 증명서의 재사용을 알아내기 위해서다(#19). 파기된 문서는 관리자 상세에서 `purged: true`이고, 열람 링크는 **410 `DOCUMENT_PURGED`**.
- **한 건씩 처리**: 문서마다 짧은 트랜잭션으로 그 행을 잠그고(`SELECT … FOR UPDATE SKIP LOCKED`) **S3를 먼저 지운 뒤 기록**한다. 서버가 여러 대여도 같은 파일을 두 번 처리하지 않고, 느린 S3가 잠금을 오래 붙들지 않는다. 기록하다 실패하면 다음 실행이 다시 지운다(S3 삭제는 이미 없어도 성공). 반대 순서(기록부터)는 삭제가 실패했을 때 파일이 영원히 남을 수 있어서 쓰지 않는다.
- **실패 처리**: 한 건이 실패해도 나머지는 계속하고, 실패한 건은 기록이 없어 다음 실행에서 다시 시도된다. 실패는 `증명서 파일을 지우지 못했습니다` 오류 로그로 남는다(알림을 걸어 둘 것).
- **이중 보장(인프라 작업)**: 이 작업이 멈추거나 놓쳐도 파일이 남지 않도록, S3 버킷의 `verifications/` 아래 객체에 **수명 주기(Lifecycle) 만료 규칙**을 함께 건다. 만료 규칙은 업로드한 날부터 세므로 심사 대기(목표 24시간)와 보관 30일, 여유를 더해 **60일**을 권장한다. 이 규칙은 신청하지 않고 버려진 업로드 파일(`upload-url`만 받고 신청 안 한 경우)도 함께 정리한다.

## 알림 메일

학적 인증 심사 결과(승인·반려)를 신청자의 이메일로 알린다.

- **언제 보내나**: 심사가 **커밋된 뒤에만**, **별도 스레드**(`mail-*`)에서 보낸다. 심사가 롤백되면 메일은 나가지 않고, 메일 서버가 느리거나 재시도로 기다려도 관리자의 승인·반려 요청은 늦어지거나 실패하지 않는다. 메일을 끝내 보내지 못해도 심사 결과는 그대로이고 신청자는 `GET /api/verifications/me`로 결과를 볼 수 있다(서버는 오류 로그를 남긴다).
- **재시도**: 일시적인 오류(SES 속도 제한 429, 서버 오류 5xx, 연결 오류)는 최대 3번(처음 포함), 2초 → 10초 간격으로 다시 보낸다. 주소 거절 같은 요청 자체의 오류(4xx)는 다시 보내도 같아서 바로 포기한다. 재시도는 메모리에서만 하므로 재시도 도중에 서버가 내려가면 그 메일은 사라진다(서버는 내려갈 때 진행 중인 발송을 최대 30초 기다린다). 유실이 문제가 되면 보낼 메일을 DB에 쌓아 두는 방식으로 바꾼다.
- **방식(`ubnori.mail.provider`)**: `LOG`는 보내지 않고 내용을 서버 로그로만 남긴다(**로컬 전용**, 받는 사람 주소와 본문이 그대로 찍힌다). `SES`는 AWS SES로 보낸다(개발·운영). 방식에 기본값이 없어서 `MAIL_PROVIDER`가 비어 있으면 서버가 뜨지 않는다(개발·운영에서 로그 대체로 돌아 메일이 조용히 안 나가는 일을 막는다). `local` 프로파일은 `LOG`, `dev` 프로파일은 `SES`다.
- **설정**: `MAIL_FROM`(보내는 주소, SES에서 인증한 주소), `APP_URL`(메일 속 링크가 가리킬 프런트 주소, 끝 슬래시 없이), `MAIL_REGION`(기본 `ap-northeast-2`), `MAIL_PROVIDER`. 로컬은 `APP_URL` 기본값이 `http://localhost:5173`이다.
- **문구**: `src/main/resources/mail/`의 텍스트 파일(`verification-approved.txt`, `verification-rejected.txt`)에서 `{{이름}}` 자리를 채운다. 문구만 고치려면 이 파일만 수정하면 된다. 값이 빠진 자리가 있으면 빈칸으로 보내지 않고 오류를 낸다. 본문은 **일반 텍스트**라 관리자가 쓴 반려 메모가 마크업으로 해석되지 않는다. 반려 사유별 안내 문구는 `VerificationResultMailComposer`에 있다(사유 코드를 더하면 컴파일 오류로 알려 준다).
- **인프라에서 해야 할 일**: ① SES에서 보내는 주소(또는 도메인)를 인증한다. ② SES **샌드박스**에서는 인증한 주소로만 보낼 수 있으므로 운영 전에 **프로덕션 액세스**를 신청한다. ③ 서버의 IAM 역할에 `ses:SendEmail` 권한을 준다. ④ 도메인 인증 시 SPF·DKIM을 설정해 스팸함으로 가지 않게 한다. ⑤ 로그의 `심사 결과 메일을 보내지 못했습니다` 오류에 알림을 건다.

## 학교 API

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/api/universities?query=` | 참여 학교 목록·검색. **로그인 없이** 부를 수 있다 |
| GET | `/api/universities/{id}/symbol` | 학교 심볼 이미지(PNG). **로그인 없이** 부를 수 있다 |

- 활성 학교만, 이름순, **최대 300개**. `query`가 있으면 이름이나 약칭에 들어간 학교만 찾는다 (영문은 대소문자 구분 없음, 최대 30자). `%`, `_` 는 와일드카드가 아니라 문자 그대로 찾는다.
- 응답: `id`, `name`, `shortName`, `primaryColor`(#RRGGBB), `symbolUrl`, `mascot`(`name`, `imageUrl`, `pieceSpriteUrl`). `symbolUrl`은 `/api/universities/{id}/symbol?v=…` 꼴의 **API 서버 기준 경로**이고 심볼이 없으면 `null`이다(심볼이 바뀌면 `v`가 바뀐다). 마스코트를 아직 등록하지 않은 학교는 `mascot`이 `null`이다. 학교마다 마스코트가 여러 개(스킨)면 가장 먼저 등록한 것이 기본이다. 학교 이메일 도메인은 내보내지 않는다.
- 로그인 전 화면(랜딩, 온보딩의 학교 검색)이 부르는 API라서 만료된 `Authorization` 헤더가 붙어 있어도 읽지 않는다. 심볼 이미지도 같다.
- 심볼 응답은 `Content-Type: image/png`, `Cache-Control: public, max-age=86400`이다. 심볼이 없거나 차단한 학교·없는 학교·저장소에 파일이 없는 경우는 404 `SYMBOL_NOT_FOUND`.

### 학교 데이터와 심볼

**학교 목록**(이름·약칭·대표 색, 139곳)은 `db/reference/V7__register_universities.sql`로 모든 환경에 들어간다. 이름은 '2026년 고등교육기관 주소록(2026.4.1.)'을 따른다. 테스트 DB에는 적용하지 않는다. **Flyway 버전 번호는 `db/migration`과 `db/reference`가 함께 쓴다.** 적용된 파일은 고치지 않고, 학교를 더하거나 바꿀 때는 새 번호의 파일을 만든다.

**심볼 이미지는 레포에 커밋하지 않는다**(이 레포는 공개이고 학교 심볼은 대개 학교의 상표다). 원본 문서도 마찬가지다. 저장소(S3)에만 올린다.

1. 문서에서 꺼낸다(macOS, `pip install pillow`, SVG가 있으면 `brew install librsvg`). 출력 폴더는 Git 작업 폴더 밖의 **빈 폴더**여야 한다. 문서에 없거나 새것으로 바꿀 심볼은 **문서와 같은 폴더**에 `<학교 이름> 심볼.svg`(또는 `.png`)로 두면 그 파일을 쓴다. 지금은 `국립경국대학교 심볼.svg`가 필요하다(문서에는 이름이 바뀌기 전의 심볼만 있어, 파일이 없으면 이 학교는 심볼 없이 나온다). 심볼은 256×256, 256색 PNG로 저장한다(139개 약 1.7MB). 그림을 직접 만들어 넣어도 가져오기는 되지만, 용량을 줄이려면 이 도구를 거친다.

```bash
python3 tools/symbols/extract_symbols.py "<대학교 심볼 모음.docx>" <출력 폴더>
```

2. 서버를 한 번 띄워 올린다. 폴더의 `<학교 이름>.png`(256×256, 512KB 이하)를 올리고 학교에 심볼 키를 적는다. 몇 번을 실행해도 결과가 같고, 저장소를 비웠으면(S3Mock 컨테이너를 지운 경우 등) 다시 실행하면 된다. 로그의 `학교 심볼 가져오기:` 줄에 올린 수와, 짝이 없는 이름·거절한 파일이 나온다. 파일 이름이 한글이므로 서버의 로캘이 UTF-8이어야 한다.

```bash
./gradlew bootRun --args='--ubnori.symbols.import-dir=<출력 폴더의 절대 경로>'
```

도구의 테스트는 CI에 포함되지 않는다. 도구를 고치면 직접 돌린다.

```bash
python3 -m unittest discover -s tools/symbols
```

**학교가 심볼 사용 중단을 요청하면** DB에서 그 학교를 차단한다.

```sql
UPDATE university SET symbol_blocked = TRUE WHERE name = '<학교 이름>';
```

- 목록과 대전 상대 정보의 `symbolUrl`이 `null`이 되고 이미지 경로는 404가 된다. 이미 이미지를 받아 간 브라우저에는 최대 하루 남을 수 있다.
- 가져오기는 이 학교를 올리지 않고 로그의 `차단한 학교`에 이름을 남긴다. 예전에 꺼낸 폴더를 다시 가져와도 되살아나지 않는다.
- 다시 쓰게 되면 `FALSE`로 되돌린다.
- 저장소의 파일까지 지워 달라고 하면 `symbol_key` 값의 객체를 지운다.

배포 환경에서는 서버의 IAM 역할에 버킷의 `symbols/*`에 대한 `s3:GetObject`·`s3:PutObject` 권한이 있어야 한다.

### 개발용 임시 학교 데이터

`local`과 `dev` 프로파일에서는 서버가 시작될 때 **샘플 학교 3곳**(샘플대학교 한울·새빛·푸른)과 마스코트가 자동으로 들어간다. 이 데이터는 `db/seed-sample/R__sample_universities.sql`에만 있고 **운영(`prod`)에는 적용되지 않는다.**

- 반복 실행 마이그레이션(`R__`)이라 파일을 고치면 다음 기동 때 다시 실행되고, 몇 번 실행해도 결과가 같다. 샘플 학교가 아닌 데이터는 건드리지 않는다.
- 마스코트 이미지(`/mascots/sample-*.svg`)는 아직 없다. 프런트의 `public/mascots/`나 S3·CloudFront에 올려야 화면에 보인다.
- 실제 참여 학교는 `db/reference`에 있다(위의 "학교 데이터와 심볼"). 샘플 학교에는 심볼이 없다.
- 테스트는 이 샘플과 실제 학교 없이 일반 마이그레이션만 적용한 DB로 돈다.

## 실시간 연결 (STOMP WebSocket)

게임 화면이 서버와 실시간으로 주고받는 통로다. 코드는 `com.ubnori.realtime`, 설계는 `docs/superpowers/specs/2026-12-02-stomp-websocket-design.md`.

### 접속과 인증

- 주소는 `ws(s)://<서버>/ws`. **순정 웹소켓만** 쓴다(SockJS 없음). 허용 출처는 CORS와 같은 `CORS_ALLOWED_ORIGINS`이고, 목록에 없는 다른 출처(서버 자신과 같은 출처는 스프링 규칙상 항상 허용)의 접속은 403이다.
- 브라우저는 웹소켓을 시작할 때 헤더(토큰)를 보낼 수 없어서, **`/ws` 접속(GET)만 로그인 없이 통과**하고 진짜 확인은 STOMP `CONNECT` 프레임에서 한다. 토큰을 주소(`?token=`)에 붙이면 접속 기록에 남으므로 쓰지 않는다.
- `CONNECT`에 `Authorization: Bearer <Access 토큰>` 헤더를 실어 보낸다. 서버는 HTTP API와 같은 방식으로 확인한다(서명·만료·발급자, 역할·상태는 DB). **ACTIVE 회원만** 들어온다. 일반 회원·관리자 모두 된다(관리자의 2단계 인증은 필요 없다).
- 성공하면 `CONNECTED`가 오고, `user-name` 헤더가 이 연결의 사용자(= 회원 번호)다. `heart-beat`는 `10000,10000`(10초).
- **`CONNECTED`를 받은 뒤에** 구독·전송한다. 그 전에 보낸 프레임은 거절된다.
- 연결할 때마다 **새 Access 토큰**을 쓴다(토큰은 30분). 이미 연결된 뒤 토큰이 만료돼도 연결은 끊지 않는다(끊김·재접속은 아래 "턴 타이머·이탈·재접속").
- 같은 계정이 탭 두 개로 연결해도 된다. 개인 메시지는 그 회원의 모든 연결에 간다.

### 실패: ERROR 프레임

실패하면 `ERROR` 프레임이 오고 **연결이 닫힌다**(스프링은 ERROR 프레임을 보내면 연결을 닫는다. 구독·전송이 거절돼도 마찬가지다). `message` 헤더가 에러 코드이고, 본문은 HTTP와 같은 공통 응답 형식(JSON)이다.

| 코드 | 언제 |
| --- | --- |
| `UNAUTHORIZED` | 토큰이 없거나 틀렸거나 만료. `CONNECT` 없이 보낸 프레임 |
| `ACCOUNT_SUSPENDED` | 정지된 계정 |
| `VERIFICATION_REQUIRED` | 학적 인증을 마치지 않은 회원 |
| `FORBIDDEN` | 허용 목록에 없는 구독·전송, 이미 인증된 연결의 두 번째 `CONNECT` |
| `GAME_NOT_FOUND`, `NOT_GAME_PLAYER` | 없는 판, 그 판의 참가자가 아닌 회원이 구독 |
| `INVALID_INPUT`, `INTERNAL_ERROR` | 읽을 수 없는 프레임, 서버 오류(원인 문구는 알리지 않는다) |

### 주소 규칙 (목록에 없으면 모두 거절)

| 동작 | 주소 | 허용 |
| --- | --- | --- |
| SUBSCRIBE | `/user/queue/<이름>` | 인증된 연결(서버가 `convertAndSendToUser`로 그 회원에게만 보낸다) |
| SUBSCRIBE | `/topic/games/<게임 번호>` | 그 판의 두 참가자만 |
| SEND | `/app/games/<게임 번호>/throw`, `/move`, `/emote`, `/sync` | 인증된 연결(참가자인지는 처리기가 확인한다) |

주소는 정확히 해석한다: 영문·숫자·`/`·`_`·`-`만, 대소문자 구분, `//`·`..`·`*`·끝 슬래시 거절. 클라이언트가 `/topic`·`/queue`·`/user/<다른 회원>/...`으로 **직접 보내는 것도 거절**한다(기본 중계기는 받은 대로 구독자에게 뿌리기 때문이다).

### 대전 이벤트 (던지기·이동·이모티콘)

설계는 `docs/superpowers/specs/2026-12-03-game-events-design.md`, 코드는 `GameEventController`·`GameMessages`. 서버만 결과를 정한다(던지기 결과도 서버가 뽑는다). 클라이언트는 요청만 보내고, **결과는 방송으로만** 받는다(요청한 사람도 같다).

| 보내는 곳 | 본문(JSON, 모든 필드 필수) | 뜻 |
| --- | --- | --- |
| `/app/games/{id}/throw` | `{"seq": 6}` | 윷을 던진다. `seq`는 내가 마지막으로 본 상태 번호 |
| `/app/games/{id}/move` | `{"seq": 7, "result": "GAE", "pieceId": 2}` | 쌓인 결과(`DO, GAE, GEOL, YUT, MO, BACK_DO`) 하나를 말(0~3)에 쓴다 |
| `/app/games/{id}/emote` | `{"emote": "GG"}` | 이모티콘을 보낸다 |

**방송** `/topic/games/{id}` — 그 판의 두 참가자에게. 같은 주소로 두 종류가 오고 `type`으로 가른다.

```json
{"type":"ACTION","gameId":"…","seq":7,"deadline":1764800020000,"serverTime":1764800000000,"auto":false,"events":[
  {"type":"MOVED","seat":0,"step":{"pieceIds":[0],"result":"DO","from":0,"path":[1],"to":1,
   "finished":false,"returnedToWaiting":false,"stackedWith":[]},
   "turn":{"pending":[],"throwsLeft":0,"bonusThrows":0}},
  {"type":"TURN_CHANGED","seat":1}]}
{"type":"EMOTED","gameId":"…","seat":1,"emote":"GG"}
```

- `ACTION` 하나가 던지기·이동 **한 번**이다. `seq`는 이 행동을 반영한 **뒤**의 상태 번호이고 행동마다 1씩 는다. `events`는 일어난 순서대로다: 이동 → 잡기 → 학년 진급 → 게임 끝 또는 차례 넘김. 종류는 `THROWN`, `MOVED`, `CAPTURED`, `GRADE_UP`, `TURN_CHANGED`, `GAME_OVER`(필드는 `GameMessages`와 `GameMessagesTest`가 글자 그대로 고정한다). 값이 없는 필드(예: 날기의 `to`)도 빼지 않고 `null`로 온다.
- `deadline`(다음 행동의 마감, 끝난 판이면 `null`)·`serverTime`·`auto`(서버가 시간 초과로 대신 한 행동이면 `true`)는 "턴 타이머·이탈·재접속"에서 설명한다.
- `EMOTED`에는 `seq`가 없다. 이모티콘은 판 상태를 바꾸지 않고 `ACTION`의 순서(`seq`)와 별개이므로, 받는 대로 보여 주고 `lastSeq`나 건너뜀 판단에는 쓰지 않는다.

**오류** `/user/queue/errors` — 요청한 사람의 연결에만. **STOMP `ERROR` 프레임이 아니라서 연결은 닫히지 않는다.**

```json
{"type":"ERROR","gameId":"…","action":"MOVE","error":{"code":"NOT_YOUR_TURN","message":"내 차례가 아닙니다."}}
```

| 코드 | 언제 |
| --- | --- |
| `INVALID_INPUT` | 본문이 틀림(필드 없음, 형식 오류, 모르는 결과·이모티콘, 숫자 범위 초과, 깨진 JSON) |
| `UNAUTHORIZED`, `ACCOUNT_SUSPENDED`, `VERIFICATION_REQUIRED` | 계정이 이 요청을 못 함. **요청마다 DB에서 다시 확인**하므로 연결한 뒤 정지돼도 막힌다 |
| `GAME_NOT_FOUND`, `NOT_GAME_PLAYER` | 없는 판, 참가자 아님 |
| `GAME_STATE_STALE`, `GAME_BUSY` | 오래된 `seq`(두 번 누름·늦게 도착한 요청), 같은 판의 다른 요청 처리 중. 오류는 `/user/queue/errors`, 행동은 판 토픽으로 와서 **서로 순서가 보장되지 않는다**: 더블클릭하면 두 번째 요청의 오류가 첫 요청의 `ACTION`보다 먼저 올 수 있다 |
| `GAME_OVER`, `NOT_YOUR_TURN`, `NOT_THROW_PHASE`, `NOT_MOVE_PHASE`, `RESULT_NOT_PENDING`, `PIECE_CANNOT_MOVE` | 규칙 위반 |
| `EMOTE_COOLDOWN` | 이모티콘 쿨다운 안에 또 보냄 |
| `INTERNAL_ERROR` | 모르는 서버 오류(원인은 알리지 않는다) |

**이모티콘**은 서버가 정한 목록의 코드만 받는다: `GOOD_LUCK`(행운을 빌어요), `NICE`(멋져요), `WOW`(대단해요), `OOPS`(아차), `THANKS`(고마워요), `SORRY`(미안해요), `CHEER`(응원해요), `GG`(수고했어요). 그림·글자는 프런트가 정한다. 같은 판의 같은 회원은 쿨다운(`ubnori.game.emote.cooldown`, 기본 2초) 안에 다시 보낼 수 없다(Redis `game:{id}:emote:{회원}`).

**클라이언트가 지킬 약속**

- 결과는 방송으로만 받는다. 요청을 보낸 뒤 방송이 올 때까지 화면을 확정하지 않는다.
- 방송은 **`seq` 순서대로** 적용한다. 번호가 건너뛰면 멈추고 `sync`로 최신 상태를 다시 받는다(아래 "턴 타이머·이탈·재접속").
- 요청에는 마지막으로 본 `seq`를 싣는다. 오류가 와도 연결은 유지된다.
- `/user/queue/errors`도 구독해 둔다.

**알아 둘 점**

- 상태는 저장됐는데 방송을 중계기에 넘기지 못한 드문 경우, 요청한 사람에게는 오류를 보내지 않고 서버 로그에 경고만 남긴다(오류로 알리면 이미 반영된 행동을 다시 하게 된다). **잡는 것은 중계기에 넘길 때의 실패뿐**이다. 넘긴 뒤 구독자에게 가는 도중의 손실은 알 수 없다. 클라이언트는 건너뛴 번호나 `GAME_STATE_STALE`로 알아채고 `sync`로 다시 받는다.
- 방송은 **잠금을 쥔 채** 보낸다(저장한 직후, 잠금을 풀기 전에 `GameActionApplied` 이벤트를 동기로 낸다). 같은 판의 방송은 사람이 한 행동이든 서버가 대신 한 행동이든 상태 번호 순서대로 나간다.
- 게임이 끝났을 때의 후속 처리(#30 결과 저장, #31 점수)는 이 이슈에 없다. 연결점은 `GameActionApplied` 이벤트다(`GameSessionService`가 잠금 안에서 낸다). 시간 초과·이탈 기권(`IDLE_FORFEIT`·`ABSENT_FORFEIT`)은 컨트롤러를 지나지 않으므로, `GAME_OVER`가 든 `Applied`는 이 이벤트에서 받아야 모두 잡힌다.
- 요청 본문은 로그에 남기지 않는다. 모르는 예외는 예외 종류만 남는다.

### 턴 타이머·이탈·재접속

설계는 `docs/superpowers/specs/2026-12-04-game-timer-design.md`, 코드는 `game.state`(`GameSessionService`·`GameTimerScanner`·`DeadlineIndex`·`GamePresence`)와 `realtime`(`PresenceTracker`·`GameBroadcaster`).

**시간 규칙**

- 던지기·이동 **한 번마다** 제한 시간(`limit`, 기본 20초)을 새로 센다. 마감은 `ACTION`의 `deadline`(서버 시각, epoch ms)으로 알려 준다. 클라이언트는 `serverTime`과 자기 시계의 차이로 남은 시간을 보정해 표시만 하고, **판정은 서버만** 한다.
- 마감이 지나고 `slack`(기본 1초, 마감 직전에 보낸 요청이 늦게 도착하는 것을 봐준다)이 더 지나면 서버가 대신 행동한다: 던지기 단계면 던지고, 이동 단계면 쌓인 결과 중 먼저 쌓인 것을 쓰고 도착까지 남은 칸이 가장 적은 말(같으면 번호가 작은 말)을 움직인다. 이 `ACTION`은 `auto: true`다.
- **같은 자리가 연달아 `max-timeouts`(기본 3)번째 시간 초과**를 하면 대신 행동하지 않고 기권패(`GAME_OVER`의 `reason: IDLE_FORFEIT`). 그 자리가 직접 행동하면 연속 횟수는 0으로 돌아간다. 상대 자리의 횟수는 건드리지 않는다.
- **이탈**: 판의 토픽을 구독한 연결이 그 회원에게 하나도 없게 되면(구독 해제·연결 끊김, 탭이 둘이면 둘 다) `grace`(기본 60초) 안에 돌아오지 않을 때 기권패(`reason: ABSENT_FORFEIT`). 두 사람 모두 없으면 이탈 마감이 더 이른 쪽(같으면 작은 자리)이 진다. 판을 만들 때 아직 아무도 들어오지 않았으므로 두 자리 모두 `grace`부터 센다.
- 끝난 판에서는 모든 마감을 지운다.

**새 메시지** (`GameMessagesTest`가 글자 그대로 고정한다)

```json
{"type":"ACTION","gameId":"…","seq":8,"deadline":1764800040000,"serverTime":1764800020100,"auto":true,"events":[…]}
{"type":"PRESENCE","gameId":"…","seat":1,"connected":false,"graceDeadline":1764800080000}
{"type":"SNAPSHOT","gameId":"…","seq":12,"serverTime":1764800000000,"mySeat":0,"currentSeat":1,
 "winnerSeat":null,"endReason":null,"turn":{"pending":["GAE"],"throwsLeft":0,"bonusThrows":0},
 "deadline":1764800019000,"sides":[[{"id":0,"state":"ON_BOARD","node":7},…],[…]],"connected":[true,false]}
```

- `PRESENCE`(판 토픽)는 한 회원의 접속 상태가 **바뀔 때만** 온다. `connected: false`면 `graceDeadline`(그 시각에 기권패)이 있고, 접속하면 `null`이다. `seq`가 없다 — `ACTION`의 순서와 상관없이 받는 대로 보여 준다(`EMOTED`와 같다).
- `SNAPSHOT`(`/user/queue/snapshot`, 요청한 사람의 연결에만)은 지금 상태 전체다. 끝난 판이면 `winnerSeat`·`endReason`이 채워지고 `deadline`은 `null`이다. 말은 `state`가 `WAITING`/`ON_BOARD`/`FINISHED`이고 `node`는 `ON_BOARD`일 때만 값이 있다.

**들어올 때·재접속할 때 (순서가 중요하다)**

1. `/user/queue/snapshot`, `/user/queue/errors`, `/topic/games/{id}`를 **구독**한다(토픽을 구독하는 순간이 접속이다).
2. `/app/games/{id}/sync`를 보낸다(본문 없음). 참가자가 아니면 `/user/queue/errors`로 `NOT_GAME_PLAYER`가 온다.
3. `SNAPSHOT`을 받으면 그 `seq`까지의 상태로 화면을 정하고, 그보다 **`seq`가 큰 `ACTION`만** 적용한다(snapshot보다 먼저 와 있던 `ACTION`은 버린다).
4. 이후 `ACTION`의 `seq`가 이전 값 + 1이 아니면(건너뜀) 적용을 멈추고 다시 `sync`한다.

구독 → `sync` 순서로 해야 그 사이의 행동을 놓치지 않는다(반대로 하면 스냅샷과 구독 사이의 행동이 빠질 수 있다). 다만 서버는 한 연결의 프레임을 여러 스레드로 처리하므로, 아주 드물게 `sync`가 구독 등록보다 먼저 처리돼 `SNAPSHOT`이 오지 않을 수 있다(스프링의 `setPreserveReceiveOrder`는 거절 프레임을 잃게 해서 쓰지 못했다). **몇 초 안에 `SNAPSHOT`이 없으면 `sync`를 다시 보낸다**(여러 번 보내도 안전하다).

**설정**

| 이름 | 기본 | 뜻 |
| --- | --- | --- |
| `ubnori.game.turn.limit` | 20s | 던지기·이동 한 번의 제한 시간 |
| `ubnori.game.turn.slack` | 1s | 마감 뒤 서버가 대신 행동하기까지 더 기다리는 시간(0 가능) |
| `ubnori.game.turn.max-timeouts` | 3 | 연달아 이 횟수째 시간 초과면 기권패(1 이상) |
| `ubnori.game.presence.grace` | 60s | 접속한 사람이 없게 된 뒤 기권패까지 |
| `ubnori.game.presence.ttl` | 60s | 연결 기록의 유효 시간(서버가 죽어 정리 못 한 기록이 사라지는 시간) |
| `ubnori.game.presence.refresh` | 20s | 서버가 자기 연결 기록을 늘리는 주기(`ttl`보다 짧아야 한다) |
| `ubnori.game.timer.scan-interval` | 500ms | 마감 색인을 훑는 주기 |

1ms 미만 같은 잘못된 값이면 서버가 뜨지 않는다. 마감은 Redis의 정렬 집합 `game:deadlines`(멤버 `TURN:{id}`, `ABSENT:{id}:{자리}`)에 상태와 **같은 스크립트로** 올리고, 모든 서버가 주기로 훑는다(리더 없음). 색인은 힌트이고 사실은 판 상태라서, 처리 때 잠금 안에서 상태를 다시 읽어 확인한다 — 서버 둘이 같은 항목을 집어도 한 번만 반영된다.

**알아 둘 점**

- **Redis Cluster는 지원하지 않는다.** 마감 색인 `game:deadlines`는 한 키이고 저장 스크립트가 판 키와 함께 건드리므로 서로 다른 슬롯을 한 스크립트에서 다룰 수 없다. 단일 노드 또는 Sentinel 구성만 쓴다.
- **끊김 감지는 하트비트 때문에 늦을 수 있다.** 브라우저를 닫거나 네트워크가 끊겨 연결이 정상 종료되지 못하면 서버는 하트비트(10초 간격) 시간이 지나야 알아챈다. 이탈 `grace`는 이 지연과 별개로 그 뒤부터 센다.
- **서버가 죽으면** 그 서버의 연결 기록은 `ttl`이 지나야 사라지므로, 그동안은 접속 중으로 보일 수 있다(최대 `ttl`). 판 자체는 Redis에 있어서 다른 서버로 이어지고 마감 검사도 다른 서버가 한다.
- 마감 검사 스레드는 `spring.task.scheduling.pool.size`(4)를 쓴다. 중계기의 하트비트와 다른 `@Scheduled` 작업과 섞이지 않게 `SchedulingConfig`의 스케줄러를 쓴다.
- 서버가 대신 한 행동도 사람이 한 행동과 같은 길(잠금 → 재확인 → 저장 → 방송)을 지난다. 그래서 같은 판에서 마감 처리와 사람의 요청이 겹치면 한쪽은 `GAME_STATE_STALE`/`GAME_BUSY`를 받고 `sync`로 다시 맞춘다.

### 설정 (`ubnori.websocket.*`)

| 이름 | 기본 | 뜻 |
| --- | --- | --- |
| `connect-timeout` | 10s | 연결을 연 뒤 `CONNECT` 인증을 마쳐야 하는 시간. 넘기면 서버가 끊는다 |
| `message-size-limit` | 64KB | 클라이언트 메시지 하나의 크기 한도(넘기면 연결이 닫힌다) |
| `heartbeat` | 10s | 하트비트 간격 |

잘못된 값(1초 미만·5분 초과, 1KB 미만·1MB 초과)이면 서버가 뜨지 않는다.

### 알아 둘 점

- **연결 제한 시간은 직접 구현했다.** 스프링의 기본 점검(`timeToFirstMessage`)은 타이머가 아니라 새 연결이 들어올 때만 돌아서, 혼자 열려 있는 연결을 끊지 못한다(`ConnectTimeoutGuard`).
- 웹소켓 중계기가 자기 `TaskScheduler` 빈(`messageBrokerTaskScheduler`, 하트비트용)을 만들면 부트의 기본 스케줄러가 물러나고 `@Scheduled` 작업(증명서 파기 등)이 중계기 스레드(`MessageBroker-`)로 옮겨 간다. 그래서 `SchedulingConfig`가 `taskScheduler` 빈을 따로 둔다(부트의 빌더로 만들어 `spring.task.scheduling.*` 설정을 따른다). `ScheduledThreadTest`가 `@Scheduled` 작업이 `scheduling-` 스레드에서 도는지 지킨다.
- 스프링은 `org.springframework.web.socket.messaging`을 TRACE로 올리면 `CONNECT`의 헤더(토큰)를 평문으로 로그에 남긴다. **운영에서 이 패키지를 TRACE로 올리지 않는다.** 우리 코드는 토큰을 로그·예외 메시지·ERROR 프레임에 넣지 않는다.
- **처리기를 만들 때 주의**: 연결의 사용자(Principal)가 가진 권한은 **CONNECT 시점의 값**이고, 허용된 `/app/**` 전송은 인증만 되면 통과한다. 그래서 `GameEventController`는 요청마다 계정 상태를 DB에서 다시 읽고(`PlayerAccountCheck`) 판 참가자도 `GameSessionService`로 다시 확인한다. 새 처리기도 이 값만 믿지 말고 같게 한다. 이벤트·CONNECT 메시지 전체를 로그로 찍지 않는다(인증이 끝난 뒤에도 메시지 헤더와 사용자 정보에 토큰 원문이 실려 다닌다).
- `message-size-limit`은 실제 한도가 아니다: 톰캣의 텍스트 메시지 버퍼가 약 16.6K자라, 그보다 큰 메시지는 설정값과 상관없이 ERROR 없이 연결이 끊긴다. 게임 이벤트는 작아서 영향이 없다.
- 중계는 서버 한 대 안의 기본 중계기다. 서버가 여러 대일 때의 중계는 #37.
- 연결 도중 계정이 정지돼도 연결을 끊지 않는다(#33).

## 빠른 대전 매칭

설계는 `docs/superpowers/specs/2026-12-05-match-queue-design.md`, 코드는 `match`(`MatchService`·`MatchQueue`·`MatchPlanner`·`MatchScanner`·`MatchController`)와 `realtime`(`MatchBroadcaster`·`MatchConnectionTracker`), 그리고 `game.state.ActiveGames`.

**짝짓기 규칙**

- 줄에 선 사람 중 **오래 기다린 사람부터** 차례로 상대를 찾는다. 상대는 아직 짝이 없는 다른 사람 중 **다른 학교**이고 MMR 차이가 그 사람의 허용 범위 안인 사람이다(경계 포함). 여럿이면 MMR이 가까운 사람 → 오래 기다린 사람 → 회원 번호가 작은 사람.
- 허용 범위 = `min(max-range, initial-range + (기다린 시간 ÷ range-step-interval, 내림) × range-step)`. 기본값이면 처음 100이고 10초마다 50씩 넓어져 80초 뒤 500에서 멈춘다. 같은 학교끼리 짝을 지으려면 `allow-same-school=true`.
- 짝이 지어지면 **준비 확인 없이 바로** 판이 만들어지고(`GameSessionService.create`), 자리 순서와 선공은 무작위다. 줄은 판이 만들어질 때 두 사람 모두에게서 한꺼번에 빠진다. 판을 만들다 실패하면 두 사람은 **원래 선 시각 그대로** 줄에 돌아온다.
- 짝을 가져간 순간부터 판이 만들어질 때까지(보통 수십 ms) 두 사람에게 **"짝 확정 중" 표식**(`match:pending:{회원}`, 최대 10초)이 남는다. 그동안 `GET`은 `WAITING`을, `POST`는 409를 돌려주고, `DELETE`는 판이 정해질 때까지 기다린다. 판이 만들어질 때 그 사이 되살아난 줄 항목은 지운다.
- 모든 서버가 `scan-interval`(1초)마다 줄을 훑고(리더 없음), 줄에 선 직후에도 한 번 훑는다. 같은 사람이 두 판에 들어가지 않는 것은 Redis 스크립트 하나(`claim`: 두 사람이 모두 줄에 있을 때만 둘 다 가져간다)가 지킨다.

**API** (ACTIVE 회원, 응답은 공통 형식)

| 요청 | 하는 일 |
| --- | --- |
| `POST /api/matches/queue` | 줄에 선다. 이미 서 있으면 그대로(처음 선 시각이 이어진다). 이미 진행 중인 판이 있으면 409 `MATCH_ALREADY_IN_GAME`(끝난 판은 상관없다). 서자마자 짝이 맞으면 응답이 이미 `MATCHED`다 |
| `DELETE /api/matches/queue` | 줄에서 나온다. 줄에 없어도 오류가 아니다. **응답이 `MATCHED`면 취소가 늦어 이미 판이 만들어진 것**이다(짝이 막 확정돼 판을 만드는 중이었다면 최대 2초 기다렸다가 돌려준다) |
| `GET /api/matches/queue` | 지금 상태 |

```json
{"status":"WAITING","waitedSeconds":12}
{"status":"MATCHED","waitedSeconds":0,"match":{"gameId":"…","mySeat":0,"opponent":{…}}}
{"status":"NONE","waitedSeconds":0}
```

상태 응답의 `match`에는 선공(`firstSeat`)이 없다. 판이 진행된 뒤에는 알 수 없고 첫 상태는 `SNAPSHOT`이 준다. 선공은 `MATCH_FOUND`에만 있다.

**`MATCH_FOUND`** (`/user/queue/match`, 그 사람의 연결에만. `MatchMessagesTest`가 글자 그대로 고정한다)

```json
{"type":"MATCH_FOUND","gameId":"…","mySeat":0,"firstSeat":1,"mode":"QUICK",
 "opponent":{"nickname":"…","university":{"id":3,"name":"…","shortName":"…","primaryColor":"#…","symbolUrl":"…"},
             "mascot":{"name":"…","imageUrl":"…","pieceSpriteUrl":"…"}}}
```

학교에 심볼이 없으면 `symbolUrl`이, 마스코트가 아직 없으면 `mascot`이 `null`이다.

**클라이언트 순서 (중요)**

1. STOMP 연결 → `/user/queue/match` 구독(그리고 `errors`·`snapshot`) → **그다음** `POST /api/matches/queue`. 구독하기 전에 짝이 지어지면 `MATCH_FOUND`를 놓친다.
2. `MATCH_FOUND`가 오면 그 `gameId`로 `/topic/games/{id}`를 구독하고 `sync`한다([턴 타이머·이탈·재접속](#턴-타이머이탈재접속)의 순서).
3. 놓쳤을 수 있으니 기다리는 동안 몇 초마다 `GET`으로 확인한다. `MATCHED`면 같은 `gameId`가 들어 있다.
4. 줄에 선 채로 연결이 끊기면 서버가 줄에서 뺀다. 다시 연결하면 `POST`부터 다시 한다(`GET`이 `NONE`이면 줄에 없는 것이다).

**유령 방지**

줄 항목은 `queue-ttl`(30초) 뒤 사라지고, **그 회원의 연결을 들고 있는 서버**가 `refresh`(10초)마다 늘려 준다. 연결이 없으면(브라우저를 닫음·서버가 죽음) 늘려 주는 곳이 없어 항목이 저절로 사라진다. 회원의 마지막 연결이 끊기면 바로 뺀다. 줄에 없는 항목은 늘리기가 되살리지 않는다.

**설정 (`ubnori.match.*`)**

| 이름 | 기본 | 뜻 |
| --- | --- | --- |
| `initial-range` | 100 | 줄에 서자마자 허용하는 MMR 차이 |
| `range-step` | 50 | 한 단계마다 넓어지는 MMR 차이 |
| `range-step-interval` | 10s | 한 단계가 지나는 기다림 |
| `max-range` | 500 | 허용 MMR 차이의 상한(`initial-range` 이상) |
| `allow-same-school` | false | 같은 학교끼리도 짝을 짓는지 |
| `queue-ttl` | 30s | 줄 항목의 유효 시간 |
| `refresh` | 10s | 연결을 들고 있는 서버가 항목을 늘리는 주기(`queue-ttl`보다 짧아야 한다) |
| `scan-interval` | 1s | 줄을 훑는 주기 |
| `scan-limit` | 500 | 한 번에 읽는 최대 인원(2 이상) |

잘못된 값이면 서버가 뜨지 않는다.

**알아 둘 점**

- **Redis Cluster는 지원하지 않는다.** 줄 키와 항목 키를 한 스크립트에서 함께 쓰고 항목 키를 이름을 이어 붙여 읽는다.
- **서버가 여러 대일 때 개인 메시지**(`MATCH_FOUND`)는 아직 서버 사이에 이어지지 않는다(#37). 짝을 지은 서버가 그 회원의 연결을 들고 있을 때만 바로 도착하고, 아니면 `GET`으로 확인해야 한다.
- 같은 회원이 서버 두 대에 연결을 나눠 들고 한쪽만 닫으면, 닫힌 서버가 줄에서 빼 버릴 수 있다(남은 연결이 `GET`이 `NONE`인 것을 보고 다시 서면 된다).
- 짝을 가져간 뒤(`claim`)와 판이 만들어지기 전 사이에 서버가 죽으면 두 사람은 줄에서 사라진다. 클라이언트가 `GET`으로 `NONE`을 보고 다시 서면 된다.
- 줄은 오래 기다린 앞쪽 `scan-limit`명만 읽는다. 지금 규모에서는 충분하다.
- MMR은 줄에 설 때의 값이다. 승패에 따른 갱신은 [개인 랭킹](#개인-랭킹-ranking) 참고.

## 친선전 방

설계는 `docs/superpowers/specs/2026-12-06-friendly-room-design.md`, 코드는 `match`(`RoomService`·`RoomStore`·`RoomCodes`·`GameStarter`·`RoomController`). 짝짓기 대신 **초대 코드**로 만난 두 사람이 판을 시작하고, 판을 시작하는 부분과 알림(`MATCH_FOUND`)은 빠른 대전과 같다.

**규칙**

- 방장이 방을 만들면 **6자 코드**(`ABCDEFGHJKMNPQRSTUVWXYZ23456789` 31글자: 헷갈리는 `I`·`L`·`O`·`0`·`1` 제외)가 붙는다. 입장할 때 **대소문자와 공백은 가리지 않는다**.
- 방은 **10분** 뒤 사라진다(`ttl`). 방장의 연결이 끊겨도 그때까지 남는다(줄과 다르다). 방장이 자리를 비운 방에 손님이 들어오면 판은 만들어지고, 방장이 돌아오지 않으면 이탈 유예(60초)가 정리한다.
- 손님이 입장하면 **준비 확인 없이 바로** 판이 시작되고, 자리 순서와 선공은 무작위다. 방은 이때 사라진다.
- 한 사람이 **방 하나**만 가진다. 새로 만들면 이전 방은 닫히고 코드가 바뀐다.
- **판·줄·방은 한 사람에게 하나씩만**이다. 판 중에는 방을 만들거나 들어갈 수 없고(409 `ROOM_ALREADY_IN_GAME`), 빠른 대전 줄에 서 있으면(짝 확정 중 포함) 409 `ROOM_IN_QUEUE`, 방이 있는 사람이 줄에 서려 하면 409 `MATCH_HAS_ROOM`, 방이 있는 사람이 다른 방에 들어가려 하면 409 `ROOM_HAS_ROOM`(먼저 취소), 자기 방에 들어가려 하면 409 `ROOM_OWN_ROOM`이다.
- 없는 코드, 만료, 이미 시작됨, 형식 오류(길이·글자), 방장이 ACTIVE가 아님은 **모두 같은 404 `ROOM_NOT_FOUND`**이다(코드를 알아내는 데 쓰이지 않게).
- 친선전은 **랭킹(MMR·학교 점수)에 반영하지 않는다**. 판에 `GameMode.FRIENDLY`가 저장되고(저장 형식 v3, v1·v2는 `QUICK`으로 읽는다), 판을 저장할 때 `GameMode.countsForRanking()`으로 걸러 점수에 넣지 않는다.

**API** (ACTIVE 회원, 응답은 공통 형식)

| 요청 | 하는 일 |
| --- | --- |
| `POST /api/rooms` | 방을 만든다. 응답에 `code`와 남은 시간(`expiresInSeconds`) |
| `POST /api/rooms/{code}/join` | 입장하면 판이 시작되고 응답이 바로 `MATCHED`다. 404·409는 위 규칙 |
| `GET /api/rooms/mine` | 내 방 상태(새로고침 뒤 자기 방과 코드를 찾는 용도, `MATCH_FOUND`를 놓쳤을 때 확인하는 용도) |
| `DELETE /api/rooms/mine` | 내 방을 닫는다. 방이 없어도 오류가 아니다. **응답이 `MATCHED`면 취소가 늦어 이미 판이 시작된 것**이다 |

```json
{"status":"NONE","code":null,"expiresInSeconds":null,"match":null}
{"status":"OPEN","code":"K7M2QX","expiresInSeconds":583,"match":null}
{"status":"MATCHED","code":null,"expiresInSeconds":null,"match":{"gameId":"…","mySeat":1,"opponent":{…}}}
```

해당 없는 필드는 빠지지 않고 `null`로 온다.

**`MATCH_FOUND`**는 빠른 대전과 같은 `/user/queue/match`로 오고, **`mode`**가 더해졌다(`QUICK` 또는 `FRIENDLY`, `firstSeat` 다음 자리). 방장과 입장한 사람 **둘 다**에게 간다.

```json
{"type":"MATCH_FOUND","gameId":"…","mySeat":0,"firstSeat":1,"mode":"FRIENDLY","opponent":{…}}
```

**클라이언트 순서 (중요)**

1. 방장: STOMP 연결 → `/user/queue/match` 구독 → **그다음** `POST /api/rooms`. 코드(또는 코드가 담긴 링크 — 링크는 프런트가 만든다)를 상대에게 전한다.
2. 방장은 `MATCH_FOUND`를 기다리고, 놓쳤을 수 있으니 몇 초마다 `GET /api/rooms/mine`으로도 확인한다. `MATCHED`면 같은 `gameId`가 들어 있다. 새로고침한 방장은 `GET`으로 코드를 되찾는다.
3. 손님: STOMP 연결 → 구독 → `POST /api/rooms/{code}/join`. 응답이 `MATCHED`이고 `MATCH_FOUND`도 온다.
4. 둘 다 그 `gameId`로 `/topic/games/{id}`를 구독하고 `sync`한다([턴 타이머·이탈·재접속](#턴-타이머이탈재접속)의 순서).

**설정 (`ubnori.room.*`)**

| 이름 | 기본 | 뜻 |
| --- | --- | --- |
| `ttl` | 10m | 방이 남는 시간(1초 이상) |
| `code-length` | 6 | 코드 글자 수(4~16) |

잘못된 값이면 서버가 뜨지 않는다.

**알아 둘 점**

- **Redis Cluster는 지원하지 않는다.** 방 키·회원 키·"짝 확정 중" 표식을 한 스크립트에서 함께 쓴다.
- **서버가 여러 대일 때 개인 메시지**(`MATCH_FOUND`)는 아직 서버 사이에 이어지지 않는다(#37). 입장을 처리한 서버가 그 방장의 연결을 들고 있을 때만 바로 도착하므로, 방장은 `GET /api/rooms/mine`으로 확인해야 한다.
- 코드를 무작정 대 보는 것을 막는 횟수 제한은 아직 없다(#35). 코드가 약 9억 가지(31⁶)이고 방이 10분만 남아 지금 규모에서는 현실적이지 않다고 본다.
- 입장을 처리하다 판을 만들지 못하면 방은 되살아나 같은 코드로 다시 들어올 수 있다.
- 친선전 결과는 전적에는 남지만 MMR에도, 학교 점수에도 들어가지 않는다([학교 랭킹](#학교-랭킹-ranking)).

### 학교 랭킹 (`ranking`)

설계는 `docs/superpowers/specs/2026-12-11-school-score-design.md`.

**학교 점수는 승률**(`승 ÷ (승 + 패)`)이다. 인원이 많은 학교가 합계로 독주하지 못하게 판 수가 아니라 비율로 센다. 판이 저장될 때(`GameRecorder`의 같은 트랜잭션) 학교의 승·패를 **주간·시즌 두 기간에 함께** 쌓는다.

**학교 기록에 들어가는 판**은 참가자 **각자** 정한다(한쪽만 들어갈 수도 있다). 아래를 모두 만족해야 한다.

- 점수(MMR)에 넣은 판이다(빠른 대전이고 사람이 직접 둔 수가 있다. `mmrDelta`가 `null`이 아니다).
- 판을 둘 때 학교가 있다.
- 판이 끝난 **주와 시즌 모두**에서 그 회원의 반영 판 수가 상한 미만이다. **주 20판, 시즌 100판**(`ubnori.ranking.school.week-cap`·`season-cap`). 상한을 넘은 판은 MMR에는 들어가지만 학교 기록에는 들어가지 않는다. 한 사람이 판을 몰아 학교 기록을 부풀리지 못하게 하는 장치다.

각 참가자의 결과는 `game_player.school_counted`에 남고, 게임 기록 API의 `schoolCounted`로 나온다.

**기간**(서울 시각, 판이 끝난 시각 `game.ended_at` 기준): 주는 월요일 00:00부터 다음 월요일 00:00 전까지다. 시즌은 분기(`2026-Q4` = 10월 1일 ~ 12월 31일)이고 `season` 테이블에 있다. 그 분기의 첫 학교 기록 판을 저장할 때 서버가 만든다(여러 서버가 동시에 만들어도 한 행이다). 조회는 시즌을 만들지 않는다.

**API** `GET /api/rankings/universities?period=season` (ACTIVE 회원)

- `period`: `season`(이번 시즌, 기본) 또는 `week`(이번 주). 그 밖의 값은 400.
- 기록이 있는 **모든 학교가 한 번에** 온다(페이지 없음). 기록이 한 판도 없는 학교는 없다.
- 순서: 승률 높은 순 → 반영 판 수 많은 순 → 학교 번호. **승률과 판 수가 모두 같으면 같은 순위**이고 다음 순위는 건너뛴다(1, 2, 2, 4). 승률은 승·패를 정수끼리 비교한다.
- **순위 자격**: 학교의 반영 판 수가 주간 20판·시즌 50판 이상(`week-min-games`·`season-min-games`)이어야 `rank`가 붙는다. 못 미친 학교는 `rank`가 `null`이고 같은 순서로 자격 있는 학교 뒤에 온다(1판 1승 100%가 1위가 되지 않게).
- 응답: `period`(`kind`·`start`·`end`(미포함)·`minGames`), `ranking`(`rank`·`university`·`wins`·`losses`·`games`·`winRate`(0.0~1.0, 소수 넷째 자리 반올림)), `me`(내 학교의 항목. 학교가 없거나 내 학교에 기록이 없으면 `null`).
- 이번 시즌 기록이 아직 없으면(시즌 행이 없으면) `ranking`이 빈 목록이다.

**알아 둘 것**

- 저장은 두 회원을 잠근 **뒤에** 학교 기록을 쌓는다. 상한을 세는 동안 같은 회원의 다른 판이 끼어들지 못하게 하려는 것이라 순서를 바꾸면 안 된다. 학교 행은 항상 (학교 번호, 기간 종류) 순서로 올려 서로 다른 사람의 판끼리도 교착하지 않는다.
- 정지된 회원의 과거 판은 학교 기록에서 빼지 않는다(제재는 #33).
- 이 기능을 배포하기 전에 끝난 판은 학교 기록에 없다(소급하지 않는다).

## 패키지 구조

도메인별로 나눈다: `auth`, `user`, `university`, `verification`, `game`, `realtime`(웹소켓 연결·인증), `match`, `ranking`, `admin`, 공통은 `global`.

### 윷 규칙 엔진 (`game.engine`)

윷판·던지기·이동·잡기·날기 같은 **규칙은 Spring에 의존하지 않는 순수 Java**(`com.ubnori.game.engine`)로 둔다. 규칙을 빠르게 단위 테스트하고 서버 어디서든 같은 판정을 쓰기 위해서이며, 엔진 소스가 프레임워크를 import하지 않는지는 `EnginePurityTest`가 지킨다. 게임 한 판은 `Game`(불변) 하나로 다룬다: 던지기·이동을 요청하면 새 `Game`과 일어난 사건(`GameEvent`)이 나온다. **엔진의 줄·분기 커버리지는 90% 이상**이어야 하며 `./gradlew build`(CI 포함)가 JaCoCo로 검사한다(보고서 `build/reports/jacoco/test/html/index.html`). **칸 번호·지름길·빽도·잡기·업기·승리 규칙과 사건 형식은 [docs/game-board.md](docs/game-board.md)**에 있고, 프런트 말판과 서버 이벤트는 이 번호를 기준으로 한다.

### 진행 중 게임 상태 (`game.state`)

진행 중인 게임은 MySQL이 아니라 Redis에 둔다. 서버가 여러 대여도 어느 서버로 재접속하든 이어지게 하기 위해서다. 끝난 게임은 MySQL에 옮겨 남긴다(아래 "게임 기록"). 실시간 연결(#25·#26)은 `GameSessionService`만 부른다.

| 키 | 값 | 만료 |
| --- | --- | --- |
| `game:{id}:state` | JSON: 형식 버전, 자리별 회원 번호, 상태 번호 `seq`, 말 위치(발자취), 차례(쌓인 결과·남은 던지기), 승자 | 진행 중이면 마지막 행동 뒤 `active-ttl`(6시간). 끝나면 DB에 저장할 때까지 `unsaved-ttl`(7일), 저장한 뒤 `finished-ttl`(10분) |
| `game:{id}:log` | 수 기록 목록. 행동마다 한 항목(상태 번호, 자리, 대신 했는지, 시각, 일어난 일) | 상태와 같다. DB에 저장하면 지운다 |
| `game:{id}:lock` | 요청마다 다른 무작위 토큰 | `lock-ttl`(5초). 처리가 끝나면 바로 푼다 |

`{id}`의 중괄호는 키에 그대로 들어간다(Redis Cluster 해시 태그: 한 게임의 키들이 같은 노드에 놓인다. Cluster 환경에서는 아직 시험하지 않았다). 게임 번호는 서버가 만드는 UUID다.

**행동(던지기·이동) 처리 순서**: 참가자 확인 → 잠금 → 상태를 다시 읽기 → `seq` 대조 → 규칙 엔진 → 아직 내 잠금일 때만 저장.

- **요청에는 클라이언트가 마지막으로 본 `seq`를 담는다.** 받아들인 행동마다 `seq`가 1 늘고, 번호가 다르면 거절한다. 잠금은 요청을 줄 세울 뿐이라 두 번 누른 요청이 차례로 둘 다 처리될 수 있는데(예: 개가 두 개 쌓였을 때 이동 두 번), 번호 대조가 이것을 막는다.
- **잠금이 만료된 요청은 저장하지 못한다.** 저장할 때 "아직 내 잠금인지"를 Redis 안에서 함께 확인하므로, 늦게 끝난 요청이 그사이의 결과를 덮어쓰지 않는다. 잠금도 자기 토큰일 때만 푼다.
- 거절된 요청은 아무것도 바꾸지 않는다.

| 오류 (`GameErrorCode`) | 뜻 |
| --- | --- |
| `GAME_NOT_FOUND` | 없는 게임이거나 보관 시간이 지나 지워졌다 |
| `NOT_GAME_PLAYER` | 참가자가 아니다(잠금까지 가지 않는다) |
| `GAME_STATE_STALE` | 보낸 `seq`가 최신이 아니다. 최신 상태를 다시 받는다 |
| `GAME_BUSY` | 다른 요청을 처리 중이라 `lock-wait`(1초) 안에 잠그지 못했거나, 처리 중에 잠금이 만료됐다 |

규칙에 어긋난 행동은 엔진의 `GameRuleException`(사유는 [docs/game-board.md](docs/game-board.md))이 그대로 올라온다. 시간 값은 `ubnori.game.state.*` 설정으로 바꾼다.

**저장 형식**은 엔진 클래스와 따로 정해 둔다(`GameStateCodec`). 서버를 새 버전으로 배포하는 동안에도 진행 중인 게임이 Redis에 남아 있기 때문이다. 형식을 바꾸면 `FORMAT_VERSION`을 올리고 이전 버전도 읽을 수 있게 한다. `GameStateCodecTest`의 버전 1 예시가 이를 지킨다. `YutResult`·`PieceState`의 이름도 저장 형식의 일부다.

### 게임 기록 (`game.record`)

끝난 판(완주·방치 기권·이탈 기권, 빠른 대전과 친선전 모두)을 MySQL의 `game`·`game_player`·`game_move`에 남긴다. 게임을 두는 동안에는 DB를 쓰지 않는다.

1. 행동을 저장하는 Redis 스크립트가 수 기록(`game:{id}:log`)을 함께 덧붙인다. 거절된 행동은 남지 않는다.
2. 판이 끝나는 행동은 같은 스크립트에서 `game:unsaved`(정렬 집합, 점수 = 다음에 시도할 시각)에 판을 올린다.
3. 저장기(`GameRecordScanner`)가 `scan-interval`마다 훑어 한 판을 한 트랜잭션으로 넣는다. **전용 스레드**에서 돌아, DB가 느리거나 죽어도 턴 타이머가 쓰는 공용 예약 스레드를 붙잡지 않는다.
4. 실패하면 `retry-delay` 뒤에 다시 한다. 서버 여러 대가 같은 판을 집으면 `game_key` 유일 제약이 하나만 받는다.

| 설정 (`ubnori.game.record.*`) | 기본값 | 뜻 |
| --- | --- | --- |
| `scan-interval` | 500ms | 저장 대기 목록을 훑는 간격 |
| `retry-delay` | 5s | 실패한 판을 다시 시도하기까지 |
| `unsaved-ttl` | 7d | 저장 전의 판을 Redis에 두는 최대 시간. **DB가 이보다 오래 죽어 있으면 그동안 끝난 판은 사라진다** |

**조회 API** (ACTIVE 회원, `ApiResponse`)

| API | 내용 |
| --- | --- |
| `GET /api/games/{gameId}` | 종류, 끝난 이유, 시작·끝 시각, 내 자리, 두 사람(닉네임·학교·낸 말 수·승패·점수 변동 `mmrDelta`·학교 기록 반영 여부 `schoolCounted`), 수 목록. **그 판을 둔 두 사람만** 본다. 남의 판·없는 판·진행 중인 판은 모두 404 `GAME_NOT_FOUND` |
| `GET /api/games/me?page=0&size=20` | 내 전적(내 `mmrDelta`·`schoolCounted` 포함). 최근에 끝난 판부터, `size` 1~50, `page` 0~100000 |

- 닉네임은 지금 닉네임, 학교는 판을 저장할 때의 학교다.
- 판이 끝난 직후에는 저장되기 전이라 상세가 잠깐 404일 수 있다. 화면은 조금 뒤 다시 부른다.
- 기권은 수가 아니라 `endReason`으로 남는다. 쓸 수 없어 버린 던지기도 던지기 한 건이다.
- 이 기능을 배포하는 순간에 진행 중이던 판은 배포 뒤의 수만 남는다.
- **처음 배포할 때는 서버를 한 번에 모두 바꾼다.** 이전 버전 서버는 수를 기록하지 않고 저장 대기 목록에도 올리지 않아, 두 버전이 함께 돌면 중간의 수가 빠지고 이전 버전 서버에서 끝난 판은 저장되지 않는다.
- 저장 전의 판은 Redis에만 있다. 운영 Redis는 영속화(AOF 또는 RDB)를 켠다. 끄면 Redis가 다시 시작할 때 그 판들이 사라진다.

### 개인 랭킹 (`ranking`)

설계는 `docs/superpowers/specs/2026-12-08-mmr-ranking-design.md`.

**점수에 넣는 판**은 빠른 대전이면서 **사람이 직접 둔 수가 하나라도 있는 판**이다(끝난 이유는 가리지 않는다). 친선전과, 둘 다 한 번도 두지 않아 서버가 대신 두다 끝난 판은 MMR을 바꾸지 않고 `mmrDelta`가 `null`이다.

**계산**: 시작 1000, Elo(K=32). 이긴 쪽 기대 승률 `E = 1 / (1 + 10^((진 쪽 − 이긴 쪽) / 400))`, 증감 `round(32 × (1 − E))`를 이긴 쪽이 얻고 진 쪽이 잃는다. 같은 점수끼리면 ±16이다. 하한은 없다.

**언제**: 판을 저장하는 트랜잭션 안에서 함께 한다. 기록과 점수는 함께 남거나 함께 실패하고, 같은 판은 한 번만 반영된다. 점수 값은 저장하는 시점의 것을 쓴다.

- 저장은 **어떤 INSERT보다 먼저 두 회원 행을 회원 번호 순으로 잠근다**. 순서를 바꾸면 같은 사람의 두 판을 동시에 저장할 때 교착이 난다(`GameRecorderTest`의 동시 저장 테스트).
- **`users`의 값을 고치는 코드는 그 트랜잭션에서 회원을 처음 읽을 때부터 잠그고 읽어야 한다**(`findByIdForUpdate`). JPA는 모든 열을 다시 쓰므로, 잠그지 않고 고치거나 먼저 읽어 둔 뒤에 잠그면 그사이 바뀐 MMR을 옛 값으로 덮어쓸 수 있다.
- 배포 중에 이전 버전 서버의 저장기가 저장한 판은 점수에 들어가지 않는다.

**API** `GET /api/rankings/users?scope=all&page=0&size=20` (ACTIVE 회원)

- `scope`: `all`(전체) 또는 `school`(내 학교). `size` 1~50, `page` 0~100000. 그 밖의 값은 400.
- 대상은 ACTIVE이고 반영한 판이 1판 이상인 회원. MMR 높은 순이며 **동점은 같은 순위**(1, 2, 2, 4)다.
- 응답: `ranking`(페이지: `rank`·`nickname`·`university`·`mmr`·`games`)과 `me`(`rank`·`mmr`·`games`). `me.rank`는 같은 범위 안의 순위이고 아직 대상이 아니면 `null`이다.
