# Let’s alarm — 브랜드 패턴 시안 · Google 편 (Material 3 / M3 Expressive)

기준: [PRD-SRS 개정5](../../../../docs/PRD-SRS.md) 3.1·4절, 기존 시안 [design/README.md](../../../README.md).
기능·정책은 기존 시안과 같고, **Google 앱(Home·Health·Gmail·Calendar·Photos·Maps)에서 반복되는 패턴과 모션 원리만** 가져와
Let’s alarm 자체 디자인으로 다시 만들었다. Android가 MVP 1순위라 Material 3 관례에 가장 가깝게 맞췄다.
바닐라 HTML/CSS/JS, 빌드 없음, 외부 CDN·글꼴·네트워크 요청 0. 상표·로고·일러스트·전용 글꼴·브랜드 색은 쓰지 않았다.

## 여는 법

- `index.html`을 브라우저로 직접 연다(file:// 동작). 또는 `python3 -m http.server -d design/variants/brands/google 8771`.
- 상단 바: Android 앱/웹 관리 · 라이트/다크 · **동적 색 시드 4종** · 온라인 · 모션 줄이기 · **울림 시뮬레이션** · 데모 데이터 · 첫 실행부터.
  왼쪽은 화면 바로가기 11개, 오른쪽은 “이 화면의 Google 패턴” 노트.
- 해시: `index.html#reset=demo&screen=ring&theme=dark&seed=sea` (`reset=first`, `view=web`, `rm=1`(모션 줄이기), `offline=1`).
  `screen` 값: today·edit·picker·ring·together·group·invite·history·ready·web-sched·web-group.
- 상태는 메모리 + localStorage(`letsalarm-brand-google-v1`, 뷰어 설정은 `letsalarm-brand-google-ui`). 다른 시안과 키가 겹치지 않는다.
- View Transitions API를 쓰므로 Chrome/Edge 111+·Safari 18+에서 전환 모션이 보인다. 미지원 브라우저는 모션 없이 같은 화면으로 바뀐다.

```
google/
  index.html          진입점
  css/tokens.css      M3 역할 색 fallback · 타입 스케일 · 모양 · 높이 · 모션 토큰(@font-face)
  css/app.css         뷰어 · Android 앱 컴포넌트·화면 · 울림 · View Transitions 규칙 · 모션 줄이기
  css/web.css         웹 관리(내비게이션 레일 · 사이드 시트)
  js/dom.js           h() DOM 헬퍼(문자열은 텍스트 노드로만) · 아이콘 48종 · Expressive 도형 · M3 컴포넌트
  js/color.js         동적 색: 시드 → tonal palette → M3 역할 색(라이트/다크), WCAG 대비 계산
  js/motion.js        M3 Expressive 스프링 → CSS linear() · WAAPI/rAF 스프링 · View Transitions 래퍼
  js/store.js         상태 · 시드 데이터 · 시연용 다음 울림 계산
  js/shell.js         뷰어 · 폰 셸 · 라우터 · 시트/대화상자/스낵바 · FAB · 리플
  js/screens.js       오늘 · 알람 편집(+시간 선택기) · 함께 · 그룹 상세 · 초대 · 기록 · 각종 시트
  js/ring.js          울림 화면 · 해제/스누즈/자동 종료 · 그룹 전파 시뮬레이션 · 시험 울림
  js/web.js           웹 관리: 일정 · 그룹 · 기기
  js/main.js          부팅 · 해시 · 1초 틱(남은 시간 · 스누즈 재울림)
  assets/fonts/       Pretendard Variable(OFL) — CREDITS.md
  screenshots/        헤드리스 Chrome 검증 스크린샷 6장
```

## Mobbin 탐색 범위

`mcp__mobbin__search_screens` iOS 13회 + web 3회로 Google 앱 화면 **약 65장**을 봤다:
Google Home 24 · Google Health(Fitbit, 2025 M3 Expressive 개편) 8 · Fitbit(구버전) 6 · Google Calendar 9 · Gmail 6 · Google Maps 6 · Google Photos 6.
web 플랫폼 검색(“Google Calendar web”, “Google Home web”, “Gmail web”)은 Google 앱이 아닌 다른 서비스만 돌려줘서, 웹 관리 화면은
iOS Google 앱 패턴 + M3 대형 화면 관례(내비게이션 레일·사이드 시트)로 만들었다. 이미지는 저장하지 않았다.

### 패턴 카탈로그

| 패턴 | 근거(Mobbin) | Let’s alarm 적용 위치 |
|---|---|---|
| 하단 내비게이션 바 + **활성 표시 알약**(채움 아이콘, 굵은 라벨) | [Home 자동화](https://mobbin.com/screens/fdfc2849-1be1-4cc6-8248-7e44dffc12c5), [Home 활동](https://mobbin.com/screens/f24e8e4e-f1e5-4074-886c-5fa9d492641b), [Health 다크](https://mobbin.com/screens/1e695bd9-d174-457e-bd4f-97b0aa7288a8) | 오늘/함께/기록 3탭. 알약은 가운데에서 가로로 펼쳐짐(스프링). 웹은 같은 표시의 내비게이션 레일 |
| 큰 왼쪽 제목 + 오른쪽 계정 아바타 | [Home 활동](https://mobbin.com/screens/f24e8e4e-f1e5-4074-886c-5fa9d492641b), [Home 설정](https://mobbin.com/screens/ec8785fe-2683-4e61-85bf-5f3b4c1427d0) | 탭 상단 바(오늘·함께·기록) + 울림 준비 방패 아이콘. 스크롤하면 바 색이 surface-container로 바뀜 |
| 그림자 대신 **tonal surface**, 28dp 큰 둥근 카드 목록 | [Home 자동화](https://mobbin.com/screens/fdfc2849-1be1-4cc6-8248-7e44dffc12c5), [Home 설정 타일](https://mobbin.com/screens/cc747dc7-1ee4-4c31-a492-c66ef39f31bb) | 알람 카드·그룹 카드·회차 카드·미리보기 카드 — 모두 그림자 없음 |
| 확장 FAB(토널) 오른쪽 아래 — 스크롤하면 아이콘형 | [Home “+ Add”](https://mobbin.com/screens/fdfc2849-1be1-4cc6-8248-7e44dffc12c5), [Health “Ask coach”](https://mobbin.com/screens/f45c9a47-adc4-46ee-a451-c0ab8a934c06), [Gmail “Compose”](https://mobbin.com/screens/fd433465-e5e2-417e-9d74-f1a83ce47d31) | 오늘 “알람 추가”, 함께 “새 그룹”, 웹 레일 FAB “일정 추가” |
| 단일 동작 **스낵바**(실행 취소·보기) | [Photos “Album deleted · Undo”](https://mobbin.com/screens/f74e2b73-3c0c-40a3-acaa-d43511b58abd), [Health “Food logged · View”](https://mobbin.com/screens/f8b0d51e-7031-4837-b6cf-69f2eec4614d), [Home “Invite sent”](https://mobbin.com/screens/cc747dc7-1ee4-4c31-a492-c66ef39f31bb) | 알람 끄기/참여 끄기/삭제/공개 끄기 → “실행 취소”, 해제 → “기록 보기”, 그룹 전달 완료 → “현황 보기” |
| 진행 링 히어로 + 토널 알약 버튼 2개 | [Health 오늘](https://mobbin.com/screens/f8b0d51e-7031-4837-b6cf-69f2eec4614d), [Health 다크](https://mobbin.com/screens/1e695bd9-d174-457e-bd4f-97b0aa7288a8) | 다음 울림 히어로(primary-container) + “울림 준비 · 확인 1” / “1분 시험 울림” 토널 버튼 |
| 드래그 핸들 하단 시트, 원형 토널 아이콘 + 칩 | [Health 기록 시트](https://mobbin.com/screens/dbc4e875-9f6a-4f5d-bc2e-3b326a943be1), [Photos 접근 관리](https://mobbin.com/screens/e6c6a06c-320d-4401-9cb4-2b8e7800b18f) | 울림 준비·기기, 원격 허용 동의, 응답 공개, 초대 링크, 16+ 확인, 로컬 알람 이전, 계정 |
| 설정 시트 안의 **진행 중 표시**(“Updating location settings…”) | [Photos 공유 설정](https://mobbin.com/screens/eb866fb3-c87d-490b-8178-2415e22f82b0) | 웹 사이드 시트 저장 중(선형 진행) → 적용 대기 → 적용됨, 기록의 “그룹에 전달 중” 배지 |
| 멤버 목록 + 상태(초대됨·나가기) | [Photos 접근 관리](https://mobbin.com/screens/e6c6a06c-320d-4401-9cb4-2b8e7800b18f) | 그룹 상세 “최근 회차” 멤버 행 + 상태 칩(해제·스누즈·그룹 명령 적용·**비공개**) |
| 드롭다운/필터 칩(선택 시 tonal + 체크) | [Home 활동 필터](https://mobbin.com/screens/efff6147-d98a-42ba-8423-ad0292225c17), [Home 기간 칩](https://mobbin.com/screens/d61ae4d9-914a-4aef-b16c-d8e124a911d8), [Gmail 검색 칩](https://mobbin.com/screens/fe3a8124-64db-4ad1-8847-3d836195b087) | 오늘(전체·개인·그룹), 기록(해제·스누즈·자동 종료·그룹 명령·시험) |
| 날짜 머리글 + 날짜별 카드, 빈 날은 “No events on this day” | [Home 활동](https://mobbin.com/screens/f24e8e4e-f1e5-4074-886c-5fa9d492641b) | 기록: 오늘/어제/날짜 머리글, 빈 날 “이 날은 기록이 없어요” 카드 |
| 초대 전 **“What’s shared”** 항목별 설명 → 검토 → 보내기 | [Home 공유 범위](https://mobbin.com/screens/e051a432-6c24-4601-90f5-5225688b2e4a), [Home 공유 범위 2](https://mobbin.com/screens/978c06a5-4acf-402e-835f-48cbd72b4d62), [Home 초대 검토](https://mobbin.com/screens/62eeb9a1-af4b-4263-8b9e-10d28aed9645) | 초대 미리보기 “가입하면 이렇게 공유돼요”(표시 이름·참여·공개·원격) → 가입 → 원하는 알람만 켜기 |
| 공유 목록: 겹친 아바타 + 토널 행동 버튼 | [Maps 공유 목록](https://mobbin.com/screens/ebb4caf4-03bd-4dd5-9f0d-771dce160a43), [Maps 목록 상세](https://mobbin.com/screens/eda30702-0d31-4929-b9ea-1658bd32b16b) | 그룹 카드(아바타 3 + “+N”), 그룹 상세 헤더(“초대”·“응답 비공개” 토널 버튼) |
| 확인 대화상자: 오른쪽 정렬 텍스트 버튼, 파괴 동작 명시 | [Home 연결 해제](https://mobbin.com/screens/eb2fa643-637a-441e-8a32-1c08f92bffd0), [Gmail 구독 취소](https://mobbin.com/screens/f9625984-6f08-4378-b99d-0ed2eab1e8ad) | 그룹 나가기 · 로그아웃 · 그룹 알람 삭제(모든 멤버) |
| 아이콘이 위에 있는 질문형 대화상자 | [Maps 기여 질문](https://mobbin.com/screens/e9e761fb-ddf7-4820-980d-83826c9d26a4) | 시험 울림 뒤 “실제로 들렸나요?”, 계정 선택(모사) |
| 전체 화면 만들기: 닫기 X + 채운 “저장”, 아이콘 달린 행 | [Calendar 일정](https://mobbin.com/screens/51d68dbb-4688-4b6c-9416-4f0bb2f20efd), [Calendar 리마인더](https://mobbin.com/screens/3a53fc83-f900-447d-be43-7a825a9fadfc) | 알람 편집(전체 화면 대화상자) |
| 선택된 행 = tonal 알약 + 체크 | [Home 즐겨찾기](https://mobbin.com/screens/fcf32cb7-b99e-4e90-965b-8e30b0b1d4d6) | 시간대 시트 선택 행, 그룹 선택 칩, 웹 그룹 목록 |
| 상태 칩(In range / Out of range) | [Health 수면](https://mobbin.com/screens/e88969e1-2417-487b-a4c2-fb145dfafe5c), [Health 지표](https://mobbin.com/screens/f45c9a47-adc4-46ee-a451-c0ab8a934c06) | 배지: 꺼짐·참여 안 함·동기화 대기·초안·원격 미확인·스누즈 중·그룹 범위 |
| 세그먼트 버튼(둘 중 하나) | [Home 이벤트 선택](https://mobbin.com/screens/449b3e57-886e-4bae-a3ea-05f852be5e55) | 해제 범위·스누즈 범위(내 기기만/그룹 전체), 스누즈 5/10/15분, 개인/그룹 |
| 단계 번호 + 설정 이동 권한 안내 | [Maps 위치 권한](https://mobbin.com/screens/ea6bfcbc-34c6-40ea-a0cb-7032880dba45) | 울림 준비 항목별 “해결” 버튼 + “왜 필요한가요?” |
| 빈 상태(그림 + 한 문장 + 행동) | [Home 빈 활동](https://mobbin.com/screens/2b06b175-6d33-4d5b-9211-d5ea48fe92cd), [Calendar “Tap to create”](https://mobbin.com/screens/e528a0cc-8cbe-44ed-aa7a-4d9fca8a41f8) | 첫 알람·그룹 없음·로그인 전 함께 — 일러스트 대신 회전하는 Expressive 도형 |
| 대화상자형 선택기 | [Home 기간 선택](https://mobbin.com/screens/bcf24862-fed6-45f9-b696-d8b57ac11601) | M3 시간 선택기(다이얼 ⇄ 키보드 입력) 대화상자 |
| 다크 테마도 tonal 계층 유지 | [Health 수면 다크](https://mobbin.com/screens/bfc9154a-479f-411f-8cf8-7a0b8db2bb06) | 다크: surface 톤 6 → container 10~22 |

### 이 기업의 핵심 패턴 5개

1. **내비게이션 바 + 활성 표시 알약** — [Home 자동화](https://mobbin.com/screens/fdfc2849-1be1-4cc6-8248-7e44dffc12c5)
2. **그림자 없는 tonal surface + 큰 둥근 카드** — [Home 자동화](https://mobbin.com/screens/fdfc2849-1be1-4cc6-8248-7e44dffc12c5), [Home 활동](https://mobbin.com/screens/f24e8e4e-f1e5-4074-886c-5fa9d492641b)
3. **확장 FAB(주요 동작 1개)** — [Gmail 받은편지함](https://mobbin.com/screens/fd433465-e5e2-417e-9d74-f1a83ce47d31), [Health](https://mobbin.com/screens/f45c9a47-adc4-46ee-a451-c0ab8a934c06)
4. **실행 취소 스낵바(먼저 실행, 나중에 되돌리기)** — [Photos](https://mobbin.com/screens/f74e2b73-3c0c-40a3-acaa-d43511b58abd), [Health](https://mobbin.com/screens/f8b0d51e-7031-4837-b6cf-69f2eec4614d)
5. **공유 전 “무엇이 공유되는지” 설명 + 하단 시트 관리** — [Home 공유 범위](https://mobbin.com/screens/e051a432-6c24-4601-90f5-5225688b2e4a), [Photos 접근 관리](https://mobbin.com/screens/e6c6a06c-320d-4401-9cb4-2b8e7800b18f)

### 차용하지 않은 것

Google·각 앱 로고와 “G” 마크, Google Sans/Product Sans(→ Pretendard), Google 4색·Gmail 빨강·Fitbit 청록 등 브랜드 색,
Home·Calendar의 손그림 일러스트(→ 수식으로 만든 도형), Material Symbols 아이콘 파일(→ 직접 그린 선 아이콘),
Fitbit “수면 동물” 같은 마스코트, Health의 AI 코치·랭킹형 지표(PRD의 “순위·비난 문구 없음”과 충돌).

## 디자인 토큰

### 색 — 동적 색(dynamic color)

`js/color.js`가 시드(색상 h, 채도 c) 하나에서 tonal palette 6개(primary c, secondary c/3, tertiary h+60, neutral c3, neutral-variant c7, error)를
만들고 M3 역할 톤(라이트 40/100/90/10, 다크 80/20/30/90, surface 98·94…/6·12…)으로 배정한다. 톤 = CIELAB L*이고 명도는 그대로 둔 채
채도만 줄여 sRGB 안으로 넣으므로, **톤 차이만으로 대비가 보장**된다(차 50 → 4.5:1 이상). Android 12+의 배경화면 추출 대신
뷰어의 시드 4종으로 시연한다(살구 새벽 기본, 이끼 숲, 새벽 바다, 난초 노을 — 모두 Google 브랜드 색과 다른 자체 값).

| 역할 | 라이트(기본 시드) | 다크 | 대비 |
|---|---|---|---|
| `surface` / `on-surface` | #FEF8F4 / #1F1B18 | #17120F / #E7E1DD | 16.2 / 14.4 |
| `on-surface-variant` (보조 글자) | #50453D | #D2C4BB | surface 8.8 / 10.9, container-highest 7.2 / 7.3 |
| `surface-container-low…highest` | #F9F2EE · #F3EDE9 · #EDE7E3 · #E7E1DD | #1F1B18 · #231F1C · #2E2926 · #383431 | 카드·시트 계층(그림자 대체) |
| `primary` / `on-primary` | #8C4F19 / #FFFFFF | #FFB781 / #4D2600 | 6.5 / 7.8, surface 위 primary 글자 6.1 / 10.9 |
| `primary-container` / `on-…` | #FFDCC4 / #2B1700 | #703800 / #FFDCC4 | 13.3 / 7.2 |
| `secondary-container` / `on-…` | #FBDDC9 / #2A1704 | #584232 / #FBDDC9 | 13.3 / 7.3 (활성 표시 알약·토널 버튼·선택 칩) |
| `tertiary-container` / `on-…` | #D5EBAC / #171E00 | #394D18 / #D5EBAC | 13.3 / 7.3 (초대 카드·웹 배너·오전/오후 선택) |
| `error` / `error-container` | #B2292A / #FFDAD5 | #FFB4A9 / #930016 | 6.2 / 7.2 |
| `outline` (입력·스위치·칩 경계) | #81756D | #9B8E86 | surface 4.3 / 5.9 (UI 3:1 이상) |
| `inverse-surface` / `inverse-primary` | #342F2D / #FFB781 | #E7E1DD / #8C4F19 | 스낵바 글자 11.7, 동작 버튼 7.7 |
| 울림(테마 무관) | 바탕 primary 톤 8 ↔ tertiary 톤 14 방사형, 도형 톤 24·32, 글자 톤 98·82, 해제 primary-fixed(90)/on-fixed(10) | 동일 | 16.9 / 11.1, 도형 위 8.4 / 5.4, 해제 13.3 |

시드 4종 × 라이트/다크 전부 글자 역할 최소 대비 5.26:1(라이트)·7.21:1(다크), outline 4.25:1 이상(검증 스크립트로 계산).
아바타·그룹 표지는 이름 해시 색상 + 고정 톤(라이트 L88/L18, 다크 L30/L90)으로 CSS `lch()`에서 만든다.

### 타이포(Pretendard Variable, M3 타입 스케일 · rem = sp)

| 토큰 | 크기/행간 · 굵기 | 용도 |
|---|---|---|
| display-l / display-m | 57/64 · 45/52, 500 | 울림 시각(96sp 상한 120px)·시간 선택기 숫자 |
| headline-m / -s | 28/36 · 24/32, 600 | 탭 제목·그룹/초대 이름 / 시트·대화상자 제목 |
| title-l / -m / -s | 22/28 · 16/24 · 14/20, 600 | 카드 제목·편집 바 / 행 제목 / 섹션 라벨 |
| body-l / -m / -s | 16/24 · 14/20 · 12/16, 400 | 본문 / 보조 / 도움말 |
| label-l / -m | 14/20 · 12/16, 600 | 버튼·칩 / 배지·내비게이션 라벨 |

한국어 가독성을 위해 M3 기본 굵기보다 한 단계 굵게(400→600 제목) 했다. 숫자는 `tabular-nums`, 큰 시각은 `min()` 상한.
`word-break: keep-all`로 한국어를 어절 단위로 줄바꿈한다.

### 모양·높이·터치

- 모서리(M3 Expressive): 4 · 8 · 12 · 16 · 20 · 28(카드·시트·대화상자) · 32(히어로) · 48 · full(버튼·FAB 확장 시 알약).
- 그림자는 FAB·스낵바·대화상자(level 3)와 시트(level 1)에만. 카드는 surface-container 톤 차이로만 구분.
- 터치 48dp: 칩은 시각 40dp + 위아래 투명 테두리 4dp(배경은 padding-box까지만), 스위치 56×48, 요일 48×48, 다이얼 숫자 48, 오전/오후 48.
- 포커스: 3px secondary 외곽선(울림 화면은 흰색).

## 모션 스펙(M3 Expressive)

스프링은 Compose `MotionScheme.expressive()`의 공개 토큰값(강성 k, 감쇠비 ζ, 질량 1)을 해석해로 표본화해
CSS `linear()` 이징(41점)과 정착 시간(|x−1| < 0.002)으로 바꿔 쓴다(`js/motion.js` → `--spring-*`, `--dur-*`). 외부 라이브러리 없음.

| 스프링 토큰 | k / ζ | 정착 | 오버슛 | 쓰는 곳 |
|---|---|---|---|---|
| fast-spatial | 800 / 0.6 | 350ms | 9.5% | 누름 shape morph, 스위치 손잡이, 칩·요일 선택, 스낵바 등장, 다이얼 바늘, FAB 재등장 |
| default-spatial | 380 / 0.8 | 412ms | 1.5% | 컨테이너 변형 경계, 시트 등장, FAB 회피·축소, 울림 도형 morph·확대 |
| slow-spatial | 200 / 0.8 | 571ms | 1.5% | (예비) |
| fast / default / slow-effects | 3800·1600·800 / 1 | 138 · 213 · 300ms | 0 | 색·투명도(스크림, 상태 레이어, 울림 도형 색) |

| # | 모션(대상) | 구현 | 시간 · 이징 |
|---|---|---|---|
| 1 | **컨테이너 변형** — 알람 카드·FAB → 알람 편집, 그룹 카드 → 그룹 상세(뒤로는 역방향, 원래 카드/FAB로 돌아감) | View Transitions: 원본과 대상에 `view-transition-name: ct`. 경계·모서리(28→0dp)는 스프링, 내용은 겹쳐 페이드, 뒤 화면은 사라짐. 전체 화면 대화상자에서는 내비게이션 바가 아래로 빠짐 | 경계 default-spatial 412ms · 나가는 내용 150ms emphasized-accelerate `cubic-bezier(.3,0,.8,.15)` · 들어오는 내용 300ms emphasized-decelerate `cubic-bezier(.05,.7,.1,1)`(80ms 지연) · 바 200ms 가속/스프링 복귀 |
| 2 | **탭 페이드 스루 + 활성 알약** | View Transitions(`screen`): 나가는 화면 페이드, 들어오는 화면 92%→100% + 페이드. 알약은 `scaleX(.3)→1`로 가운데서 펼쳐지고 아이콘이 채움형으로. FAB는 축소→스프링 확대 | 90ms 가속 → 210ms 감속(90ms 지연) · 알약 fast-spatial 350ms · FAB 110ms 가속 / fast-spatial(90ms 지연). 웹 레일 전환도 동일 |
| 3 | **Shape morph(누름·선택)** — 버튼·FAB·아이콘 버튼·시간 상자·울림 버튼, 요일 칩, 필터 칩, 스위치, 체크박스 | CSS transition: 누르면 알약→12dp(FAB 16→12, 해제 버튼 full→36), 요일 선택 원→16dp 둥근 사각, 칩 선택 12→20dp, 스위치 손잡이 16→24(켜짐)→28dp(누름) + 체크 아이콘, 체크박스 3→6dp | fast-spatial 350ms(9.5% 오버슛), 색은 fast-effects 138ms. 리플: 380ms standard 확산 + 220ms 소멸 |
| 4 | **시트·스낵바·FAB 회피** | WAAPI: 시트 아래→위(살짝 튐), 스크림 페이드, 핸들 끌어내리기(100dp 또는 빠르게 → 닫기, 아니면 스프링 복귀), 스낵바 20dp 상승+96%→100%, FAB가 스낵바 높이만큼 위로 비켜섬, 스크롤하면 확장 FAB 라벨 접힘 | 시트 default-spatial 412ms · 스크림 default-effects 213ms · 닫기 220ms 가속 · 스낵바 fast-spatial / 퇴장 150ms · FAB 회피·접힘 default-spatial |
| 5 | **울림 등장·대기·해제·스누즈** | 등장: 히어로 중심에서 `clip-path: circle()` 원형 reveal, 물결 도형이 35%·−60°에서 튀어나오고 시각·버튼이 순서대로 상승. 대기: 9꽃잎 물결 도형 회전(26초/바퀴)·호흡(97↔104%), 바깥 도형 역회전(40초). 해제: 도형 진폭 0.08→0 rAF 스프링으로 **원으로 morph** + 해제 버튼 색으로 바뀌며 4.2배 확대해 화면을 채운 뒤 페이드. 스누즈: 화면이 아래로 내려감 | reveal 600ms emphasized-decelerate · 도형 fast-spatial(120ms 지연) · 시각 default-spatial(200ms) · 버튼 default-spatial(280ms) · 호흡 1.3s ease-in-out 왕복 · 해제 morph/확대 default-spatial 412ms + 200ms 가속 페이드 · 스누즈 320ms 가속 |

**모션 줄이기**: `prefers-reduced-motion: reduce` 또는 뷰어 토글이면 View Transitions를 건너뛰고(즉시 교체),
WAAPI는 opacity만 120ms로, rAF 스프링은 최종값으로 바로, 공간 스프링 시간은 0(`!important`로 JS 토큰보다 우선),
도형 회전·호흡·라이브 점 애니메이션을 끈다. 리플도 생략(상태 레이어만).

## 화면과 인터랙션

| 화면 | 내용 · 동작 |
|---|---|
| 오늘 | 다음 울림 히어로(시각·남은 시간·개인/그룹·알람 이름·울릴 기기), 울림 준비/1분 시험 울림 토널 버튼, 필터 칩, 알람 카드(스위치 = 개인은 켜기, 그룹은 **내 참여**), 배지(꺼짐·참여 안 함·동기화 대기·초안·원격 미확인·스누즈 중·그룹 범위), 확장 FAB. 끄면 실행 취소 스낵바 |
| 알람 편집 | 컨테이너 변형으로 열림. 큰 시각 → **M3 시간 선택기**(다이얼: 시 고르면 분으로 자동 전환·끌기·방향키 / 키보드 입력 ⇄), 요일 칩 + 평일·주말·매일·한 번, 이름(텍스트 필드), 시간대 시트, 개인/그룹(소유자·관리자 그룹만), 그룹이면 “함께 쓰는 것/각자 정하는 것” 설명, 내 설정(참여·소리·진동·스누즈 5/10/15), **해제·스누즈 범위 분리**, 원격 해제/스누즈 허용(기본 꺼짐, 위험 시트 + “이해했어요” 체크 후 허용, 끄면 즉시 철회·범위 “내 기기만” 복귀, 허용 전엔 “그룹 전체” 비활성), 저장하면 다음 3회·울릴 기기·“웹은 울리지 않음”. 멤버는 그룹 정의 읽기 전용 |
| 울림 | 해제(104dp, primary-fixed)·스누즈(72dp, 토널 외곽선) 분리, 각 버튼 아래 현재 범위, 남은 스누즈 점 3개, 10분 자동 종료 카운트다운(응답 없음 기록), **항상 “이 기기만 해제”**, 원격 스누즈 제한(최대 2회·본인 1회 보호) 안내, 오프라인이면 그룹 전달 미확인 안내 |
| 함께 | 로그인 전: 빈 상태 + “시작하기”(16+ 확인 → 계정 선택 모사 → 로컬 알람 이전 선택). 로그인 후: 받은 초대 카드, 그룹 카드(표지 도형·멤버·역할·다음 알람·참여 n/m·내 공개 여부), 확장 FAB “새 그룹” |
| 그룹 상세 | 헤더(표지·멤버·역할·초대(소유자/관리자만)·공개 상태), **최근 회차**: 멤버별 상태(울리는 중·해제·스누즈·그룹 명령 적용·자동 종료·기록 없음), 공개 끈 멤버는 **“비공개”** + “N명 현황 비공개”, 본인은 “나에게만 보여요”, “해제는 기상 증명이 아니에요”. 일정(내 참여 스위치), 응답 공개 토글(켤 때 설명 시트, 끌 때 실행 취소), 나가기 확인 |
| 초대 | 미리보기(그룹·초대자·멤버 수·알람 수·만료) → “가입하면 이렇게 공유돼요” → 표시 이름 → 가입(로그인 전이면 16+·로그인 먼저) → 모든 알람 꺼진 상태에서 원하는 것만 켜기 → 그룹 상세. 초대 링크 시트(복사·회수·7일 만료·링크만으로 가입 안 됨) |
| 기록 | 최근 5일 날짜 머리글 + 분절 목록(해제·스누즈 n회째·자동 종료·그룹 명령 적용(내 응답 아님)·시험 울림 들림/안 들림), 범위·출처(이 기기/계정 기기), 그룹 전달 중/완료/미확인 배지, 빈 날 카드, 필터 칩 |
| 울림 준비·기기 | 정확한 알람·알림·전체 화면·음량·배터리·방해 금지 상태, “해결” 버튼, “왜 필요한가요?”, 알람 받을 기기(수신 스위치·rev·접속, 웹은 알람 기기 아님, 최대 5대), 1분 시험 울림(시안 5초) → “실제로 들렸나요?” |
| 계정 | 언어·시간 형식, **내 데이터 JSON 내보내기**(실제 파일 생성, 다른 멤버 데이터 제외), 로그아웃(계정·그룹 예약을 이 기기에서 지움) |
| 웹 관리 | 내비게이션 레일(FAB “일정 추가”·일정·그룹·기기), **닫을 수 없는 배너 “이 브라우저는 알람을 울리지 않아요”**, 일정 표(서버 계산 다음 울림·Android 적용 상태·내 참여), 사이드 시트 편집(M3 시간 입력·요일·이름 → 저장 중 → 적용 대기 → 적용됨 rev+1), 그룹(조회 전용 현황·공개 설정, 해제·스누즈 없음), 기기. 로그인 전이면 16+ 체크 후 로그인 |

시뮬레이션 반영: 해제/스누즈 → 오늘 히어로(“스누즈 중” + “지금 다시 울리기(시연)”)·카드 배지·기록·그룹 회차가 바뀐다.
스누즈 시간이 지나면 자동으로 다시 울리고 3회를 쓰면 스누즈 버튼이 비활성. 그룹 전체 해제는 “전달 중” → 1.6초 뒤
원격 해제를 허용하고 아직 울리는 멤버만 “그룹 명령 적용”(시연 데이터: 하준만 해당, 서연은 허용 안 함 → 그대로).
오프라인이면 “원격 미확인” 배지 → 온라인으로 돌리면 전달된다.

## PRD 정책 반영 체크

| 정책 | 반영 |
|---|---|
| 오늘/함께/기록 3탭, 설정은 상단 프로필·준비 상태 | 내비게이션 바 3탭 + 상단 방패·아바타 |
| 로그인 없는 로컬 알람 | 첫 실행: 바로 만들기, 저장 = “이 기기 전용”, 웹에 안 보임 |
| 16세 확인 + Google 로그인 | 시트 “만 16세 이상인가요?”(생년월일 없음) → 계정 선택(모사, 로고 없음) → 이전 선택 |
| 참여·응답 공개·원격 허용 기본 꺼짐 | 그룹 알람 참여 OFF로 가입, shareResponse OFF, allowRemoteDismiss/Snooze OFF |
| 해제·스누즈 범위 표시(내 기기만/그룹 전체) | 편집에서 분리 선택, 울림 버튼 아래 항상 표시, “그룹 전체 = 동의한 멤버만” 고정 문구 |
| 원격 스누즈 제한 | 동의 시트·울림 화면에 “울리는 중일 때만·최대 2회·본인 1회 보호·60초” |
| 해제는 기상 증명 아님 | 그룹 회차 카드·기록·공개 시트에 고정 문구 |
| 웹: 알람 안 울림 배너, 해제·스누즈 없음 | 고정 배너, 버튼 없음(검증 스크립트 확인), 그룹은 조회 전용 |

### 제안(PRD에 없음 — 장식/제안으로만)

- **동적 색 시드 선택**: 뷰어에서 시드 4종을 바꿔 전체 톤이 바뀌는 것은 시연용이다. 제품에서는 Android 12+ 배경화면 동적 색을 따르고
  미지원 기기·iOS·웹은 기본 시드를 쓰는 안을 **제안**한다(설정 항목 추가는 PRD 범위 밖).
- 그룹 표지의 꽃잎형 도형·히어로/빈 상태의 회전 도형은 **장식**이다(정보 없음).
- 확장 FAB 스크롤 축소, 상단 바 색 변화, 리플은 플랫폼 관례(기능 추가 아님).
- “지금 다시 울리기(시연)”·“울림 시뮬레이션”·시험 울림 5초는 시안 전용 장치다.

## Android(Compose)로 옮길 때

| 항목 | Compose 대응 | 난이도 |
|---|---|---|
| 내비게이션 바·확장 FAB·스낵바·하단 시트·필터 칩·세그먼트·스위치(thumbContent)·텍스트 필드 | `NavigationBar`, `ExtendedFloatingActionButton(expanded=)`, `SnackbarHost`, `ModalBottomSheet`, `FilterChip`, `SingleChoiceSegmentedButtonRow`, `Switch`, `OutlinedTextField` — 거의 1:1 | 하 |
| 시간 선택기(다이얼 ⇄ 입력) | `TimePicker` / `TimeInput` + `TimePickerDialog`(12시간·로캘) | 하 |
| 동적 색 | `dynamicLightColorScheme/dynamicDarkColorScheme`(Android 12+), 그 외는 시드 기반 스킴(머티리얼 색 유틸 HCT) — 이 시안의 CIELCh 근사보다 정확 | 하 |
| 스프링 모션 토큰 | `MaterialExpressiveTheme(motionScheme = MotionScheme.expressive())`, `spring(dampingRatio, stiffness)` — 이 시안의 수치를 그대로 씀 | 하~중 |
| 컨테이너 변형 | `SharedTransitionLayout` + `Modifier.sharedBounds()`(Navigation Compose와 연결) | 중 |
| Expressive 도형·morph(물결 원 → 원) | `androidx.graphics.shapes`(`RoundedPolygon`, `Morph`) + `MaterialShapes` | 중 |
| 울림 화면 | 전용 Activity(잠금 화면 위·FSI)에서 Compose. 무한 회전 애니메이션은 `ANIMATOR_DURATION_SCALE`=0·절전 시 정지 필요 | 중 |

장점: M3 컴포넌트가 이미 이 패턴을 기본값으로 제공해 **디자인-구현 차이가 가장 작고**, TalkBack·글꼴 확대·예측형 뒤로 가기 등
플랫폼 동작을 공짜로 얻는다. Android 사용자에게 가장 익숙하다.
단점: M3 Expressive API 상당수가 `@ExperimentalMaterial3ExpressiveApi`라 버전 변경 위험이 있고, Compose Multiplatform으로 iOS에
그대로 쓰면 Android처럼 보인다(iOS는 울림을 AlarmKit이 맡지만 평상시 UI 이질감은 남음). 웹(React)은 Material Web이 유지보수 모드라
CSS로 직접 맞춰야 한다. 전반 난이도 **하~중**(컴포넌트 하, 전환·도형 morph 중).

## 검증(로컬, 헤드리스 Chrome 148)

검증 스크립트는 저장소 밖 `/tmp/google-variant-tools/`에 두고 브라우저 1개만 띄운 뒤 닫았다(Gradle 빌드 없음).
72개 확인 모두 통과: 콘솔 오류 0 · 경고 0(뷰 전환 건너뜀 없음) · **외부 요청 0**(file:// 14개만) · 주요 흐름
(토글/실행 취소, FAB → 편집 → 저장, XSS 문자열이 텍스트로만 표시, 시간 선택기 다이얼·입력, 동의 시트 체크 후 허용,
범위 GROUP, 저장 → 동기화 대기 → rev 증가, 울림 → 스누즈 → 다시 울림 → 해제 → 기록·그룹 전파(동의 멤버만),
비공개 멤버 “비공개” 2명, 초대 → 가입 → 알람 선택, 첫 실행 → 로컬 알람 → 16+ → 로그인 → 이전, 웹 배너·해제/스누즈 없음·
저장 → 적용 대기 → 적용됨, 모션 줄이기, 시드 변경) · 터치 48dp(앱 9회 + 웹 2회 감사) · 텍스트 대비 AA(같은 화면들, 라이트/다크·시드 2종).

스크린샷(`screenshots/`, 2배): `01-today-light` · `02-edit-group-scope-light` · `03-time-picker-dial` · `04-ringing-group-dark` ·
`05-group-responses-dark` · `06-web-schedules-light`.

## 문서와 다른 점 · 남은 이슈

- HCT 대신 CIELCh로 tonal palette를 근사했다(대비는 톤 차로 보장되지만 색상감은 실제 M3 스킴과 조금 다름).
- 한국어만 구현(ko/en 전환·RTL 의사 로캘·200% 글꼴은 기존 시안 v0.1에서 확인한 범위, 이 시안에서는 미검증).
- 잠금 화면 일반 이름 표시, 동시 울림 “내 현재 알람 모두 해제(이 기기만)”, 다른 시간대 배지, 기기 5대 초과(422) 흐름은 기존 시안 v0.1에 있고
  이 시안에서는 생략했다.
- 다음 울림 계산은 기기 현지 시각 기준 단순 계산(DST·시간대 판정 없음). 실제 계산은 shared 도메인 담당.
- 모션은 헤드리스 Chrome에서 중간 프레임으로 확인했다. 실기기(Android WebView 아님) 성능·Safari 동작은 확인하지 않았다.
