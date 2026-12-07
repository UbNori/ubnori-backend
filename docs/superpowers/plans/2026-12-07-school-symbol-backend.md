# 학교 심볼 (백엔드) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 실제 학교 139곳을 등록하고, 학교 심볼 이미지를 서버 저장소에서 내려주며, 학교 응답에 `symbolUrl`을 담는다.

**Architecture:** `university.symbol_key`가 저장소(S3) 객체를 가리키고, 공개 GET 경로가 그 객체를 내려준다. 학교 데이터는 새 Flyway 위치 `db/reference`에 두어(테스트는 `db/migration`만 쓴다) 기존 테스트의 빈 학교 표 가정을 지킨다. 심볼 파일은 파이썬 도구가 문서에서 레포 밖 폴더로 꺼내고, 서버의 가져오기 실행기가 그 폴더를 저장소에 올린다.

**Tech Stack:** Spring Boot 4.1 / Java 21, Flyway, MySQL, AWS S3 SDK(S3Mock), Python 3 + Pillow(도구)

**Spec:** `docs/superpowers/specs/2026-12-07-school-symbol-design.md`

## Global Constraints

- **심볼 이미지와 원본 문서는 레포에 커밋하지 않는다.** 테스트의 PNG는 테스트 코드가 만든다.
- `symbol_key` 형식: `symbols/{SHA-256 16진수 64자}.png`. `symbolUrl` 형식: `/api/universities/{id}/symbol?v={해시 앞 12자}`, 심볼이 없으면 `null`.
- 심볼 응답 헤더: `Content-Type: image/png`, `Cache-Control: public, max-age=86400`.
- 심볼 이미지: PNG, 256×256, 512KB 이하.
- 학교 조회 상한 300.
- 등록 결과: 학교 139곳(심볼 138). 강릉원주대학교 제외, 안동대학교는 `국립경국대학교`(심볼 없음). 오타 `이회여자대학교`→`이화여자대학교`, `인재대학교`→`인제대학교`.
- 커밋 메시지는 `(#86)`으로 끝나고 attribution 줄을 넣지 않는다. 커밋 전 `./gradlew spotlessApply`.
- 로컬 3306의 MySQL은 건드리지 않는다.

## Review Focus

1. macOS의 파일 이름은 자모가 풀린 형태(NFD)로 올 수 있다 → 그래도 학교 이름과 짝지어진다. (Task 3)
2. `symbol_key`는 있는데 저장소에 객체가 없다 → 500이 아니라 404. (Task 2)
3. 같은 이름의 학교가 이미 있는 DB에 등록 마이그레이션이 돈다 → 실패하지 않고 기존 행을 그대로 둔다. (Task 4)
4. 가져오기 폴더에 `.DS_Store`, `_check.png`, PNG가 아닌 파일, 너무 큰 파일이 섞여 있다 → 그것만 건너뛰고 나머지는 올린다. (Task 3)
5. 파일 이름에 해당하는 학교가 없다(이름이 바뀜) → 조용히 버리지 않고 결과에 이름이 남는다. (Task 3)

---

### Task 1: `symbol_key`와 응답의 `symbolUrl`, 조회 상한 300

**Files:**
- Create: `src/main/resources/db/migration/V6__university_symbol.sql`
- Modify: `university/University.java`, `university/dto/UniversityResponse.java`, `university/UniversityService.java`(상한), `university/UniversityController.java`(설명의 100 → 300), `match/MatchView.java`, `match/GameStarter.java`
- Test: `university/UniversityApiIntegrationTest.java`, `realtime/MatchMessagesTest.java`, `match/GameStarterTest.java`

**Interfaces:**
- Produces: `String University.getSymbolKey()`, `void University.changeSymbol(String key)`(null이면 끔), `String University.symbolUrl()`; `UniversityResponse(Long id, String name, String shortName, String primaryColor, String symbolUrl, MascotResponse mascot)`; `MatchView.School(Long id, String name, String shortName, String primaryColor, String symbolUrl)`

- [ ] **Step 1: 실패하는 테스트**
  - `UniversityApiIntegrationTest.심볼이_있으면_symbolUrl이_오고_없으면_null이다`: 한 학교에 `changeSymbol("symbols/" + "a".repeat(64) + ".png")` → `$.data[0].symbolUrl` = `/api/universities/{id}/symbol?v=aaaaaaaaaaaa`, 다른 학교는 `contains(nullValue())`. `symbolKey`라는 필드는 응답에 없다.
  - 기존 `결과는_최대_100개까지만_준다` → `결과는_최대_300개까지만_준다`: 301곳을 넣고 `hasSize(300)`(전체·검색 둘 다).
  - `MatchMessagesTest`의 글자 그대로의 JSON에서 학교 객체 끝을 `"primaryColor":"#112233","symbolUrl":"/api/universities/3/symbol?v=abc"}`로 고친다.
  - `GameStarterTest`에 한 건: 심볼이 있는 학교의 상대 정보 `opponent().university().symbolUrl()`이 `University.symbolUrl()`과 같다.
- [ ] **Step 2: 실패 확인** — Run: `./gradlew test --tests '*UniversityApiIntegrationTest' --tests '*MatchMessagesTest' --tests '*GameStarterTest'` / Expected: 컴파일 오류로 FAIL
- [ ] **Step 3: 구현** — V6: `ALTER TABLE university ADD COLUMN symbol_key VARCHAR(100) NULL`(주석: 저장소의 심볼 객체 키, null이면 심볼 없음). `symbolUrl()`의 `v`는 키의 `symbols/` 다음 12자.
- [ ] **Step 4: 통과 확인** — Step 2의 명령 / Expected: PASS
- [ ] **Step 5: 커밋** — `feat: 학교에 심볼 키를 두고 응답에 symbolUrl 추가 (#86)`

### Task 2: 심볼 내려주기

**Files:**
- Create: `university/UniversitySymbolService.java`, `university/UniversityErrorCode.java`
- Modify: `university/UniversityController.java`, `global/config/SecurityConfig.java`(`PUBLIC_GET_PATHS`에 `/api/universities/*/symbol`)
- Test: `university/UniversitySymbolApiTest.java`

**Interfaces:**
- Consumes: `University.getSymbolKey()`, `S3Client`, `StorageProperties.bucket()`
- Produces: `byte[] UniversitySymbolService.load(long universityId)`; `UniversityErrorCode.SYMBOL_NOT_FOUND`(404); `GET /api/universities/{id}/symbol`

- [ ] **Step 1: 실패하는 테스트** (`@Import(TestcontainersConfiguration.class) @SpringBootTest @AutoConfigureMockMvc @Transactional`, 객체는 `S3Client.putObject`로 직접 넣고 끝나면 지운다)
  - `로그인_없이_심볼_PNG를_받는다`: 200, 본문이 넣은 바이트와 같고, `Content-Type` `image/png`, `Cache-Control` `public, max-age=86400`
  - `낡은_토큰이_있어도_받는다`: `Authorization: Bearer garbage` → 200
  - `심볼이_없는_학교와_없는_학교는_404_SYMBOL_NOT_FOUND다`
  - `키는_있는데_객체가_없으면_404다`
  - `GET이_아니면_공개가_아니다`: 토큰 없이 POST → 401
- [ ] **Step 2: 실패 확인** — Run: `./gradlew test --tests '*UniversitySymbolApiTest'` / Expected: FAIL(404/401)
- [ ] **Step 3: 구현** — `S3Client.getObjectAsBytes`, `NoSuchKeyException` → `BusinessException(SYMBOL_NOT_FOUND)`. 컨트롤러는 `ResponseEntity<byte[]>`(`@SecurityRequirements`, 한국어 `@Operation`).
- [ ] **Step 4: 통과 확인** — Expected: PASS
- [ ] **Step 5: 커밋** — `feat: 학교 심볼 이미지 API (#86)`

### Task 3: 가져오기 실행기

**Files:**
- Create: `university/SymbolImporter.java`, `university/SymbolImportRunner.java`
- Modify: `university/UniversityRepository.java`
- Test: `university/SymbolImporterTest.java`

**Interfaces:**
- Consumes: `University.changeSymbol`, `S3Client`, `StorageProperties.bucket()`
- Produces: `SymbolImporter.Report importFrom(Path dir)` with `record Report(int updated, int unchanged, List<String> unknown, List<String> rejected)`; `Optional<University> UniversityRepository.findByName(String name)`; `SymbolImportRunner implements ApplicationRunner`, `@ConditionalOnProperty("ubnori.symbols.import-dir")`

- [ ] **Step 1: 실패하는 테스트** (`@TempDir`, PNG는 `BufferedImage` 256×256 + `ImageIO`로 만든다)
  - `파일_이름의_학교에_올리고_키를_기록한다`: `updated` 1, 키가 `symbols/{파일의 SHA-256}.png`, 저장소 객체 바이트가 같다
  - `두_번_실행하면_바뀌지_않는다`: 두 번째 `updated` 0·`unchanged` 1
  - `파일이_바뀌면_새_키가_된다`
  - `자모가_풀린_파일_이름도_짝지어진다`: `Normalizer.normalize(name, NFD) + ".png"` → `updated` 1
  - `없는_학교_이름은_unknown에_남는다`
  - `숨김_파일_밑줄_파일_PNG가_아닌_파일_크기가_다른_파일_큰_파일은_건너뛴다`: `.DS_Store`·`_check.png`는 어느 목록에도 없고, 글자 파일을 `.png`로 만든 것·100×100 PNG·512KB 초과 PNG는 `rejected`, 함께 있는 정상 파일은 올라간다
  - `폴더가_없으면_예외`: `IllegalArgumentException`
- [ ] **Step 2: 실패 확인** — Run: `./gradlew test --tests '*SymbolImporterTest'` / Expected: 컴파일 오류
- [ ] **Step 3: 구현** — 파일 이름(확장자 제외)을 NFC로 바꿔 `findByName`. 검사 통과 후 `putObject`(contentType `image/png`) 뒤에 `changeSymbol`. 이름이 `.`·`_`로 시작하면 무시. 실행기는 보고서를 한국어로 로그에 남긴다(올림·그대로·없는 학교 이름·거절 파일).
- [ ] **Step 4: 통과 확인** — Expected: PASS
- [ ] **Step 5: 커밋** — `feat: 학교 심볼 가져오기 실행기 (#86)`

### Task 4: 문서에서 꺼내는 도구와 학교 139곳 등록

**Files:**
- Create: `tools/symbols/extract_symbols.py`, `tools/symbols/test_extract_symbols.py`, `src/main/resources/db/reference/V7__register_universities.sql`(도구가 만든다)
- Modify: `src/main/resources/application.yml`, `application-local.yml`, `application-dev.yml`(Flyway `locations`에 `classpath:db/reference`)
- Test: `university/ReferenceUniversitiesTest.java`

**Interfaces:**
- Produces(도구): `pair(document_xml, rels_xml) -> list[(str 원래 이름, str 그림 경로)]`, `official_name(name) -> str | None`(None이면 제외), `has_symbol(official) -> bool`, `short_name(official) -> str`, `school_color(PIL.Image) -> "#RRGGBB"`; 명령 `python3 extract_symbols.py <docx> <출력 폴더> [--sql <파일>]`

- [ ] **Step 1: 도구의 실패하는 테스트** (`unittest`, 합성 XML과 합성 이미지)
  - 짝짓기: 그림 5·이름 5 묶음 두 개를 순서대로 짝짓고, 제목 `국내 주요 대학교`와 연달아 겹친 이름은 무시한다. 묶음의 개수가 다르면 `ValueError`
  - `official_name`: `이회여자대학교`→`이화여자대학교`, `인재대학교`→`인제대학교`, `공주대학교`→`국립공주대학교`(국립 11곳: 공주·군산·금오공과·목포·목포해양·부경·순천·창원·한국교통·한국해양·한밭), `강릉원주대학교`→`None`, `안동대학교`→`국립경국대학교`; `has_symbol("국립경국대학교")`는 False
  - `short_name`: 기본은 `국립`을 떼고 `대학교`→`대`. 예외표: 한국외국어→한국외대, 부산외국어→부산외대, 서울과학기술→서울과기대, 이화여자→이화여대, 서울여자→서울여대, 포항공과→포스텍, 한국방송통신→방송대, 한국교통→교통대, 한국해양→해양대, 금오공과→금오공대, 한국공학→한국공대, 청강문화산업→청강대, 한국항공→항공대, 한국체육→한체대, 차의과학→차의과대, 화성의과학→화성의과대
  - `school_color`: 흰 바탕에 파랑이 가장 많으면 파랑 계열, 밝은 노랑은 흰 글자 대비 4.5 이상이 될 때까지 어둡게, 흑백뿐이면 `#1F2A44`
  - 출력 폴더가 Git 작업 폴더 안이면 거절한다
- [ ] **Step 2: 실패 확인** — Run: `python3 -m unittest discover -s tools/symbols` / Expected: FAIL(모듈 없음)
- [ ] **Step 3: 도구 구현** — 출력: `<학교 공식 이름>.png`(여백을 잘라 256×256 투명 바탕에 맞춤) 138개, `_check.png`(번호·이름·심볼 대조 그림), `_schools.tsv`(이름·약칭·색). `--sql`은 `INSERT INTO university (name, short_name, primary_color, active) VALUES … ON DUPLICATE KEY UPDATE name = name;`을 이름순으로 쓴다. 140개가 아니면 실패한다.
- [ ] **Step 4: 통과 확인 후 실제 문서에 실행** — `python3 tools/symbols/extract_symbols.py "../대학교 심볼 모음.docx" <스크래치패드>/symbols-out --sql src/main/resources/db/reference/V7__register_universities.sql` / Expected: 학교 139, 그림 138. **`_check.png`를 나눠 읽어 138개 모두 이름과 심볼이 맞는지 눈으로 확인**하고, 어긋나면 도구를 고쳐 다시 만든다. 대조 그림과 약칭·색 표는 사용자에게 보낸다.
- [ ] **Step 5: 마이그레이션의 실패하는 테스트** — `ReferenceUniversitiesTest`(`SampleSeedTest` 방식으로 스크립트를 트랜잭션 안에서 실행)
  - 139행, 이름 중복 없음, 약칭 30자 이하, 색이 `#[0-9A-F]{6}`이고 흰색 대비 4.5 이상
  - `강릉원주대학교`·`안동대학교` 없음, `국립경국대학교`·`이화여자대학교`·`인제대학교` 있음
  - `서울대학교`를 먼저 다른 색으로 넣고 실행해도 성공하며 그 색이 그대로다
  - `application.yml`·`application-local.yml`·`application-dev.yml`의 Flyway `locations`에 `classpath:db/reference`가 있다(파일을 읽어 확인)
- [ ] **Step 6: 설정 수정 후 통과 확인** — Run: `./gradlew test --tests '*ReferenceUniversitiesTest' --tests '*SampleSeedTest' --tests '*UniversityApiIntegrationTest'` / Expected: PASS
- [ ] **Step 7: 커밋** — `feat: 실제 학교 139곳 등록과 심볼 추출 도구 (#86)`

### Task 5: 문서, 실제 확인, 전체 테스트

**Files:**
- Modify: `README.md`(학교 API에 `symbolUrl`·심볼 경로·상한 300, "학교 데이터와 심볼" 절: `db/reference`, 도구 → 가져오기 순서, 심볼 끄는 법 `UPDATE university SET symbol_key = NULL WHERE name = ?`에 더해 **도구의 "심볼 없음" 목록(`has_symbol`)에도 그 학교를 넣는다**(그러지 않으면 다시 가져올 때 살아난다), 파일을 커밋하지 않는 규칙), 설계서(검증 결과 절 추가)

- [ ] **Step 1: README 작성**
- [ ] **Step 2: 실제 서버 확인** — compose를 띄우고 **임시 데이터베이스**(`ubnori_symbols`)를 만들어 `--spring.datasource.url`로 연결한다(기존 로컬 DB에 V7을 적용하지 않는다). `--ubnori.symbols.import-dir=<폴더>`로 실행 → 로그에 올림 138, 없는 이름 0, 거절 0. `GET /api/universities`가 139+샘플 3 = 142곳, `symbolUrl`이 있는 곳 138. 한 학교의 심볼을 받아 PNG 256×256인지 본다. 다시 실행해 그대로 138인지 본다. 끝나면 서버를 끄고 임시 DB와 올린 객체를 지운다.
- [ ] **Step 3: 규칙 깨 보기** — 각각 지정 테스트가 깨져야 한다: ① NFC 변환 생략 ② `NoSuchKeyException` 처리 생략 ③ 상한 300→100 ④ `ON DUPLICATE KEY UPDATE` 제거 ⑤ 크기 검사 생략 ⑥ 보안 공개 경로 제거
- [ ] **Step 4: 전체 테스트** — `./gradlew test`(백그라운드) / Expected: 실패 0, 기준 995 + 새 테스트
- [ ] **Step 5: 커밋** — `docs: 학교 심볼 README와 검증 결과 (#86)`
