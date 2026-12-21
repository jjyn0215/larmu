# 데스크톱 넓은 배치 계획 (desktop-layout-plan)

> **대체됨(2026-12-21, ADR [0032](adr/0032-desktop-electron.md)):** 리눅스·윈도우 데스크톱은 Electron + 웹 v4로 가므로 Compose 넓은 배치 W0~W8은 하지 않는다. D12(앱이 그리는 제목 표시줄)만 0032로 이어진다.

2026-12-09. 사용자 결정 A: 리눅스 데스크톱 앱이 `shared/ui`의 휴대폰 배치(아래 탭 막대, FAB, 바텀시트, 480×800 창)를 그대로 써서
PC에서 어색하다(`docs/m10-shots/desktop-today-xvfb.png`). 아키텍처는 다시 짜지 않는다. domain·storage·client·engine·appcore와
`shared/ui`의 상태·ViewModel·컴포넌트는 그대로 공유하고, **화면 배치만** 창 폭에 따라 좁은 배치(지금 휴대폰 그대로)와 넓은
배치(사이드바, 목록+상세, 인스펙터)로 나눈다. Android 휴대폰 화면은 바뀌지 않는다.

시각 방향은 웹 v4 시안(브랜치 `web-v4-design`, `design/web-v4/README.md`) 선택 뒤에 정한다. 이 문서는 구조만 정하고 색·면·모서리
같은 시각 토큰은 "선택 시안에 따름"으로 둔다. 구조는 유력안 C 작업대(왼쪽 사이드바, 가운데 목록, 오른쪽 인스펙터, 단축키)에 맞춘다.

이 문서는 계획이다. 코드는 아직 없다.

---

## 0. 지금 상태 (조사 결과)

| 항목 | 지금 | 넓은 배치와 관련된 점 |
| --- | --- | --- |
| 셸 | `app/LarmuApp.kt` `Shell`: `LarmuNavHost`가 스택 맨 위 화면 하나를 그리고, 그 위 `Overlay(BAR)`에 `FloatingTabBar`+`Fab`, `LarmuSnackbarHost(bottomOffset = 탭 루트면 100dp)` | 탭 막대·FAB·스낵바 위치가 셸 한 곳에 모여 있다. 넓은 배치도 여기서 갈라지면 된다 |
| 내비게이션 | `nav/Navigator.kt` 스택(탭 루트 + 위로 쌓인 화면), `Route` 키 문자열로 저장·복원 | 넓은 배치는 같은 스택을 **다르게 그리는 것**으로 충분하다(스택 모델은 유지) |
| 화면별 상태 | `nav/NavHost.kt` `EntryStores`: NavEntry마다 ViewModelStore·Lifecycle·SaveableState. 맨 위만 RESUMED, 나머지 CREATED | 목록+상세를 동시에 그리려면 "보이는 항목 집합"이 RESUMED여야 한다 |
| 탭 루트 틀 | `TabRoot`: 상태 막대 아래, `Dimens.gutter`, 아래 여백 118dp(탭 막대 자리), 머리에 준비 방패와 아바타 | 넓은 배치에서 아래 여백과 아바타 위치가 달라진다 |
| 바텀시트 | `components/BottomSheet.kt` `LarmuBottomSheet`: 화면 아래 붙음, 위 모서리 32, 끌어서 닫기, 예측형 뒤로 | 시트 사용처가 많다(언어·주 시작·시간대·소리·공유·승계·초대 링크·계정·준비 상태·동의). 컴포넌트 안에서 갈라야 화면 코드를 안 건드린다 |
| 다이얼로그 | `components/Dialog.kt` `LarmuDialog`: 가운데, 최대 폭 `Dimens.dialogMaxWidth`(340dp) | 넓은 창에서도 이미 자연스럽다. 확인만 |
| 이미 있는 폭 분기 | `BigTime`(글자 맞춤), `Segmented`, `TabBar`, `DraftResultScreen`, `RingScreen`(높이 620/560dp 미만 적응), `Dialog`·`BottomSheet`의 `BoxWithConstraints` | 모두 컴포넌트 안 맞춤이다. 창 폭에 따른 배치 분류는 없다. `material3-adaptive` 같은 의존도 없다(`shared/ui`는 material3 자체를 안 쓴다) |
| 데스크톱 메인 창 | `desktopApp/.../Main.kt`: `fitWindow(area, 480, 800)`, 최소 `mainMinimum` 360×480, Esc·Alt+←·마우스 뒤로 버튼 → `DesktopBackPort.back()` | 기본 크기가 휴대폰 비율이다. 창 크기 기억 없음 |
| 울림 창 | `ring/DesktopRings.kt` `RingWindows`: 공용 `RingScreen`을 별도 always-on-top 창(최대 440×760, 크기 조절 가능)에서 | `Shell`을 거치지 않는다. 넓은 배치 영향 없음(확인만) |
| 로그인 창·종료 확인 | `SignInWindow` 420×680 고정, `QuitDialog` 360×240 | 영향 없음 |
| UI 테스트 | `shared/ui/src/desktopTest`: `LanguageSheets`(360×800dp 휴대폰 화면과 전체 길이, 100%·200%, 출시 언어 전부, 잘림·넘침·en-XA 하드코딩 검사, `LARMU_SHEETS`로 캡처), `ShellUiTest`, `TabBar*UiTest`, 화면별 UiTest | 잘림 검사를 넓은 폭에 그대로 재사용할 수 있다 |
| 문서 | `docs/m10-linux-plan.md` 301행 "휴대폰 레이아웃을 최대 폭 제한 가운데 열로, 창 기본 480x800, 최소 400x640", U8 "넓은 2단 레이아웃은 후속", D21 최소 360×480 | 이 계획이 그 "후속"이다. 301행의 최소 400×640은 실제(360×480)와 다르다(아래 "문서와 다른 점") |

---

## 1. 창 폭 분류와 판정 위치

### 1.1 분류

| 분류 | 폭(dp) | 배치 | 쓰는 곳 |
| --- | --- | --- | --- |
| `COMPACT` | < 600 | 지금 휴대폰 배치 그대로(아래 탭 막대, FAB, 바텀시트) | Android 휴대폰(가로 포함), 좁게 줄인 데스크톱 창 |
| `MEDIUM` | 600 ~ 1023 | 왼쪽 레일(아이콘+짧은 이름, 72dp) + 가운데 한 칸. 상세·편집은 오른쪽에서 겹쳐 뜨는 패널(배경 어둡게) | 1366×768 150% 데스크톱(약 911×480), 줄인 창, (선택) 태블릿 세로 |
| `EXPANDED` | ≥ 1024 | 왼쪽 사이드바(240dp) + 가운데 목록 + 오른쪽 인스펙터(360dp, 고정, 모달 아님) | 데스크톱 기본 창, 최대화, (선택) 태블릿 가로 |

- 높이 조건: 높이 < 480dp이면 `EXPANDED`도 인스펙터를 겹쳐 뜨는 패널로 쓴다(세로가 짧으면 세 칸 각각이 너무 낮다). 분류 자체는 폭만 본다.
- 글자 크기: `fontScale` ≥ 1.5(200% 시험 포함)이면 한 단계 낮춘다(`EXPANDED`→`MEDIUM`, `MEDIUM`→`COMPACT`). 웹은 브라우저 확대가
  CSS px를 늘려 자연히 낮은 분류로 가지만, Compose의 글자 배율은 dp 폭을 바꾸지 않기 때문이다.
- 경계에서 깜박임 방지: 넓어질 때는 경계 그대로, 좁아질 때는 16dp 여유(예: `EXPANDED`는 1008dp 아래로 내려가야 풀림). 창을
  끌며 줄일 때 배치가 오락가락하지 않게 한다.
- 값의 출처: `ui-contract/tokens.json`에 `layout.breakpoints`(`medium: 600`, `expanded: 1024`)와 `layout.sidebar`(240), `layout.rail`(72),
  `layout.inspector`(360), `layout.content`(본문 최대 폭 720)를 추가하고 `check-tokens.mjs`로 Compose `LarmuTokens`·웹이 같은 값을 쓰는지
  검사한다. 웹 v4 C 시안은 760/1180을 쓰므로 하나로 맞출지 결정 필요(8절 D1). 2026-12-10: 웹 v4는 B2(600/1024)로 구현을 시작했고 같은 값이
  `ui-contract/b2-tokens.json`의 `breakpoint`(`compact` 600, `expanded` 1024, `inspector-always` 1280, `short` 480)와 `size`(`side` 240, `rail` 72,
  `insp` 360, `content` 720, `overlay` 420)에 있다. W8에서 Compose도 그 파일을 읽으면 위 `layout.*`를 따로 두지 않아도 된다.

### 1.2 판정 위치

- **판정은 공통(`shared/ui` commonMain)에서 한다.** `Shell` 바깥 루트에서 `BoxWithConstraints`로 콘텐츠 영역의 폭·높이(dp)와
  `LocalDensity.fontScale`을 읽어 `LayoutClass`를 정하고 `LocalLayoutClass`로 내려준다. 창 크기 API(`LocalWindowInfo`)가 아니라
  루트 제약을 보므로 테스트(`runSkikoComposeUiTest(size=…)`)와 실제 창이 같은 길로 간다.
- 순수 함수 `layoutClassOf(widthDp, heightDp, fontScale, previous)`로 분리해 단위 테스트한다.
- **플랫폼은 "넓은 배치를 허용하는지"만 정한다.** `LarmuApp`에 인자 `layouts: LayoutPolicy = LayoutPolicy.PhoneOnly`를 추가한다.
  - `PhoneOnly`(기본값): 항상 `COMPACT`. Android는 이 값을 그대로 쓰므로 **Android 코드 경로는 바뀌지 않는다**.
  - `Adaptive`: 위 분류를 쓴다. 데스크톱(`DesktopAppContent`)이 넘긴다.
  - `Adaptive(minSmallestWidthDp = 600)`: Android 태블릿용(후속 W9). 휴대폰은 가로로 돌려도 최소 폭(sw)이 600 미만이라 `COMPACT`에 남는다.
- `LocalLayoutClass`의 기본값은 `COMPACT`다. `Shell` 밖에서 그리는 것(울림 창, 로그인 창, 미리보기, 기존 단일 화면 테스트)은 지금과 같다.
- 새 포트는 만들지 않는다. 판정 정책 하나라 `PlatformPorts`보다 `LarmuApp` 인자가 가볍다.

---

## 2. 넓은 배치의 뼈대

### 2.1 스택을 칸으로 나눠 그리기

새 내비게이션 모델은 만들지 않는다. `Navigator` 스택은 그대로 두고, 넓은 배치는 **스택을 칸(pane)에 배정해 그리는 다른 렌더러**다.
그래서 창을 줄였다 늘려도 스택·초안·스크롤 위치가 이어진다.

각 `Route`에 칸 역할을 준다(공통 함수 `Route.pane`).

| 역할 | Route | `EXPANDED` | `MEDIUM` | `COMPACT` |
| --- | --- | --- | --- | --- |
| `ROOT` | Today, Together, History | 가운데 칸 | 가운데 칸 | 지금처럼 |
| `DETAIL` | Edit, Group, Members, Conflict, Result, DraftResult | 오른쪽 인스펙터(Edit·Result·DraftResult) 또는 가운데 칸 오른쪽 상세 열(Group·Members, 4.3) | 오른쪽에서 겹쳐 뜨는 패널(최대 420dp) | 지금처럼 전체 화면 |
| `PAGE` | Settings, Devices, Data, Licenses, DeleteAccount, Invite, PcSignIn | 가운데 칸을 차지(사이드바 유지), 본문 최대 720dp | 같음 | 지금처럼 |
| `MODAL` | GroupNew | 가운데 뜨는 패널(2.3) | 같음 | 지금처럼 |

- 규칙: 스택 맨 위가 `DETAIL`이면 그 아래에서 가장 가까운 `ROOT`/`PAGE`를 가운데 칸에, 맨 위를 상세 칸에 함께 그린다. `DETAIL` 위에
  `DETAIL`이 또 쌓이면(Group → Edit) 상세 칸은 맨 위 하나만 보이고 그 아래 `DETAIL`은 가운데 칸 쪽에 남는다(4.3).
- `NavHost` 변경: `EntryStores.update(stack, top, …)`에 "보이는 항목 집합"을 받게 해 보이는 항목은 모두 RESUMED로 둔다. 기본값은
  `{top}`이라 `COMPACT`에서는 지금과 똑같다. 칸 하나를 그리는 `EntryContent(entry)`(그 항목의 ViewModelStoreOwner·LifecycleOwner·
  SaveableStateProvider 제공)를 `LarmuNavHost`에서 떼어 내 두 칸이 같은 저장소를 쓰게 한다.
- 전환 동작: `EXPANDED`의 인스펙터는 밀어 넣는 화면 전환 대신 짧은 가로 이동+페이드(모션 줄이기에서는 페이드). 예측형 뒤로 카드
  애니메이션(`BackGesture`)은 `COMPACT`에서만 쓴다.
- 상세를 닫는 방법: 인스펙터 머리의 닫기(✕), Esc, Alt+←, 마우스 뒤로 버튼. 모두 지금의 `BackPort` 처리기를 타므로 편집 중 버리기 확인도
  지금 그대로 뜬다.
- **떠나기 확인(leave guard)**: 넓은 배치에서는 뒤로가 아니라 "다른 알람 클릭"이나 "사이드바 이동"으로도 편집 칸이 바뀐다. `Navigator`에
  `LeaveGuard` 등록(편집 화면이 dirty일 때)을 추가하고, 칸을 바꾸는 탐색(`replace`·`selectTab`·사이드바 이동)이 먼저 물어보게 한다.
  확인 문구는 기존 편집 버리기 다이얼로그를 그대로 쓴다. `COMPACT`에서는 이런 탐색이 편집 중에 일어나지 않으므로 동작이 같다.

### 2.2 사이드바와 레일

- `EXPANDED` 사이드바(240dp): 위에서부터 로고, **새 알람**(주 버튼, FAB 대신), 오늘, 함께, 기록, (간격), 준비 상태(지금의 방패, 문제
  수가 있을 때만 숫자), 설정, 맨 아래 계정(아바타와 이름, 누르면 설정). 데스크톱 전용 항목(창 닫아도 울리기 상태 등)은 넣지 않는다.
- `MEDIUM` 레일(72dp): 같은 항목을 아이콘+짧은 이름(한 줄, 잘리면 안 됨)으로. 새 알람은 레일 맨 위 아이콘 버튼.
- 이름은 기존 문구를 그대로 쓴다(`tabs_today`·`tabs_together`·`tabs_history`·`fab_add`·설정 제목). 새 문구는 최소로.
- 선택 표시: 지금 탭(`navigator.currentTab`)과, 스택에 `PAGE`(Settings 등)가 있으면 설정을 선택으로. 알약 배지는 쓰지 않는다. 선택은
  면 색과 글자 굵기로, 시각 토큰은 선택 시안에 따른다.
- 설정 이동: 사이드바의 설정은 `navigator.selectTab(현재 탭)` 뒤 `push(Route.Settings)`. 좁게 줄이면 지금처럼 설정 화면이 위에 쌓인 상태다.
- 의미: 사이드바는 `selectableGroup` + 각 항목 `Role.Tab`, 레일도 같다. 지금 탭 막대의 접근성 이름을 그대로 쓴다.
- 탭 루트 머리(`TabRoot`의 `AppHead`)에서 방패와 아바타는 넓은 배치에서 빠진다(사이드바로 옮김). 제목과 날짜 줄은 남는다. 아래 118dp 여백도
  넓은 배치에서는 없다.

### 2.3 바텀시트, 다이얼로그, FAB, 스낵바

| 요소 | `COMPACT` | `MEDIUM`·`EXPANDED` |
| --- | --- | --- |
| `LarmuBottomSheet` | 지금 그대로 | **컴포넌트 안에서** 가운데 뜨는 패널로 바뀐다: 최대 폭 480dp, 네 모서리 둥글게, 높이 최대 창-96dp, 끌기 손잡이 대신 머리의 닫기(✕), Esc·바깥 클릭으로 닫기, 초점 가두기와 돌려주기 유지. `tall` 시트(시간대 목록)는 높이 640dp 고정 패널 |
| 화면 안 선택용 시트(소리, 시간대, 언어, 주 시작) | 시트 | 1단계는 위와 같은 패널. 2단계(선택)로 누른 칸 옆에 붙는 팝오버. 팝오버는 시안 선택 뒤 결정 |
| `LarmuDialog` | 지금 그대로 | 그대로(가운데, 340dp). 버튼 초점·Enter·Esc만 확인 |
| FAB | 탭 루트에 | 없음. 사이드바·레일의 새 알람, 가운데 칸 머리의 작은 새 알람 버튼(사이드바가 접힌 `MEDIUM`에서만), 단축키 |
| 스낵바 | 탭 막대 위(100dp) | 가운데 칸 아래쪽 가운데, 아래 여백 24dp, 최대 폭 480dp. 인스펙터를 가리지 않는다 |
| 키보드(IME)로 탭 막대 숨김 | 지금 그대로 | 해당 없음 |

시트 사용처(언어·주 시작·시간대·소리·공유·승계·넘기기·초대 링크·초대 열기·계정 흐름·준비 상태·동의 거절)는 화면 코드 수정 없이 패널이 된다.
시트 안 내용이 "아래에서 올라오는 것"을 전제로 쓴 문구나 배치(손잡이 설명 "아래로 끌어도 닫혀요")는 패널에서 닫기 버튼 이름으로 바꾼다
(문구 키 하나 추가 또는 기존 `a11y_close` 재사용).

### 2.4 키보드, 초점, 마우스

**단축키**(공통 `Shell` 루트의 `onPreviewKeyEvent`, 넓은 배치에서만 켬. 글자 입력 칸에 초점이 있으면 수정키 없는 키는 무시):

| 키 | 동작 |
| --- | --- |
| Ctrl+N | 새 알람 |
| Ctrl+1 / 2 / 3 | 오늘 / 함께 / 기록 |
| Ctrl+, | 설정 |
| Ctrl+S, Ctrl+Enter | 편집 칸 저장 |
| Esc, Alt+←, 마우스 뒤로 | 패널·인스펙터·시트 닫기, 그다음 뒤로(지금과 같은 `DesktopBackPort`) |
| ↑ / ↓ | 목록에서 다음·이전 알람으로 초점 이동 |
| Enter, Space | 초점 있는 알람을 인스펙터에서 열기 / 스위치 켜고 끄기 |
| Delete | 초점 있는(또는 선택된) 알람 삭제. 기존 삭제 확인과 실행 취소 스낵바 |

- 수정키 없는 한 글자 단축키(C 시안의 N·W·L)와 명령 팔레트(Ctrl+K)는 선택 사항(8절 D5). 기본 계획은 Ctrl 조합만.
- 단축키 표는 설정의 데스크톱 섹션에 짧은 목록으로 보여 준다(긴 설명 금지).
- 초점: 탭 순서는 사이드바 → 가운데 칸 → 인스펙터. 인스펙터가 열리면 초점이 첫 입력으로 가고, 닫히면 연 카드로 돌아간다(`ReturnFocusOnClose`
  재사용). 모든 클릭 가능 요소에 보이는 초점 테두리(키보드 초점일 때만)를 공통 `Modifier.focusRing()`으로 추가한다.
- 마우스: 카드·행·사이드바 항목에 호버 면(`hoverable` + 지금의 리플 지시자), 손가락 포인터(`pointerHoverIcon(PointerIcon.Hand)`, 공통 API).
  왼쪽으로 밀어 지우기(`SwipeToDelete`)는 넓은 배치에서 끄고, 호버 때 보이는 휴지통 아이콘 버튼과 Delete 키로 대신한다(삭제 규칙과 실행 취소는 같다).
  오른쪽 클릭 메뉴는 데스크톱 전용 API라 1차 범위 밖.
- 툴팁: 레일은 이름을 항상 보이므로 툴팁 의존을 만들지 않는다. 아이콘만 있는 버튼은 접근성 이름이 이미 있다.
- 스크롤: 마우스 휠은 지금 `verticalScroll`로 된다. 넓은 배치의 각 칸은 따로 스크롤한다(사이드바 고정).

---

## 3. 화면별 넓은 배치와 우선순위

우선순위: 오늘 → 편집 → 함께·그룹 → 설정·계정 → 기록. 울림 창은 확인만.

### 3.1 오늘 (1순위)

- 가운데 칸: 머리(날짜 줄, "오늘" 제목) → 준비 상태 띠(문제 있을 때만, 지금 `ReadyStrip`) → 다음 울림(`Hero`) → 알람 카드 목록. 본문 최대 720dp,
  왼쪽 정렬(사이드바 옆에 붙임). 카드 컴포넌트는 그대로 쓴다.
- 인스펙터(`EXPANDED`): 아무것도 고르지 않았을 때 다음 울림 요약과 짧은 단축키 안내(C 시안의 빈 인스펙터). 카드를 누르면 그 알람의 편집(3.2).
  새 알람도 인스펙터에서. 그룹 알람은 그룹 편집(`GroupEditorScreen`), 충돌 상태 카드는 충돌 비교(Conflict는 폭이 필요하므로 가운데 칸 `PAGE`로 취급하는 방안도 있음, W3에서 실측 후 결정).
- 선택 모드(`TodaySelectionBar`): 그대로 가운데 칸 위에 고정. 넓은 배치에서는 Ctrl+클릭으로 선택 시작, Shift+클릭 범위 선택은 후속.
- 첫 시작(`WelcomeScreen`): 사이드바 없이 가운데 카드(최대 480dp)로. 하늘 배경은 창 전체.
- 주간 격자(C 시안의 기본 보기)는 **새 기능**이라 이 계획 범위 밖. 시안 선택 뒤 별도 계획(8절 D3).

### 3.2 편집 (2순위)

- `EditorScreen`의 본문 섹션(`TimeSection`·`DaysSection`·`NameAndZone`·`KindSection`·`NextSection`·`SoundSection`·`DevicesSection`)은 이미 `internal`
  조각이다. 넓은 배치용 틀 `EditorPane`이 같은 조각을 인스펙터 폭(360dp)에 맞춰 배치한다.
  - 머리: 제목(새 알람/알람 편집), 닫기(✕), 저장. 지금 `SubBar`와 같은 동작.
  - 시각: 360dp에서는 지금의 다이얼+휠이 그대로 들어간다. 다이얼 크기는 칸 폭 기준(`BigTime`처럼 맞춤). 휠은 마우스 휠과 ↑↓ 키로 조작 가능해야 한다(지금 `Wheel` 키보드 지원 확인, 없으면 추가).
  - `MEDIUM`: 오른쪽 겹침 패널(420dp)에서 같은 틀.
- 저장 뒤: `COMPACT`의 결과 화면(`Result`, 첫 저장)은 넓은 배치에서 인스펙터 자리에 그린다. 일반 저장은 지금처럼 스낵바+실행 취소, 인스펙터는 빈 상태로.
- 버리기 확인, 삭제 확인, 시간대 시트, 소리 시트는 그대로(시트는 2.3의 패널).
- 그룹 편집(`GroupEditorScreen`)도 같은 방식. `DraftResult`(보내기 대기)도 인스펙터 자리.

### 3.3 함께·그룹 (3순위)

- 함께(`TogetherScreen`): 가운데 칸 왼쪽 열(320dp)에 그룹 목록과 "그룹 만들기"·"초대 링크 열기" 버튼, 오른쪽 열에 고른 그룹 상세(`GroupScreen` 본문).
  아무 그룹도 고르지 않았으면 첫 그룹을 고른다(그룹이 없으면 지금의 빈 상태를 넓게).
  이 경우 Group은 인스펙터가 아니라 가운데 칸 안의 상세 열이다(그룹 상세는 멤버·알람·내 설정이 있어 360dp에 좁다).
- 그룹 안 알람을 누르면 인스펙터(또는 `MEDIUM` 겹침 패널)에 그룹 편집. 스택은 `Together → Group → Edit`로 지금과 같다.
- 멤버와 역할(`MembersScreen`): 그룹 상세 열 안의 하위 페이지(뒤로 = 그룹 상세).
- 그룹 만들기(`GroupNewScreen`): 가운데 뜨는 패널(`MODAL`).
- 초대(`InviteScreen`): `PAGE`, 본문 최대 560dp 가운데.
- 로그인 안 됨: 지금처럼 계정 시작 안내 한 덩어리. 넓게 늘이지 않고 최대 560dp.

### 3.4 설정·계정 (4순위)

- 1단계(S): `PAGE`로 가운데 칸에 지금 화면 그대로, 본문 최대 720dp. 이것만으로 휴대폰 화면을 늘려 놓은 느낌은 없어진다.
- 2단계(M): 설정 안 2열. 왼쪽 열에 묶음(계정, 표시, 알람 기본값, 데스크톱, 기기, 내 데이터, 라이선스), 오른쪽에 그 묶음 내용. 지금 `SettingsScreen`의
  섹션을 묶음별 composable로 나누는 리팩터가 먼저다(`COMPACT`에서는 그 조각을 지금 순서대로 이어 붙여 같은 화면). 기기·내 데이터·라이선스·계정 삭제는
  오른쪽 열 안의 페이지가 된다.
- PC에서 로그인(`PcSignInScreen`, 카메라 스캔)은 Android 전용 진입이라 데스크톱에는 진입점이 없다. 확인만.

### 3.5 기록 (5순위)

- 가운데 칸 본문 최대 880dp, 필터 칩은 한 줄, 행은 시각·이름·결과·기기 열로 정렬(표처럼 보이되 지금 행 컴포넌트 재사용). 행을 누르면 인스펙터에 그 기록의 세부(지금 `detail()` 줄들). 인스펙터 세부는 선택 사항.

### 3.6 울림 창 (확인만)

- 울림은 `RingWindows`가 따로 띄우는 창이라 `Shell`·`LayoutClass`를 거치지 않는다(`LocalLayoutClass` 기본값 `COMPACT`). 바꿀 것 없음.
- 확인 항목: 울림 창을 1024×640까지 늘렸을 때 다이얼·버튼이 가운데에 모여 있는지(지금 `widthIn(max=330dp)`), 912×512(1366×768 150%)에서 버튼이 보이는지
  (이미 `aShortWindowKeepsTheButtonsInView`). 넓은 폭 캡처 한 장을 테스트에 추가.
- 웹 C 시안의 "앱 위 대화상자" 울림은 웹 얘기다. 데스크톱은 지금처럼 별도 always-on-top 창을 유지한다(다른 앱 위로 떠야 하므로).

---

## 4. 데스크톱 창 크기

| 항목 | 지금 | 제안 |
| --- | --- | --- |
| 메인 창 기본 | `fitWindow(area, 480, 800)` | `fitWindow(area, 1200, 780)`. 1920×1080 100%: 1200×780(`EXPANDED`), 1366×768 100%: 1200×736(`EXPANDED`), 1366×768 150%: 약 911×480(`MEDIUM`) |
| 메인 창 최소 | `mainMinimum` 360×480 | 그대로. 좁게 줄이면 휴대폰 배치가 되며, 그것도 정상 상태다 |
| 크기·위치 기억 | 없음 | `PrefsFile`에 마지막 크기·위치·최대화 저장(창 닫기·종료 때). 다음 실행 때 그 위치가 지금 작업 영역 안에 있으면 쓰고, 아니면 `fitWindow` 기본값(모니터 분리 대비) |
| 울림 창 | 최대 440×760, 크기 조절 | 그대로 |
| 로그인 창 | 420×680 고정 | 그대로 |
| 트레이에서 다시 열기 | 오늘부터 | 그대로(스택은 새로). 크기는 기억값 |

`fitWindow`·`mainMinimum`은 `desktopApp`에 있으니 이 변경은 `desktopApp`만 고친다. `DesktopBasicsTest`에 기본 크기·기억 복원 경계 시험을 추가한다.

---

## 5. 공유 유지와 분리 경계

| 무엇 | 어디 | 비고 |
| --- | --- | --- |
| `LayoutClass`, `layoutClassOf`, `LocalLayoutClass`, `LayoutPolicy` | `shared/ui` commonMain `app/larmu/ui/layout/` (새 패키지) | 순수 함수+CompositionLocal. Android·Desktop 공용 |
| 넓은 셸(`WideShell`: 사이드바/레일, 칸 배치, 인스펙터, 겹침 패널) | `shared/ui` commonMain `layout/` | `Shell`이 `LayoutClass`로 `PhoneShell`(지금 코드 그대로 옮김)과 `WideShell` 중 하나를 고른다 |
| `Route.pane` 역할표 | `shared/ui` commonMain `nav/` | 화면 추가 때 함께 정하도록 `when`을 빠짐없이(else 없음) |
| `EntryContent`, 보이는 항목 집합 | `shared/ui` commonMain `nav/NavHost.kt` | `COMPACT` 경로 동작 불변이 조건 |
| `LeaveGuard` | `shared/ui` commonMain `nav/Navigator.kt` | 편집 화면이 등록 |
| 시트→패널 전환 | `components/BottomSheet.kt` 안 | 별도 컴포넌트를 만들지 않는다(사용처 수정 0) |
| 초점 테두리, 호버 면, 포인터 | `components/` 공통 Modifier로 **승격** | Android 휴대폰에서는 키보드 초점이 없으면 보이지 않으므로 화면 변화 없음. 그래도 `COMPACT`에서는 끄는 스위치를 둬 회귀 위험을 없앤다 |
| 화면 본문 조각(편집 섹션, 그룹 상세 섹션, 설정 묶음) | 각 화면 파일 | 필요한 것만 `internal` 조각으로 나눈다. `COMPACT` 화면은 같은 조각을 같은 순서로 쓴다 |
| 넓은 배치 전용 틀(`EditorPane`, `GroupSplit`, `SettingsSplit`, 인스펙터 빈 상태) | 각 화면 패키지의 `*Wide.kt` | 상태·ViewModel은 같은 것을 쓴다. 새 ViewModel 금지 |
| 단축키 표 | `shared/ui` commonMain(동작), 데스크톱 섹션 문구 | 키 이벤트는 공통 API. `android.*` import 없음 |
| 창 크기·기억, 마우스 뒤로 버튼 | `desktopApp` | 지금 위치 유지 |
| 시각 토큰(면 색, 선, 모서리, 사이드바 배경) | `ui-contract/tokens.json` → `LarmuTokens` | 시안 선택 뒤. 그전에는 지금 하늘·유리 토큰으로 구조만 |

모듈 경계: 전부 `shared/ui` 안과 `desktopApp` 안이다. `:shared`·`engine`·`appcore`·서버는 건드리지 않는다. 새 외부 의존은 넣지 않는다(`material3-adaptive`
없이 자체 구현, 판정 함수와 칸 배치는 수십 줄 규모). `checkDesktopBoundary`·`checkAppcoreBoundary`·`BoundaryTest`는 그대로 통과해야 한다.

문구: 새 키는 `ui-contract/i18n/strings.json`에만 추가한다(ko/en). 예상 키: 인스펙터 빈 상태 한 줄, 패널 닫기(재사용 가능하면 0), 단축키 목록 제목과 항목 몇 개.
번역은 `l10n/<id>.json` 언어별 작업(키 단위 en 폴백). 문구 규칙: 짧은 제목형, 긴 설명문 금지, 가운데 점(U+00B7)·알약 배지 금지. 단축키 표기는 `Ctrl+N`처럼
더하기로 잇는다.

접근성: 키보드만으로 모든 칸 이동·편집·저장·닫기가 가능해야 한다(2.4). 200% 글자에서 한 단계 낮은 배치(1.1)와 잘림 0(6절). 대비는 시각 토큰
선택 뒤 `contrast` 계산으로 확인.

---

## 6. 테스트 전략

### 6.1 Android 회귀 0 보장

1. **구조로 막기**: Android는 `LarmuApp(layouts = PhoneOnly)` 기본값을 그대로 쓴다. `LayoutClass`가 항상 `COMPACT`이므로 `PhoneShell` 경로만 탄다. W9(태블릿) 전에는
   `androidApp` 코드를 바꾸지 않는다.
2. **`COMPACT` 경로 불변 확인**: `Shell`을 `PhoneShell`로 옮기는 W0·W1에서 기존 `ShellUiTest`·`TabBar*UiTest`·`NavHostUiTest`·`ScreenMotionUiTest`·`BackGestureUiTest`가
   수정 없이 통과해야 한다(테스트 수정이 필요하면 그 자체가 회귀 신호).
3. **화면 비교**: `LanguageSheets`를 `LARMU_SHEETS`로 병합 전(master)과 병합 후 각각 찍어(ko·en, 100%·200%, 휴대폰 화면) 픽셀 차이 0을 확인한다. 비교 스크립트는
   테스트 쪽 작은 도구로 추가(`compare` 결과를 보고서에 숫자로).
4. 바텀시트·NavHost를 고치는 단계(W2·W3)는 병합 전에 redroid에서 휴대폰 화면 스모크(오늘, 편집 열고 닫기, 시트 열고 끌어 닫기, 예측형 뒤로)를 한다. 결과는 로컬
   결과와 나눠 적는다.
5. 매 단계 `./gradlew :shared:testAndroidHostTest :androidApp:assembleDebug`.

### 6.2 넓은 배치 테스트 (`shared/ui` desktopTest)

- 단위: `layoutClassOf` 경계(599/600/1023/1024, 히스테리시스, fontScale 1.5, 높이 479/480).
- 셸(`WideShellUiTest`): 1280×800dp에서 사이드바가 있고 탭 막대·FAB가 없음, Ctrl+N으로 인스펙터에 새 알람, 카드 클릭 → 인스펙터 편집, Esc로 닫힘,
  편집 중 다른 카드 클릭 → 버리기 확인, 912×512(`MEDIUM`)에서 겹침 패널, **창 폭을 1280 → 360 → 1280으로 바꿔도 스택과 편집 초안이 남음**, 사이드바 이동 뒤 뒤로.
- 시트: `MEDIUM`·`EXPANDED`에서 각 시트가 패널로 뜨고 Esc·바깥 클릭으로 닫히며 초점이 돌아옴.
- 키보드: Tab 순서, ↑↓ 목록 이동, Delete → 확인, Ctrl+S 저장.
- 잘림·넘침: `LanguageSheets`의 판정 함수(`problems`)를 공용 도우미로 떼어 `WideSheets`(새 테스트 클래스)에서 재사용. 화면: 오늘(빈/채움), 편집 인스펙터, 함께+그룹 상세,
  설정, 기록, 시트 패널 하나, 첫 시작. 크기: 1280×800, 912×512. 글자: 100%, 200%. 언어: 출시 언어 전부(시간 제한 때문에 en-XA는 `LARMU_SHEET_LANGS`로만).
  `LARMU_SHEETS`일 때 `<lang>/<screen>-wide-<w>-<100|200>.png`로 캡처.
- 울림: `RingScreenUiTest`에 1024×640 캡처 한 장과 버튼이 보이는지.
- 실행 시간: `desktopTest` 시간 제한(`hangGuard`, 클래스 15분) 안에 들어오게 화면 수를 조절. 대기열은 `larmu-heavy`.

### 6.3 데스크톱 앱과 실기

- `desktopApp` 테스트: 기본 창 크기(작업 영역별), 기억 크기 복원과 화면 밖 위치 무시, `DesktopAppContent`가 `Adaptive`를 넘기는지.
- Xvfb 실행 캡처(1280×800, 912×512, 480×800)를 `docs/m10-shots/`에 추가하고, 실제 리눅스 데스크톱 확인은 `docs/m10-linux-verification.md`에 LXC 결과와 나눠 적는다.

검증 명령(단계마다): `./gradlew :shared:ui:desktopTest :desktopApp:test :desktopApp:checkDesktopBoundary -PenableAndroid=false -PenableDesktop=true`,
`./gradlew :shared:testAndroidHostTest :androidApp:assembleDebug`, 문구를 바꾸면 `node ui-contract/scripts/strings.mjs --check && node ui-contract/scripts/check-tokens.mjs && pnpm -C web test:gen`.

---

## 7. 작업 분해 (각 단계 독립 병합)

| 단계 | 내용 | 규모 | 병합 뒤 보이는 변화 | 선행 |
| --- | --- | --- | --- | --- |
| **W0** 판정 기반 | `LayoutClass`·`layoutClassOf`·`LocalLayoutClass`·`LayoutPolicy`, `LarmuApp(layouts)` 인자, `Shell` → `PhoneShell` 이동(동작 불변), 토큰 `layout.*` 추가, `LanguageSheets` 판정 도우미 분리, 화면 비교 도구 | S | 없음(데스크톱도 아직 `PhoneOnly`) | — |
| **W1** 넓은 셸 1차 | `WideShell`: 사이드바/레일, 새 알람 버튼, 탭 루트 머리 정리, 모든 화면을 가운데 칸 하나에(본문 최대 720dp), 스낵바 위치. 데스크톱 `Adaptive` + 기본 창 1200×780 | M | 데스크톱이 PC 앱처럼 보인다(탭 막대·FAB·휴대폰 창 사라짐). 편집은 아직 가운데 칸 전체 | W0 |
| **W2** 시트·다이얼로그 | `LarmuBottomSheet` 패널 전환, 닫기 버튼, Esc, 초점, 시트 패널 잘림 검사 | S~M | 시트가 화면 아래에서 올라오지 않는다 | W0 (W1과 순서 무관) |
| **W3** 목록+인스펙터(오늘·편집) | `Route.pane`, `EntryContent`, 보이는 항목 RESUMED, `LeaveGuard`, `EditorPane`·그룹 편집·결과 화면 인스펙터 배치, `MEDIUM` 겹침 패널, 인스펙터 빈 상태, 단축키(Ctrl+N·S·1~3·Delete·↑↓), 초점 테두리·호버·포인터, 밀어 지우기 대체 | L | 오늘에서 고르면 오른쪽에서 바로 편집 | W1 |
| **W4** 함께·그룹 | 그룹 목록+상세 열, 멤버 하위 페이지, 그룹 만들기 패널, 초대 페이지 폭 | M | 그룹 관리가 2열 | W3 |
| **W5** 설정 | 1단계(최대 폭)는 W1에 포함. 2단계: 설정 묶음 리팩터와 2열, 기기·내 데이터·라이선스·계정 삭제를 오른쪽 열 페이지로, 단축키 목록 | M | 설정이 PC식 2열 | W1 |
| **W6** 기록·첫 시작 | 기록 행 정렬과(선택) 인스펙터 세부, 첫 시작 가운데 카드 | S | | W1 (세부는 W3) |
| **W7** 창 기억 | `PrefsFile`에 크기·위치·최대화, 복원 경계 | S | 다시 열면 같은 크기 | W1 |
| **W8** 시각 적용 | 웹 v4 B2 토큰(`ui-contract/b2-tokens.json`, 대비 검사 `ui-contract/scripts/check-b2-tokens.mjs`)을 넓은 배치에(그리고 결정에 따라 좁은 배치에도), 대비 실측. 1024~1279 인스펙터 규칙(웹 v4 U12: 편집할 때만 세 칸)을 데스크톱에도 쓸지 여기서 정한다. 주간 격자·명령 팔레트는 결정되면 별도 계획 | M~L | 웹과 같은 인상 | 시안 선택, W3 |
| **W9** Android 태블릿(선택) | `MainActivity`에서 `Adaptive(minSmallestWidthDp=600)`, 태블릿·폴더블 에뮬레이터 확인, 예측형 뒤로와 인스펙터 동작 | M | 태블릿만 넓은 배치. 휴대폰 불변 | W3, 결정 D2 |

- 각 단계는 앞 단계 없이도 화면이 깨지지 않는다(W1만 병합해도 모든 화면이 가운데 칸에서 동작, W2는 W1 없이도 데스크톱 480 폭 창에서는 `COMPACT`라 불변).
- 기간 감각(1인, 순차 빌드 기준): W0 0.5일, W1 2일, W2 1일, W3 4~5일, W4 2일, W5 2일, W6 1일, W7 0.5일, W8은 시안 범위에 따라.
- 데스크톱 패키지 버전: W1·W2 묶음을 desktop 0.2.0 후보로, W3 이후를 0.2.x로. 리눅스 저장소 반영은 사용자 확인 뒤.

---

## 8. 결정 필요 항목

| ID | 질문 | 선택지 | 제안 |
| --- | --- | --- | --- |
| D1 | 폭 경계를 웹과 하나로 맞출까 | (a) Compose 600/1024를 토큰으로 두고 웹 v4 구현도 따름 (b) 웹 C 시안의 760/1180을 양쪽에 (c) 따로 | (a). 1366×768 150%(911폭)에서 데스크톱이 레일 배치가 되고, 웹은 C 구현 때 맞추면 된다. 2026-12-10: 웹 v4(B2)가 600/1024로 구현 중이라 (a)와 이미 같다(`ui-contract/b2-tokens.json` `breakpoint`) |
| D2 | Android 태블릿·가로 화면 | (a) 휴대폰은 가로도 불변, sw ≥ 600(태블릿·펼친 폴더블)만 넓은 배치(W9) (b) Android는 전부 불변 (c) 가로 휴대폰도 레일 | (a), 단 W9는 데스크톱 단계가 끝나고 에뮬레이터 확인 뒤 |
| D3 | 오늘의 넓은 배치 기본 보기 | (a) 목록(지금 카드) (b) C 시안처럼 주간 격자 기본 | (a). 주간 격자는 새 기능이라 시안 선택 뒤 별도 계획 |
| D4 | 편집 위치 | (a) `EXPANDED`는 고정 인스펙터(모달 아님), `MEDIUM`은 겹침 패널 (b) 항상 겹침 패널 (c) 가운데 칸 전체 | (a). C 시안과 같다 |
| D5 | 단축키 범위 | (a) Ctrl 조합만(2.4 표) (b) + 한 글자 단축키 (c) + 명령 팔레트(Ctrl+K) | (a) 먼저, 팔레트는 W8에서 웹과 함께 |
| D6 | 시각 방향 | (a) 넓은 배치도 지금 하늘·유리 토큰, 구조만 C (b) 넓은 배치만 선택 시안의 시각 (c) 앱 전체를 선택 시안으로 | (a)로 W1~W7, W8에서 시안 선택 결과로 재결정. (b)는 창 폭을 바꿀 때 시각이 바뀌어 어색하다. 2026-12-10: 시안은 B2로 정해졌고(사용자 결정 2026-12-09) 토큰 원본은 `ui-contract/b2-tokens.json`이다 |
| D7 | 데스크톱 기본 창 크기 | 1200×780 / 1280×800 / 최대화로 시작 | 1200×780(작업 영역에 맞춤)+마지막 크기 기억 |
| D8 | 설정 진입 | (a) 사이드바 항목 (b) 아래쪽 계정 메뉴만 | (a)+계정 줄을 눌러도 설정 |
| D9 | 마우스 삭제 | (a) 호버 휴지통+Delete 키 (b) + 오른쪽 클릭 메뉴(데스크톱 전용 API, `desktopApp` 포트 필요) | (a) |
| D10 | 그룹 상세 위치 | (a) 가운데 칸 안 목록+상세 2열, 알람 편집만 인스펙터 (b) 그룹 상세도 인스펙터 | (a). 360dp에 멤버·알람·설정이 다 들어가지 않는다 |
| D11 | 문서 개정 | PRD 4절에 "넓은 창 배치(사이드바·목록+상세·인스펙터)"와 경계 한 줄, `m10-linux-plan.md` U8·D21·301행 갱신 | 사용자 승인 뒤 W1과 함께 |

사용자 결정(2026-12-21): D1~D11 모두 제안값. D1은 웹 v4와 같은 600/1024, D6은 W1~W7을 지금 하늘·유리 토큰으로 하고 W8에서 B2(`ui-contract/b2-tokens.json`)를 입힌다(Android B2 적용 결정과 함께). D11 PRD 4절 개정은 W1과 함께.
사용자 결정(2026-12-21, D12): 창 제목 표시줄은 앱이 직접 그린다(하늘·유리, 넓은 배치에서는 사이드바와 이어짐). W1에서 JBR 사용자 지정 제목 표시줄을 리눅스(GNOME Wayland·X11, KDE)에서 먼저 시험하고, 안 되면 테두리 없는 창에 끌기·크기 조절·가장자리 붙이기·더블클릭 최대화를 직접 맞춘다. 설정에 "시스템 제목 표시줄 사용"을 둔다(Chrome 방식).

---

## 9. 문서와 다른 점

- `docs/m10-linux-plan.md` 301행은 "창 기본 480x800, 최소 400x640"이지만 실제 코드는 최소 360×480(D21 리뷰 반영)이다. 이 계획은 기본을 1200×780으로 바꾸고 최소 360×480은 유지한다.
- 같은 행의 "휴대폰 레이아웃을 최대 폭 제한 가운데 열로"는 구현되지 않았다(창이 480 폭이라 필요 없었음). W1의 본문 최대 720dp가 그 자리를 대신한다.
- PRD 4절은 "탭은 오늘/함께/기록, 설정은 상단 프로필"이다. 넓은 배치에서는 같은 탭을 사이드바 항목으로, 설정을 사이드바 아래로 옮긴다(정보 구조는 같고 위치만 다름). D11로 개정 여부 결정.
