# ubnori-backend

윱놀이 백엔드 · Spring Boot 4, Java 21, MySQL, Redis, STOMP WebSocket

## 요구 사항

- JDK 21
- (로컬 실행 시) MySQL 8, Redis 7 — docker-compose 구성은 이슈 #2에서 추가

## 자주 쓰는 명령

```bash
./gradlew build            # 포맷 검사 + 컴파일 + 테스트
./gradlew test             # 테스트 (H2, test 프로파일)
./gradlew spotlessApply    # 코드 포맷 자동 정리
./gradlew bootRun          # 로컬 실행 (local 프로파일)
```

## 프로파일

| 프로파일 | 용도 | 접속 정보 |
| --- | --- | --- |
| `local` (기본) | 로컬 개발 | localhost MySQL·Redis, `DB_USERNAME`/`DB_PASSWORD` 기본값 `ubnori` |
| `dev` | 개발 서버 | 환경변수 `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `REDIS_HOST` |
| `prod` | 운영 | 위와 동일, Redis TLS 사용 |
| `test` | 테스트 | H2 (MySQL 모드), 외부 서비스 불필요 |

## 패키지 구조

도메인별로 나눈다: `auth`, `user`, `university`, `verification`, `game`, `match`, `ranking`, `admin`, 공통은 `global`.
