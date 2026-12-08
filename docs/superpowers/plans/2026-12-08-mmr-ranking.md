# MMR 계산·개인 랭킹 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 빠른 대전의 승패를 MMR에 정확히 한 번 반영하고 전체·교내 개인 순위를 보여 준다.

**Architecture:** `GameRecorder`의 저장 트랜잭션이 두 회원 행을 먼저 잠근 뒤 판을 넣고, 점수에 넣는 판이면 MMR을 함께 고친다. 랭킹은 `com.ubnori.ranking`에서 `users`를 바로 조회한다.

**Tech Stack:** Java 21, Spring Boot 4.1.2, JPA, Flyway, MySQL 8.4, JUnit 5, Testcontainers

**Spec:** `docs/superpowers/specs/2026-12-08-mmr-ranking-design.md`

## Global Constraints

- 브랜치 `feat/mmr-ranking`. 커밋 메시지는 한국어이고 `(#31)`로 끝난다. `Co-Authored-By` 줄과 `🤖 Generated with` 줄을 쓰지 않는다.
- 커밋 전에 `./gradlew spotlessApply`. 마지막 확인은 `TZ=UTC ./gradlew cleanTest build`.
- 스키마는 새 파일 `db/migration/V9__mmr_ranking.sql`로만 바꾼다.
- K = 32, 시작 MMR 1000, 하한 없음. 증감 `d = round(32 × (1 − E))`, `E = 1 / (1 + 10^((진 쪽 − 이긴 쪽) / 400))`.
- 점수에 넣는 판: `GameMode.countsForRanking()`이고 `auto = false`인 THROW·MOVE가 하나 이상.
- 랭킹 대상: `ACTIVE`이고 `rated_games ≥ 1`. `size` 1~50(기본 20), `page` 0~100000.
- 로컬 3306의 MySQL은 건드리지 않는다. 심볼 이미지와 원본 문서는 커밋하지 않는다.

## Review Focus

- 한 사람이 낀 두 판이 동시에 저장됨(자리 순서가 서로 반대) → 교착 없이 두 증감이 모두 남는다. (Task 2)
- 저장기가 같은 판을 다시 시도함 → 점수는 한 번만 바뀐다. (Task 2)
- 판을 둔 뒤 저장 전에 정지된 회원 → 판과 점수는 그대로 반영되고 랭킹에서만 빠진다. (Task 2, 4)
- 동점자들이 페이지 경계에 걸침 → 두 페이지에서 같은 순위이고 빠지거나 겹치지 않는다. (Task 4)
- 심볼을 차단한 학교가 랭킹에 있음 → `symbolUrl`은 `null`. (Task 4)

---

### Task 1: Elo 계산

**Files:**
- Create: `src/main/java/com/ubnori/ranking/Elo.java`
- Test: `src/test/java/com/ubnori/ranking/EloTest.java`

**Interfaces:**
- Produces: `public static int Elo.delta(int winnerMmr, int loserMmr)` — 이긴 쪽이 얻고 진 쪽이 잃는 값(0 이상).

- [ ] **Step 1: 실패하는 테스트**

```java
@ParameterizedTest
@CsvSource({
    "1000,1000,16", "1200,1000,8", "1000,1200,24",
    "1000,1500,30", "1500,1000,2", "2000,1000,0", "1000,2000,32"
})
void 점수_차에_따른_증감(int winner, int loser, int expected) {
    assertThat(Elo.delta(winner, loser)).isEqualTo(expected);
}
```

- [ ] **Step 2:** `./gradlew test --tests '*EloTest'` → Expected: 컴파일 실패(`Elo` 없음)
- [ ] **Step 3:** `Elo.delta`를 Global Constraints의 식으로 구현(K는 상수, `Math.round`)
- [ ] **Step 4:** 같은 명령 → Expected: PASS
- [ ] **Step 5:** `git commit -m "feat: Elo 점수 증감 계산 (#31)"`

---

### Task 2: 스키마와 저장 때의 반영

**Files:**
- Create: `src/main/resources/db/migration/V9__mmr_ranking.sql`
- Modify: `src/main/java/com/ubnori/user/User.java`, `src/main/java/com/ubnori/game/record/GamePlayerRecord.java`, `src/main/java/com/ubnori/game/record/GameRecorder.java`
- Test: `src/test/java/com/ubnori/game/record/GameRecorderTest.java`, `Games.java`, `src/test/java/com/ubnori/global/migration/SchemaMigrationTest.java`

**Interfaces:**
- Consumes: `Elo.delta`, `UserRepository.findByIdForUpdate(Long)`
- Produces:
  - 열 `game_player.mmr_delta INT NULL`, `users.rated_games INT NOT NULL DEFAULT 0`, 색인 `users(account_status, mmr)`·`users(university_id, account_status, mmr)`
  - `User.getRatedGames()`, `public void User.applyRatedGame(int mmrDelta)`
  - `Integer GamePlayerRecord.getMmrDelta()` (빌더에 `mmrDelta`)
  - 테스트 도우미 `Games.completed(List<Long> playerIds, GameMode mode, List<GameLogEntry> log)`(기존 2인자는 FRIENDLY 유지), `Games.autoThrown(long seq, Instant at)`

- [ ] **Step 1: 실패하는 테스트.** `GameRecorderTest`에 추가한다. `Games.completed`는 자리 1이 이긴다. "QUICK"은 `Games.completed(ids, GameMode.QUICK, log)`로 만들고, 직접 둔 로그 `manual()`은 `List.of(Games.start(T0), Games.thrown(1, T1))`이다(표에 로그가 없으면 이것).

| 테스트 이름 | 준비 → 기대 |
| --- | --- |
| `빠른_대전은_두_사람의_점수와_판_수를_바꾸고_증감을_남긴다` | 둘 다 1000 → 자리0 `mmr 984, ratedGames 1, mmrDelta -16`, 자리1 `1016, 1, +16` |
| `저장하는_시점의_점수로_계산한다` | 회원 생성 뒤 JDBC로 자리0을 1200 → 자리0 1176, 자리1 1024 |
| `친선전은_점수를_바꾸지_않는다` | FRIENDLY → `mmrDelta null`, `mmr 1000`, `ratedGames 0` |
| `사람이_직접_둔_수가_없으면_점수를_바꾸지_않는다` | QUICK, `[start, autoThrown(1), moved(2), forfeit(3)]` → 위와 같음 |
| `같은_판을_다시_저장해도_한_번만_반영한다` | 두 번 `save` → 두 번째 `DataIntegrityViolationException`, 자리1 `1016, ratedGames 1` |
| `중간에_실패하면_점수도_그대로다` | QUICK, 같은 seq의 `thrown` 두 건 → 예외, 둘 다 `1000, 0` |
| `정지된_회원의_판도_반영한다` | 자리0을 `SUSPENDED`로 → 984, `ratedGames 1` |
| `한_사람이_낀_두_판을_동시에_저장해도_둘_다_반영된다` | 아래 코드 |

```java
@Test
void 한_사람이_낀_두_판을_동시에_저장해도_둘_다_반영된다() throws Exception {
    int rounds = 20;
    try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
        for (int i = 0; i < rounds; i += 1) {
            CyclicBarrier barrier = new CyclicBarrier(2);
            List<Future<?>> both = new ArrayList<>();
            for (List<Long> ids : List.of(
                    List.of(zero.getId(), one.getId()), List.of(one.getId(), zero.getId()))) {
                both.add(pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    recorder.save(Games.completed(ids, GameMode.QUICK, manual()));
                    return null;
                }));
            }
            for (Future<?> f : both) {
                f.get(30, TimeUnit.SECONDS); // 교착이면 여기서 예외
            }
        }
    }
    for (User u : List.of(zero, one)) {
        User now = users.findById(u.getId()).orElseThrow();
        int sum = jdbc.queryForObject(
                "SELECT SUM(mmr_delta) FROM game_player WHERE user_id = ?", Integer.class, u.getId());
        assertThat(now.getRatedGames()).isEqualTo(rounds * 2);
        assertThat(now.getMmr()).isEqualTo(1000 + sum);
    }
}
```

  `SchemaMigrationTest`의 적용 버전 목록 끝에 `"9"`를 더한다.

- [ ] **Step 2:** `./gradlew test --tests '*GameRecorderTest' --tests '*SchemaMigrationTest'` → Expected: 컴파일 실패(`getRatedGames`, `getMmrDelta`)
- [ ] **Step 3:** V9, `User`, `GamePlayerRecord`를 고치고 `GameRecorder.save`를 다음 순서로 바꾼다. **잠금이 모든 INSERT보다 먼저다**(외래 키 공유 잠금 때문에 순서를 바꾸면 교착).
  1. `session.playerIds()`를 오름차순으로 `findByIdForUpdate(..).orElseThrow()`
  2. `game` INSERT(중복이면 여기서 실패)
  3. 점수에 넣는 판이면 `d = Elo.delta(이긴 회원 mmr, 진 회원 mmr)`, 각자 `applyRatedGame(±d)`
  4. `game_player` 2건(학교는 잠근 회원의 것, `mmrDelta`는 ±d 또는 null) → 수 INSERT
- [ ] **Step 4:** 같은 명령 → Expected: PASS
- [ ] **Step 5: 잠금 순서를 깨 보기.** 잠금(1번)을 `game_player` INSERT 뒤로 옮겨 동시 저장 테스트가 실패하는지 본 뒤 되돌린다. 실패하지 않으면 원장에 `Ruling:`으로 남긴다.
- [ ] **Step 6:** `git commit -m "feat: 판을 저장할 때 MMR을 함께 반영 (#31)"`

---

### Task 3: 게임 기록 API에 점수 변동

**Files:**
- Modify: `src/main/java/com/ubnori/game/record/dto/GameDetailResponse.java`, `dto/GameSummaryResponse.java`, `GameRecordQueryService.java`
- Test: `src/test/java/com/ubnori/game/record/GameRecordControllerTest.java`

**Interfaces:**
- Produces: `GameDetailResponse.Player(int seat, String nickname, GameSchool university, int finishedPieces, GameResult result, Integer mmrDelta)`, `GameSummaryResponse(.., int finishedPieces, Integer mmrDelta, Opponent opponent, Instant endedAt)`

- [ ] **Step 1: 실패하는 테스트** `점수_변동은_반영한_판에만_있다`: QUICK 판(`[start, thrown(1)]`)과 FRIENDLY 판을 저장한다.
  - QUICK 상세: `players[0].mmrDelta == -16`, `players[1].mmrDelta == 16`
  - FRIENDLY 상세: 두 `mmrDelta` 모두 `nullValue()`
  - 자리0의 `/api/games/me`: `items[0].mmrDelta == nullValue()`(나중에 저장한 FRIENDLY), `items[1].mmrDelta == -16`
- [ ] **Step 2:** `./gradlew test --tests '*GameRecordControllerTest'` → Expected: FAIL(`mmrDelta` 경로 없음)
- [ ] **Step 3:** 두 DTO와 `GameRecordQueryService`에 `mmrDelta`를 더한다(`/me`는 내 것)
- [ ] **Step 4:** 같은 명령 → Expected: PASS
- [ ] **Step 5:** `git commit -m "feat: 게임 기록에 점수 변동 표시 (#31)"`

---

### Task 4: 개인 랭킹 API

**Files:**
- Create: `src/main/java/com/ubnori/ranking/RankingController.java`, `RankingService.java`, `RankingRepository.java`, `dto/UserRankingResponse.java`
- Test: `src/test/java/com/ubnori/ranking/RankingControllerTest.java`

**Interfaces:**
- Consumes: `User.getRatedGames()`, `GameSchool.from(University)`, `PageResponse.of(Page, Function)`
- Produces: `GET /api/rankings/users?scope=all|school&page=0&size=20` → `ApiResponse<UserRankingResponse>`

```java
public record UserRankingResponse(PageResponse<Entry> ranking, Me me) {
    public record Entry(long rank, String nickname, GameSchool university, int mmr, int games) {}
    public record Me(Long rank, int mmr, int games) {}
}
```

- [ ] **Step 1: 실패하는 테스트.** `GameRecordControllerTest`처럼 `@SpringBootTest @Transactional` + `VerificationTestSupport`로 회원을 만든다. `@BeforeEach`에서 `UPDATE users SET rated_games = 0`(되돌아간다)으로 다른 데이터를 대상에서 뺀 뒤, JDBC로 `mmr`·`rated_games`·`university_id`를 정한다. 기본 구성: 가대 A 1100, 나대 B 1050, 가대 C 1050, 나대 D 900(모두 `rated_games 2`, 만든 순서 A→D).

| 테스트 이름 | 기대 |
| --- | --- |
| `점수_순이고_동점은_같은_순위다` | `items[*].rank` = 1,2,2,4, 닉네임 A,B,C,D, `items[0]`의 `mmr 1100, games 2, university.id` = 가대, A의 `me.rank 1` |
| `페이지가_나뉘어도_순위가_이어진다` | `size=2&page=0` → A(1), B(2) / `page=1` → C(2), D(4), `totalElements 4` |
| `판이_없거나_ACTIVE가_아니면_빠진다` | E(`rated_games 0`, 2000점), F(`SUSPENDED`, 2000점, 3판) 추가 → 여전히 4명, A가 1위 |
| `교내_순위는_내_학교_안에서_센다` | C가 `scope=school` → A(1), C(2), `me.rank 2` |
| `학교가_없으면_교내_순위는_비어_있다` | 학교 없는 G(`rated_games 1`) → `items` 빈 배열, `me.rank null` |
| `아직_대상이_아니면_내_순위만_null이다` | E → `me.rank null`, `me.mmr 2000`, `me.games 0` |
| `차단한_학교의_심볼은_null이다` | 두 학교에 `symbol_key = 'symbols/0123456789abcdef.png'`, 나대만 `symbol_blocked` → A는 문자열, B는 null |
| `잘못된_값은_400이고_로그인과_인증이_필요하다` | `scope=x`, `scope=ALL`, `page=-1`, `page=2147483647`, `size=0`, `size=51` → 400 / 토큰 없음 401 / 인증 전 회원 403 |

- [ ] **Step 2:** `./gradlew test --tests '*RankingControllerTest'` → Expected: FAIL(404)
- [ ] **Step 3:** 구현.
  - 목록: `order by u.mmr desc, u.id asc`, 학교는 fetch join, count 질의는 따로 둔다. `scope`는 `String` + `@Pattern(regexp = "all|school")`.
  - 순위: 첫 항목 = (범위 안에서 mmr이 더 높은 대상 수) + 1. 그다음 항목은 앞과 mmr이 같으면 같은 순위, 다르면 `page × size + index + 1`. `me.rank`도 "더 높은 대상 수 + 1".
  - 서비스는 `@Transactional(readOnly = true)`.
- [ ] **Step 4:** 같은 명령 → Expected: PASS
- [ ] **Step 5:** `git commit -m "feat: 전체·교내 개인 랭킹 API (#31)"`

---

### Task 5: README와 전체 확인

**Files:**
- Modify: `README.md`(게임 기록 절 뒤에 "개인 랭킹" 절)

- [ ] **Step 1:** README에 점수에 넣는 판, 계산식, 저장 트랜잭션의 잠금 순서, 랭킹 API를 적는다.
- [ ] **Step 2:** `./gradlew --stop && TZ=UTC ./gradlew cleanTest build` → Expected: BUILD SUCCESSFUL, `build/test-results/test/*.xml`의 실패 0(개수를 센다)
- [ ] **Step 3: 규칙 깨 보기** — 각각 테스트가 실패해야 한다: 친선전도 반영 / 전부 자동인 판도 반영 / 진 쪽 증감 부호 / 랭킹의 `rated_games` 조건 / `ACTIVE` 조건 / 동점 순위. 모두 되돌린 뒤 `git status`가 깨끗해야 한다.
- [ ] **Step 4: 실제 서버** — 임시 DB `ubnori_verify`, Redis db 5, 8089 포트(`preview_start`). 다른 학교 두 계정이 **빠른 대전**을 끝까지 둔다. 확인: 상세의 `mmrDelta`, 두 `users.mmr`, `/api/rankings/users`(전체·교내). 끝나면 서버·임시 DB·Redis db 5·`.claude/launch.json`을 되돌린다.
- [ ] **Step 5:** `git commit -m "docs: 개인 랭킹 설명 (#31)"`
