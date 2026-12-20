# 할 일

결정 대기, 진행 중, 사용자 할 일, 나중에 할 일을 한곳에 모은다. 결정이 나거나 작업이 끝나면 오케스트레이터가 바로 고친다.
끝난 항목은 지우고, 결정 내용은 해당 문서(PRD, 계획서, `docs/adr`의 ADR, 작업 기록)에 남긴다. 마지막 갱신: 2026-12-14.

## 결정 대기

### 그 밖
- Android 앱 B2 적용: 웹 v4 완료 뒤 비교해서 결정(권장: 색·글자색 단계·포커스만).
- 순서(2026-12-21 결정): 웹 V8·데스크톱 넓은 배치 → `larmu.app/pair` 웹 페이지 → 다국어 zh-Hans·zh-Hant·es·de·fr(V8 문구가 자리 잡은 뒤).
  CHANGELOG 자동화는 하지 않음(main이 필터 사본이라 GitHub 릴리스 PR과 맞지 않음, 배포 때 에이전트가 정리).
- 데스크톱 작은 수정(트레이 메뉴 언어, RSS 약 615MB 측정; 제목 표시줄은 직접 그리기로 결정, 넓은 배치 W1에서) — 기본은 웹 v4 뒤 데스크톱 넓은 배치와 함께.

## 진행 중
- **0.2.4 배포: 멈춤**(2026-12-21 사용자 "웹 빼고 전부 중단"). `release-0.2.4`(워크트리 `../alarm-release`): 릴리스 준비 `006233c4`(CI 초록), 랜딩 Google 버튼 화면 튐 수정 `cf5dbf15`(로컬, CI 전). 운영은 그대로. 다시 시작하면 push·CI·병합, 날짜가 바뀌었으면 시행일 두 곳과 CHANGELOG 날짜 다시 씀.
- **멈춤:** 데스크톱 넓은 배치 W0(착수 직후, 변경 없음), 커밋 전 훅 리뷰(`precommit` 브랜치, CI 초록, 미병합).
- **스택 변경(2026-12-21 사용자 결정):** Android 일반 네이티브 Kotlin + Jetpack Compose, iOS·macOS SwiftUI 네이티브, 웹 React·서버 Ktor 그대로. Compose Multiplatform 화면 공유 철회.
  Android는 **완전 새로 작성**(2026-12-21 사용자 결정, 알람 핵심 포함 빈 프로젝트에서, 실기기 검증 다시). 공유 로직은 **플랫폼마다 따로**(2026-12-21 사용자 결정): 서버는 지금 Kotlin 로직 유지, Android 새 앱·iOS·macOS는 각자 로직, 일치는 `shared/fixtures`(언어 무관 입력) 판정을 각 CI에서 돌려 보장. ADR 0002(로직 한 벌) 대체 ADR 필요. 계획서 개정 중.
  계획: `docs/native-migration-plan.md`(Planning, 브랜치 `native-plan`) — 공유 로직(KMP 유지 vs Swift 재작성) 결정 포함. 리눅스·윈도우는 `docs/desktop-platform-review.md`(Codex, 브랜치 `desktop-review`)로 재검토.
- **배포 뒤 랜딩 휴대폰 그림:** 언어별(ko·en·ja)·테마별 스크린샷으로 교체, 다크=밤·라이트=아침 하늘(2026-12-21 사용자). 시계는 제목과 함께 바로 나오게 앞당김(결정). 단 사용자가 하늘 그라데이션 자체가 어색하다고 해서 4단계 실제 캡처(`~/device-runs/sky-stages`)를 보고 하늘을 먼저 판단한 뒤 착수.
- **데스크톱 넓은 배치** W0부터(D1~D11 결정 2026-12-21, `docs/desktop-layout-plan.md`): 에이전트 자리가 나면 착수.
- **다음 순서:** 커밋 전 가벼운 검사(문구·토큰·lint-b2·gitleaks), 미리보기 서버 고정(systemd user).

## 승인 대기 (준비 완료)
- **웹 v4 V8:** V0~V7 master 병합 완료(플래그 꺼짐). V8 결정 완료(2026-12-21, docs/web-v4-plan.md 8절). 남은 문구 2건 반영 뒤 실기기 확인(Chrome·Firefox, 휴대폰 브라우저, 화면 낭독기)과 배포 승인.

## 사용자 할 일
- GitGuardian 경고 1건(`web/src/dev/mockApi.ts` 샘플 토큰)을 Test credential로 닫기.
- 실기기 확인: 로그인 전 네트워크 실측(`docs/play/data-safety.md` 7.3), 생체 권한 뺀 빌드에서 Google 로그인.
- Play: 그래픽, FGS·전체 화면 알림 시연 영상, 데모 계정, 테스터 12명 14일, 기존 릴리스 키를 Play 앱 서명 키로 올리기(2026-12-10 결정, Google 생성 키 쓰지 않음, 업로드 키 분리는 선택).
- Firebase 데이터 처리 약관 수락 확인.
- 데스크톱 Google OAuth 클라이언트 생성 → `desktopApp/local.properties`.

## 알려진 문제와 나중에 할 일
- 법률 미결: EU 대리인 없음(위험 수용), Cloudflare 분석 EEA 제외(결정 9), 수탁자 약관 확인(결정 10).
- 운영 로그는 크기 기준(10MB×3)으로 둔다(결정됨). 14일로 바꾸려면 수집 방식 변경 필요.
- `web/e2e/v3.spec.ts` 173행 대비 계산이 글자색 알파를 무시함(기존 문제).
- 리눅스 저장소 `vm-sync.sh` 운영 경로 재확인.
