# ubnori-backend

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
./gradlew test             # 테스트 (H2, test 프로파일)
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
| `test` | 테스트 | H2 (MySQL 모드), 외부 서비스 불필요 |

## 패키지 구조

도메인별로 나눈다: `auth`, `user`, `university`, `verification`, `game`, `match`, `ranking`, `admin`, 공통은 `global`.
