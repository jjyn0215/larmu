# UI 계약(단일 출처) — m4-m5-plan P4

모든 플랫폼(옛 Android·데스크톱 `:shared:ui`, 새 Android `android/`, 웹)이 같이 쓰는 토큰·문자열. 화면 코드는 생성물을 쓰고, 값은 이 폴더에서만 고친다.
생성물은 플랫폼 표준 형식이다(ADR [0033](../docs/adr/0033-ui-contract-platform-outputs.md)): 새 Android는 아래 “새 Android” 행, Apple String Catalog는 I0 때 더한다.

| 파일 | 원본 | 생성물 |
|---|---|---|
| `tokens.json` | `design/final/css/tokens.css`(값), `js/motion.js` SPRINGS, `css/app.css`·`web.css` 블러 반경과 역할(`backdrop`), `js/core.js` `phaseOf` 하늘 단계 시작 시각(`sky.stages.*.from`) | `:shared:ui` `LarmuTokens.kt`(Gradle `:shared:ui:generateUiContract`, 컴파일 때 자동), 웹 `src/generated/tokens.css`(`pnpm -C web gen:tokens`, `build`·`dev` 때 자동) |
| `i18n/strings.json` | **이 파일이 원본**(2026-10-23부터). 키 → `{ "ko": …, "en": … }` | Compose MP `values/strings.xml`(en, 기본)·`values-ko/strings.xml`(복수형은 `<plurals>`), `LarmuStringArgs.kt`, `LarmuText.kt`. 웹은 JSON을 직접 import |
| `i18n/languages.json` | 앱의 언어 목록(다국어 S1, [i18n-plan](../docs/i18n-plan.md)). 언어마다 ID(BCP 47, 지역 없음)·자국어 이름·상태(`draft`/`shipped`)·CLDR 복수형·Android 엔진 한정자·Compose 디렉터리·사이트 경로·og 로캘·본문 글꼴·월 표기 | `LarmuLanguages.kt`(`offered` = shipped, `-Plarmu.i18n.drafts=true`면 draft도), 웹 `src/i18n/languages.ts`·공개 사이트 경로·hreflang, APK·locales_config·Robolectric 검사 |
| `i18n/l10n/<id>.json` | ko/en 밖 언어의 번역. 키 → `{ "t": 번역, "src": en 문장 SHA-256 앞 8자 }`, 한 줄에 키 하나, 정렬 | Compose `values-<dir>/strings.xml`(최신 en에서 번역한 키만, 나머지는 `values/` en), 웹 `src/generated/strings/<id>.json`(`gen-strings.mjs`, 키마다 en 채움, 그 언어를 보일 때만 불러옴) |
| `i18n/resolve-cases.json` | 시스템·브라우저 언어 태그 → 언어 ID 표(`zh-TW` → zh-Hant, `es-419` → es, 목록 밖 → en), 적용 태그, Compose 한정자 | Kotlin `LanguageTags`(desktopTest)와 `scripts/languages.mjs`(웹 vitest·test:gen)가 같은 표로 검사 |
| 새 Android(`android/`) | 위 `strings.json`·`l10n/`·`languages.json`·`tokens.json` | `node ui-contract/scripts/android-res.mjs --write`가 `android/core/designsystem/src/generated/`에 쓴다(커밋, CI가 `--check`로 대조): `res/values*/strings.xml`(공개 언어만, en = `values/`, 나머지는 `languages.json` `android` 한정자, 번역은 최신 키만이고 나머지는 Android가 en으로 폴백, `{name}` → en 순서의 `%N$s`, `.one` → `<plurals>`)과 `LarmuTokens.kt` |
| `i18n/glossary.json` | 번역 용어집: 언어별 말투·문장부호·성 중립 지침, 핵심 용어(ko/en과 언어별 고정 번역, S2에서 채움) | 번역·교차 검토 입력 |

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
5. 엔진 알림·울림 Activity 문자열(계약 밖, 옛 앱 문구)은 옛 앱은 `androidApp/src/main/res/values*`에, 새 앱은 `android/feature/ringing/src/main/res/values*`(알림 채널 이름, ADR 0038)에 둔다. 계약 키의 리소스 이름(`.`·`-` → `_`)이 그 이름과 겹치면 검사가 실패한다(옛 앱은 `strings.mjs --check`, 새 앱은 `android-res.mjs --check`).
6. 정렬·검사·생성:
   ```sh
   node ui-contract/scripts/strings.mjs --format   # 정렬·한 줄 형식으로 다시 쓰고 검사
   node ui-contract/scripts/strings.mjs --check    # 형식, ko/en·자리표시자·{app}·괄호, 엔진 이름 충돌, 시안 포함
   ./gradlew :shared:ui:desktopTest                # 생성기 검사 + 모든 문자열 ko/en 왕복
   node ui-contract/scripts/android-res.mjs --write # 새 Android 생성물 다시 쓰기(같은 커밋에 넣는다, 빠지면 CI --check 실패)
   pnpm -C web test:gen
   ```
7. Compose에서 `{이름}`은 `%N$s`가 되고, N은 en 문장에 처음 나오는 순서다(`LarmuStringArgs.order`). 화면 코드는 순서를 외우지 않고 생성 함수
   `LarmuText.<리소스 이름>(이름 = 값, …)`을 이름 붙은 인자로 부른다(P5 L4). 반환값은 `UiText`(컴포지션에서 `resolve()`, 밖에서 `load()`),
   값에는 다른 `UiText`나 사용자 입력(`UiText.Raw`)을 넣을 수 있다. Kotlin 예약어 이름(`{when}`)은 `` `when` = … ``로 쓴다. 자리표시자 없는 키는 `Res.string.<이름>`.
8. **복수형**(P5): en 문장이 수에 따라 달라지면 `<키>.one`을 더한다. 기본 키 문장이 `other`이고 `{n}`이 수량이다. `.one`의 ko는 기본 키와 같은 문장으로 쓰고
   (ko에는 `one`이 없음), 자리표시자 집합도 같아야 한다. Compose는 `<plurals>`(en one/other, ko other)와 `LarmuText.<이름>(n = …)`(`n: Int`), 웹은
   `Intl.PluralRules(lang).select(n) === 'one'`이면 `.one`을 쓴다. 지금은 `one`만 허용한다(다른 CLDR 범주는 그 언어가 생길 때). 시안 문구에 `(s)`가 있거나
   수량이 둘인 문장(`badge.lagging`, `draft.sent`, `inv.meta`, `tg.inviteMeta`)은 시안 변경 없이는 고치지 않는다(규칙 4).

## 번역(다국어, PRD 개정 12)

ko/en은 위 절차 그대로 `strings.json`에서만 쓴다(키 추가·en 문장 수정·삭제). ja·zh-Hans·zh-Hant·es·de·fr은 `l10n/<id>.json`에만 있고, 언어마다 S2 작업 하나가 그 파일만 쓴다
(같은 줄 충돌 없음). 번역은 키를 더하지 않는다. 번역 언어에 필요한 문장이 없으면(예: fr에만 단수형이 필요한 키) ko/en 키를 먼저 더한다.

1. 상태(`languages.json` `status`): `draft`는 저장소에만 있고 어디에도 실리지 않는다(앱 리소스·웹 사전·사이트·언어 목록·locales_config에서 빠짐). 확인은 `-Plarmu.i18n.drafts=true` 빌드와
   `pnpm -C web dev`의 `/login?lang=<id>`로 한다. `shipped`로 바꾸는 커밋 하나가 “언어 공개”다.
2. 공개된 번역 언어: ja(2026-12-02). 번역 한 줄: `"key": { "t": "訳文", "src": "<sourceHash(en)>" }`. `src`는 번역할 때의 en 문장 해시라 en이 바뀌면 그 키는 낡음(stale)이 되고 en으로 보인다.
   `node ui-contract/scripts/strings.mjs --format`이 정렬·한 줄 형식으로 다시 쓴다.
   **ko 문장의 의미를 바꾸면 en도 함께 고친다.** 번역은 en에서 만들므로 ko만 바뀌면 모든 번역이 그대로 “최신”으로 남는다.
   표현만 다듬은 경우는 en을 두어도 된다. `--check`는 마지막 커밋 대비 ko만 바뀌고 en이 그대로인 키를 경고한다.
3. 검사(`strings.mjs --check`, Gradle 생성기 공통): 알 수 없는 키, 형식, 자리표시자 이름 집합(en 기준), `{app}`, 짝 없는 중괄호, 리터럴 `%N$s`, 그 언어에 없는 복수형(ja·zh에 `.one`)은 언제나 실패.
   draft는 누락·낡음을 개수로만 알린다(`ja (draft): 0/1620 shown`). shipped는 누락·낡음이 하나라도 있으면 실패한다. en 문장을 고치면서 공개 언어를 바로 다시 번역할 수 없으면
   그 언어에 `"allowStale": true`를 두고(그동안 그 키는 en), 릴리스 전에 지운다. 릴리스에서는 아래가 모두 거부한다.
   - `strings.mjs --check --release`
   - Gradle 생성기(요청 태스크에 release·bundle이 있을 때)
   - 릴리스 APK 검사
   - 웹 `LARMU_RELEASE=1 pnpm -C web build`

   웹 build는 `gen-strings`가 같은 검사를 돌린다. 공개 언어의 누락·낡음이 있으면 실패한다.
4. 복수형: 그 언어의 범주(`plural`)가 다 있을 때만 보인다(fr의 `tg.kicker`는 `tg.kicker`와 `tg.kicker.one`이 둘 다 최신일 때만, 아니면 둘 다 en). `many`(fr·es 백만 단위)는 우리 수량에
   나오지 않아 두지 않는다. Compose MP는 없는 범주를 `other`로 고른다(UiContractResourcesTest).
5. 언어 이름: 언어마다 `lang.<id>`(그 언어의 이름, 계정 화면)와 `lang.native.<id>`(언어 목록 한 줄: 자국어 이름 + 괄호 안에 UI 언어로 쓴 이름, 그 언어 자신은 이름만)가 strings.json에 있어야 한다.
   번역 파일에서 자기 언어의 `lang.native.<id>`는 자국어 이름만 쓴다(`日本語`).
6. 엔진 문자열(`androidApp/src/main/res/values-<android>/strings.xml`, 알림·울림 Activity 27개)은 공개 커밋에서 더한다. draft인데 디렉터리가 있으면 검사가 실패한다(시스템 언어가 그 언어인 사람에게 바로 보이므로).
   공개 언어는 `values/`와 같은 이름을 모두 가져야 한다(`app_name`처럼 `translatable="false"`는 제외). `xml/locales_config.xml`은 공개 언어의 적용 태그(`LanguageTags.platformTag(id, "")`, 예: `zh-Hant-TW`)다.
7. 중국어(원칙: 틀린 문자 체계를 보이느니 en): Compose MP 리소스에 script 한정자가 없다.
   - 디렉터리: zh-Hans는 `values-zh-rCN`·`-rSG`, zh-Hant는 `values-zh-rTW`·`-rHK`·`-rMO`이고, 지역 없는 `values-zh`는 없다.
   - 두 언어는 반드시 함께 공개한다(검사가 강제).
   - 앱 적용: 앱은 중국어를 그 문자 체계의 지역을 붙여 적용한다(`platformTag`). 시스템을 따를 때도 다른 문자 체계의 지역을 고친다(`followSystem`: `zh-Hans-HK` → `zh-Hans-CN`).
   - 판정 불가: 문자 체계를 알 수 없는 `zh`·`zh-US`는 en이다.
8. 공개 사이트: 공개 언어마다 랜딩과 지원 페이지(`<id>/index.html`, `<id>/support/index.html` 진입 파일을 더한다, `site.test.ts`가 검사). 약관·개인정보처리방침은 번역하지 않고 en으로 연결한다(사용자 결정). 두 문서의 본문은 이 계약의 문구가 아니라 `docs/legal/*.md`가 원본이다(2026-12-03, docs/legal/README.md).

9. 의사 언어 `en-XA`(디버그 전용): en을 악센트로 바꾸고 40% 늘려 `[ ]`로 감싼 언어다(`ui-contract/scripts/pseudo.mjs`, Gradle `Pseudo` 같은 규칙, `i18n/pseudo-cases.json`).
   - 앱: `-Plarmu.i18n.drafts=true` 빌드에만 `values-en-rXA`로 실리고, 설정 언어 목록에도 보인다.
   - 웹: `pnpm dev`에서 `/login?lang=en-XA`.
   - 괄호 없이 보이는 글자는 계약 밖(하드코딩)이고, 잘리면 긴 언어에서도 잘린다.
10. 언어별 시트와 잘림 검사(공개 전 필수, docs/i18n-plan.md 2.7):
    - 앱 `LanguageSheets`(desktopTest): 주요 화면 19개 × 100%·200% 글자.
      - 공개 언어는 늘 돌고, 계약 문구의 말줄임·높이 넘침·상자보다 긴 줄은 실패다.
      - en-XA는 계약 밖 단어도 실패다.
      - PNG 출력: `LARMU_SHEETS=<dir> LARMU_SHEET_LANGS=ja,en-XA ./gradlew :shared:ui:desktopTest --tests app.larmu.ui.LanguageSheets -Plarmu.i18n.drafts=true -PenableAndroid=false -PenableDesktop=true`
        → `<dir>/<lang>/<화면>-<100|200>.png`
    - 웹 `e2e/i18n-sheets.spec.ts`: 공개 사이트, 로그인, 앱 주요 페이지 × 1280 px 100%·200% 글자, 390 px.
      - 숨긴 상자에서 넘치는 계약 문구는 실패다(화면 낭독기 전용 1px 글자는 제외).
      - 실행: `LARMU_SHEETS=<dir> LARMU_SHEET_LANGS=ko,en,ja,en-XA pnpm -C web exec playwright test i18n-sheets`
    - ja·zh 시트에는 시스템 CJK 글꼴이 필요하다. 이 LXC에는 없어서 Noto Sans JP(OFL)를 사용자 글꼴 `~/.local/share/fonts/larmu-cjk/`에 두었다(시스템 패키지 아님). zh는 Noto Sans SC/TC를 같은 곳에 둔다.
11. Play 등록 문구 원본은 `docs/store/listing.json`이다. Play 로캘마다 언어, 제목(30자), 짧은 설명(80자), 전체 설명(4000자)을 둔다.
    공개 언어는 채워져 있어야 한다(`web/scripts/languages.test.mjs`). 같은 용어집과 문구 규칙을 쓰고, 앱 이름은 모든 언어에서 Larmu다.

### 언어별 문구 규칙

[문구 원칙](../design/copy-diet/README.md)(짧게, 설명문 금지, 알약 배지 금지, 가운데 점 금지)을 모든 언어에 그대로 적용한다. 말투·문장부호·성 중립·핵심 용어는 [`i18n/glossary.json`](i18n/glossary.json).

- 짧게: 원문보다 긴 설명을 덧붙이지 않는다. 라틴 문자 언어가 en의 1.4배, ja·zh가 ko 글자 수의 1.3배를 넘으면(원문 10자 이상) `--check`가 경고한다. 버튼·탭·칩은 더 짧은 말을 먼저 찾는다.
- 가운데 점: `·`(U+00B7), `・`(U+30FB), `･`(U+FF65)를 어떤 언어에서도 쓰지 않는다. ko/en 원문도 마찬가지다(교차 검토 2026-12-02에 시안 메타 줄 128키를 함께 고침). 상태와 설명 사이는 쉼표나 마침표, 이름과 값 사이는 콜론, 나열은 쉼표나 ‘와/and/と’를 쓴다. `--check`가 오류로 잡는다.
- 말투(사용자 결정 2026-12-02): ja です・ます(버튼은 짧은 동사·명사), zh 你(您 남용 금지), es tú, de du, fr vous.
- 문장부호: ja·zh 전각(`、。：（）`), zh-Hant 인용은 「」, fr은 `:` `?` `!` 앞 좁은 공백(U+202F), de 인용은 „“, es ¿¡.
- 대소문자: 기본 로캘 대소문자 변환에 기대지 않고 번역 문장에 직접 쓴다(de 명사 대문자, fr 악센트 대문자).
- 사람 이름(`{name}`)에 형용사·과거분사를 맞추지 않는다(es·de·fr 성): 명사형이나 “{name}: …” 꼴로 쓴다.
- 앱 이름은 모든 언어에서 `Larmu`(라틴 문자, 음역 금지).

## 규칙

- Android 리소스 이름은 `.`·`-`를 `_`로 바꾼다(`res.snack` → `res_snack`, `region.ko-KR` → `region_ko_KR`). 대소문자만 다른 충돌도 실패.
- 생성기(Gradle)와 `strings.mjs`는 같은 규칙을 검사한다: ko/en 누락, 자리표시자 이름 집합 차이, `{app}`, 짝 없는 중괄호, 리터럴 `%N$s`, 리소스 이름 충돌, 엔진 strings.xml 이름 충돌,
  복수형(기본 키 없음·`{n}` 없음·ko가 기본 키와 다름·자리표시자 차이·`one` 외 범주).
- 토큰: `tokens.json` 값은 디자인 원본과 같아야 한다. 디자인을 바꾸면 tokens.css와 tokens.json을 함께 고친다.
- 탭바(2026-12-03): 선택 표시 `tab-on`과 비선택 잉크 `tab-ink`는 탭바 전용이다(세그먼트의 `seg-on`과 분리, 밝은 테마의 흰 `seg-on`은 흰 바 위에서 안 보였다). `check-tokens.mjs`가 단계마다 `bar`·`bar-solid` 위에서 `tab-ink`와 `tab-on` 위 `ink`의 4.5:1, `tab-on`과 바의 차이 1.25:1 이상을 검사한다.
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
node ui-contract/scripts/strings.mjs --check     # 문구 계약 + languages.json + l10n/(언어별 커버리지, draft는 경고)
node ui-contract/scripts/strings.mjs --check --release  # 공개 언어의 allowStale도 거부(릴리스 전)
node ui-contract/scripts/check-tokens.mjs        # tokens.json ↔ tokens.css(블록·값·@property)·motion.js·블러 반경·core.js 하늘 시작
./gradlew generateUiContract                     # Kotlin·Compose 리소스 생성(옛 :shared:ui), 두 번 실행해도 같은 바이트
node ui-contract/scripts/android-res.mjs --check  # 새 Android strings.xml·LarmuTokens.kt가 원본과 같은지(--write로 다시 쓰기)
node --test ui-contract/scripts/android-res.test.mjs  # 그 생성기의 시험(이스케이프, 복수형, 폴백, 이름 겹침)
pnpm -C web test:gen                             # 웹 CSS 생성 결정성·디자인 값·스프링 일치, strings.json 규칙, 언어 목록·번역 검사·resolve-cases
pnpm -C web gen:strings                          # 공개 언어의 웹 사전(src/generated/strings/, build·dev 때 자동, dev는 draft도)
```
