# UI 계약(단일 출처) — m4-m5-plan P4

Android(`:shared:ui`)와 웹이 같이 쓰는 토큰·문자열. 화면 코드는 생성물을 쓰고, 값은 이 폴더에서만 고친다.

| 파일 | 원본 | 생성물 |
|---|---|---|
| `tokens.json` | `design/final/css/tokens.css`(값), `js/motion.js` SPRINGS, `css/app.css`·`web.css` 블러 반경과 역할(`backdrop`), `js/core.js` `phaseOf` 하늘 단계 시작 시각(`sky.stages.*.from`) | `:shared:ui` `LarmuTokens.kt`(Gradle `:shared:ui:generateUiContract`, 컴파일 때 자동), 웹 `src/generated/tokens.css`(`pnpm -C web gen:tokens`, `build`·`dev` 때 자동) |
| `i18n/strings.json` | **이 파일이 원본**(2026-10-23부터). 키 → `{ "ko": …, "en": … }` | Compose MP `values/strings.xml`(en, 기본)·`values-ko/strings.xml`(복수형은 `<plurals>`), `LarmuStringArgs.kt`, `LarmuText.kt`. 웹은 JSON을 직접 import |

`strings.json`을 ko/en 짝 한 파일로 한 이유: 한 언어만 추가·수정하면 같은 줄에서 바로 보이고(두 파일이 따로 어긋나지 않음), 키당 한 줄·키 정렬이라 Android·웹 작업이 동시에 키를 더해도 diff와 병합이 한 줄 단위다. 정렬·한 줄 형식이 아니면 `--check`가 실패한다.

`design/final/js/i18n.js`는 **시안 기준 스냅샷으로 얼렸다**. 검사는 “i18n.js의 키가 모두 계약에 있고 ko/en 값이 같다”이고(`{app}` → Larmu), 시안에 없는 키를 계약에만 더하는 것은 허용한다.

## 문구 추가·변경 절차(M4·M5 에이전트)

1. 쓰기 권한(2026-10-23 오케스트레이터 결정, P6 리뷰 권고 — m4-m5-plan 2.2의 “Android 단독 쓰기”를 고침):
   - 웹 에이전트는 웹 접두사(`web.*`·`wr.*`·`wrp.*`·`wrs.*`처럼 웹에서만 쓰는 영역) **새 키 추가만** `strings.json`에 직접 한다.
   - 웹 접두사 키의 삭제는 웹이 할 수 있다(쓰는 곳이 없음을 grep으로 확인, 2026-10-23 오케스트레이터 결정). 단 시안 스냅숏(`design/final/js/i18n.js`)에 있는 키는 규칙 4대로 시안 변경으로만 지운다.
   - 기존 키의 문구 수정·삭제와 공용 키(두 플랫폼이 쓰는 키)는 Android 쪽에서 한다. 웹은 필요한 키·ko/en 문구·자리표시자를 보고에 적어 넘긴다.
     그 밖의 `ui-contract/**`(tokens.json·스크립트)도 지금처럼 Android 쪽 또는 오케스트레이터가 정한 작업에서 고친다.
   - 커밋 전에 `node ui-contract/scripts/strings.mjs --check`와 `./gradlew :shared:ui:desktopTest`를 돌린다.
   - 다른 에이전트가 같은 파일을 고치는 중(미커밋)이면 줄을 골라 커밋하지 말고 오케스트레이터와 순서를 맞춘다.
2. 키 이름: `영역.이름`(글자·숫자, 구분은 `.`·`-`만, `_` 금지). 플랫폼 하나만 쓰는 새 키는 `web.*`·`app.*`, 둘 다 쓰면 `common.*` 또는 화면 영역 접두. 서버 오류 문구는 서버 `messageKey`와 같은 키.
3. 값: ko·en 둘 다 쓴다. 문장은 통째로 키 하나, 바뀌는 값은 `{이름}`(두 언어의 이름 집합이 같아야 함, 순서·반복은 달라도 됨). 앱 이름은 `Larmu`로 직접 쓴다(`{app}` 금지). `%1$s` 같은 문자열을 그대로 쓰지 않는다.
4. 시안 키(i18n.js에 있는 키)의 문구는 바꾸지 않는다. 바꾸거나 지워야 하면 디자인 변경으로 보고, 오케스트레이터 결정 뒤 i18n.js 스냅샷과 같은 커밋에서 고친다.
5. 엔진 알림·울림 Activity 문자열은 `androidApp/src/main/res/values*`에 둔다. 계약 키의 리소스 이름(`.`·`-` → `_`)이 그 이름과 겹치면 검사가 실패한다.
6. 정렬·검사·생성:
   ```sh
   node ui-contract/scripts/strings.mjs --format   # 정렬·한 줄 형식으로 다시 쓰고 검사
   node ui-contract/scripts/strings.mjs --check    # 형식, ko/en·자리표시자·{app}·괄호, 엔진 이름 충돌, 시안 포함
   ./gradlew :shared:ui:desktopTest                # 생성기 검사 + 모든 문자열 ko/en 왕복
   pnpm -C web test:gen
   ```
7. Compose에서 `{이름}`은 `%N$s`가 되고, N은 en 문장에 처음 나오는 순서다(`LarmuStringArgs.order`). 화면 코드는 순서를 외우지 않고 생성 함수
   `LarmuText.<리소스 이름>(이름 = 값, …)`을 이름 붙은 인자로 부른다(P5 L4). 반환값은 `UiText`(컴포지션에서 `resolve()`, 밖에서 `load()`),
   값에는 다른 `UiText`나 사용자 입력(`UiText.Raw`)을 넣을 수 있다. Kotlin 예약어 이름(`{when}`)은 `` `when` = … ``로 쓴다. 자리표시자 없는 키는 `Res.string.<이름>`.
8. **복수형**(P5): en 문장이 수에 따라 달라지면 `<키>.one`을 더한다. 기본 키 문장이 `other`이고 `{n}`이 수량이다. `.one`의 ko는 기본 키와 같은 문장으로 쓰고
   (ko에는 `one`이 없음), 자리표시자 집합도 같아야 한다. Compose는 `<plurals>`(en one/other, ko other)와 `LarmuText.<이름>(n = …)`(`n: Int`), 웹은
   `Intl.PluralRules(lang).select(n) === 'one'`이면 `.one`을 쓴다. 지금은 `one`만 허용한다(다른 CLDR 범주는 그 언어가 생길 때). 시안 문구에 `(s)`가 있거나
   수량이 둘인 문장(`badge.lagging`, `draft.sent`, `inv.meta`, `tg.inviteMeta`)은 시안 변경 없이는 고치지 않는다(규칙 4).

## 규칙

- Android 리소스 이름은 `.`·`-`를 `_`로 바꾼다(`res.snack` → `res_snack`, `region.ko-KR` → `region_ko_KR`). 대소문자만 다른 충돌도 실패.
- 생성기(Gradle)와 `strings.mjs`는 같은 규칙을 검사한다: ko/en 누락, 자리표시자 이름 집합 차이, `{app}`, 짝 없는 중괄호, 리터럴 `%N$s`, 리소스 이름 충돌, 엔진 strings.xml 이름 충돌,
  복수형(기본 키 없음·`{n}` 없음·ko가 기본 키와 다름·자리표시자 차이·`one` 외 범주).
- 토큰: `tokens.json` 값은 디자인 원본과 같아야 한다. 디자인을 바꾸면 tokens.css와 tokens.json을 함께 고친다.
- 하늘 단계 시작(`sky.stages.*.from`, 지역 벽시계 `HH:mm`, 다음 단계 시작 전까지): `check-tokens.mjs`가 core.js `phaseOf`의 경계와 대조하고, 같은 시각 없음·시간 순서가 `sky.order`(시계 방향)와 같음을 검사한다.
  Compose는 `LarmuTokens.Sky.<단계>.fromMinute`(하루 중 분), 웹은 `theme/sky.ts`가 직접 읽는다.
- 블러 역할(`backdrop`, P5 L2): 역할마다 `blur` 토큰 이름·`saturate`(%, 없으면 100)·그 값을 쓰는 디자인 CSS 선택자. `check-tokens.mjs`가 app.css·web.css의
  `backdrop-filter` 규칙과 대조한다(역할 없는 블러 규칙, 없는 선택자, 반경·saturate 차이, 쓰이지 않는 blur 토큰은 실패). Compose는 `LarmuTokens.Backdrop.<역할>`
  (반경 dp = CSS 가우스 σ, saturation 배수). `blur` 평면 맵은 웹 생성기가 그대로 읽으므로 형식을 바꾸지 않는다.
- 구슬(A6, D2): `orb.palette`는 그룹 색 번호 0~5의 밝음 → 중간 → 깊음(시안 social.js `ORBS`, `check-tokens.mjs`가 대조). 저장된 색이 없거나 범위 밖이면
  `orb.fallback` 규칙(그룹 ID의 16진 숫자 마지막 4자리 mod 팔레트 크기)으로 정해 모든 클라이언트가 같은 구슬을 보인다. `orb.examples`는 두 플랫폼이 같이 검사하는
  입력·기대값이다(Compose `LarmuTokens.Orb`·`OrbTest`, 웹은 tokens.json을 직접 읽는다).
- 대비(P5 L7): `check-tokens.mjs`가 단계마다 그 테마의 글자 토큰(ink·ink-2·ink-3·accent-ink·warn·danger·ok·group)을 하늘 정지점 4개, s4 위 글로(최대 세기),
  그 위 유리(glass·glass-solid·glass-strong·glass-strong-solid)와 대비해 4.5:1 미만이면 실패한다. 색 토큰을 바꾸면 이 검사가 함께 돈다.

## 명령

```sh
node ui-contract/scripts/strings.mjs --check     # 문구 계약
node ui-contract/scripts/check-tokens.mjs        # tokens.json ↔ tokens.css(블록·값·@property)·motion.js·블러 반경·core.js 하늘 시작
./gradlew generateUiContract                     # Kotlin·Compose 리소스 생성, 두 번 실행해도 같은 바이트
pnpm -C web test:gen                             # 웹 CSS 생성 결정성·디자인 값·스프링 일치, strings.json 규칙
```
