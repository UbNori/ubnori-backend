# ubnori-backend

![CI](https://github.com/UbNori/ubnori-backend/actions/workflows/ci.yml/badge.svg)

윱놀이 백엔드 · Spring Boot 4, Java 21, MySQL, Redis, STOMP WebSocket

## 요구 사항

- JDK 21
- Docker Desktop (로컬 MySQL, Redis 실행용)

## 자주 쓰는 명령

```bash
docker compose up -d --wait   # 로컬 MySQL(3307), Redis(6379) 시작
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

- MySQL은 컴퓨터에 이미 설치된 MySQL(3306)과 겹치지 않게 3307로 열었다. `DB_PORT` 환경변수로 바꿀 수 있다.
- 데이터는 Docker 볼륨(`mysql-data`, `redis-data`)에 남는다.
- 접속 정보를 바꾸려면 루트에 `.env`를 만들어 `DB_USERNAME`, `DB_PASSWORD`, `DB_ROOT_PASSWORD`, `DB_PORT`를 적는다 (커밋하지 않는다).
- 서버 확인: `./gradlew bootRun` 후 `curl localhost:8080/actuator/health`

## 프로파일

| 프로파일 | 용도 | 접속 정보 |
| --- | --- | --- |
| `local` (기본) | 로컬 개발 | docker-compose의 MySQL(3307)·Redis(6379), `DB_USERNAME`/`DB_PASSWORD` 기본값 `ubnori` |
| `dev` | 개발 서버 | 환경변수 `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `REDIS_HOST` |
| `prod` | 운영 | 위와 동일, Redis TLS 사용 |

## CI

PR과 main 푸시마다 GitHub Actions(`.github/workflows/ci.yml`)가 `./gradlew build`(포맷 검사, 컴파일, 테스트)를 실행한다. 테스트가 쓰는 MySQL, Redis는 Testcontainers가 띄운다. 실패하면 테스트 리포트가 Actions 화면의 Artifacts(`test-reports`)로 올라온다. PR은 CI가 통과한 뒤에 머지한다.

## 데이터베이스 마이그레이션 (Flyway)

- 스키마는 `src/main/resources/db/migration/V{번호}__{설명}.sql`로만 바꾼다. **이미 적용된 파일은 수정하지 않고** 새 번호의 파일을 추가한다.
- 서버가 시작될 때 자동으로 적용된다. JPA는 `ddl-auto: validate`라서 엔티티와 테이블이 다르면 서버가 뜨지 않는다.
- 회원 테이블 이름은 예약어 충돌을 피하려고 `users`다.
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
| POST | `/api/auth/login` | 이메일 로그인. 토큰 발급은 이슈 #7에서 추가 |

- 이메일은 앞뒤 공백을 지우고 소문자로 바꿔 저장·비교한다.
- 비밀번호: 영문과 숫자를 포함한 8~64자 (영문·숫자·특수문자만). BCrypt로 해시해 저장하며 원문은 저장하거나 로그에 남기지 않는다.
- 닉네임: 한글·영문·숫자·`_` 2~12자. 이메일과 닉네임은 중복될 수 없다 (`409 EMAIL_ALREADY_EXISTS`, `409 NICKNAME_ALREADY_EXISTS`).
- 로그인 실패는 이메일이 없든 비밀번호가 틀리든 같은 `401 INVALID_CREDENTIALS`로 응답해 가입 여부를 알 수 없게 한다. 정지된 계정은 `403 ACCOUNT_SUSPENDED`.
- 학적 인증 전 계정(`PENDING_VERIFICATION` 등)도 로그인할 수 있다. 게임 이용 제한은 이슈 #9에서 한다.

## 패키지 구조

도메인별로 나눈다: `auth`, `user`, `university`, `verification`, `game`, `match`, `ranking`, `admin`, 공통은 `global`.
