# 할 일

결정 대기, 진행 중, 사용자 할 일, 나중에 할 일을 한곳에 모은다. 결정이 나거나 작업이 끝나면 오케스트레이터가 바로 고친다.
끝난 항목은 지우고, 결정 내용은 해당 문서(PRD, 계획서, `docs/adr`의 ADR, 작업 기록)에 남긴다. 마지막 갱신: 2026-12-21.

## 결정 대기

### 그 밖
- Android 앱 B2 적용: 웹 v4 완료 뒤 비교해서 결정(권장: 색·글자색 단계·포커스만).
- 순서(2026-12-21 결정): 웹 V8·데스크톱 넓은 배치 → `larmu.app/pair` 웹 페이지 → 다국어 zh-Hans·zh-Hant·es·de·fr(V8 문구가 자리 잡은 뒤).
  CHANGELOG 자동화는 하지 않음(main이 필터 사본이라 GitHub 릴리스 PR과 맞지 않음, 배포 때 에이전트가 정리).
- 데스크톱 작은 수정(트레이 메뉴 언어, RSS 약 615MB 측정; 제목 표시줄은 직접 그리기로 결정, 넓은 배치 W1에서) — 기본은 웹 v4 뒤 데스크톱 넓은 배치와 함께.

## 진행 중
- **멈춤:** 커밋 전 훅 리뷰(`precommit` 브랜치, CI 초록, 미병합). 데스크톱 넓은 배치 W0은 ADR 0032로 취소.
- **스택 변경: 확정(2026-12-21 사용자 결정, ADR 0031·0032, PRD 개정 17).** Android 새로 작성(`android/`), iOS·macOS SwiftUI, 서버 Go(`server-go/`, 스키마·`/api/v1` 유지), 알람 로직은 구현마다 따로 두고 `shared/fixtures` 러너로 판정, 리눅스·윈도우는 Electron + 웹 v4(PoC 먼저, Android·Go 뒤).
  계획 결정(native D1~D12, server S1~S10)은 모두 권장안. 문서: `docs/native-migration-plan.md`, `docs/server-go-plan.md`, `docs/desktop-platform-review.md`(브랜치 `native-plan`). fixture SPEC 병합(`4af96739`, 미정 목록은 SPEC.md 8절). Android R0 병합(`bc428bef`). **진행 중: Go G1(`server-go-g1`). 다음: Android R1(`core:logic`+러너), Go G2.**
- **CI desktop 테스트 흔들림:** `DesktopBasicsTest.everyLaterStartRaisesTheWindowOnTheEdt`·`TonePlayerTest.thePreviewPlaysTheChosenSound`가 캐시 없이 돌면 실패(android-r0 CI 재시도에서 확인, 평소 초록은 FROM-CACHE). 캐시 끈 master 실행(run 50737738114)에서는 desktop이 통과해 흔들림으로 판단. 같은 실행에서 옛 android 단위 30건이 Maven Central 429(Robolectric android-all 내려받기 속도 제한)로 실패, 웹 vitest `v4/ringScreen.test.tsx` [V6 review P1-2] 한 건 실패(타이밍). 셋 다 코드 회귀 아님. 할 일: CI에 Robolectric 의존성 캐시(새 `android/` 잡도 같은 위험), 흔들리는 테스트 3개(desktop 2, ringScreen 1) 안정화. web e2e `landing.spec.ts:536`도 한 번 흔들림.