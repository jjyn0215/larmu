# 0006. UI 계약(토큰·문구)과 공용 화면

- 상태: 대체됨(→ [0033](0033-ui-contract-platform-outputs.md), 2026-12-21; 그 전에 [0031](0031-native-apps-with-per-platform-logic.md)이 공통 Compose 화면·Compose 리소스 생성 줄을 대체)
- 날짜: 2026-10-23(P4·P10), 2026-12-02(언어 목록)

## 맥락

같은 문구와 색을 Android, 데스크톱, 웹, 시안이 따로 가지면 어긋난다.

## 결정

- 토큰과 문구의 단일 출처는 [`ui-contract/`](../../ui-contract/README.md)다. 문구 원본은 `ui-contract/i18n/strings.json`(키 → ko/en),
  언어 목록은 `i18n/languages.json`, 번역은 `i18n/l10n/<id>.json`, 알람음은 `sound/`. 키 추가와 en 수정은 strings.json에서만 한다.
- `design/final/js/i18n.js`는 얼린 시안 스냅숏이다. “시안 키가 계약에 있고 값이 같다”만 검사한다.
- Android 리소스, Compose 리소스, 웹 CSS와 사전은 계약에서 생성한다. 문구는 `{app}` 치환 없이 Larmu로 적는다.
- 공통 Compose 화면, 상태, 토큰, 문자열은 `shared/ui` commonMain에 두고 Android와 데스크톱이 함께 쓴다.
- 웹 v4(B2) 토큰은 따로 `ui-contract/b2-tokens.json`이 원본이다([0023](0023-web-v4-b2.md)).

## 결과

- 검사: `node ui-contract/scripts/strings.mjs --check`, `check-tokens.mjs`, `pnpm -C web test:gen`(AGENTS.md).

## 출처

- [worklog](../worklog.md) 「결정/한계」의 P4(UI 계약)·P10(공유 UI 모듈)·「다국어 S1 구조」
- docs/m4-m5-plan.md P4·P10, ui-contract/README.md
