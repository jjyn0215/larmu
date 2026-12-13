# 0018. 다국어

- 상태: 채택
- 날짜: 2026-12-02(PRD 개정 12, 일본어 공개)

## 맥락

PRD는 추가 언어를 출시 뒤로 미뤘지만, 사용자가 출시 전에 다국어가 필요하다고 정했다.

## 결정

- UI 언어는 ko, en에 ja, zh-Hans, zh-Hant, es, de, fr을 더한다. 공개 순서는 ja → zh-Hans → zh-Hant → es → de → fr. 지금 공개된 것은 ko, en, ja다.
- 언어 목록은 `ui-contract/i18n/languages.json` 하나(draft/shipped), 번역은 `l10n/<id>.json`(키 단위 en 폴백, `src`는 en 문장 해시). 키 추가와 en 수정은 strings.json에서만, 번역 파일은 그 언어 작업만 쓴다.
- draft 언어는 어떤 공개 빌드에도 실리지 않는다(릴리스 빌드와 검사가 거부한다).
- 틀린 문자 체계를 보이느니 en을 보인다. zh-Hans와 zh-Hant는 함께 공개하고, 문자 체계를 알 수 없는 중국어는 en이다.
- 공개 기준은 에이전트 번역과 다른 모델의 교차 검토 통과다. 원어민 검토는 출시 뒤 1~2주 안. 말투는 ja です・ます, zh 你, es tú, de du, fr vous. 스페인어는 es 하나.
- 약관과 개인정보처리방침은 ko, en만 만들고 다른 언어는 en으로 잇는다. 공개 사이트 `x-default`는 en이다.
- 서버 라벨은 단어를 UI 언어로, 형식과 지역을 `formatLocale`로 쓴다.

## 결과

- ja·zh 본문은 시스템 글꼴, 숫자와 워드마크만 Pretendard. 데스크톱 deb는 `fonts-noto-cjk`를 권장 의존으로 둔다.

## 출처

- PRD 개정 12, docs/i18n-plan.md, [worklog](../worklog.md) 「다국어 S1 구조」·「다국어 S2 일본어 공개」
- 커밋 `32c5d2d8`(i18n-s1), `a61383ca`(i18n-ja)
