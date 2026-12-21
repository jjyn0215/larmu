# 0033. UI 계약(토큰·문구)의 원본과 플랫폼 표준 생성물

- 상태: 채택
- 날짜: 2026-12-21(새 Android 앱 R0)
- 대체: [0006](0006-ui-contract.md) 전체(그 가운데 "공통 Compose 화면"·Compose 리소스 생성 줄은 이미 [0031](0031-native-apps-with-per-platform-logic.md)이 대체)

## 맥락

0006은 문구·토큰의 단일 출처를 `ui-contract/`로 두고 Android와 데스크톱이 `shared/ui`의 Compose Multiplatform 리소스를 함께 쓰게 했다.
0031로 화면 공유를 그만두고 플랫폼마다 네이티브 앱을 쓰게 되면서, 원본은 하나로 두되 생성물은 플랫폼마다 표준 형식이어야 한다(Android `res`, Apple String Catalog, 웹).
새 Android 앱(`android/`)은 루트 빌드와 따로 도는 Gradle 빌드라 지금의 Gradle 생성기(`gradle/ui-contract.gradle.kts`, `:shared:ui`용)를 쓸 수 없다.

## 결정

- 원본은 그대로 [`ui-contract/`](../../ui-contract/README.md)다: 문구 `i18n/strings.json`(키 → ko/en, 키 추가와 en 수정은 여기서만), 언어 목록 `i18n/languages.json`, 번역 `i18n/l10n/<id>.json`, 토큰 `tokens.json`, 알람음 `sound/`.
  웹 v4(B2) 토큰은 따로 `b2-tokens.json`([0023](0023-web-v4-b2.md)). 문구는 `{app}` 없이 Larmu로 적는다. `design/final/js/i18n.js`는 얼린 시안 스냅숏이고 “시안 키가 계약에 있고 값이 같다”만 검사한다.
- 생성물은 플랫폼 표준 형식으로 낸다.
  - **새 Android(`android/`)**: `ui-contract/scripts/android-res.mjs`가 `android/core/designsystem/src/generated/`에 쓴다.
    `res/values*/strings.xml`은 공개 언어만, en이 `values/`, 나머지는 `languages.json`의 `android` 한정자(중국어는 `values-b+zh+Hans`·`b+zh+Hant`), 번역은 최신 en에서 번역한 키만(나머지는 Android가 `values/`로 키 단위 폴백).
    `{name}`은 en 문장에 처음 나오는 순서로 `%N$s`, `.one`이 있는 키는 `<plurals>`, aapt2 이스케이프(따옴표, 앞뒤·연속 공백)를 생성기가 한다. 토큰은 `LarmuTokens.kt`(Compose 값).
    생성물은 저장소에 커밋한다(`android/` 빌드에 Node가 필요 없다). CI가 `--check`로 원본과 대조하고, 생성기가 모르는 파일이 그 폴더에 있어도 실패한다.
  - **웹**: 지금 그대로(`web/scripts/gen-tokens-css.mjs`, `gen-strings.mjs`, `strings.json` 직접 import).
  - **Apple**: String Catalog(`.xcstrings`)와 Swift 토큰을 I0 때 같은 방식(생성기 + 대조 검사)으로 더한다.
  - **Compose MP 리소스**(`./gradlew generateUiContract`): 동결된 `shared/ui` 전용으로 남기고 `shared/ui`를 지울 때 함께 지운다.
- 0006의 “공통 Compose 화면, 상태, 토큰, 문자열은 `shared/ui` commonMain에 두고 Android와 데스크톱이 함께 쓴다”는 옛 앱에만 해당한다(0031).

## 결과

- 새 Android 앱은 표준 리소스(`R.string`, `<plurals>`, BCP 47 한정자, 시스템 언어 폴백)를 쓴다. 옛 앱의 Compose MP 우회(중국어를 지역 디렉터리로 흉내, assets 읽기)는 새 앱에 없다.
  중국어 적용 규칙 자체를 바꾸는 결정은 [0018](0018-languages.md) 대체로 R4 때 한다.
- 문구를 고치면 같은 커밋에 Android 생성물 diff가 생긴다. 원본만 고치고 `node ui-contract/scripts/android-res.mjs --write`를 잊으면 CI가 실패한다.
- 검사: `node ui-contract/scripts/strings.mjs --check`, `node ui-contract/scripts/check-tokens.mjs`, `node ui-contract/scripts/android-res.mjs --check`, `node --test ui-contract/scripts/android-res.test.mjs`, `pnpm -C web test:gen`(AGENTS.md).

## 출처

- [native-migration-plan](../native-migration-plan.md) 2.3(문자열·토큰 행)·7.1(0006 행), ADR [0031](0031-native-apps-with-per-platform-logic.md)
- [worklog](../worklog.md) 「새 Android 앱 R0」, [0006](0006-ui-contract.md)의 출처(P4·P10, 다국어 S1)
