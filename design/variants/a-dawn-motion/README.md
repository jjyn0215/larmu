# Let’s alarm — 대안 시안 A 모션판 “Dawn motion”

원본: [시안 A “Dawn gradient”](../a-dawn/README.md). 기준: [PRD-SRS 개정5](../../../docs/PRD-SRS.md) 4절(UX, 접근성 “모션 축소”).
원본의 **기능·정책·화면 구성은 그대로** 두고 시각 언어와 모션만 강화했다. 방향은 TIDE·Bevel 모티브의 **“시간이 흐르는 하늘”**:
하늘은 시계 방향으로 흐르고, 24시간 링은 그려지며, 울릴 때는 해가 떠오르고, 해제하면 아침 빛이 번진다.
바닐라 HTML/CSS/JS, 빌드 없음, 외부 라이브러리·CDN·폰트·네트워크 요청 0. 모션은 CSS transition/animation, Web Animations API(WAAPI),
View Transitions API만 쓴다(미지원 브라우저는 WAAPI 대체 경로).

## 여는 법

- `design/variants/a-dawn-motion/index.html`을 브라우저로 직접 연다(file:// 동작 확인). View Transitions 모션은 Chrome/Edge 111+·Safari 18+에서 보이고,
  그 밖에는 같은 화면이 WAAPI 대체 모션으로 바뀐다.
- 상단 바: 원본과 같고 두 가지가 추가됐다 — **모션 줄이기**(체크), **재생 속도**(1× · ½× · ¼×, 검토용으로 모든 모션을 느리게).
- 해시: 원본 키(`screen`, `sky`, `at`, `reset`, `lock`, `multi`, `offline`, `shot`)에 더해 `rm=1`(모션 줄이기), `spd=0.25`(재생 속도).
  예: `index.html#reset=demo&at=07:20&spd=0.25&screen=ring`
- 상태는 메모리 + localStorage(`letsalarm-variant-a-dawn-motion-v1`, 원본과 다른 키).
- 오른쪽 디자인 노트에 화면별 **모션** 상자를 추가했다.

## 파일

```
design/variants/a-dawn-motion/
  index.html        진입점(css/motion.css, js/motion.js 추가)
  css/dawn.css      원본 토큰·컴포넌트(+ 선택 표시 요소, 울림 링 HTML 층, --stars 등록)
  css/motion.css    모션 전용: View Transitions 규칙, 눌림, 빛 번짐 층, 모션 줄이기
  js/core.js        원본과 같음(저장 키만 다름)
  js/motion.js      모션 엔진: 스프링→linear(), 하늘 경로 보간, VT 래퍼, 시트, 선택 표시 차이, FLIP, 다이얼 관성, 울림 등장·결과
  js/mobile.js      원본 화면 + 모션 표식(data-vt-*, data-seg, 탭 indicator), 다이얼 관성·보간, 울림 궤도 층
  js/web.js         원본과 같음
  js/main.js        렌더 루프(View Transitions로 감쌈, 그리기 전후 차이 애니메이션), 뷰어 토글
  screenshots/      헤드리스 Chrome 6장(중간 프레임 3장 포함) + motion/ 전환 녹화 3개
```

폰트는 원본과 같이 `design/assets/fonts/PretendardVariable.woff2`를 상대 경로 `../../../assets/fonts/`로 읽는다(복사 후에도 같은 깊이라 그대로 동작, 로드 확인).

## 원본 대비 변경점

**같은 것**: 정보구조(3탭)·화면·시트·문구·정책(범위 분리, 동의 기본 꺼짐, ‘이 기기만 해제’, 잠금화면 일반 이름, 웹 배너·해제/스누즈 없음 등)·
색 토큰과 정지 상태의 대비 값(원본 README 표 그대로 유효)·터치 크기·접근 이름·포커스 관리.

**모션(8가지)**

| # | 모션 | 원본 | 모션판 |
|---|---|---|---|
| 1 | 하늘 시간 흐름 | `@property` 색 transition 1.2초, 출발→도착 직선 보간 | WAAPI로 **시계 방향 경로**(밤→새벽→아침→황혼)를 따라 보간. 03시→12시면 새벽을 지나 아침이 됨. 별(`--stars`)도 함께 |
| 2 | 화면 전환 | 모든 화면 0.38초 위로 페이드 | push/pop(깊이 방향)·탭(탭 순서 방향): 이전 화면 퇴장은 View Transitions, 새 화면 등장은 WAAPI. **공유 요소**(그룹 구슬, 카드 시각 ↔ 편집 다이얼 시각, FAB(+) → 새 알람 다이얼) |
| 3 | 24시간 링 | 정지 | 호가 지금 → 다음 울림으로 **그려짐**, 목표점이 떠오름, 편집 다이얼 **손잡이 관성 + 5분 스냅**, 키보드·▲▼는 짧은 길로 회전 |
| 4 | 울림 등장 | 링 호흡만 | **해가 떠오름**(하늘 아래 빛 상승) + **궤도 점이 한 바퀴 돌며 링을 그리고** 자동 종료 진행 위치에 멈춤 → 시·분·이름·버튼이 차례로 |
| 5 | 해제·스누즈 결과 | 즉시 화면 교체 | 해제(불투명 크림): 버튼에서 **아침 빛이 번지고 하늘이 아침 쪽으로 밝아졌다가** 현재 하늘로. 스누즈(유리): **하늘이 잠깐 어두워지고 울림 화면이 가라앉음** |
| 6 | 시트 | 0.36초 위로 페이드, 닫힐 때 즉시 사라짐 | 스프링 등장, 아래로 닫힘, **시트 → 시트는 같은 유리판이 높이만 바꿈**(TIDE 설정 시트) |
| 7 | 선택 표시·눌림 | 배경색 즉시 교체 | 탭 바 indicator가 늘어나며 미끄러짐, 세그먼트 thumb 이동, 스위치 노브 스프링, FAB 회전 등장·퇴장, 유리 버튼 눌림(안쪽이 밝아짐) |
| 8 | 목록 추가·삭제·재정렬 | 즉시 | FLIP: 끈 알람이 아래로 **이동해 가는 것이 보이고**, 새 알람은 피어나며 테두리가 한 번 빛남, 삭제하면 아래 카드가 올라와 틈을 메움 |

**코드 차이(기능 아님)**
- `dawn.css`: `.skyhost` 색 transition 제거(→ JS 보간), `--stars` 등록, 탭·세그먼트 선택 배경을 별도 요소(`.tab-ind`, `.seg-thumb`)로,
  울림 링의 호흡·궤도 점을 SVG에서 HTML 층으로(합성 전용 transform), `.scr.enter`·`.sheet.enter` 제거, 전역 “모든 애니메이션 끄기” 규칙을 motion.css 규칙으로 교체.
- `mobile.js`: 세그먼트·탭 바 선택 표시 요소, 공유 전환 표식(`data-vt-orb/time/dial`), 편집 다이얼 관성·보간·하늘 방향, 울림 결과 시작점 표식.
- `main.js`: 화면이 바뀌는 렌더를 `document.startViewTransition`으로 감쌈(대기 중이면 중복 렌더를 합침), 그리기 전 상태 스냅숏 → 그린 뒤 차이만큼 애니메이션,
  닫히는 시트 전용 층(`.layer-out`), 결과 연출 층(`.fx`), **같은 토스트는 노드를 유지**(원본은 렌더마다 토스트 등장 애니메이션이 반복됨).
- 원본의 `prefers-reduced-motion`은 모든 애니메이션·전환을 껐다. 모션판은 **이동·튐·반복만 끄고 짧은 페이드는 남긴다**(아래 표).

## 모션 스펙

스프링은 `response`(초)·감쇠비로 정의하고 감쇠 진동 해석해 `1 − e^(−ζω₀t)(cos ω_d t + (ζω₀/ω_d) sin ω_d t)`(ω₀ = 2π/response)를
1/240초 간격으로 계산해 목표 ±0.2% 안에 머무는 시각을 길이로, 60점/초로 표본화한 **CSS `linear()` 이징**으로 바꿔 WAAPI·CSS 변수(`--ease-*`, `--dur-*`)에 넣는다
(`linear()` 미지원이면 cubic-bezier 근사). 새벽 하늘의 차분함에 맞춰 공간 이동은 감쇠비 0.78 이상(넘침 2% 이하), 작은 손맛(노브·목표점·눌림 복귀)만 더 탄력 있게 했다.
시간은 1× 기준이며 뷰어 ‘재생 속도’가 모두에 곱해진다(울림 10분 진행 점은 실제 시간이라 제외).

| 대상 | 트리거 | 시간 | 이징·스프링 값 | 근거·의도 |
|---|---|---|---|---|
| **하늘** 4정지점·글로·별·잉크(`--s1~4`, `--glow`, `--stars`, `--ink…--line`) | 하늘 단계가 바뀔 때: 편집 다이얼·화면 전환·뷰어 하늘 선택 | 1단계 1100ms, 단계 하나 늘 때마다 +450ms(최대 2000ms) | `cubic-bezier(.45,.05,.25,1)`, 경로 단계를 등간격 키프레임으로. 다이얼은 돌린 방향, 그 밖은 짧은 쪽(동률이면 시계 방향) | TIDE 하늘 + “시간이 흐른다”. 정지 상태는 대비 계산한 4단계 토큰 그대로이고 중간색은 전환 중에만 |
| 화면 push | 오늘→편집, 함께→그룹·초대, 초대→가입 | 나감 170ms(전환) · 들어옴 621ms(70ms 지연, 실제 DOM) | 나감 `cubic-bezier(.4,0,1,1)` Y −14px + 페이드 / 들어옴 spring(0.46, 1.0) Y +28px→0 | 원본의 ‘위로 떠오름’을 깊이 방향으로. 튕김 없음 |
| 화면 pop | 뒤로·저장·삭제 | 나감 190ms · 들어옴 621ms(60ms 지연) | Y +22px 페이드 / spring(0.46, 1.0) Y −12px→0 | push의 반대 방향 |
| 탭 전환 | 탭 바 | 나감 150ms · 들어옴 621ms(60ms 지연) | X ∓18px / ±24px→0(탭 순서 방향) | 탭 위치와 같은 방향의 공간감 |
| **공유 요소** | 그룹 카드 구슬 ↔ 상세 구슬, 초대 카드 → 초대 → 가입 후 구슬, 카드 시각 ↔ 편집 다이얼 시각, FAB(+) ↔ 새 알람 다이얼 | 392ms | spring(0.42, 0.9) 넘침 0.2%. FAB→다이얼은 이전 그림 200ms 페이드, 새 그림 320ms(80ms 지연) | Bevel 홈의 작은 링 → 상세의 큰 링(Mobbin 흐름). 같은 물체가 화면 사이를 잇는다. 원이 링으로 피어남 |
| 탭 바(사라짐·나타남) | 탭 화면 ↔ 하위 화면 | 200ms / 621ms(120ms 지연) | 아래로 28px 빠짐 / spring(0.46, 1.0)으로 올라옴(실제 DOM) | 하위 화면에서 떠 있는 바를 치움 |
| **24시간 링 호** | 오늘·첫 시작·편집 화면 진입 | 950ms(140ms 지연) | `cubic-bezier(.33,0,.15,1)`, `stroke-dashoffset` 1→0(`pathLength=1`) | 지금 → 다음 울림 구간이 시간처럼 흘러 그려짐 |
| 목표점·손잡이 | 호 그리기 끝 무렵 | 567ms(860ms 지연) | spring(0.36, 0.64) 넘침 7.3%, scale 0→1 | 도착점 강조 |
| **다이얼 손잡이 관성** | 끌다 놓을 때 최근 100ms 속도 > 0.12분/ms(약 30°/s) | 속도에 따라(시정수 120–700ms) | 지수 감속 x(t) = from + Δ(1 − e^(−t/τ)), τ = Δ/v → 시작 속도 = 손가락 속도. 투사 거리 v × 325ms(±4시간 제한) → 5분 눈금에 스냅 | 큰 시각 변경을 한 번 튕겨서. 다시 누르면 즉시 멈춤 |
| 키보드·▲▼ 시각 변경 | 화살표·PgUp/PgDn·스텝퍼 | 300ms | ease-out(1−(1−p)³), 짧은 길(±12시간) | 손잡이가 순간이동하지 않게(글자는 즉시) |
| **울림: 링 그리기 + 궤도 점 한 바퀴** | 울림 화면 진입 | 1250ms(150ms 지연) | `cubic-bezier(.3,.1,.1,1)` — 트랙 dashoffset과 궤도 점 회전(−360°→0)이 같은 곡선이라 점이 그리는 끝을 따라감 | TIDE 링 + 궤도 점. 해(점)가 하루를 그리고 **10분 자동 종료 진행 위치**에 멈춤 |
| 울림: 해 뜸(하늘 아래 빛) | 울림 진입 | 1700ms | `cubic-bezier(.16,1,.3,1)`, `.sky::after` Y 18%→0 + 투명→불투명 | 지평선 아래에서 빛이 올라옴 |
| 울림: 이전 화면 · 시·분·이름·버튼 | 울림 진입 | 이전 화면 240ms(scale .94 + 페이드) · 새 화면 220ms 페이드 · 각 요소 637ms, 지연 시 180 · 분 260 · 이름 320 · 버튼 280+60ms | spring(0.5, 0.86) Y 22px(숫자)·12px·26px → 0 | 시·분 세로 쌓기를 차례로. 버튼은 0.9초 안에 모두 보임 |
| 울림: 링 호흡 | 진입 1.4초 뒤부터 | 3.2s 반복 | 원본과 같음(scale 1→1.18, 불투명도 .29→0) | 반복은 휴대폰이 화면에 보이고 탭이 보일 때만 |
| **해제: 빛 번짐** | 해제·이 기기만 해제·모두 해제·시험 해제 | 1100ms | 크기 `cubic-bezier(.2,.7,.2,1)` 0.06→1, 밝기 0 → .92(26%) → .82(44%) → 0 linear. 원 지름 = 누른 점에서 가장 먼 모서리 ×2 | 불투명 크림 버튼에서 아침 빛이 번져 화면 교체 순간을 덮음 |
| 해제: 하늘 | 같은 때 | 1800ms | 34% 지점에서 아침 쪽으로 78%까지 밝아졌다 목적 화면 하늘로. 글자색은 처음부터 목적 테마로 | “아침이 왔다” |
| 해제: 울림 화면 | 같은 때 | 340ms, 새 화면 380ms(260ms 지연) | scale 1→1.05 + 페이드(빛에 씻김) | |
| **스누즈: 하늘·빛** | 스누즈 | 1500ms | 30% 지점에서 깊은 밤 쪽으로 50% 어두워졌다 복귀, 하늘 아래 빛 Y +24% 가라앉음 | 유리 버튼 = 잠깐 다시 눕기 |
| 스누즈: 울림 화면 | 같은 때 | 420ms, 새 화면 380ms(260ms 지연) | `cubic-bezier(.45,0,.75,.5)` Y +64px · scale .98, 55%에서 불투명도 .2 | 가라앉음 |
| **시트 등장** | 시트 열기 | 671ms · 딤 260ms | spring(0.52, 0.82) 넘침 1.1%, Y 100%+16px → 0 | 떠 있는 유리 시트가 가볍게 안착 |
| 시트 닫힘 | 닫기·딤 누름·Esc | 280ms · 딤 260ms | `cubic-bezier(.4,0,1,1)` 아래로 | 원본은 즉시 사라짐 |
| 시트 → 시트 | 16+ → Google → 이전 등 | 392ms · 내용 220ms(60ms+18ms씩) · 이전 시트 180ms | spring(0.42, 0.9): 높이 차만큼 아래에서 올라와 위 가장자리가 이어짐 | TIDE 설정 시트(같은 유리판에서 내용만 바뀜) |
| **탭 바 indicator** | 탭 전환 | 508ms + 늘어남 440ms | spring(0.4, 0.78) 넘침 2%, 35% 지점 scale 1.14 × 0.9 | 떠 있는 유리 알약 안에서 물방울처럼 |
| 탭 바 폭 · FAB | 오늘 ↔ 다른 탭 | 621ms · FAB 퇴장 160ms(전환) · 등장 567ms(140ms 지연, 실제 DOM) | spring(0.46, 1.0) `flex-basis` / FAB scale .4 + 회전 ±90° → spring(0.36, 0.64) | FAB 자리를 탭 바가 부드럽게 채움 |
| 세그먼트 thumb | 필터·소리·스누즈 간격·종류·범위 | 433ms | spring(0.34, 0.86) | |
| 스위치 노브 | 켜기·참여·동의·기기 받기(앱·웹) | 458ms + 늘어남 300ms · 색 200–240ms | spring(0.3, 0.68) 넘침 5.4%, 지나가며 1.22 × 0.9 | 토글의 손맛 |
| 유리 버튼 눌림 | 누르는 동안 / 뗄 때 | 90ms / 442ms | ease-out scale .96(울림 버튼 .975, FAB .92, 카드 .985) + 유리 안쪽 8% 밝아짐 / spring(0.28, 0.6) 복귀 | 유리가 빛을 머금음 |
| **목록 FLIP** | 켜기/끄기 재정렬, 필터, 저장(추가), 삭제 | 이동 392ms · 새 카드 637ms(140ms + 40ms씩) · 강조 2s | 이전 위치 차만큼 translateY → 0 spring(0.42, 0.9) / scale .94 + 페이드 spring(0.5, 0.86) / 테두리 1회 빛남 | 끈 알람이 어디로 갔는지 눈으로 따라감 |

### 모션 줄이기

`prefers-reduced-motion: reduce` 또는 뷰어 ‘모션 줄이기’(→ `html[data-reduce='1']`)면 **이동·튐·반복을 끄고 짧은 페이드만** 쓴다.

| 대상 | 줄이면 |
|---|---|
| 하늘 | 경로 없이 200ms 직접 보간 |
| 화면 전환·공유 요소 | View Transitions를 쓰지 않고 새 화면 160ms 페이드 |
| 링 그리기·목표점·다이얼 관성·보간 | 없음(즉시) |
| 울림 등장 | 200ms 페이드. 호흡 없음. 궤도 점(자동 종료 진행 정보)은 10초 단위 계단으로만 갱신 |
| 해제·스누즈 | 빛 번짐·가라앉음·하늘 경유 없음, 하늘만 200ms |
| 시트 | 등장 160ms 페이드, 닫힘 140ms 페이드 |
| 선택 표시·스위치·눌림 | 이동·크기 변화 없음, 색만 120ms |
| 목록 | 이동·등장·강조 없음 |
| 토스트·웹 서랍 | 160ms 페이드 |

## 구현 방식

- **View Transitions**: 화면이 바뀌는 렌더만 `document.startViewTransition`으로 감싸고, 전환 종류는 `html[data-vt=push|pop|tab|ring-in|ring-out]`과
  `--vt-dir`·`data-vt-fx`로 CSS에 넘긴다. 루트(뷰어·하늘)와 새 화면 그림은 애니메이션 없이 실시간으로 보여 주므로 하늘 보간·새 화면 등장(WAAPI)은 실제 DOM에서 돈다.
  **전환이 도는 동안 Chrome은 입력을 막는다**(`pointer-events: none`을 모든 전환 의사 요소에 줘도 막힘, 확인함). 그래서 전환에는 이전 화면이 빠지는 짧은 애니메이션
  (150–240ms, 울림 결과 340–420ms)과 공유 요소(392ms)만 두고, 새 화면 등장은 실제 DOM에서 WAAPI로 한다. 처음에 새 화면 스프링까지 전환 안에 넣었을 때는
  탭 전환마다 약 0.7초 동안 탭이 먹히지 않았다. 측정(헤드리스, 캡처 프레임 포함, 3회 중앙값): 탭 239ms, 울림 등장 347ms, 해제 448ms, 카드 → 편집(공유 요소) 498ms
  (다른 브라우저가 함께 돌던 단발 측정에서 공유 요소 645ms 1회).
  화면 내용 그림은 `::view-transition-image-pair(screen)`에 `overflow:hidden`·모서리 40px를 줘 휴대폰 밖으로 새지 않게 했다.
  **`view-transition-name`은 전환 중(`html[data-vt]`)에만 붙인다** — 이름이 붙은 요소는 backdrop root가 되어 유리 블러가 하늘을 못 보게 되기 때문.
  공유 요소 이름은 화면 안에 보일 때만 양쪽에 붙인다(스크롤 밖이면 일반 전환).
- **대체 경로**: `startViewTransition`이 없으면 이전 화면은 바로 사라지고, 새 화면 등장(push = 위로, pop = 아래에서, 탭 = 옆으로, 울림 = 페이드)은 같은 WAAPI 그대로다.
  선택 표시·시트·링·울림·결과·FLIP도 원래 WAAPI라 그대로 동작한다(`startViewTransition`을 지운 브라우저로 확인). 빠지는 것은 이전 화면의 퇴장과 공유 요소뿐.
- **렌더마다 DOM을 새로 만드는 구조**라 CSS transition이 걸리지 않는다. 그리기 전에 스위치(의사 요소 계산값)·세그먼트·탭 바·카드 위치를 찍어 두고
  그린 뒤 차이만큼 WAAPI로 움직인다(FLIP). 같은 틱에 두 번 그려지면(웹 저장 + 토스트) 돌던 노브 애니메이션을 새 요소로 넘긴다.
- **하늘 토큰은 CSS 한 곳**: 숨은 탐침 요소에 `data-sky`를 바꿔 계산값을 읽어 키프레임을 만든다(값 복제 없음). 등록 속성(`@property`)이라 WAAPI가 색을 보간한다.

## 성능

- 이동은 transform·opacity만(화면, 시트, indicator, thumb, 노브, FLIP, 궤도 점, 호흡, 빛 번짐, 하늘 아래 빛). 울림 궤도 점·호흡은 SVG에서 HTML 층으로 옮겨
  **다시 그리기 없이 합성**으로 돈다(원본은 SVG 안 `<g>` 회전이라 Chrome에서 합성되지 않고 울리는 10분 동안 SVG를 다시 그림).
- 예외 3가지: ① 하늘 색 보간은 그라디언트를 매 프레임 다시 칠한다(전환 중 1.1–2초만, 정지 시 0). ② 링 호 그리기는 SVG `stroke-dashoffset`(진입 때 1회).
  ③ 탭 바 폭은 `flex-basis`(작은 절대 위치 요소, 오늘 ↔ 다른 탭 때만).
- 무한 반복은 울림 호흡 하나뿐이고 휴대폰이 화면 밖(IntersectionObserver)이거나 탭이 숨으면(`visibilitychange`) 멈춘다.
- 블러는 새로 추가하지 않았다(빛 번짐은 방사형 그라디언트 한 장). 전환 중 일시적으로 유리 블러 대신 투명 유리만 보인다(그라디언트 하늘 위라 차이가 거의 없음).

## Android(Compose)로 옮길 때

| 모션 | Compose 대응 | 난이도 |
|---|---|---|
| 하늘 경로 보간 | 단계별 `Color` 4개 + 글로를 `Animatable<Color>`/`animateColorAsState` 또는 `keyframes { }`로, `Modifier.drawBehind { drawRect(Brush.verticalGradient(...)) }` — 그리기 단계만 다시 실행(재구성 없음) | 하 |
| 화면 전환 | Navigation Compose `NavHost(enterTransition = slideInVertically + fadeIn, …)` / 탭은 `AnimatedContent(targetState = tab)` + 방향별 `slideInHorizontally` | 하 |
| 공유 요소(구슬·시각·FAB→다이얼) | `SharedTransitionLayout` + `Modifier.sharedElement()`(구슬·시각) / `sharedBounds()`(FAB→다이얼, `resizeMode`) — Compose 1.7+ | 중 |
| 링 호 그리기·목표점 | `Canvas` `drawArc(sweepAngle = animatedSweep)` + `Animatable` / `graphicsLayer { scaleX; scaleY }` | 하 |
| 다이얼 관성·스냅 | `pointerInput { detectDragGestures }` + `VelocityTracker` → `Animatable.animateDecay(velocity, exponentialDecay())` 후 `animateTo(snap5)`; 접근성은 `Modifier.semantics { progressBarRangeInfo; setProgress }` | 중 |
| 울림 등장(궤도 점·해 뜸·차례로) | `Animatable` 회전 + `graphicsLayer { rotationZ }`, 호흡은 `rememberInfiniteTransition`, 차례 등장은 `LaunchedEffect`에서 `delay` 후 `animateTo`. 잠금화면 위 전용 Activity | 하~중 |
| 해제 빛 번짐·스누즈 가라앉음 | 오버레이 `drawBehind { drawCircle(Brush.radialGradient(...), radius = animated) }`, `graphicsLayer { translationY; alpha }` | 하 |
| 시트 스프링·시트→시트 | Material3 `ModalBottomSheet`는 스프링 값 조절이 제한적 → `AnchoredDraggable` + `spring(dampingRatio = 0.82f, stiffness = …)`로 직접, 내용 교체는 `AnimatedContent` + `Modifier.animateContentSize()` | 중 |
| 탭 indicator·세그먼트·스위치 | `animateDpAsState(spring(...))`로 오프셋, M3 `Switch`·`SegmentedButton`의 기본 모션 또는 커스텀 | 하 |
| 목록 FLIP | `LazyColumn` + `Modifier.animateItem(fadeInSpec, placementSpec = spring(...), fadeOutSpec)` 기본 제공 | 하 |
| 스프링 값 | 이 표의 response·감쇠비 → Compose `spring(dampingRatio = ζ, stiffness = (2π / response)²)`(질량 1) 그대로 환산 | 하 |
| 모션 줄이기 | 시스템 ‘애니메이션 삭제’(Android 9+ 접근성) = `ANIMATOR_DURATION_SCALE` 0. Compose는 이 배율을 따르므로 0이면 끝 상태로 즉시. 페이드만 남기려면 `Settings.Global` 배율을 읽어 `tween(160)` 페이드 스펙으로 바꿔 줌 | 하 |

전체 난이도 **중**: 대부분 표준 API 1:1이고, 손이 가는 곳은 공유 요소(FAB→다이얼 크기 차), 다이얼 관성의 접근성 연결, 시트 스프링 직접 구현이다.
울림 화면 무한 애니메이션은 `Lifecycle.State.RESUMED`에서만(`repeatOnLifecycle`), 화면 꺼짐·절전 시 정지.

**저사양·Android 10~11 대체안**
- 유리 블러: `Modifier.blur`/`RenderEffect`는 Android 12(API 31)+만. 10~11에서는 블러 없이 원본의 불투명 쪽 토큰(`--glass-strong` 수준, 다크 .56)으로 대체 —
  대비는 오히려 좋아진다. 12+라도 저사양(`ActivityManager.isLowRamDevice()` 또는 Jetpack Core Performance의 미디어 성능 등급 미달)이면 같은 대체.
- 하늘 경로 보간 → 두 단계 직접 크로스페이드(1회), 별 없음.
- 울림: 호흡 반복 끔, 궤도 점은 1초 단위 갱신(이미 시간 정보라 충분), 빛 번짐은 원 하나 알파만.
- 공유 요소 전환 → 일반 페이드·슬라이드, 목록은 `animateItem` 배치 애니메이션만.
- 동시 애니메이션 수를 줄이기 위해 차례 등장(stagger)은 2단계(숫자 / 버튼)로 묶음.

## Mobbin 참고와 값의 출처

Mobbin MCP `search_flows`로 TIDE(알람 설정·벨소리·수면 시작 흐름)와 Bevel(수면·수면 알람 설정 흐름)을 다시 보고 **화면 사이의 구조적 연결**만 가져왔다:
TIDE는 떠 있는 유리 시트 안에서 내용만 바뀌며 높이가 이어지고(→ 시트 → 시트), Bevel은 홈의 작은 링 카드가 상세 화면의 큰 링으로 이어진다(→ 카드·FAB → 편집 다이얼, 구슬 공유 전환).
울림 화면의 링 + 궤도 점, 하늘 그라디언트는 원본 시안의 TIDE 참고를 이어받았다.
**Mobbin은 정지 이미지라 속도·탄성·지연 값은 모두 이 시안이 정한 값이다**(TIDE·Bevel의 실제 모션 값을 측정하거나 복제하지 않음). 이미지·로고·고유 일러스트는 쓰지 않았다.
구현 기법은 저장소의 브랜드 편(apple·google의 스프링 → `linear()` 표본화, View Transitions 래퍼, WAAPI)을 참고했고, 방향은 시안 A의 정체성을 따랐다.

## 접근성

원본과 같다(48px 이상, `role=switch/radio/slider`, `alertdialog`, 시트 포커스 이동·복귀·`inert`, `textContent`만). 모션판 추가 사항:
- 모션 줄이기 두 경로(시스템 설정·뷰어 토글) 모두 지원. 깜빡임은 없다(빛 번짐은 1회, 1.1초, 반복 없음).
- 닫히는 시트는 별도 층에서 `inert`·`aria-hidden`이고 `id`·`data-k`를 지워 접근 이름·포커스 복귀와 섞이지 않는다.
- 울림 버튼은 등장 0.9초 안에 모두 보인다. 전환 중 입력이 막히는 구간은 이전 화면 퇴장만큼(울림 등장 약 0.24초 + 캡처)으로 줄였다.
  실제 앱에서는 울림이 잠금화면·다른 앱 위의 전용 화면으로 뜨므로 이 전환 자체가 없다.
- 하늘 보간 중간색(1–2초)은 대비 계산 대상이 아니다. 정지 상태는 원본 README의 대비 표 그대로다.

## 검증 기록(로컬, 2026-10-19)

헤드리스 Chrome 148(`--headless=new`)을 CDP로 구동. 디버깅 포트는 자동 할당(`--remote-debugging-port=0` → `DevToolsActivePort`), 실행 전 가용 메모리 1500MiB 이상 확인,
브라우저 1개씩 띄우고 자기 PID만 종료. 스크립트는 저장소 밖 `/tmp/a-dawn-motion-tools/`. Gradle 빌드 없음.
- **69개 검사 통과**: 흐름(알람 토글·재정렬, 필터, 탭, 그룹 상세·뒤로, FAB → 새 알람 → XSS 이름 → 키보드로 09:00(아침·라이트, 포커스 유지) → 저장·추가 강조,
  준비 상태 시트 열기/닫기·포커스 복귀, 울림 → 그룹 해제 → 기록·그룹 응답, 울림 → 스누즈 → 기록·오늘 다이얼, 스누즈 3회 → 비활성, 시험 울림 → 들렸나요 → 기록,
  다이얼 관성(놓은 뒤 더 돌고 5분 눈금), 초대 → 가입 → 전부 꺼짐 → 1개 참여, 동의 시트 → 그룹 범위, 16+ → Google 시트 → 시트, 웹 배너·해제/스누즈 없음·
  저장 → 적용 대기 → 적용됨), 모션 동작(각 모션의 WAAPI·View Transition 실행 여부), 모션 줄이기(뷰어 토글·시스템 설정: 이동 0, 페이드만, 호흡 없음, 빛 번짐 없음),
  평소 `view-transition-name` 없음, 전환의 입력 차단 시간(위 측정값), 카드 → 편집 공유 전환 도착,
  자동 스캔(9개 화면: 48px 미만 0·접근 이름 없음 0·가로 넘침 0), **콘솔 오류·경고 0, 외부 요청 0, 로드 실패 0**.
  브라우저 User-Agent는 일반 문자열로 고정했고 외부 요청 자체가 0이다(개인정보가 담길 요청 없음).
- View Transitions 미지원 대체 경로(`startViewTransition` 제거): 8개 통과(탭·push WAAPI 이동, 해제 빛 번짐, 기록 반영, 오류 0, 외부 요청 0).
- 별도 확인: 알람 삭제 → 오늘 목록에서 아래 카드 3장이 116px 올라와 틈을 메움(FLIP), 전환 중 실제 포인터 클릭은 막힘(위 ‘구현 방식’).
- 스크린샷(`screenshots/`, 412×915): `01-today-dawn` · `02-edit-sky-midframe`(새벽 → 아침 보간 중) · `03-ring-entry-midframe`(궤도 점이 링을 그리는 중) ·
  `04-ring-group` · `05-dismiss-bloom-midframe`(빛 번짐 중) · `06-group-detail-day`.
- 전환 녹화(`screenshots/motion/`, ¼×로 찍어 1× 속도로 재구성): `ring-entry`·`dismiss-bloom`·`fab-to-dial` 각각 애니메이션 WebP + 8칸 접촉 시트 PNG.
  (ffmpeg가 없어 webm 대신 애니메이션 WebP로 만들었다.)
- 실기기·Safari·Firefox·실제 Compose 렌더링과 프레임 시간은 확인하지 않았다(시안).

## 남은 이슈

- Safari 18·Firefox의 View Transitions(`::view-transition-image-pair` 모서리 자르기, 전환 중 입력 처리)와 `linear()`·`@property` WAAPI 보간 동작 미확인(Chrome만).
- 웹 시안에서는 전환이 도는 0.25–0.5초 동안 입력이 막힌다(Chrome 동작). Compose에는 이 제약이 없다(`SharedTransitionLayout`·`AnimatedContent`는 입력을 막지 않음).
- 하늘 보간은 그라디언트 다시 칠하기라 저사양 웹에서 끊길 수 있다. Compose에서는 그리기 단계만이라 문제가 작을 것으로 보지만 실기기 측정 필요.
- 해제 빛 번짐 원은 화면보다 큰 합성 층(지름 = 가장 먼 모서리 ×2)이다. 휴대폰 영역만 래스터되지만 저사양에서는 알파만 쓰는 대체안 권장.
- 다이얼 관성 거리(±4시간 제한, 시정수 325ms)와 스프링 값은 화면 녹화로만 정했다. 실사용(엄지·한 손) 테스트로 조정 필요.
- 공유 요소는 대상이 스크롤 밖이면 일반 전환으로 떨어진다(새 알람이 목록 아래쪽에 저장되면 시각 이어짐 대신 카드 강조만 보임).
- 원본의 남은 이슈(블러 대체 기준, 하늘 경계 고정 시각, 200%·en·RTL 미검증, 일부 화면 생략)는 그대로다.
