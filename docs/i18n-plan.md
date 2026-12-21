# 다국어 계획 — ja, zh-Hans, zh-Hant, es, de, fr

> **일부 보류(2026-12-21, ADR [0031](adr/0031-native-apps-with-per-platform-logic.md)):** Compose 리소스 디렉터리·앱 적용 방식은 새 Android 앱의 strings.xml(script 한정자)로 대체. 언어 목록·번역 파일·교차 검토 절차는 유효하다.

작성 2026-12-02. 사용자 결정(2026-12-02): 위 6개 언어를 더한다. 먼저 구조를 바꾸고(S1, 동작은 ko/en 그대로), 번역은 한 언어씩 더한다(S2).
기준 문서는 PRD-SRS 개정 11(버전 11.0)이었다. 이 계획은 PRD 개정 12로 반영했다(4절, i18n-s1 브랜치, AGENTS.md도 개정 12로 고침). 6절의 결정은 사용자가 모두 권장안으로 정했다(2026-12-02). S1 결과는 7절.

## 1. 현재 구조와 ko/en 가정이 박힌 곳

### 1.1 흐름

`ui-contract/i18n/strings.json`(1,631키, 키마다 `{ko, en}` 한 줄, 약 190KB)이 원본이다.
- Compose: `gradle/ui-contract.gradle.kts`가 `values/`(en, 기본)와 `values-ko/`(복수형은 `<plurals>`), `LarmuText.kt`, `LarmuStringArgs.kt`를 만든다.
- 웹: `web/src/i18n/strings.ts`가 JSON을 통째로 import한다(생성물 없음). 공개 사이트 HTML은 `web/scripts/site-pages.mjs`가 빌드할 때 만든다.
- Android 엔진: 알림과 울림 Activity 문자열 27개는 `androidApp/src/main/res/values{,-ko}/strings.xml`에 따로 있다.

번역 분량은 en 기준 약 9,300단어, 52,000자다. 자리표시자가 있는 키는 312개, 복수형 `.one`은 23개, 120자가 넘는 키는 31개다. 웹 전용(`web.*`·`wr*.*`) 키는 571개이고, 그중 공개 사이트(약관, 개인정보, 지원, 랜딩)가 117키 약 960단어다.

### 1.2 ko/en 고정 지점

| 위치 | 가정 | S1에서 할 일 |
|---|---|---|
| `ui-contract/scripts/strings.mjs` `LANGS=['ko','en']`, `serialize`, `validate`(ko/en 자리표시자 비교), `validatePlurals`(`ko`는 `one` 없음, `en` 기준) | 두 언어 고정, 한 줄 형식 | 언어 목록을 `languages.json`에서 읽는다. 번역 언어는 별도 파일로 검사한다(2.2) |
| `gradle/ui-contract.gradle.kts` `load()`의 `listOf("en","ko")`, `xml()`의 `lang != "ko"`(복수형), 출력 `values`·`values-ko` | 두 언어, 복수형 범주를 언어 이름으로 판정 | 언어별 출력 디렉터리와 복수형 범주를 `languages.json`에서 읽는다 |
| `design/final/js/i18n.js` 스냅숏 검사(`checkDesign`) | `[ko, en]` 쌍 | 그대로 둔다(ko/en만 대조) |
| `shared/ui/.../platform/Settings.kt` `AppPrefs.LANGUAGES = listOf("ko","en")` | 선택 목록 | 생성 상수(`LarmuLanguages`)로 바꾸고 `shipped`만 노출한다 |
| `shared/ui/.../settings/SettingsScreen.kt` `languageName`(ko가 아니면 en), `LanguageSheet`(목록에 없으면 `"en"`), `Locale.current.language` | 기본 언어 하위 태그만 비교 | `resolveLanguage(tag)`로 바꾼다. `zh`는 script나 지역으로 Hans/Hant를 가른다 |
| 문구 `lang.native.ko`·`lang.native.en`·`lang.ko`·`lang.en`·`lang.note`(“추가 언어는 출시 후예요…”) | 두 언어, 문구 자체가 범위 | 언어 이름(자국어 표기)은 `languages.json`으로 옮기고, `lang.note`는 새 문구로 바꾼다 |
| `androidApp/.../ui/AndroidPrefs.kt` `AppLanguage.system()`이 `.language`만 반환, `wrap()`은 `Locale.forLanguageTag(tag)` | script를 버린다(zh-Hant → zh) | `toLanguageTag()` 전체를 쓰고, 적용할 때 플랫폼 태그로 매핑한다(2.3) |
| `androidApp/src/main/res/xml/locales_config.xml` ko, en | 시스템 앱별 언어 목록 | `shipped` 언어로 생성하거나 검사한다 |
| `androidApp/src/main/res/values{,-ko}/strings.xml`(엔진 27개) | 두 디렉터리 | `values-ja`, `values-b+zh+Hans`, `values-b+zh+Hant`, `values-es`, `values-de`, `values-fr`를 더한다. 계약 키가 아니므로 번역 검사에 넣는다 |
| `androidApp/build.gradle.kts:243` APK 검사 `/values/`·`/values-ko/` | 두 디렉터리 | `shipped` 언어 전부를 검사한다 |
| `androidApp/src/test/.../ComposeResourcesDirectBootTest.kt` `listOf("values","values-ko")` | 두 디렉터리 | 같은 목록을 쓴다 |
| `androidApp/.../net/AndroidNetwork.kt` `facts()` `uiLanguage = if (language=="ko") "ko" else "en"` | 서버 프로필을 ko/en으로 강제 | 언어 ID(BCP 47)를 그대로 보낸다. 서버 `validLocale`은 `zh-Hant`를 이미 받는다. DB 변경은 없다 |
| `shared/ui/src/desktopMain/.../PreviewPorts.kt` `PreviewLocaleFormat`(ko면 `"MMM d일 EEEE"`, 아니면 en 패턴) | 날짜 패턴이 두 언어 | 언어별 패턴 표를 둔다(ICU4J 없이). 데스크톱(M10, `m10-desktop` 브랜치, 아직 master 미병합)도 같은 표를 쓴다 |
| `server/.../service/Alarms.kt` `Labels.label`이 ko면 `"a h:mm"`, 아니면 `"h:mm a"` | 12시간제 오전/오후 위치 | `DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, SHORT, …)`로 로캘 패턴을 얻고 시간 주기만 강제한다. ja·zh도 오전/오후가 앞이다 |
| `web/src/i18n/strings.ts` `type Lang='ko'|'en'`, `LANGS`, `DEFAULT_LANG='en'`, `pickLang`(기본 하위 태그만 비교) | 두 언어, script 무시 | `languages.json`에서 타입과 목록을 만들고, `pickLang`은 공용 해석 규칙을 따른다 |
| `web/src/i18n/I18nProvider.tsx` `initialLang`(`/login?lang=`, 저장값, 브라우저 순), `dir='ltr'` | 목록 검사만 | 그대로 두고 목록만 바꾼다 |
| `web/src/layout/PublicShell.tsx` `other = ko↔en` 전환 버튼, `site = /en` | 두 언어 토글 | 언어 메뉴(목록)로 바꾼다 |
| `web/scripts/site-pages.mjs` `SITE_PAGES`(ko `/`, en `/en/`), `other()`, hreflang `['ko','en']`, `x-default`=ko, `og:locale` ko_KR·en_US, 랜딩·정책 페이지의 언어 전환 링크 | 공개 사이트 두 언어 | `/ja/`, `/zh-Hans/`, `/zh-Hant/`, `/es/`, `/de/`, `/fr/` 경로, hreflang 전체, og:locale 표, 언어 메뉴. Caddy는 `try_files {path}/index.html`라 바꿀 것이 없다 |
| `web/src/site/landing/{landing,stage}.ts` `lang: 'ko'|'en'`, `schedKoUrl`·`schedEnUrl`(랜딩 3D 장면의 화면 그림이 언어별) | 그림 두 벌 | 새 언어는 en 그림으로 폴백하고, 언어별 그림은 S2 선택 항목으로 둔다 |
| `web/src/account/AccountPage.tsx`(`uiLanguage==='en' ? 'lang.en' : 'lang.ko'`, `/en` 링크), `web/src/session/LoginPage.tsx`·`SessionProvider.tsx`(`/en/`, `en-US`/`ko-KR` 폴백 태그), `web/src/devices/DevicesPage.tsx`(`/en/support/`) | ko가 아니면 en | 언어 ID에서 사이트 경로와 이름을 얻는 함수 하나로 바꾼다 |
| `web/src/schedules/format.ts` `month: ko ? 'long' : 'short'`, `capital`은 en만 | 날짜 표기 | 언어별 옵션을 `languages.json`에 둔다(CJK는 `long`). 첫 글자 대문자는 `toLocaleUpperCase(lang)`로 하고 es·fr에도 적용할지 S2에서 정한다 |
| CSS `word-break: keep-all`(`web/src/layout/public.css:5`, `components.css:49,105`) | 한국어 어절 줄바꿈 | ja·zh에서는 글자 사이 줄바꿈을 막아 넘친다. `:lang(ko)`에만 적용한다 |
| 글꼴: `shared/ui/.../composeResources/font/PretendardVariable.ttf`(6.5MB), 웹 `--w-font`(Pretendard 분할 + `Apple SD Gothic Neo`, `Noto Sans KR`) | 한글과 라틴 | 2.6 참고 |
| 서버가 보내는 문구 | — | 없음. 푸시는 data-only(`push/Push.kt`, 알림 문구는 기기가 만든다). 이메일 발송도 없다. 오류는 `messageKey`라 클라이언트가 번역한다. 서버가 만드는 표시 문자열은 `Labels.label`(위) 하나다 |
| `design/final/js/i18n.js`, 시안 스냅숏 키 | ko/en 고정 | 번역 언어는 시안 대조에서 뺀다 |

### 1.3 이미 언어 중립인 것

- 오전/오후 위치: `app.time.order` 문구로 정한다(`Formats.kt`, `TimeWheels.kt`). 번역자가 ja `午前`·zh `上午`를 앞에 두면 된다.
- 날짜: Android는 `DateFormat.getBestDateTimePattern`(CLDR skeleton)을 쓰고, 웹은 `Intl`을 쓴다.
- 요일 이름: `java.time` `getDisplayName`(Android, 데스크톱)과 `Intl`(웹)이 만든다.
- 복수형 선택: Compose `<plurals>`와 웹 `Intl.PluralRules(lang)`.
- 자리표시자: 이름이 붙어 있어 어순이 바뀌어도 된다(`%N$s` 순서는 en 기준).
- 서버 프로필의 `formatLocale`과 `uiLanguage` 분리(PRD 4 글로벌 형식). 서버의 `validLocale`은 BCP 47 형식만 본다.

## 2. 목표 구조

### 2.1 언어 목록의 단일 원본: `ui-contract/i18n/languages.json`

```json
[
  { "id": "ko", "native": "한국어", "status": "shipped", "plural": ["other"], "android": "ko", "compose": ["ko"], "site": "", "og": "ko_KR" },
  { "id": "en", "native": "English", "status": "shipped", "plural": ["one", "other"], "android": "", "compose": [""], "site": "en", "og": "en_US" },
  { "id": "ja", "native": "日本語", "status": "draft", "plural": ["other"], "android": "ja", "compose": ["ja"], "site": "ja", "og": "ja_JP" },
  { "id": "zh-Hans", "native": "简体中文", "status": "draft", "plural": ["other"], "android": "b+zh+Hans", "compose": ["zh", "zh-rCN", "zh-rSG"], "site": "zh-Hans", "og": "zh_CN" },
  { "id": "zh-Hant", "native": "繁體中文", "status": "draft", "plural": ["other"], "android": "b+zh+Hant", "compose": ["zh-rTW", "zh-rHK", "zh-rMO"], "site": "zh-Hant", "og": "zh_TW" },
  { "id": "es", "native": "Español", "status": "draft", "plural": ["one", "other"], "android": "es", "compose": ["es"], "site": "es", "og": "es_ES" },
  { "id": "de", "native": "Deutsch", "status": "draft", "plural": ["one", "other"], "android": "de", "compose": ["de"], "site": "de", "og": "de_DE" },
  { "id": "fr", "native": "Français", "status": "draft", "plural": ["one", "other"], "android": "fr", "compose": ["fr"], "site": "fr", "og": "fr_FR" }
]
```

- `status`
  - `draft`: 파일은 있지만 어디에도 노출하지 않는다. 디버그 빌드와 웹 개발 서버에서는 `?lang=`이나 숨은 설정으로 볼 수 있다.
  - `shipped`: 앱 선택 목록, `locales_config`, 웹 메뉴, 공개 사이트, hreflang에 노출한다.
  - `draft`에서 `shipped`로 바꾸는 것이 “언어 공개”이고, 커밋 하나로 끝난다.
- 이 파일을 읽는 곳은 `strings.mjs`, Gradle 생성기(`LarmuLanguages.kt`를 생성: `AppPrefs.LANGUAGES`, 자국어 이름), 웹(`Lang` 타입, `LANGS`), `site-pages.mjs`, `locales_config.xml` 검사, APK 리소스 검사, Robolectric 테스트다.
- 자국어 이름은 번역하지 않는다(엔도님). 목록에는 자국어 이름만 보이고, 현재 UI 언어로 쓴 이름은 보조 줄에 둔다(`lang.name.<id>` 키, 번역 대상).
- `plural`은 앱이 쓰는 CLDR 범주다. fr·es의 `many`(백만 단위)는 우리 수량(분, 사람 수, 기기 수)에 나오지 않으므로 넣지 않는다. Android와 Compose는 없는 범주를 `other`로 처리하는데, S1에서 테스트로 확인한다.

### 2.2 문구 파일: ko/en은 지금 그대로, 번역 언어는 언어별 파일

- `ui-contract/i18n/strings.json`은 바꾸지 않는다(ko/en 짝, 의미의 원본, 시안 대조). 기존 검사와 README 절차가 그대로 돈다.
- 번역은 `ui-contract/i18n/l10n/<id>.json`에 둔다. 한 줄에 키 하나, 정렬한다.
  `"key": { "t": "訳文", "src": "a1b2c3d4" }`. `src`는 번역할 때의 en 문장(+ko) 해시 8자리다.
- 언어별로 파일을 나누는 이유:
  - 언어 에이전트가 병렬로 일해도 같은 줄에서 충돌하지 않는다.
  - 8개 언어를 한 줄에 두면 한 줄이 600자를 넘어 리뷰할 수 없다.
  - S2가 “파일 하나 추가”가 된다.
- en 문장이 바뀌면 그 키는 `src`가 맞지 않아 “낡음(stale)”이 된다. 낡은 번역은 누락과 같게 본다(아래 폴백).
- 검사 단계(`strings.mjs --check`, Gradle 생성기 공통):
  - 오류(모든 언어): JSON 형식과 정렬, 알 수 없는 키(strings.json에 없음), 자리표시자 집합 차이(en 기준), `{app}`, 짝 없는 중괄호, 리터럴 `%N$s`, 그 언어에 없는 복수형 범주(ja·zh에 `.one`), 엔진 리소스 이름 충돌.
  - ko/en: 지금처럼 모든 키가 필수다.
  - `draft` 언어: 누락과 낡음은 경고만 내고 개수를 출력한다(`ja: 1,512/1,631, stale 4`).
  - `shipped` 언어: 누락이나 낡음이 하나라도 있으면 오류다. en 문장을 고치는 커밋은 공개된 언어도 같이 고치거나(재번역), 그 언어를 `draft`로 되돌려야 한다. 출시 뒤 문구 수정을 막지 않도록, 한 언어 이상 낡은 채로 머지할 때는 `--allow-stale=<id>`로 경고만 내는 길을 둔다(릴리스 빌드에서는 금지).
- 폴백: 키 단위로 en을 쓴다(ko가 아님).
  - Compose와 Android 엔진은 기본 `values/`가 en이라, 키가 없으면 플랫폼이 알아서 en을 고른다. 생성기는 누락과 낡은 키를 그 언어 파일에서 빼기만 한다.
  - 웹은 생성 단계에서 언어별 사전에 en을 채운다.
  - 지원하지 않는 시스템 언어(pt, it 등)도 지금처럼 en이다.

### 2.3 언어 코드 규칙

- 앱 내부 ID와 서버 `uiLanguage`, 웹 `<html lang>`, hreflang, 공개 사이트 경로는 BCP 47 하나로 쓴다: `ko en ja zh-Hans zh-Hant es de fr`. 지역은 붙이지 않는다(es는 지역 중립 하나, fr·de도 하나).
- 해석 규칙 `resolveLanguage(tag)`는 Kotlin(shared/ui commonMain)과 TS(web) 두 구현이다. 같은 표 `ui-contract/i18n/resolve-cases.json`로 두 테스트를 돌린다(웹 `test:gen`, `:shared:ui:desktopTest`).
  - `zh-Hans*`, `zh-CN`, `zh-SG`, `zh`(지역 없음) → `zh-Hans`
  - `zh-Hant*`, `zh-TW`, `zh-HK`, `zh-MO` → `zh-Hant`
  - `es-*` → `es`, `pt-BR` → `en`, 그 밖에 없는 언어 → `en`
- Android 엔진 리소스는 `values-b+zh+Hans`, `values-b+zh+Hant`를 쓴다(minSdk 29라 BCP 47 한정자를 쓸 수 있다).
- **Compose MP 리소스 위험(S1 스파이크로 먼저 확인).**
  - Compose MP 1.9.3 리소스 한정자는 언어(`LanguageQualifier`)와 지역(`RegionQualifier`)만 있고 script가 없다(gradle 플러그인 클래스로 확인).
  - 그래서 생성기는 Hans를 `values-zh`(+`-rCN`, `-rSG`)에, Hant를 `values-zh-rTW`, `-rHK`, `-rMO`에 복제해서 낸다(`languages.json` `compose`).
  - 사용자가 앱에서 “繁體中文”을 고르면 지역 없는 `zh-Hant`가 적용되어 Hans(`values-zh`)가 뜰 수 있다. 플랫폼에 적용할 때는 지역을 채운 태그(`zh-Hant-TW`, `zh-Hans-CN`)를 쓰거나, Compose 리소스 환경을 직접 주입하는 방법 중 하나를 스파이크로 고른다.
  - 지역을 채우면 Android의 `Locale.getDefault()`를 쓰는 날짜 형식도 그 지역을 따른다. 지금도 앱 언어를 고르면 형식이 바뀌므로 같은 성격이지만, 홍콩 사용자에게 대만 형식이 보일 수 있다. 시스템 지역이 Hant 지역이면 그 지역을 쓰는 것으로 줄인다.
- 앱 언어를 적용하는 곳(Android 13+ `LocaleManager`, 12 이하 `wrap()`, 데스크톱 `Locale.setDefault`)은 `toLanguageTag()` 전체를 저장하고 비교한다. `AppLanguage.system()`의 `.language`도 고친다.

### 2.4 웹 번들

- 지금은 strings.json(190KB)을 통째로 넣는다. 8개 언어를 그대로 넣으면 약 750KB(gzip 약 180KB)가 된다.
- 생성 단계(`gen:strings`, `build`·`dev` 때 자동)가 `web/src/generated/strings/<id>.json`을 만든다. en은 기본으로 번들에 넣고, 나머지는 `import()`로 그 언어만 불러온다. 불러오는 동안에는 en 대신 빈 화면을 보여 깜박임을 막는다. 기존 `lang-flicker` 작업 기준을 따른다.
- `StringKey` 타입은 strings.json 키에서 그대로 만든다.
- 공개 사이트는 정적 HTML이므로 빌드할 때 언어별로 만든다. `translator()`는 생성 사전을 읽고, 없으면 en이다. 지금 `throw`하는 부분은 ko/en에만 남긴다.

### 2.5 날짜, 숫자, 정렬, 대소문자

- 날짜와 시간: Android CLDR skeleton과 웹 `Intl`은 그대로 쓴다. 고칠 곳은 1.2의 ko 분기 4곳(`PreviewLocaleFormat`, 서버 `Labels`, 웹 `format.ts`, `AccountPage`)이다. 요일 짧은 이름은 ja `月`, zh `周一`, de `Mo.`, fr `lun.`처럼 폭이 다르므로 요일 칩의 최소 폭을 확인한다.
- 숫자: 표시하는 숫자는 분, 개수, 시각뿐이다. `Intl.NumberFormat`과 `String.format`의 지역 숫자는 쓰지 않는다(시각 숫자는 Pretendard tabular 숫자로 고정). de·fr의 소수점이나 천 단위는 나오지 않는다.
- 정렬: 이름 정렬은 웹 `localeCompare`(기본 로캘)를 `Intl.Collator(lang)`로 바꾼다. Kotlin 쪽 이름 정렬은 S1에서 grep으로 확인하고, 있으면 `Collator.getInstance(locale)`를 쓴다.
- 대소문자: `uppercase()`, `toUpperCase()` 같은 기본 로캘 대소문자 변환은 문구에 쓰지 않는다(웹 `capital`은 en 전용 분기다). 문구 첫 글자 대문자는 번역 문장에 직접 쓴다. de 명사 대문자와 fr 악센트 대문자(É)는 번역에서 처리한다.
- 문법적 성: es·de·fr에서 `{name}`(사람 이름)에 형용사나 과거분사를 맞추면 성이 갈린다. 번역 지침은 중립 구문(“{name}: 해제함”형, 동사 명사화)을 쓰게 한다. 용어집에 예시를 둔다.

### 2.6 글꼴

- `PretendardVariable.ttf`의 문자 범위는 라틴, 확장 라틴, 그리스, 키릴, 히라가나와 가타카나(U+3041–30FE), 한글, 전각 기호다. **CJK 통합 한자(U+4E00–9FFF)는 없다**(fc-query로 확인).
  - es·de·fr: 그대로 된다(ñ, ß, œ, «», „“ 포함).
  - ja: 가나는 Pretendard, 한자는 시스템 글꼴로 나와 한 문장 안에서 글꼴이 섞인다.
  - zh: 한자는 전부 시스템 글꼴이다.
- 권장: ja·zh UI 언어에서는 본문 글꼴을 시스템 기본으로 바꾸고(Compose `FontFamily.Default`, Android는 Noto Sans CJK), 큰 시각 숫자(BigTime, 다이얼, 휠)만 Pretendard로 둔다. 글꼴 번들은 늘지 않는다(Noto Sans CJK 가변 글꼴은 언어마다 10~20MB라 넣지 않는다).
- 한자 글리프 변형(일본 신자체, 간체, 번체 자형)은 로캘을 보고 고른다.
  - Compose: `TextStyle.localeList`가 현재 로캘을 따르므로 2.3의 태그가 정확하면 된다.
  - 웹: `<html lang>`을 `ja`, `zh-Hans`, `zh-Hant`로 정확히 둔다.
- 웹: `:lang(ja)`, `:lang(zh-Hans)`, `:lang(zh-Hant)`에서 `--w-font`를 `system-ui, 'Hiragino Sans', 'Noto Sans JP'`처럼 언어별 시스템 글꼴 목록으로 바꾸고, 시각 숫자 클래스(`.thin`, `.wr-time`)만 Pretendard로 둔다. 웹 글꼴은 추가하지 않는다.
- 데스크톱(M10): Linux는 시스템 CJK 글꼴이 없을 수 있다. deb는 `fonts-noto-cjk`를 Recommends로 두고, AppImage는 “시스템 글꼴을 쓴다”를 지원 문서에 적는다.

### 2.7 문장 길이와 잘림 테스트

- 확장 폭은 en 대비 de·fr 약 +30%, es 약 +25%다. ja·zh는 글자 수가 적지만 글자 폭이 넓어 ko와 비슷하다.
- 의사 언어 `en-XA`를 생성한다(개발 전용, `languages.json`에 넣지 않는다). en을 40% 늘리고 악센트를 붙이고 `[ ]`로 감싼다. 하드코딩된 문자열과 잘림을 한 번에 본다.
- `:shared:ui:desktopTest`에 언어별 스크린숏 시트를 둔다. 지금의 `CopyDietShots`(`lang`, `fontScale` 인자)를 늘린다. 주요 화면 약 20개 × (1.0, 2.0배) × 각 언어를 `build/`에 PNG로 내고, 사람이 본다.
- 잘림 검사(자동): 버튼, 탭, 칩, 시트 제목, 울림 화면 버튼에서 `TextLayoutResult.hasVisualOverflow` 또는 줄 수 상한을 단언한다. 대상 언어는 de, fr, `en-XA`, 200% 글꼴이다(PRD FR-018 200% 기준).
- 웹: Vitest로 같은 키 목록을 렌더해 `scrollWidth > clientWidth`를 본다. jsdom에서는 레이아웃이 없으므로 Playwright 한 벌(de, ja)로 대신할지 S1에서 정한다.

## 3. 단계별 작업

### S1 구조 전환(동작은 ko/en 그대로)

1. 스파이크(0.5일): Compose MP에서 zh-Hans/zh-Hant 리소스 선택(2.3), 없는 복수형 범주의 `other` 폴백, ja·zh에서 `FontFamily.Default`와 시각 숫자 Pretendard를 섞은 화면.
2. `languages.json`과 `l10n/` 형식, `resolve-cases.json`, `strings.mjs`(언어 목록, 번역 파일 검사, 상태별 경고·오류, 커버리지 출력)를 만든다.
3. Gradle 생성기: 언어별 `values-*` 출력(2.3의 `compose` 디렉터리), 언어별 복수형 범주, `LarmuLanguages.kt`.
4. Android: `AppPrefs.LANGUAGES` 교체, `resolveLanguage`, `AppLanguage` 전체 태그, `facts().uiLanguage`, `locales_config` 검사, 엔진 `values-*` 자리, APK·Robolectric 검사 목록. 언어 시트는 자국어 이름 + 보조 줄.
5. 웹: `Lang` 타입과 목록, 언어별 사전 생성과 동적 import, `pickLang`, 언어 메뉴(PublicShell, 랜딩, 정책 페이지), `site-pages.mjs` 경로·hreflang·og:locale 표, `keep-all`을 `:lang(ko)`로, `Intl.Collator`, ko 분기 정리.
6. 서버: `Labels.label` 로캘 패턴. 서버 테스트에 ja·zh·de 라벨 케이스.
7. 의사 언어 `en-XA`, 스크린숏 시트, 잘림 단언.
8. `ui-contract/README`에 번역 절차와 쓰기 권한을 적는다. 번역 파일은 언어 담당 작업만 쓰고, 키 추가는 ko/en만 한다.
9. 문구 `lang.note`를 바꾼다(PRD 개정과 같은 커밋 묶음). 예: ko “목록에 없는 언어는 영어로 보여요.”, en “Languages not listed here show in English.”

S1 완료 기준:
- 전체 검증 명령이 통과한다(AGENTS.md, `pnpm -C web test:contract` 포함).
- 표시되는 언어는 ko/en 두 개다.
- 빈 `l10n/ja.json`을 `draft`로 넣어도 경고만 나온다.
- `en-XA` 시트에서 하드코딩 문자열이 0개다.

### S2 언어별 추가(한 언어씩: ja → zh-Hans → zh-Hant → es → de → fr)

언어마다 같은 순서로 진행한다.
1. 용어집 확인: `ui-contract/i18n/glossary.json`(키: 개념 → 언어별 고정 번역 + 금지 번역). 첫 언어 전에 ko/en 기준으로 만든다.
   - 고정 용어: Larmu(번역하지 않음, 모든 언어 라틴 표기), 그룹, 알람, 스누즈, 해제(끄기와 구분), 동의(참여 허용), 응답 공유, 적용 상태, 알람 받을 기기, 이 브라우저에서 울리기, 회차, 반복, 소유자와 멤버, 철회.
   - 경어 수준: ko 해요체에 맞춘다. 권장은 ja です・ます, zh 你(您 남용 금지), es tú, de du, fr vous이고, 사용자가 확정한다.
2. 번역: 에이전트가 키 접두사 묶음(약 100~200키) 단위로 번역한다. 입력은 ko + en + 키 이름(화면 위치) + 용어집 + 길이 예산이다. 출력은 `l10n/<id>.json`(src 해시 포함)이다.
3. 교차 검토: 다른 모델(Codex 계열 등)이 읽기 전용으로 본다. 의미 차이, 용어집 위반, 자리표시자 어순, 경어 일관성, 길이 초과를 목록으로 내고 번역 담당이 반영한다. 같은 키에서 의견이 두 번 엇갈리면 그 키를 원어민 검토 목록으로 넘긴다.
4. 문구 규칙(언어별 적용):
   - 짧게: 설명문을 늘리지 않는다. 원문보다 긴 설명을 덧붙이지 않는다. 길이 경고는 라틴 언어가 en의 1.4배, CJK가 ko 글자 수의 1.3배를 넘을 때다(`strings.mjs` 경고).
   - 가운데 점 금지: 원문과 번역 어디에도 `·`(U+00B7)와 `・`(U+30FB), `･`(U+FF65)를 쓰지 않는다(ja 교차 검토 2026-12-02로 ko/en 원문 130키도 고침). `strings.mjs --check`가 오류로 잡는다. 쉼표, 마침표, 콜론, 와/and/と로 쓴다.
   - 알약 배지와 긴 설명은 레이아웃 규칙이라 번역과 무관하다.
   - 구두점: ja·zh는 전각 `、。：（）`, zh-Hant는 「」, fr는 `:` `?` `!` 앞에 좁은 공백(U+202F), de는 „“, es는 ¿¡.
5. 엔진 strings.xml(27개)과 공개 사이트(랜딩, 지원) 번역. 약관과 개인정보처리방침은 번역본에 “ko 원문이 우선한다”는 한 줄을 넣고, 원어민이나 법률 검토 전까지는 en 페이지로 연결하는 것을 권장한다(사용자 결정).
6. 검증: `strings.mjs --check`(그 언어 커버리지 100%, 낡음 0), 스크린숏 시트(1.0·2.0배, 밝음·어둠 하나씩), 잘림 단언, 울림 화면과 알림을 실기기 1대(redroid 또는 S24+)에서 그 언어로 확인. ja·zh는 글꼴 혼용과 한자 자형도 본다.
7. `status: shipped`로 바꾸는 커밋(위 6 통과 후). 앱과 웹 릴리스는 기존 배포 절차를 따른다.

원어민 검토 권장 시점:
- (a) ja 첫 공개 전에 1회. 용어집과 문체를 확정하고 이후 언어의 기준으로 삼는다.
- (b) 각 언어의 Play 등록 문구와 공개 사이트를 그 언어로 광고하기 전.
- (c) 약관과 개인정보처리방침 번역 페이지를 열기 전.

앱 UI 공개를 원어민 검토로 막을지는 사용자 결정이다. 권장은 교차 검토로 공개하고 원어민 검토는 출시 후 1~2주 안이다.

### 규모 추정(에이전트 작업 기준, 사람 검토 시간 제외)

| 단계 | 추정 |
|---|---|
| S1 구조 전환 | 4~6일(스파이크 0.5, 계약과 생성기 1.5, Android 1, 웹과 사이트 1.5, 서버와 테스트 0.5~1) |
| 언어 1개(번역 + 교차 검토 + 엔진과 사이트 + 시트 + 수정) | 1.5~2.5일. ja가 가장 길다(용어집 확정, 글꼴) |
| 6개 언어 합 | S1 포함 약 3~4주(대기열 빌드 시간 별도: larmu-heavy 대기 20~40분 × 언어당 3~5회) |

## 4. PRD 개정 12 초안과 Play 등록 문구

### 4.1 PRD 개정 문구(초안, 적용은 오케스트레이터 결정 뒤 별도 커밋)

변경 이력에 추가:
> **개정 12, 2026-12-02: 다국어(사용자 결정, [i18n-plan](i18n-plan.md)).** ko/en에 더해 ja, zh-Hans, zh-Hant, es, de, fr을 지원한다. 언어 목록은 `ui-contract/i18n/languages.json` 하나가 원본이고, 번역을 마치고 검토를 통과한 언어만 노출한다(`shipped`). 누락이나 낡은 번역은 키 단위로 en으로 폴백한다. 언어 ID는 BCP 47(`zh-Hans`, `zh-Hant`)이고, 서버 `uiLanguage`도 이 값을 받는다(스키마 변경 없음). 추가 언어 번역은 출시 후 범위에서 출시 범위로 옮기고, RTL 정식 지원과 그 밖의 언어는 계속 출시 후다. 문의는 ko/en으로 처리한다. 바뀐 곳: 1 출시 국가·언어, 4 계정·설정과 글로벌 형식, FR-018, NFR-013, 9.1과 9.2, 10.

본문 교체:
- 1 표 “출시 국가·언어”: “… ko/en 시작, 추가 언어는 출시 후.”를 다음으로 바꾼다.
  > “UI 언어 ko, en, ja, zh-Hans, zh-Hant, es, de, fr. 번역과 검토를 마친 언어부터 순서대로 공개하고(ja → zh-Hans → zh-Hant → es → de → fr), 미완성 언어는 노출하지 않으며, 지원하지 않는 시스템 언어는 en으로 보인다. 고객 문의와 법적 문서의 원문은 ko(en 번역 병행)이다.”
- FR-018: “ko/en·접근성·RTL 대비” → “지원 언어·접근성·RTL 대비”. T에 다음을 더한다.
  > “지원 언어마다 잘림 없음(200% 글꼴, de·fr 확장, 의사 로캘), 누락 키는 en 폴백, 미완성 언어 미노출”
  “추가 언어 미지원은 ko/en fallback” → “목록에 없는 언어는 en fallback”.
- 4 화면 원칙: “앱 ko/en은 Compose 리소스” → “앱 문구는 Compose 리소스(언어 목록은 languages.json)”.
- 4 글로벌 형식: “사용자 UI 언어(ko/en)” → “사용자 UI 언어(지원 언어 중 하나)”. “추가 언어 번역/RTL 정식 지원은 출시 후” → “RTL 정식 지원과 목록 밖 언어는 출시 후”.
- 4 계정·설정 표: “ko/en·지역 형식/시간대” → “UI 언어(공개된 언어 목록)·지역 형식/시간대”.
- NFR-013: “전 국가·ko/en” → “전 국가·지원 언어(languages.json `shipped`)”. 측정에 “언어별 스크린숏 시트·잘림 단언”을 더한다.
- 9.1 글로벌·로캘 행과 9.2 UX·접근성 행: “ko/en” → “지원 언어(공개 전 언어별 시트·실기기 1대)”.
- 10: M8의 “추가 언어/P1은 안정화 뒤”에서 “추가 언어”를 뺀다. 범위 절제 문단과 위험 표의 “추가 언어”는 “목록 밖 추가 언어”로 바꾼다. 로드맵의 “추가 언어”는 지우고, 다국어 단계(S1 구조, S2 언어별)를 한 줄 더한다.

### 4.2 Play 스토어 등록 문구 언어

- 저장소에는 등록 문구 원본이 아직 없다. `docs/store/listing.json`(언어 → 제목 30자, 짧은 설명 80자, 전체 설명 4,000자)을 S1에서 만들고, 같은 용어집과 교차 검토를 적용한다.
- 등록 언어(Play 로캘): ko-KR, en-US(기본), ja-JP, zh-CN, zh-TW(zh-HK는 zh-TW 문구 복사), es-419와 es-ES(같은 문구), de-DE, fr-FR(fr-CA는 같은 문구).
- 앱 이름은 모든 언어에서 “Larmu”다. 부제(예: “함께 쓰는 알람”)만 번역한다.
- 스크린숏은 언어별 desktopTest 시트에서 고른 화면을 휴대폰 프레임에 넣어 만든다. 등록 문구 언어는 앱에서 그 언어가 `shipped`가 된 뒤에만 연다.

## 5. 위험

| 위험 | 영향 | 대응 |
|---|---|---|
| Compose MP에 script 한정자가 없다 | 번체 선택 시 간체 표시, 홍콩·마카오 오매칭 | S1 스파이크, 지역 복제 디렉터리, 지역 채운 적용 태그, `resolve-cases` 테스트 |
| ja 글꼴 혼용(가나는 Pretendard, 한자는 시스템) | 어색한 본문 | CJK 언어는 본문을 시스템 글꼴로, 시각 숫자만 Pretendard. 시트로 확인 |
| 웹 `keep-all` | ja·zh 줄바꿈 실패, 넘침 | `:lang(ko)` 한정 |
| 번역 낡음(en 수정 후) | 공개 언어에 옛 문구 | `src` 해시, `shipped`는 오류, 릴리스 빌드 차단 |
| de·fr 확장 | 버튼과 탭 잘림 | 의사 로캘, 200% 시트, 잘림 단언, 용어집 짧은 형 |
| 문법적 성, 경어 | 어색하거나 무례한 문장 | 중립 구문 지침, 경어 결정, 원어민 검토 (a) |
| 약관과 개인정보 번역 | 법적 효력 불일치 | ko 원문 우선 고지, 검토 전에는 en 연결 |
| 웹 번들 증가 | 첫 로드 느려짐 | 언어별 사전 동적 import |
| 지원 언어 확대 = 지원 약속으로 읽힘 | 문의 대응 부담 | 지원 페이지와 PRD에 “문의는 ko/en” 명시 |
| 디스크와 빌드 대기 | 언어별 반복 빌드 | 언어 하나에 빌드 묶음 1회(larmu-heavy), 시트는 desktopTest 한 번에 |

## 6. 사용자 결정이 필요한 것

1. 언어별 경어 수준(권장: ja です・ます, zh 你, es tú, de du, fr vous).
2. 앱 공개 조건에 원어민 검토를 넣을지(권장: 교차 검토로 공개, 원어민 검토는 출시 후 1~2주 안).
3. 약관과 개인정보처리방침을 번역할지, en으로 연결할지(권장: 검토 전에는 en 연결).
4. 공개 사이트 hreflang `x-default`(지금 ko). 목록 밖 언어 방문자를 위해 en을 권장한다.
5. es를 하나(지역 중립)로 할지, es-ES와 es-419로 나눌지(권장: 하나).

결정(사용자, 2026-12-02, 모두 권장안): 1 ja です・ます, zh 你, es tú, de du, fr vous / 2 교차 검토로 공개, 원어민 검토는 출시 후 1~2주 / 3 약관·처리방침은 en 연결 / 4 `x-default` en / 5 es 하나.

## 7. S1 결과(2026-12-02, i18n-s1)

스파이크(2.3의 위험):
- Compose MP 1.9.3 `components-resources`(바이트코드 확인): 기본 환경은 `Locale.current`의 language와 region만 쓴다. 고르는 순서는 언어+지역 일치 → 지역 없는 언어 → 언어 없는 기본이다.
  복수형은 `items[범주] ?: items[OTHER]`이다. 그래서 없는 범주는 `other`로 간다(`UiContractResourcesTest.aMissingPluralCategoryFallsBackToOther`로 fr 1,000,000을 확인).
- 결정(리뷰 반려 2026-12-02로 고침, 원칙 “틀린 문자 체계를 보이느니 en”):
  - 지역 없는 `values-zh`는 두지 않는다. 간체는 `values-zh-rCN`·`-rSG`, 번체는 `values-zh-rTW`·`-rHK`·`-rMO`다.
    처음 S1에서는 간체를 `values-zh`로 냈었다. 그러면 `zh-US`나 번체 사용자가 지역 일치에 실패했을 때 간체가 보일 수 있었다.
  - zh-Hans와 zh-Hant는 반드시 함께 shipped다(languages.json 검사, Gradle 생성기).
  - 해석: script가 있으면 그대로 따른다. 없으면 TW·HK·MO는 번체, CN·SG·MY는 간체, 그 밖(`zh`, `zh-US`)은 판정 불가로 en이다.
  - 적용 태그(`LanguageTags.platformTag`):
    - zh-Hant: 시스템 지역이 TW·HK·MO이면 그 지역, 아니면 TW
    - zh-Hans: SG이면 SG, 아니면 CN(대만에서 간체를 골라도 `zh-Hans-CN`)
  - 시스템 따르기: lang-flicker는 Compose 환경을 주입하지 않는다(`LocalComposeEnvironment`는 internal). Compose 리소스는 기본 로캘을 읽는다.
    그래서 Android Activity(`AppLanguage.wrap`, 모든 버전)가 선택이 없을 때 시스템 로캘을 `LanguageTags.followSystem`(내부 `resourceQualifiers`)으로 정규화해 기본 로캘에 적용한다.
    - `zh-Hans-HK` → `zh-Hans-CN`, `zh-Hant-US` → `zh-Hant-TW`
    - `zh`, `zh-US`는 그대로 두어 맞는 디렉터리가 없으니 en이다.
  - lang-flicker(master 6dde94c)의 API는 `ProvideAppLanguage(tag, layoutDirection)`(staticCompositionLocalOf, 호출자가 기본 로캘을 먼저 바꾼다)다.
    master를 이 브랜치에 병합하면서 `AppLanguage`를 합쳤다.
    - `set`: 정규화된 ID만 적용하고, 나머지는 시스템 따르기다.
    - `system`: `resolve`
    - `followConfiguration`·`shown`·`wrap`: 시스템 따르기일 때 `followed`(`followSystem`)를 쓴다.
- 글꼴: ja·zh UI 언어에서 본문은 `FontFamily.Default`이고, `AppTypography.numeralFamily`(시각 숫자, 다이얼 라벨, 워드마크)는 Pretendard로 남긴다. ja·zh가 draft라 화면 시트로는 아직 보지 않았다(S2 ja에서 확인).

계획과 다르게 한 것:
- `src` 해시는 en 문장만 쓴다(2.2의 “+ko”는 뺐다). ko만 고친 변경이 모든 번역을 낡게 만들지 않게 하려는 것이다.
  그래서 ko 의미를 바꾸면 en도 함께 고쳐야 번역이 낡음으로 잡힌다. `strings.mjs --check`가 마지막 커밋 대비 ko만 바뀐 키를 경고한다.
- 낡음 허용은 `--allow-stale=<id>` 대신 `languages.json`의 `allowStale: true`로 둔다. 모든 도구가 같은 값을 보고 커밋에 남는다. 릴리스 전에는 `strings.mjs --check --release`가 거부한다.
- 언어 목록 표시는 “자국어 이름 + 보조 줄” 대신 시안의 `lang.native.<id>` 한 줄 방식을 언어마다 더했다. ko/en 화면이 그대로다. `lang.<id>`는 그 언어의 이름이다(웹 계정 화면).
- draft는 리소스에도 넣지 않는다. 디버그 빌드에 자동으로 넣으면 시스템 언어가 ja인 사람에게 반쯤 번역된 화면이 보이기 때문이다.
  - Compose: `-Plarmu.i18n.drafts=true`
  - 웹: `pnpm dev`(`gen-strings --drafts`)와 `/login?lang=<id>`
  - 엔진 `values-<android>`: draft에 있으면 검사 실패
- 웹 언어 전환: 언어가 둘이면 지금 링크와 버튼을 그대로 쓴다. 셋 이상이면 사이트는 `<details>` 메뉴(`.site-langs`), 앱의 공개 화면은 `<select>`다.
- 웹 번들(2.4와 다름): 2.4는 en만 기본 번들에 넣고 나머지를 `import()`로 부르는 구조였다. S1은 ko와 en을 `strings.json` 그대로 번들에 둔다(지금과 같아 ko 첫 화면이 그대로다).
  - 나머지 언어만 `src/generated/strings/<id>.json`으로 만들어 그 언어를 보일 때 `import()`한다.
  - 언어를 바꾸는 동안에는 이전 언어를 보인다(다시 마운트하지 않음). 첫 로드만 빈 화면이다.
  - 청크 로드에 실패하면 en을 보이고 다시 시도한다.
  - ko+en 원문 약 190KB는 그대로다. 언어마다 사전 하나(약 120~190KB, gzip 전)가 따로 붙는다.
- 릴리스: 공개 언어의 `allowStale`은 릴리스에서 거부한다.
  - Gradle 생성기: 요청 태스크에 release·bundle이 있을 때
  - 릴리스 APK 검사
  - `strings.mjs --check --release`
  - 웹 `LARMU_RELEASE=1 pnpm -C web build`
  - 웹 build는 공개 언어의 누락·낡음이 있으면 실패한다(`gen-strings`가 `checkLanguages`를 돌림).
- 서버 `Labels`: 단어는 UI 언어(투영 쿼리 `uiLanguage`, 없으면 계정 값), 형식·지역은 `formatLocale`이다(웹 `intlLocale`과 같은 규칙).
  JDK 17에는 skeleton API(`ofLocalizedPattern`, Java 19+)가 없다.
  - 로캘의 짧은 시각 패턴에 `a`가 있으면 그 위치를 쓴다.
  - 없으면 ko·ja·zh는 `ah:mm`, 나머지는 `h:mm a`다.

S1에서 하지 않은 것(오케스트레이터 S1 범위 밖, S2 첫 언어 전에 할 것):
- 의사 언어 `en-XA`
- 언어별 스크린숏 시트와 잘림 단언(3절 S1-7)
- `docs/store/listing.json`(4.2)
- 웹 잘림 검사(Playwright de·ja)

## 8. S2 진행

- 선행(df5f652): 의사 언어 `en-XA`, 언어별 시트와 잘림 단언(앱 `LanguageSheets` 19화면 × 100·200%, 웹 `i18n-sheets` 8페이지 × 1280 100·200%·390), `docs/store/listing.json`, 웹 투영의 `uiLanguage`.
  - 웹 잘림 검사는 Playwright로 정했다(2.7의 jsdom 대안은 쓰지 않음).
  - 시트가 찾은 레이아웃 문제(뒤쪽 컨트롤이 글자를 짜부라뜨림, 하드코딩 쉼표)는 고쳤다.
- ja(2026-12-02): 번역(4aaa39d, 1,619키)을 마치고 공개했다. 공개 전 draft 상태에서 0 missing, 0 stale였고, en-XA·ja 시트에서 잘림 0, 하드코딩 0이었다.
  - 교차 검토는 오케스트레이터가 다른 모델에 맡긴다.
  - 남은 것: 원어민 검토(출시 후 1~2주), Play 스크린숏(시트에서 고름), 실기기 1대에서 ja 울림 화면과 알림 확인.
- 다음: zh-Hans·zh-Hant(함께 공개), es, de, fr. zh 시트에는 Noto Sans SC/TC 사용자 글꼴이 필요하다.
- ja 교차 검토(Gemini, 2026-12-02) 반영:
  - 번역 21항목: 起きる 직역, 保管→アーカイブ(아카이브 13키, 초안 보관은 保管 유지), 멤버의 알람, 상태 명사형(配信済み 등), 渡る→移る, 直す→作成・編集 대신 「作成したり編集したり」, 문체, 고아 줄바꿈.
  - 가운데 점: 사용자 규칙대로 ko/en 원문까지 `·`를 모두 없앴다(130키, 그중 시안 스냅숏 128키는 i18n.js도 함께). `strings.mjs --check`가 원문과 번역 모두에서 오류로 잡는다.
  - 코드:
    - 언어 변경 시 `/plan` 재조회
    - 릴리스에서 drafts·en-XA 거부(Gradle 생성기, 웹 `LARMU_RELEASE`), 번들(`bundleRelease`)의 언어 검사
    - 사이트 언어 메뉴: 이름, 화살표, Escape와 바깥 클릭으로 닫기
    - 시트: 고정 화면 360×800dp에서 스크롤되지 않는 상자의 잘림, 계약 밖 결합 문자열, 웹 조상 클리핑과 고정 높이
    - 스토어 문구 검사, 접근성 레이블의 쉼표
  - 일본어 제목 줄바꿈: 웹은 ja·zh 제목에 `word-break: auto-phrase`와 `text-wrap: balance`를 쓴다.
  - 공개 사이트 그림: `/ja/` Play 배지는 Google 공식 ja 배지다(기존 ko 배지와 같은 출처). og 이미지는 `e2e/og-image.spec.ts`(`LARMU_OG=ja`)로 ja 화면을 캡처해 만든다.
- ja 재검토 승인 뒤 후속(비차단, 2026-12-02):
  - 사이트 언어 메뉴 이름의 이중 이스케이프: 번역기에 이스케이프 전 텍스트(`t.text`)를 두고, 다른 문구의 인자로는 그것을 넣는다.
  - 한 글자 줄(標準のタイムゾー/ン, 役割の管/理):
    - 웹 규칙: ja 전체를 `word-break: auto-phrase`(Chrome의 구 단위 줄바꿈)로 끊고, 한 줄보다 긴 구는 `overflow-wrap: anywhere`로 전처럼 아무 데서나 끊는다(상자 최소 폭은 그대로). 다른 브라우저는 이전과 같다.
    - 문구 축약 8키: `set.tz` 標準タイムゾーン, `set.contact` お問い合わせ先, `deliv.pending` グループ送信：接続待ち, `app.role.desc.owner`와 `web.role.owner` 予定とメンバーの管理(역할 변경은 멤버 관리에 포함), 새 검사가 더 찾은 `app.wl.tagline` 一緒に起きて、それぞれ止める(en처럼 “アラーム” 없이), `res.created` {days} {time}に設定済み, `edit.groupNeedLogin` グループアラームにはログインが必要です。(en 뜻).
    - 검사: 앱 `LanguageSheets`와 웹 `i18n-sheets`가 띄어쓰기 없는 언어(ja, zh)의 100% 글자에서 마지막 줄이 한 글자인 계약 문구를 실패로 잡는다. 200%는 칸이 좁아 판정하지 않는다.
    - 앱은 줄바꿈 규칙 없이 문구로 맞췄다. Compose의 구 단위 줄바꿈(`LineBreak.WordBreak.Phrase`)은 Android 13 이상에서만 동작하고 데스크톱 시트로 확인할 수 없다.

