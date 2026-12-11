# 학교 점수·주간/시즌 랭킹 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 빠른 대전이 저장될 때 학교 승·패를 주간·시즌으로 쌓고, 승률 기준 학교 순위를 `GET /api/rankings/universities`로 낸다.

**Architecture:** `GameRecorder`의 저장 트랜잭션(이미 두 회원을 잠근 뒤)이 `SchoolScoreBook`에 참가자 두 명을 넘겨 1인당 상한을 확인하고 `university_score`를 올린다. 기간은 `Periods`가 계산하고 시즌 행은 `Seasons`가 없으면 만든다. 조회는 `university_score`를 읽어 코드에서 순위를 매긴다.

**Tech Stack:** Java 21, Spring Boot 4.1.2, JPA, Flyway, MySQL 8.4, JUnit 5, Testcontainers

**Spec:** `docs/superpowers/specs/2026-12-11-school-score-design.md`

## Global Constraints

- 브랜치 `feat/school-score`. 커밋 메시지는 한국어이고 `(#32)`로 끝난다. `Co-Authored-By` 줄과 `🤖 Generated with` 줄을 쓰지 않는다.
- 커밋 전에 `./gradlew spotlessApply`. 마지막 확인은 `TZ=UTC ./gradlew cleanTest build`.
- 스키마는 새 파일 `db/migration/V10__school_score.sql`로만 바꾼다.
- 학교 점수 = `wins / (wins + losses)`. 학교 기록에 들어가는 판은 참가자 **각자** 정한다: #31에서 점수에 넣은 판(`mmr_delta`가 있음) + 학교가 있음 + 판이 끝난 주와 시즌 모두에서 그 회원의 반영 판 수가 상한 미만.
- 상한(회원 1인당): 주 20, 시즌 100. 순위 자격(학교): 반영 판 주 20, 시즌 50. 설정 `ubnori.ranking.school.week-cap`·`season-cap`·`week-min-games`·`season-min-games`(1 이상).
- 주: 월요일 00:00부터 다음 월요일 00:00 전(서울 시각), `game.ended_at` 기준. 시즌: 분기(이름 `2026-Q4`, 서울 시각 `[시작, 끝)`). `season`과 `university_score.period_start`는 서울 시각 기준이다.
- 순서: 승률(승·패의 정확한 비) 높은 순 → 반영 판 수 많은 순 → 학교 번호. 비와 판 수가 같으면 같은 순위, 다음 순위는 건너뛴다. 자격 없는 학교는 `rank = null`로 뒤에 같은 순서로 나온다.
- `period` 값은 `season`(기본)·`week`, 그 밖은 400. 조회는 시즌 행을 만들지 않는다.
- 로컬 3306의 MySQL은 건드리지 않는다.

## Review Focus

- 서로 다른 학교의 판들을 동시에 저장하는데 학교 행을 잡는 순서가 판마다 반대 → 교착 없이 합계가 정확하다. (Task 3)
- 같은 사람의 두 판이 상한 바로 아래에서 동시에 저장됨 → 정확히 한 판만 학교 기록에 들어간다. (Task 3)
- 일요일 23:59:59와 월요일 00:00:00, 12월 31일과 1월 1일에 끝난 판 → 서로 다른 주·시즌에 쌓인다. (Task 1, 3)
- 한 판만 이긴 학교(승률 100%) → 자격 미달이라 순위가 없고 자격 있는 학교보다 아래다. (Task 5)
- 시즌 행이 아직 없는 때의 조회는 빈 목록이고 시즌을 만들지 않는다. 시즌을 처음 만드는 저장 둘이 동시에 들어와도 시즌 행은 하나다. (Task 2, 5)

---

### Task 1: 주·분기 계산

**Files:**
- Create: `src/main/java/com/ubnori/ranking/Periods.java`
- Test: `src/test/java/com/ubnori/ranking/PeriodsTest.java`

**Interfaces:**
- Produces: `public final class Periods` — `static LocalDate weekStart(LocalDateTime seoulTime)`(그 주 월요일 날짜), `static Quarter quarterOf(LocalDateTime seoulTime)`, `public record Quarter(String name, LocalDateTime startsAt, LocalDateTime endsAt)`(`name` 예 `2026-Q4`, `endsAt`은 다음 분기 시작이고 미포함).

- [ ] **Step 1: 실패하는 테스트** (`PeriodsTest`, 순수 단위 테스트)

```java
@Test
void 주는_월요일_영시에_시작한다() {
    assertThat(Periods.weekStart(LocalDateTime.parse("2026-12-13T23:59:59.999"))).isEqualTo(LocalDate.parse("2026-12-07"));
    assertThat(Periods.weekStart(LocalDateTime.parse("2026-12-14T00:00:00"))).isEqualTo(LocalDate.parse("2026-12-14"));
}

@ParameterizedTest
@CsvSource({
    "2026-01-01T00:00:00, 2026-Q1, 2026-01-01T00:00:00, 2026-04-01T00:00:00",
    "2026-03-31T23:59:59, 2026-Q1, 2026-01-01T00:00:00, 2026-04-01T00:00:00",
    "2026-04-01T00:00:00, 2026-Q2, 2026-04-01T00:00:00, 2026-07-01T00:00:00",
    "2026-12-31T23:59:59, 2026-Q4, 2026-10-01T00:00:00, 2027-01-01T00:00:00",
    "2027-01-01T00:00:00, 2027-Q1, 2027-01-01T00:00:00, 2027-04-01T00:00:00"
})
void 분기는_석_달이고_끝은_미포함이다(String at, String name, String start, String end) {
    Periods.Quarter q = Periods.quarterOf(LocalDateTime.parse(at));
    assertThat(q).isEqualTo(new Periods.Quarter(name, LocalDateTime.parse(start), LocalDateTime.parse(end)));
}
```

- [ ] **Step 2:** `./gradlew test --tests '*PeriodsTest'` → Expected: 컴파일 실패(`Periods` 없음)
- [ ] **Step 3:** `Periods` 구현(`TemporalAdjusters.previousOrSame(MONDAY)`, 분기는 월 `(m-1)/3*3+1`)
- [ ] **Step 4:** 같은 명령 → Expected: PASS
- [ ] **Step 5:** `git commit -m "feat: 학교 점수 기간(주·분기) 계산 (#32)"`

---

### Task 2: 스키마·시즌·설정

**Files:**
- Create: `src/main/resources/db/migration/V10__school_score.sql`, `ranking/PeriodKind.java`, `ranking/Season.java`, `ranking/SeasonRepository.java`, `ranking/Seasons.java`, `ranking/SchoolScoreProperties.java`, `ranking/RankingConfig.java`
- Modify: `game/record/GamePlayerRecord.java`, `src/test/java/com/ubnori/game/record/RecordFixtures.java`, `src/test/java/com/ubnori/global/migration/SchemaMigrationTest.java`
- Test: `src/test/java/com/ubnori/ranking/SeasonsTest.java`, `SchoolScorePropertiesTest.java`

**Interfaces:**
- Consumes: Task 1의 `Periods.quarterOf`.
- Produces:
  - `V10`: `season(id, name VARCHAR(20) 유일, starts_at DATETIME(6) 유일, ends_at DATETIME(6))`, `university_score(id, university_id FK, period_kind VARCHAR(10), period_start DATE, wins INT NOT NULL DEFAULT 0, losses INT NOT NULL DEFAULT 0, (university_id, period_kind, period_start) 유일, (period_kind, period_start) 색인)`, `game_player.school_counted BOOLEAN NOT NULL DEFAULT FALSE`.
  - `enum PeriodKind { WEEK, SEASON }`.
  - `Season`(엔티티: `getId()`, `getName()`, `getStartsAt()`, `getEndsAt()`), `SeasonRepository`(`Optional<Season> findContaining(LocalDateTime t)` — `startsAt <= t < endsAt`; 이름 중복이면 아무것도 하지 않는 `insertIfAbsent(name, startsAt, endsAt)`).
  - `@Service Seasons`: `Optional<Season> find(LocalDateTime t)`(읽기 전용, 만들지 않음), `Season at(LocalDateTime t)`(없으면 그 분기를 만들고 돌려줌).
  - `SchoolScoreProperties`(`@ConfigurationProperties("ubnori.ranking.school")` record): `int cap(PeriodKind)`, `int minGames(PeriodKind)`. 기본값 20·100·20·50, 1 미만이면 서버가 뜨지 않는다.
  - `GamePlayerRecord.isSchoolCounted()`와 빌더의 `schoolCounted(boolean)`(기본 false).

- [ ] **Step 1: 실패하는 테스트**
  - `SeasonsTest`(`@SpringBootTest`, 트랜잭션 없이): ① 시즌이 없을 때 `at(2026-12-08T10:00)`이 `2026-Q4`(`2026-10-01`~`2027-01-01`)를 만들고 같은 값을 다시 부르면 같은 id. ② `find`는 없으면 비어 있고 행을 만들지 않는다. ③ 분기 경계(`12-31T23:59:59.999`는 Q4, `01-01T00:00`은 `2027-Q1` 새 행). ④ 스레드 8개가 `CyclicBarrier`로 같은 시각을 동시에 `at` 해도 `season` 행은 1개이고 모두 같은 id다. 끝나면 `DELETE FROM season`.
  - `SchoolScorePropertiesTest`: 기본값 네 개, 0 이하 값은 바인딩 실패.
  - `SchemaMigrationTest`의 기대 테이블 목록에 `season`, `university_score` 추가(RED).
- [ ] **Step 2:** `./gradlew test --tests '*SeasonsTest' --tests '*SchoolScorePropertiesTest' --tests '*SchemaMigrationTest'` → Expected: 컴파일 실패(`Seasons` 등 없음)
- [ ] **Step 3:** 위 Interfaces대로 구현한다. `insertIfAbsent`는 네이티브 `INSERT … ON DUPLICATE KEY UPDATE id = id`라서 동시에 만들어도 예외가 나지 않아 호출한 트랜잭션이 망가지지 않는다. `RecordFixtures.cleanUp`이 `university_score`·`season`을 학교보다 먼저 지우게 고친다.
- [ ] **Step 4:** 같은 명령 → Expected: PASS
- [ ] **Step 5:** `./gradlew spotlessApply` 후 `git commit -m "feat: 학교 점수 스키마와 시즌 (#32)"`

---

### Task 3: 판을 저장할 때 학교 기록 쌓기

**Files:**
- Create: `ranking/SchoolScoreBook.java`, `ranking/SchoolScoreRepository.java`
- Modify: `game/record/GameRecorder.java`
- Test: `src/test/java/com/ubnori/game/record/SchoolScoreRecordingTest.java`

**Interfaces:**
- Consumes: Task 2의 `Seasons.at`, `SchoolScoreProperties.cap`, `PeriodKind`, `GamePlayerRecord` 빌더의 `schoolCounted`; Task 1의 `Periods`.
- Produces:
  - `@Component public class SchoolScoreBook`: `public List<Boolean> record(LocalDateTime endedAt, List<Side> sides)` — `sides`와 같은 순서로, 그 참가자의 판이 학교 기록에 들어갔는지. `public record Side(long userId, Long universityId, boolean won, boolean rated)`.
  - `SchoolScoreRepository`(ranking 패키지 안에서만): `int countCounted(long userId, LocalDateTime fromInclusive, LocalDateTime toExclusive)`(`school_counted`인 `game_player`를 `game.ended_at`으로 센다), `void add(long universityId, PeriodKind kind, LocalDate periodStart, int wins, int losses)`(`INSERT … ON DUPLICATE KEY UPDATE wins = wins + ?, losses = losses + ?`로 한 문장), `List<Row> findAll(PeriodKind kind, LocalDate periodStart)`(Task 5가 씀; `record Row(long universityId, int wins, int losses)`).

- [ ] **Step 1: 실패하는 테스트** (`SchoolScoreRecordingTest`, `GameRecorderTest`와 같은 방식·`RecordFixtures`·`Games` 사용, 상한은 `properties = {"ubnori.ranking.school.week-cap=2", "ubnori.ranking.school.season-cap=3"}`로 줄인다. 시각은 서울 기준으로 판의 `endedAt`이 되도록 `Games.start`·`Games.thrown`의 시각을 쓴다)
  1. 점수에 넣는 빠른 대전 한 판: 이긴 쪽 학교의 `WEEK`·`SEASON` 행이 `wins=1`, 진 쪽 학교가 `losses=1`이고 두 `game_player.school_counted`가 참이다. 주 행의 `period_start`는 그 주 월요일, 시즌 행은 시즌 시작 날짜.
  2. 친선전, 직접 둔 수가 없는 빠른 대전: 행이 생기지 않고 `school_counted`가 거짓이다.
  3. 학교가 없는 회원: 그쪽만 거짓이고 상대는 참이다.
  4. 주 상한(2): 같은 회원의 같은 주 세 번째 판은 그 회원 쪽만 거짓(상대 학교는 들어가고, 그 회원의 MMR은 그대로 바뀐다). 다음 주의 판은 다시 참이다.
  5. 시즌 상한(3): 서로 다른 주의 같은 분기 판 세 개 뒤 네 번째 판은 거짓이다.
  6. 경계: 일요일 `23:59:59`(서울)와 월요일 `00:00:00`에 끝난 판은 서로 다른 주 행에, `12-31 23:59:59`와 `01-01 00:00:00`은 서로 다른 시즌 행에 쌓인다.
  7. 같은 판을 두 번 저장하면 두 번째가 실패하고 `university_score` 합계는 한 판만큼이다. 저장 중간에 실패해도 학교 기록이 남지 않는다.
  8. 동시성 A: 학교 두 곳의 판 여러 개를 스레드로 동시에 저장하되 판마다 좌석(승자 쪽)을 번갈아 뒤집는다 → 예외 없이 끝나고 두 학교의 `wins + losses` 합이 판 수와 맞는다.
  9. 동시성 B: 같은 회원의 판 둘을 상한 바로 아래(주 1판 반영 뒤)에서 동시에 저장 → 그 회원의 `school_counted`가 참인 판은 정확히 한 판이다.
- [ ] **Step 2:** `./gradlew test --tests '*SchoolScoreRecordingTest'` → Expected: FAIL/컴파일 실패(`SchoolScoreBook` 없음, `school_counted`는 모두 거짓)
- [ ] **Step 3:** `SchoolScoreBook.record`를 구현한다 — `Seasons.at(endedAt)`로 시즌을 정하고, 점수에 넣었고(`rated`) 학교가 있는 참가자마다 주 범위 `[그 주 월요일 00:00, +7일)`와 시즌 범위에서 `countCounted`가 모두 상한 미만이면 들어간 것으로 본다. 들어간 참가자들의 증가분을 `(학교 번호, 기간 종류)` 오름차순으로 합쳐서 `add`한다(학교 행을 항상 같은 순서로 잡아 교착을 막는다). `GameRecorder.save`는 `rate` 뒤, `game_player`를 넣기 **전에** `record`를 불러(현재 판은 아직 세지 않는다) 결과를 `schoolCounted`에 넣는다. 상한 확인은 회원 행을 잠근 상태에서 한다.
- [ ] **Step 4:** `./gradlew test --tests '*SchoolScoreRecordingTest' --tests '*GameRecorderTest'` → Expected: PASS
- [ ] **Step 5:** `./gradlew spotlessApply` 후 `git commit -m "feat: 판을 저장할 때 학교 승·패 쌓기 (#32)"`

---

### Task 4: 게임 기록 API에 `schoolCounted`

**Files:**
- Modify: `game/record/dto/GameDetailResponse.java`, `game/record/dto/GameSummaryResponse.java`, `game/record/GameRecordQueryService.java`
- Test: `src/test/java/com/ubnori/game/record/GameRecordControllerTest.java`

**Interfaces:**
- Consumes: Task 2의 `GamePlayerRecord.isSchoolCounted()`.
- Produces: `GameDetailResponse.Player.schoolCounted`(boolean, 참가자 각자의 것), `GameSummaryResponse.schoolCounted`(조회한 회원의 것, 항목 끝에 추가).

- [ ] **Step 1: 실패하는 테스트:** 기존 `GameRecordControllerTest`에서 ① 상세의 `players[*].schoolCounted`가 두 사람 각자의 저장값이고(참·거짓이 섞인 판으로), ② 내 전적 항목의 `schoolCounted`가 조회한 회원의 값이며, ③ 친선전 판은 둘 다 `false`다.
- [ ] **Step 2:** `./gradlew test --tests '*GameRecordControllerTest'` → Expected: FAIL(`schoolCounted` 경로 없음)
- [ ] **Step 3:** 두 DTO와 `GameRecordQueryService`에 필드를 더한다.
- [ ] **Step 4:** 같은 명령 → Expected: PASS
- [ ] **Step 5:** `./gradlew spotlessApply` 후 `git commit -m "feat: 게임 기록에 학교 기록 반영 여부 (#32)"`

---

### Task 5: 학교 랭킹 API

**Files:**
- Create: `ranking/SchoolRankingService.java`, `ranking/dto/UniversityRankingResponse.java`
- Modify: `ranking/RankingController.java`, `src/test/java/com/ubnori/game/record/RecordFixtures.java`(필요하면)
- Test: `src/test/java/com/ubnori/ranking/UniversityRankingControllerTest.java`

**Interfaces:**
- Consumes: Task 3의 `SchoolScoreRepository.findAll`, Task 2의 `Seasons.find`, `SchoolScoreProperties.minGames`, Task 1의 `Periods`; 기존 `GameSchool.from`, `UniversityRepository`, `UserRepository`.
- Produces: `GET /api/rankings/universities?period=season|week`(ACTIVE 회원) → `UniversityRankingResponse(Period period, List<Entry> ranking, Entry me)`; `Period(PeriodKind kind, Instant start, Instant end, int minGames)`; `Entry(Integer rank, GameSchool university, int wins, int losses, int games, double winRate)`(`winRate` 0.0~1.0, 소수 넷째 자리 반올림). `me`는 조회한 회원 학교의 항목이고 학교가 없거나 그 학교에 기록이 없으면 `null`. 기록이 한 판도 없는 학교는 목록에 없다. 진행 중 시즌 행이 없으면 `ranking`은 빈 목록이고 `period`는 그 시각의 분기(`Periods.quarterOf`)로 채운다.

- [ ] **Step 1: 실패하는 테스트** (`UniversityRankingControllerTest`, `RankingControllerTest`처럼 `@Transactional` MockMvc, `properties = {"ubnori.ranking.school.week-min-games=3", "ubnori.ranking.school.season-min-games=3"}`로 자격을 줄인다. 행은 `JdbcTemplate`으로 `university_score`에 직접 넣고, 이번 주·시즌 시작은 `Periods`와 `Seasons.at(Times.now())`로 구한다)
  1. 자격 있는 학교는 승률 순으로 순위가 붙고, 승률·판 수가 같으면 같은 순위이며 다음 순위는 건너뛴다(예 1, 2, 2, 4).
  2. 승률이 같으면 판 수가 많은 쪽이 위다.
  3. 1승 0패(100%) 학교는 `rank = null`이고 자격 있는 학교(승률 낮아도)보다 아래이며, 자격 없는 학교끼리는 같은 순서로 나열된다.
  4. `winRate`가 `wins/games`의 소수 넷째 자리 반올림이다(예 2/3 → 0.6667).
  5. `me`: 내 학교의 항목, 학교가 없는 계정·기록 없는 학교는 `null`.
  6. `period=week`는 이번 주 행만, `period=season`(기본)은 시즌 행만 본다. 지난주 행은 안 나온다.
  7. 시즌 행이 없을 때 `ranking`이 빈 목록이고 `season` 행이 생기지 않는다.
  8. `period=year` 같은 값은 400. ACTIVE가 아닌 회원은 `/api/rankings/users`와 같은 오류로 거절된다(기존 `RankingControllerTest`의 방식 그대로).
  9. `symbolUrl`은 심볼을 차단한 학교면 `null`.
- [ ] **Step 2:** `./gradlew test --tests '*UniversityRankingControllerTest'` → Expected: FAIL(404)
- [ ] **Step 3:** 서비스가 `Periods`와 `Seasons.find(지금)`으로 기간을 정하고, `findAll`의 행을 학교 정보와 합쳐 Global Constraints의 순서·순위 규칙으로 정렬한다. 승률 비교는 `a.wins * b.games`와 `b.wins * a.games`의 정수 비교로 한다(부동소수점으로 비교하지 않는다). 컨트롤러에 `@Pattern(regexp = "season|week")`를 두고 `/api/rankings/universities`를 추가한다.
- [ ] **Step 4:** 같은 명령 → Expected: PASS
- [ ] **Step 5:** `./gradlew spotlessApply` 후 `git commit -m "feat: 학교 랭킹 조회 API (#32)"`

---

### Task 6: README와 실서버 확인 (커밋은 README만)

- [ ] **Step 1: README:** `### 개인 랭킹 (ranking)` 절 뒤에 `### 학교 랭킹`을 더한다 — 승률 기준·1인당 상한·순위 자격·기간(주/분기)·`GET /api/rankings/universities` 응답·`schoolCounted`. 개인 랭킹 절의 "학교 점수는 #32" 같은 문구가 있으면 고친다. 커밋 `docs: 학교 랭킹 설명 (#32)`.
- [ ] **Step 2: 준비**(메모리 "로컬 환경 주의점"): `docker compose up -d --wait`, 임시 DB(`ubnori` GRANT)로 `bootRun`. 학교가 다른 ACTIVE 계정 둘. **내가 띄운 것만 끄고, 계정·Redis 키(시작 전 목록과 비교)·임시 DB·봇 폴더를 지운다.** 스크래치패드에 STOMP 봇 스크립트(줄 서기 → 자기 차례마다 `throw`/`move`; 응답은 `data`를 벗겨 읽는다)를 새로 써서 두 계정이 서로 빠른 대전을 끝까지 둔다.
- [ ] **Step 3: 확인할 것:** 한 판을 끝낸 뒤 `GET /api/games/{id}`의 두 `schoolCounted`가 참 / `GET /api/rankings/universities`(`period=week`·`season`)에 두 학교가 `wins`·`losses` 1과 `rank = null`(자격 미달)로 나옴 / `me` / 여러 판을 이어 둬서(또는 DB의 `university_score`를 올려서) 순위가 붙는 모습 / 친선전 판은 `schoolCounted`가 거짓이고 행이 안 늘어남 / 시즌 행이 첫 저장 때 만들어짐. 어긋나면 **원인을 먼저 찾아** 테스트로 고정하고 고친다(`systematic-debugging`).
- [ ] **Step 4: 정리**하고 못 본 것을 PR에 정직하게 적는다.

## PR 이후로 남는 것

- 프런트 학교 랭킹 화면과 결과 화면의 "우리 학교 순위"(frontend #22 마지막 항목, 로비의 학교 순위).
- 지난 주·지난 시즌 조회, 시즌 보상.
