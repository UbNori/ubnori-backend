# 학교 심볼 용량 줄이기 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 추출 도구가 심볼을 256×256 · 256색 PNG로 저장해 139개를 8.46MB에서 약 1.7MB로 줄인다.

**Architecture:** 저장 직전에만 팔레트로 바꾼다(`compact`). 색 추출·대조 그림은 원래 RGBA를 쓴다. 서버 코드는 바꾸지 않고, 팔레트 PNG를 가져오기가 받는다는 것만 테스트로 고정한다.

**Tech Stack:** Python 3 + Pillow(도구), Java 21 / Spring Boot(테스트만)

**Spec:** `docs/superpowers/specs/2026-12-07-symbol-size-design.md`

## Global Constraints

- 심볼 이미지와 원본 문서는 레포에 커밋하지 않는다. 테스트의 그림은 테스트 코드가 만든다.
- 심볼: PNG, 256×256, 512KB 이하. `Cache-Control: public, max-age=86400`은 바꾸지 않는다.
- 도구의 의존성은 Pillow뿐이다(SVG의 rsvg-convert는 그대로).
- 커밋 메시지는 `(#88)`로 끝나고 attribution 줄을 넣지 않는다. Java를 고치면 커밋 전 `./gradlew spotlessApply`.
- 로컬 3306의 MySQL은 건드리지 않는다.

## Review Focus

1. 순백 바탕에 거의 흰 점이 섞인 그림 → 순백은 순백으로 남는다. (Task 1)
2. 투명한 바탕 → 알파 0으로 남는다. (Task 1)
3. 색이 256개보다 적은 단색 그림(따로 둔 파일) → 색이 바뀌지 않고 저장된다. (Task 1)
4. 같은 그림을 두 번 저장 → 바이트가 같다(가져오기의 "그대로" 판정). (Task 1)
5. 팔레트 PNG를 서버가 거절 → 거절하지 않고 올린다. (Task 2)

---

### Task 1: 추출 도구가 256색 PNG로 저장

**Files:**
- Modify: `tools/symbols/extract_symbols.py` (모듈 설명, 새 함수 `compact`, `main`의 저장 부분)
- Test: `tools/symbols/test_extract_symbols.py`

**Interfaces:**
- Produces: `compact(picture: Image) -> Image` — RGBA를 받아 같은 크기의 `P` 모드(팔레트 RGBA, 256색 이하)를 돌려준다.

- [ ] **Step 1: 실패하는 테스트 작성** (`class CompactTest`)
  - `test_result_is_a_palette_image_with_at_most_256_colors`: 색이 수천 개인 256×256 그림 → `mode == "P"`, 크기 같음, `convert("RGBA").getcolors(70000)` 길이 ≤ 256, PNG 바이트가 원래의 절반 미만.
  - `test_wide_flat_colors_stay_exact`: 순백 넓은 면 + 순백에 가까운 점(250~254) + 투명 영역 + 단색 면 → 순백 `(255,255,255,255)`, 단색, 투명 알파 0이 그대로.
  - `test_few_colors_are_unchanged`: 색 3개짜리 그림 → `convert("RGBA")`의 바이트가 원본과 같음.
  - `test_same_picture_gives_the_same_bytes`: 두 번 저장한 PNG 바이트가 같음.
  - `class OutputTest`의 `test_main_writes_palette_pngs`: `synthetic_docx`로 `main()` → `학교0대학교.png`가 `P` 모드, 256×256. (`check_sheet`의 글꼴이 macOS 전용이라 `_check.png` 생성은 대역으로 바꾼다.)
- [ ] **Step 2: 실패 확인** — `python3 -m unittest discover -s tools/symbols` → `compact` 없음
- [ ] **Step 3: `compact` 구현**: `picture.quantize(256, method=Image.Quantize.FASTOCTREE)` 뒤, 팔레트 칸마다 원래 색의 최빈값이 그 칸 점의 절반 이상이면 `putpalette(..., "RGBA")`로 그 색을 넣는다. `main`은 `compact(image).save(path, optimize=True)`.
- [ ] **Step 4: 통과 확인** — 같은 명령, 전부 통과
- [ ] **Step 5: 깨 보기** — 최빈색 되살리기를 지우면, `main`에서 `compact`를 빼면 각각 테스트가 실패하는지
- [ ] **Step 6: 커밋** `chore: 학교 심볼을 256색 PNG로 저장 (#88)`

### Task 2: 가져오기 계약 고정과 문서

**Files:**
- Test: `src/test/java/com/ubnori/university/SymbolImporterTest.java`
- Modify: `README.md` ("학교 데이터와 심볼")

- [ ] **Step 1: 테스트 작성** `투명색이_있는_256색_PNG도_올린다`: `BufferedImage.TYPE_BYTE_INDEXED` + `IndexColorModel`(알파 포함)로 만든 256×256 PNG → `updated == 1`, `rejected` 비어 있음, 저장된 바이트가 같음.
- [ ] **Step 2: 실행** — `./gradlew test --tests '*SymbolImporterTest'` → 통과(서버 코드는 바꾸지 않는다)
- [ ] **Step 3: README** 1단계에 "256×256, 256색 PNG로 저장한다(139개 약 1.7MB)"를 더한다.
- [ ] **Step 4: 커밋** `test: 팔레트 PNG 가져오기 확인, README (#88)`

### Task 3: 로컬에서 다시 가져와 확인

- [ ] 빈 폴더에 두 번 추출해 파일이 같은지, 용량 합계, `_schools.tsv`와 `_check.png`가 줄이기 전과 같은지.
- [ ] compose(MySQL 3307)로 서버를 띄워 가져오기: 올림 수, 거절 0, 심볼 응답이 파일과 같은지, `Cache-Control`.
- [ ] 브라우저로 첫 화면의 심볼 격자를 확인하고 받은 용량을 잰다.
