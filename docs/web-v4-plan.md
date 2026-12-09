# 웹 v4 구현 계획 (web-v4-plan)

2026-12-10, Planning. 대상은 로그인 뒤 웹 앱(`/app`, 일정, 그룹, 기기, 계정, 울림 화면)과 로그인 화면, 초대 페이지다. 공개 페이지(랜딩, 약관, 지원)는 이미 B2를 부분 채택했고 이 계획에서는 토큰 원본만 함께 옮긴다.

근거:
- 사용자 결정 2026-12-09: 웹 앱 전면 재디자인을 B2 디자인 시스템으로 구현한다. 이전 제약(앱 디자인 언어, 기존 토큰과 배치 재사용)은 해제하고 문구 규칙만 남긴다(긴 설명문, 알약 배지, 가운데 점 금지, 문구 원본은 `ui-contract/i18n/strings.json`). 데스크톱 넓은 화면 배치(`docs/desktop-layout-plan.md` W0~W9)는 이 뒤에 하며 B2 언어를 따른다.
- 시안: 브랜치 `web-v4-design`(master 미병합) `design/web-v4/b2/`(`tokens.css`, `components.css`, `components.js`, `style.css`, `app.js`, `morph.js`, `system.html`), 설명은 `design/web-v4/README.md`의 B2 절 네 개.
- 랜딩의 B2 채택: `web/scripts/site-b2.mjs`, `web/src/site/b2.css`, `web/src/site/b2ui.ts`, `web/src/site/landing/README.md` “B2 디자인 시스템”.
- PRD 개정 16(개정 15 + U7): 4절 웹 행(150행), 6.5 Web, FR-005, FR-019, FR-029~FR-032, 개정 13(그룹 나가기와 삭제), 개정 14(QR 로그인).

이 문서는 빌드나 테스트를 돌리지 않고 코드와 시안을 읽어서 썼다.

---

## 0. 지금 상태

| 항목 | 지금 | v4 목표 |
| --- | --- | --- |
| 토큰 | 앱: `ui-contract/tokens.json`(design/final, Android `LarmuTokens.kt`와 같은 원본) → `web/src/generated/tokens.css` + `web/src/theme/web.css`의 `--w-*`. 사이트: `site-b2.mjs`가 B2 값 일부를 `--b2-` 접두사로 복사(`generated/site-b2.css`) | B2 토큰 하나를 원본으로, 앱과 사이트가 같은 생성물을 읽는다(1절) |
| 컴포넌트 | `web/src/components`: Button, Dialog, InfoTip, LoadProblem, Logo, Icon, RadioMenu, Segmented, SidePeek, Switch, Table, exitGhost. 네이티브 `<select>` 10곳 | B2 컴포넌트를 React로(2절). 네이티브 선택기 0곳 |
| 셸 | `layout/AppShell`, `SideNav`(1200 이상 넓음, 1024~1199 접힘, 1023 이하 서랍), `TopBar`, `Bands`, `RingStatus`, `Toaster` | 1024 이상 사이드바 240 + 주 영역 + 인스펙터 360, 600~1023 레일 72 + 겹쳐 뜨는 패널, 600 미만 위 막대 + 아래 탭 막대 + 전체 화면 편집 |
| 화면 | 일정(표 + 주간 + SidePeek), 그룹(현황, 멤버, 알람 탭), 초대, 기기(+ 울림 설정 3단계), 계정(언어와 시간 형식은 읽기 전용), 로그인(GIS/FedCM, QR, 가입 이름 확인), 울림 화면 | 시안 화면 + 시안에 없는 실제 기능(5절) |
| 테스트 | vitest 단위(역할 기반 위주, 클래스 셀렉터 쓰는 파일 23개), `test:gen`, `test:contract`, Playwright e2e 15개 파일(`getByRole` 382, 클래스 `locator('.…')` 118, `#id` 27) | 4절 |

---

## 1. 토큰 통합

### 1.1 원본 위치 (결정 U2, 권장 (b))

| 안 | 내용 | 장점 | 단점 |
| --- | --- | --- | --- |
| (a) `ui-contract/tokens.json`에 `b2` 절 추가 | 한 파일 | 원본 하나 | Gradle `generateUiContract`의 입력이라 웹 토큰을 고칠 때마다 Android 생성물이 다시 돈다. `check-tokens.mjs`는 design/final과 대조하는 구조라 B2 대조를 끼워 넣기 어렵다 |
| **(b) `ui-contract/b2-tokens.json` 새 파일** | 플랫폼 중립 B2 원본. 웹 생성기가 지금 읽고, Compose(데스크톱 W8, Android B2 적용 결정 뒤)가 나중에 읽는다 | 앱 영향 0. 데스크톱 넓은 배치가 같은 값을 쓸 수 있다(사용자 결정: 데스크톱도 B2). 대조와 대비 검사를 따로 둘 수 있다 | 원본 파일이 둘이 된다(design/final 계열과 B2 계열). Android가 B2로 옮기면 그때 하나로 합친다 |
| (c) 웹 전용(`site-b2.mjs` 확장) | 가장 빠르다 | 데스크톱이 같은 값을 다시 옮겨 적어야 한다 | 중복 |

(b)로 한다. 구성:

- `ui-contract/b2-tokens.json`: `source`(`design/web-v4/b2/tokens.css`), `color.light`/`color.dark`(README 토큰 표의 색 전부), `shadow.light`/`shadow.dark`, `type`(글꼴 크기, 굵기, 줄 높이, 자간), `space`, `radius`, `size`(`control-h`, `control-h-sm`, `control-h-lg`, `tap`, `hair`, `focus-w`, `focus-off`, 레이아웃 폭 `sidebar` 240, `rail` 72, `inspector` 360, `content` 720, `overlay-max` 420), `breakpoint`(`compact` 600, `expanded` 1024, `inspector-always` 1280, `short` 480), `motion`(지속, 곡선, `move`), `reduced`(모션 줄이기 값), `glass`(`blur`, `idle-ms` 1200).
- 생성기: `web/scripts/gen-tokens-css.mjs`가 `src/generated/b2.css`를 쓴다(라이트 `:root`, 다크 `:root[data-scheme='dark']`와 고정 없는 시스템 다크, 모션 줄이기 `@media` + `:root.reduce-motion`). `site-b2.mjs`와 `generated/site-b2.css`는 지운다.
- 접두사는 `--b2-`를 그대로 둔다(결정 U3, 권장). V2~V8 동안 옛 토큰(`--focus`, `--danger`, `--scrim`…)과 한 문서에 같이 있고, 랜딩이 이미 이 이름을 쓴다. 옛 코드를 지운 뒤 접두사를 떼는 것은 이득 없이 diff만 크다.
- 테마 속성 하나로: 사이트는 `public/scheme.js`가 `<html data-scheme>`을 칠한다. 앱도 같은 속성을 쓰게 `theme/scheme.ts`를 맞춘다(앱 옛 토큰의 `data-theme`은 V9까지 함께 둔다).
- 대비 검사: 시안의 `tools/contrast.mjs`(라이트, 다크 각 88쌍, 유리 판을 하늘 세 지점에 합성)를 `ui-contract/scripts/check-b2-tokens.mjs`로 옮겨 `node --test`로 돌린다(`pnpm -C web test:gen`에 추가). 포커스 링 3:1 검사를 더한다(1.2).
- 토큰 밖 날값 검사: `tools/lint-tokens.mjs`의 정적 단계를 `web/scripts/lint-b2.mjs`로 옮겨 `web/src/ds/**`와 v4 화면 CSS에 돌린다(`test:gen`). 계산값 단계(헤드리스 Chrome)는 e2e로 옮겨 V8에서 한 번, 그 뒤 화면을 크게 바꿀 때만 돌린다(무겁다).

### 1.2 B2 원본에 반영할 것 (결정 U4, 권장: 원본에 반영)

랜딩이 B2와 다르게 정한 것을 시안 원본(`web-v4-design`의 `b2/tokens.css`, `components.css`)에 먼저 고치고, 그 값으로 `b2-tokens.json`을 만든다. 사이트 전용 덮어쓰기(`LIGHT_OVERRIDES`, `SHARED_OVERRIDES`)는 없어진다.

| 무엇 | B2 지금 | 바꿀 값 | 이유 |
| --- | --- | --- | --- |
| 라이트 `--focus` | `#FF946E` | `#A8411A`(`--text-link`와 같은 값, 이름은 `--focus` 유지) | 밝은 하늘과 흰 면 위 2.2:1, 포커스 표시 3:1(WCAG 1.4.11) 미달. 다크 `#FF9C78`는 그대로 |
| `--control-h` | 40 | 44 | 저장소 규칙(모든 폭에서 컨트롤 44 이상, `e2e/responsive.spec.ts`) |
| `--control-h-sm` | 32 | 결정 U5 | 세그먼트, 탭, `btn.sm`, 시각 ± 단추가 32라 같은 규칙에 걸린다 |
| 바텀시트 | `role="presentation"`, Tab이 닫음 | `role="dialog"` `aria-modal`, 뒤 `inert`, 초점 가두기, Esc와 바깥과 닫기로 닫고 단추로 초점 | 랜딩 리뷰(2026-12-09)에서 찾은 문제. 모든 시트(드롭다운, 시간대, 소리, 날짜, 메뉴)에 같게 |
| 휴대폰 위 막대 `.mtop` | 하늘 위 | 스크롤되는 내용 위에 뜨면 불투명 면(`--surface-solid` + `--border-glass` + `--shadow-overlay`) | 랜딩 상단 바와 같은 이유(다크 유리 위 글자 가독) |
| `--scroll-thumb` | 라이트 .24, 다크 .20 | 사이트 값(라이트 .28, 다크 .24)과 하나로. 권장: 사이트 값 | `site-b2.mjs`가 README 표에 적지 않은 차이를 갖고 있다. 둘 중 하나로 맞춘다 |
| `--font-sans` | Pretendard, Noto Sans JP | `theme/lang.css` 규칙(ja, zh는 시스템 글꼴) | 다국어 결정(docs/i18n-plan.md). Noto Sans JP는 내려받지 않는다 |
| 기본 초기화 | `ul, ol` 여백 제거 등 전역 | 앱 루트(`.v4`) 안으로 범위 제한 | 정책 페이지와 옛 화면이 같은 문서에 있다 |

사이트에만 있는 것(랜딩 큰 제목 크기, 굵기 650, 얇은 숫자)은 B2에 넣지 않고 랜딩 CSS에 남긴다.

그룹 색은 B2에 셋(`coral`, `teal`, `violet`)과 개인(`me`)뿐인데 제품은 6색이다(PRD 4절 함께 행, `tokens.json` `orb.palette` 0~5). 나머지 3색을 라이트와 다크로 더해야 한다(결정 U8).

---

## 2. 컴포넌트

### 2.1 위치와 원칙

- `web/src/ds/`(design system): React 컴포넌트와 그 CSS. B2 클래스 이름(`.btn.primary`, `.pick`, `.listbox`, `.opt`, `.pop`, `.bsheet`, `.icon-btn`, `.tip`, `.dlg`, `.input`, `.switch`, `.seg`, `.tab`…)을 그대로 쓴다. `site/b2.css`의 공용 부분은 `ds/b2-base.css`로 옮겨 사이트와 앱이 같이 읽는다. 사이트의 언어 선택(`site/b2ui.ts`, React 없음)은 그대로 두고 CSS만 공유한다.
- 새 런타임 의존성은 넣지 않는다(시안도 바닐라다). 팝오버 위치 계산, 초점 가두기, 로빙 탭은 직접 만든다. 지금 있는 `a11y/focus.ts`, `a11y/useModal.ts`, `components/exitGhost.ts`(닫힘 애니메이션 복제본, `morph.js`와 같은 생각)를 이어 쓴다.
- CSP(`style-src 'self'`): 시안은 HTML 문자열에 `style=""`를 넣는 곳이 있다. React에서는 `style` prop(CSSOM)이나 CSS 변수로만 쓰고 `dangerouslySetInnerHTML`로 스타일 속성을 넣지 않는다.
- 폭 판정은 포인터가 아니라 폭(600)이다(B2 규칙). `platform/useWidth.ts`를 쓰고, 주 영역 안 배치는 컨테이너 쿼리(`container: main`, 720, 560)다.
- 유리 흐림은 정지 상태에서만(`useGlassIdle`: 마지막 입력이나 갱신 뒤 1.2초, `.idle`/`.is-moving`). 시계는 1분에 한 번 다시 그리고 그 사이 지금 시각 선과 해는 transform만.

### 2.2 목록과 구현 순서

순서는 의존 관계 순이다. 굵은 것은 지금 있는 컴포넌트를 대신한다.

| 묶음 | 컴포넌트 | 대신하는 것 | 비고 |
| --- | --- | --- | --- |
| C0 바탕 | 토큰 CSS, 범위 초기화, 포커스 링, 스크롤바, 글꼴, 모션 줄이기, `Icon`(B2 아이콘 세트), `Logo`, `useGlassIdle` | **Icon**, **Logo** | 아이콘 이름은 지금 `IconName`과 맞춰 쓰는 곳을 덜 바꾼다 |
| C1 기본 컨트롤 | `Button`(primary, secondary, text, danger, sm, lg, 로딩), `IconButton` + `Tooltip`, `Link` 스타일, `Input`/`Textarea`/`Field`(라벨, 도움말, 오류), `Switch`, `Checkbox`, `Radio` | **Button**, **Switch**, **InfoTip**(툴팁 부분) | 툴팁은 호버, 포커스, Esc(WCAG 1.4.13) |
| C2 선택 표시 | `Segmented`(인디케이터 미끄러짐), `Tabs`(밑줄, ←→ Home End, 옮기면 바로 선택), `Day` 토글(요일, `aria-pressed`) | **Segmented** | |
| C3 겹침 엔진 | `Overlay`: 600 이상 팝오버(단추 아래, 자리 없으면 위), 600 미만 바텀시트(제목, 닫기, 모달). 등장과 퇴장 짝, 초점 복귀 | | 아래 C4가 모두 이것 위에 선다 |
| C4 선택기 | `Select`(listbox), `Menu`, `ZoneCombobox`(검색, 이름/영문/UTC), `SoundPicker`(radiogroup + 미리듣기, `ringing/sound.ts` 재사용), `DatePicker`(grid, 지난 날 비활성) | **RadioMenu**, 네이티브 `<select>` 10곳 | 키는 README “키보드” 표 그대로 |
| C5 입력 특수 | `TimeField`(spinbutton, 12시간이면 오전/오후, ± 단추), `Slider`(다시 울림 분) | `schedules/TimeFields.tsx` 겉모양 | 시각 값 로직은 그대로 |
| C6 대화와 알림 | `Dialog`/`AlertDialog`, `Toast`(실행 취소, `--text-inverse-link`), `Band`(접히는 띠: 놓친 알람, 오프라인, 다른 브라우저 로그인, 연결), `Banner`(req, aux) | **Dialog**, **Toaster**, `layout/Bands` 겉모양 | 띠는 한 번에 하나 원칙 유지 |
| C7 상태 | `Skeleton`, `StateBlock`(빈 상태, 오류 + 다시 시도, 로딩), `Status`(아이콘 + 글자, ok/warn/danger/info/off) | **LoadProblem** | 알약 배지 없음 |
| C8 데이터 표시 | `Row`/`List`(64px 행, 720 미만 두 줄 접힘, 높이 접힘 애니메이션), `Orb`(그룹 구슬 6색), `Avatar`, `LimitRing`(n/플랜 값), `Kbd` | **Table**(일정 표), `groups/Orb.tsx` | |
| C9 틀 | `AppShell`(사이드바/레일/위 막대 + 탭 막대), `Inspector`(고정, 모달 아님) / `OverlayPanel`(600~1023, 최대 420, 배경 어둡게) / 전체 화면 편집(600 미만) 하나의 `EditorHost` | **SidePeek**, `layout/*` | 높이 480 미만은 1024 이상이어도 겹쳐 뜨는 패널 |
| C10 나중 | `CommandPalette`(Ctrl+K, /), `ShortcutHelp`(?) | | 결정 U9 |

각 컴포넌트는 `dev/Catalog.tsx`(`/_catalog`, 개발 빌드만)에 상태별(기본, 호버, 포커스, 눌림, 비활성, 오류, 로딩)로 라이트와 다크를 나란히 둔다. `system.html`과 같은 역할이다.

---

## 3. 단계 (V0~V9)

### 3.1 교체 전략 (결정 U1, 권장 (a))

| 안 | 내용 | 판단 |
| --- | --- | --- |
| **(a) 플래그 + 화면별 이동** | v4 셸과 화면을 `ui=v4` 플래그 뒤에 만든다. 각 단계는 플래그 꺼짐이 기본이라 배포해도 사용자 화면이 바뀌지 않는다. 화면 로직(불러오기, 저장, 충돌, 실행 취소, 동기화)은 먼저 훅으로 빼서 옛 화면과 새 화면이 같이 쓴다. 다 옮기면 기본값을 바꾸고(V8) 옛 코드를 지운다(V9) | 권장. 운영에서 옛 셸 안에 새 화면이 섞이는 어색한 상태가 없다. 회귀는 같은 훅을 쓰므로 기능 쪽에서 생기지 않는다 |
| (b) 플래그 없이 화면 단위 교체 | 단계마다 그 화면만 바꿔 바로 운영 | 셸과 화면이 다른 디자인으로 몇 주 운영된다. 셸을 먼저 바꾸면 옛 화면이 새 틀 안에서 깨진다 |

플래그:
- 값: `localStorage` `larmu.web.ui`의 `{ "v4": true }`(지금 `navLayout.ts`가 쓰는 같은 키의 다른 칸). `/app?ui=v4`와 `?ui=v3`이 켜고 끈다. 빌드 기본값은 `VITE_WEB_V4`(V8에서 `1`).
- 판정은 앱 시작 때 한 번(`app/config.ts`), 페이지 안에서 바꾸면 새로 고침한다. 두 셸이 한 화면에 섞이지 않는다.
- e2e와 dev mock은 `?ui=v4`로 새 화면을 연다.
- 운영에서 켜 볼 사람은 주소에 `?ui=v4`를 붙인다. 공개 안내는 하지 않는다.

훅 빼기 대상(V2~V7 각 단계 첫 커밋, 동작 변화 없음, 기존 테스트 그대로 통과가 기준):
`SchedulesPage`(472행) → `useSchedules`(목록, 저장, 삭제와 실행 취소, 참여, 동의 철회, 충돌), `SchedulePeek` → `useAlarmEditor`(초안, 버리기 확인, 기기 적용 상태), `GroupsPage`/`GroupMembers`/`GroupAlarms` → `useGroup`(역할, 넘기기, 나가기, 삭제, 초대, 공유), `DevicesPage` → `useDevices`, `AccountPage`/`DeletePanel`/`ExportPanel` → 기존 패널 로직 재사용, `RingScreen` → `useRingRound`(이미 `ringing/*`에 대부분 있음).

### 3.2 단계표

각 단계는 master에 따로 병합하고 플래그 꺼짐으로 배포해도 된다. “검증”은 그 단계 병합 조건이다(전체 목록은 4절).

| 단계 | 내용 | 끝났다고 보는 기준 | 크기 |
| --- | --- | --- | --- |
| **V0 토대** | `web-v4-design`의 `design/web-v4/`를 master에 병합(디자인 파일만, 결정 U6). 1.2의 원본 수정. `ui-contract/b2-tokens.json`, 생성기, `check-b2-tokens.mjs`, `lint-b2.mjs`. 사이트를 새 생성물로 옮기고 `site-b2.mjs` 삭제 | 랜딩과 정책 페이지가 바뀌지 않음(스크롤바 값 하나 제외, 1.2). `test:gen` 대비와 날값 검사 통과. 앱 화면 변화 0 | M |
| **V1 컴포넌트** | `web/src/ds/` C0~C8, 카탈로그, 컴포넌트 단위 테스트(키보드 표 전부, 시트 모달, 초점 복귀, 모션 줄이기 클래스) | 카탈로그에서 모든 상태가 보이고 단위 테스트 통과. 페이지는 아직 안 씀 | L |
| **V2 셸과 계정** | 플래그, `AppShell`(사이드바, 레일, 위 막대 + 탭 막대, 보조 울림 상태, 계정 메뉴, 띠), 라우트와 제목과 초점 이동(지금 `router`, `navLayout` 규칙 유지), 계정 화면(언어, 시간 형식 결정 U7, 테마, 내보내기, 계정 삭제 2단계). 아직 옮기지 않은 화면은 플래그 사용자에게만 v4 셸의 주 영역 안에 옛 화면 내용을 그대로 띄운다(모양은 섞이지만 기능은 다 쓸 수 있어 켜 본 사람이 계속 쓸 수 있다) | 플래그 켜면 계정 화면 전체 동작, 나머지 화면도 기능 동작. 꺼지면 지금과 같음 | M |
| **V3 일정 목록과 편집** | `오늘` 띠(다음 울림, 남은 시간, 납작한 궤도), 시간대 구분 행 목록, 켜기 스위치, 편집 인스펙터/겹침 패널/전체 화면(시각, 이름, 요일, 한 번 알람 날짜, 시간대, 그룹, 소리, 다시 울림), 저장 Ctrl+Enter, 버리기 확인, 삭제와 실행 취소, 빈/오류/로딩 상태. 5절의 일정 쪽 실제 기능(참여, 동의 철회, 기기 적용 상태, 알람별 이 브라우저 끄기, 충돌 대화상자) | 지금 `schedules.test.tsx`, `layout.test.tsx`, `merge.test.ts`, `once.test.ts`가 다루는 동작이 v4에서도 같음(같은 훅). e2e `schedules.spec.ts`의 v4판 통과 | L |
| **V4 주간** | 요일 열 × 시간 격자, 지금 시각 선과 해, 주 이동과 `오늘`, 빈 칸 누르면 그 요일과 시각으로 새 일정, 560 미만은 요일 띠 + 하루 타임라인, 말줄임 이름 툴팁(결정 U10) | `WeekCalendar` 동작과 같음. 1440 + 인스펙터에서 넘침 0 | M |
| **V5 그룹과 초대** | 그룹 목록(닫힌 그룹 자물쇠 + 글자), 상세 머리(구슬, 이름, 역할과 인원, 더 보기 메뉴), 탭(현황, 멤버, 초대 링크, 알람과 참여, 5절), 역할 바꾸기, 소유권 넘기기, 나가기 3갈래(넘기고 나가기, 그룹 닫고 나가기, 그룹 삭제), 초대 만들기와 회수와 “지금만 보여요”, 응답 공유. 공개 초대 페이지(`/invite`, 미리보기, 로그인/가입 뒤 수락, 앱에서 열기) | `groups.test.tsx`, `invite.test.tsx`, `participation.test.tsx`의 동작이 v4에서 같음 | L |
| **V6 기기와 울림** | 한도 고리, `이 브라우저` 묶음(울리기 스위치, 3단계 설정, 시험 울림), 다른 기기 목록과 로그아웃과 다시 맞추기, 모바일 브라우저는 울림 설정 없음. 울림 화면(하늘 밝아짐, 해, 끄기, N분 뒤 다시 ±, 범위 `이 브라우저`, `다른 기기` 아래 `내 기기 모두`). **그룹 5초 보류와 `나만 끄기`는 넣지 않는다** | `devices.test.tsx`, `ring.test.tsx`, `ringScreen.test.tsx`, e2e `ringing.spec.ts` v4판 통과 | L |
| **V7 로그인** | 유리 카드 한 장: Google(실제 GIS/FedCM 단추, 브랜드 지침), QR(2분, 남은 시간 막대, 새 코드, 승인 대기), 웹 로그인 한도 한 줄, 언어와 테마 줄. 가입 이름 확인, 다른 브라우저 로그인으로 로그아웃된 안내, 인앱 브라우저 안내 | `login.test.tsx`, `qrLogin.test.tsx`, `signup.test.tsx`, `inApp.test.tsx`, e2e `login.spec.ts`, `inapp.spec.ts` v4판 통과 | M |
| **V8 전환** | 기본값을 v4로(`VITE_WEB_V4=1`), `?ui=v3`로 되돌릴 수 있게 둔다. 전체 접근성과 성능 측정(6절), 계산값 날값 검사, ko/en/ja와 의사 언어 넘침 검사, 실기기 확인(데스크톱 Chrome, Firefox, Safari는 가능하면, 휴대폰 브라우저 관리 화면) | 6절 기준 전부. 배포 승인 받고 운영 반영 | M |
| **V9 정리** | 옛 화면과 셸과 컴포넌트, 옛 웹 토큰(`--w-*`, 앱이 쓰던 `generated/tokens.css` 읽기), 플래그, 옛 테스트 삭제. `data-theme` 정리 | 옛 코드 참조 0. 전체 테스트 통과 | M |
| V10 선택 | 명령 팔레트, 한 글자 단축키 전체, 단축키 도움말(결정 U9). 데스크톱 계획 D5(팔레트는 웹과 함께)와 같이 | | S~M |

V8 뒤 한 번은 `?ui=v3` 되돌리기를 남겨 두고, 운영 1주 동안 문제 없으면 V9를 병합한다.


### 3.3 V0 구현 기록 (2026-12-10, 브랜치 `web-v4`)

- 시안: `design/web-v4/`의 `b2/`, `tools/`와 B2 페이지가 읽는 `shared/`를 master로(U6. `shared/`는 B2를 열려면 필요해서 더함). A, B, C는 `web-v4-design` 브랜치에만.
- 원본 수정(U4, U5, U8): 1.2 표 전부와 그 밖에 셋. 휴대폰 위 막대는 원래 스크롤과 함께 사라져서 화면 위에 붙게 하고 내용이 지나가면 불투명 면으로 했다. 포커스 링 3:1 검사를 모든 바탕에 걸자 토스트(반전 면)와 울림 화면(어두운 하늘)이 미달이라 그 둘은 `--text-inverse-link`, `--ring-ink`를 링으로 쓴다. 그룹 구슬 3:1 검사에서 B2 코랄과 개인 색이 하늘 아래쪽과 눌린 행에서 2.9라 한 단계 진하게 했다(`#E2643F` → `#D85A35`, `#8C88A8` → `#837F9A`). 작은 컨트롤은 보이는 높이 36(`--control-h-sm`)과 누르는 영역 44(`--tap-min`, 투명 가상 요소).
- 그룹 6색(U8): 서버 번호 0 코랄, 1 바이올렛, 2 틸, 3 앰버, 4 로즈, 5 블루(`b2-tokens.json` `groups.order`). 새 셋은 라이트 `#B8720F` `#C8458F` `#2F78C4`, 다크 `#F2A950` `#F39CCB` `#8CBDF5`, 하이라이트 `#FFE9C2` `#FFD8EC` `#D3E6FF`. 시스템 페이지 `아바타, 그룹 색 점`에 전시, **사용자 확인 대기**.
- `ui-contract/b2-tokens.json`: 키는 B2 CSS 이름 그대로(1.1의 `sidebar`, `inspector`, `overlay-max` 대신 `side`, `insp`, `overlay`). `effect`(`glass-blur`, `dawn-max`), `behavior`(`glass-idle-ms` 1200), `breakpoint`, `container`(`main-full` 720, `main-narrow` 560), `fontByLanguage`(ja, zh-Hans, zh-Hant), `omitted`(`dur-hold`, 웹에 그룹 보류 없음). 값은 CSS 그대로의 문자열.
- 생성: `web/scripts/b2-tokens.mjs` → `src/generated/b2.css`(`gen-tokens-css.mjs`가 호출). 사이트는 이것을 읽고 `site-b2.mjs`는 지웠다. 앱은 아직 읽지 않는다(V1부터).
- 검사(`test:gen`): `ui-contract/scripts/check-b2-tokens.mjs`(원본 대조, 언어별 글꼴과 `theme/lang.css` 대조, 쿼리 폭, 6색, 글자 88쌍 4.5:1, 포커스 링과 그룹 색 3:1), `web/scripts/b2-tokens.test.mjs`, `web/scripts/lint-b2.mjs`(+ 테스트, 대상 `src/site/b2.css`와 `src/ds/**`, 다른 토큰 세트의 `var()`도 잡음).
- 플래그: 계획은 V2지만 판정만 V0에 넣었다(`app/uiFlag.ts`, `app/config.ts`의 `uiV4()`, 읽는 곳 없음). 공개 페이지도 `config.ts`를 읽어서 값 대신 함수로 두었다(번들에서 빠짐).
- 사이트 값: 사이트가 쓰던 `--b2-*` 130개 값 중 바뀐 것은 `--b2-control-h-sm`(32 → 36) 하나이고 사이트 마크업은 그것을 쓰지 않는다. 계획이 예상한 스크롤바 값 차이는 사이트 값을 B2에 넣어서 없다.
- 전후 비교(플래그 꺼짐, LXC 헤드리스 Chrome, 모션 줄이기): 랜딩 ko/en/ja, 약관, 처리방침, 지원, 앱 로그인/일정/기기/계정을 1440과 390, 라이트와 다크로(언어 선택 열림과 닫힘, 키보드 포커스, 스크롤 포함 60개 상태) 열어 모든 요소의 계산값 39가지를 master와 비교했다. 요소 차이 0, 루트 변수 차이는 `--b2-control-h-sm` 하나. 스크린숏은 56장이 같은 바이트, 4장은 로고와 히어로 사진 안의 픽셀 29~136개(채널 차 34 이하, 이미지 래스터 차이). 사진: `~/device-runs/web-v4/v0/compare/`, 시안 확인(그룹 6색, 시트, 위 막대): `~/device-runs/web-v4/v0/b2smoke/`.
- 번들 기준(gzip, V0 빌드, 6.2): 앱 첫 진입 JS 176.6KB(`app` 90.2, `react` 58.2, `zod` 26.4, `schemeCore` 1.1, `preload-helper` 0.7), `app.css` 27.5KB. 화면별: `SchedulesPage` 5.9, `SchedulePeek` 4.0, `ScheduleTable` 3.3, `GroupsPage` 8.3, `DevicesPage` 4.2, `AccountPage` 5.5, `InvitePage` 2.0, `RingRuntime` 11.0KB. 랜딩 JS(`landing` 2.1, `common` 3.0)는 그대로이고 V0 전과 모든 JS 청크가 같은 바이트다. 사이트 CSS는 생성물에 B2 토큰 전부가 들어가서 늘었다(`landing.css` 20.5 → 21.7KB, `site.css` 18.1 → 19.4KB).


### 3.4 V1 구현 기록 (2026-12-10, 브랜치 `web-v4`)

- 컴포넌트(`web/src/ds/`, C0~C8): `Icon`(B2 아이콘, 이름은 지금 `IconName`과 같은 뜻이면 같은 이름: close, chev, chevDown, back, sync, wifiOff…), `Logo`, `motion.ts`(`reducedMotion`, `leave`, `useGlassIdle`, `compactWidth`), `Button`/`IconButton`/`Tooltip`, `Field`/`Input`/`Textarea`/`TextField`, `Switch`/`Checkbox`/`Radio`, `Segmented`/`Tabs`/`DayPicker`, `Overlay`(겹침 엔진), `Select`/`ZoneCombobox`/`Menu`/`SoundPicker`/`DatePicker`, `TimeField`/`Slider`, `Dialog`/`AlertDialog`, `ToastRegion`/`useToasts`/`Bands`/`Banner`, `Skeleton`/`StateBlock`/`Status`, `Orb`/`Avatar`/`LimitRing`/`Kbd`/`List`/`ListItem`. C9(틀)과 C10은 V2 이후. 페이지는 아직 쓰지 않는다.
- CSS: `ds/b2-base.css`(사이트와 앱 공용: 포커스 링, 스크롤바, 버튼, 아이콘 단추, 링크, 입력, 선택 단추, 팝오버와 목록, 바텀시트, 툴팁), `ds/ds.css`(앱: `.v4` 범위 초기화, 나머지 컴포넌트, 하늘과 유리, 목록, 띠, 한도 고리, 닫힘 애니메이션). `site/b2.css`에는 사이트만의 것(네이티브 `<dialog>`, 언어 선택 자리)만 남았다.
- 카탈로그: 계획의 `dev/Catalog.tsx`(`/_catalog`) 대신 별도 문서 `web/v4-catalog.html` + `src/dev/catalogV4.tsx`(개발 서버만, 빌드 입력이 아님). 라이트와 다크를 두 프레임으로 나란히, `?lang=`, 600 미만이면 시트. 옛 앱 페이지 안에 두지 않은 이유는 아래 클래스 충돌이다.
- 사이트 스크롤바는 B2 라이브 규칙으로 맞췄다(V0에서 넘긴 것). 사이트 CSS 증가는 줄였다: 사이트는 사이트 CSS가 쓰는 토큰만 담은 `generated/b2-site.css`를 읽는다(`landing.css` gzip 22.0 → 21.0KB, `site.css` 19.4 → 18.3KB). 앱 번들은 문구 두 키만큼(`app.js` +31B)만 달라졌다.
- 누르는 영역(U5): `e2e/layoutChecks.ts`(responsive.spec.ts에서 뺀 검사)가 두 가지를 잰다. 크기는 기하로 정확히(상자와 `::before`/`::after` 상자를 합친 누르는 영역이 44 이상, 43은 실패), 실제 누름은 그 영역 중심과 ±20px(가장자리 2px 안쪽)을 `elementFromPoint`로 눌러 모두 그 컨트롤에 닿는지(일부가 가려지면 크기와 상관없이 실패). 열린 겹침(`within`)이나 모달 `<dialog>`가 있으면 그 안만 잰다. 카탈로그 검사에서 B2 스위치(28)와 슬라이더(28)가 44에 못 미쳐 스위치는 투명 영역을, 슬라이더는 입력 높이 44를 주었다. 달력 날짜는 44 단추가 36 원을 그리게(내용 상자 배경), 오전/오후는 간격 12로 두 누르는 영역이 맞닿지 않게 했다. B2 원본(`components.css`)에도 같이 고쳤다.
- 문구: 새 키 `web.ds.prevMonth`, `web.ds.nextMonth`(ja 포함). 나머지는 기존 키(`common.close`, `common.done`, `snack.undo`, `exp.retry`, `web.loading`, `edit.unit.h/m`, `time.am/pm`, `tone.preview`, `app.tz.search`, `app.tz.none`).
- 그룹 색은 `ui-contract/b2-tokens.json` `groups.order`와 `--b2-group-<이름>`만 읽는다(`Identity.tsx`). U8 확인 뒤 색을 바꿔도 토큰만 고치면 된다. 색 번호 해석은 `groups/Orb.tsx` `orbIndex`를 그대로 쓴다(V9에 ds로 옮김).
- 그 밖: 토스트는 6초(`--dur-toast`) 뒤 사라지되 포인터나 초점 중 하나라도 있으면 멈추고 둘 다 없을 때만 다시 센다(WCAG 2.2.1). 팝오버는 아래, 위 어디에도 들어가지 않으면 더 넓은 쪽에 맞춰 줄이고 목록만 스크롤하며(검색 칸과 아래 단추는 남음), 양쪽 다 160px 미만이면 화면 안으로 끌어온다(`popoverSpot`). 선택기 단추의 이름은 라벨과 지금 값이다(`aria-labelledby`, 예: “그룹 우리집”). 달력은 B2처럼 모든 언어에서 월요일부터. 닫힘 애니메이션은 시안의 `.leaving`(morph.js) 대신 `components/exitGhost.ts`의 마지막 프레임 사본 + `[data-state='closing']`, 모션 줄이기면 사본 없음.
- **V2 선결 과제(클래스 충돌)**: 옛 앱 CSS가 B2와 같은 이름을 전역으로 쓴다: `.btn`, `.icon-btn`, `.field`, `.seg`, `.toast`, `.num`(base.css), `.panel`(layout.css), `.day`, `.days`(schedules.css), `.orb`, `.opt`(groups.css), `.dlg-layer`, `.scrim`(components.css). 같은 문서에 둘 다 있으면 서로 섞인다. V2에서 플래그가 켜졌을 때 옛 CSS를 읽지 않게 하거나(옛 화면을 v4 셸 안에 띄우는 계획 V2와 충돌) 옛 CSS를 레이어(`@layer legacy`)나 범위로 묶는 방법을 정해야 한다.

### 3.5 V2 구현 기록 (2026-12-10, 브랜치 `web-v4`)

- **옛 CSS와 B2 이름 충돌(3.4 선결 과제)**: 사용자 결정대로 옛 CSS를 레이어로 묶었다. `theme/legacy.css`가 생성 토큰과 옛 스타일시트 11개를 순서대로 `@layer legacy`에 넣는다(`main.tsx`는 이것 하나만 읽음). 플래그가 꺼져 있으면 페이지에 다른 것이 없어 값이 하나도 바뀌지 않는다(master와 앱 32개 상태 계산값, 등록 속성, 스크린숏 비교). 생성 토큰도 같은 레이어에 넣어야 했다(옛 CSS가 그 변수 일부를 다시 정의).
- **플래그가 켜졌을 때 서로 닿지 않게**(`v4/isolate.css`, `v4/v4.css`): v4 요소는 B2 규칙보다 먼저 `all: revert`로 모든 선언을 브라우저 기본으로 돌린다(레이어보다 강하고 B2보다 약함). SVG는 뺐다(그리기 값이 표시 속성이라 되돌리면 지워진다). 옛 UI(`[data-v3]`: 아직 옮기지 않은 화면을 감싼 영역, 로그인 화면, 옛 대화상자와 울림 화면)는 `all: revert-layer`로 legacy 레이어만 본다(id 무게로 B2보다 강함). 증명: 카탈로그를 옛 CSS 있이/없이 열어 모든 요소의 계산값이 같고, 옛 일정 화면이 v4 틀 안에서도 글자, 색, 테두리, 간격이 옛 틀과 같다(`e2e/v4/isolation.spec.ts`).
- 옛 띠(`layout/Bands` 소유자 8곳)와 토스트(`layout/Toaster`)는 마크업을 그대로 두고 v4에서 B2 모양으로 그렸다(`v4.css` 끝, 옛 `btn-*` 단추 이름도). 띠 소유자를 B2 마크업으로 바꾸는 일은 각 화면 단계에서 한다.
- **틀**(`v4/Shell.tsx`, 플래그 켜졌을 때만 읽는 청크): 1024 이상 사이드바, 600~1023 레일, 600 미만 위 막대 + 탭 막대. 접기 단추와 서랍은 없다. 사이드바 끝에 이 브라우저 울림(켜졌을 때), 계정(이니셜, 이름, 메뉴: 도움말, 로그아웃). 주 판 맨 위에 알림 차단 띠와 띠 스택, 그다음 화면. 라우트, 제목, 화면 이동 뒤 제목 초점은 `App.tsx`의 기존 규칙을 그대로 쓴다.
- **아직 옮기지 않은 화면**: 주 판 안 `.v3-page[data-v3]`에 그대로(사이드 피크 자리 포함). 옛 틀(.shell)이 주던 변수와 글자 설정은 `v4/bridge.css`.
- **계정 화면**(`v4/AccountScreen.tsx`): 프로필, 언어(U7: 계정 설정 `PATCH /account/preferences`, 모든 기기, 이 페이지 언어도 바뀜), 시간 형식(12/24), 시간대(읽기, 앱에서 바꿈), 화면 테마(이 브라우저), 내보내기와 로그아웃, 도움말과 정책, 계정 삭제 2단계(넘겨받을 사람과 삭제의 뜻, 그다음 Google 재확인). 로직은 첫 커밋에서 뺀 훅(`useExport`, `useAccountDeletion`, `useDeletionSteps`)이고 재확인 대화상자는 B2(`useRecentSignIn`에 대화상자를 넘김).
- **겹침 엔진 보완**: 모달 대화상자 안의 선택기는 대화상자 층 안에 열린다(대화상자가 페이지의 `#pop-root`를 inert로 만들기 때문). 브라우저 시험: 팝오버와 시트, 초점 복귀, Esc 순서(`e2e/v4/dialog-pickers.spec.ts`).
- 문구: `web.acc.saveFailed`, `web.acc.allDevices`(ja 포함). 개발 목업이 `PATCH /account/preferences`를 받는다.
- 계획과 다르게 한 것: 시간대 바꾸기는 넣지 않았다(U7은 언어와 시간 형식만). 띠 소유자의 마크업은 그대로 두고 v4 CSS로 그렸다. 계정 화면의 시간대 줄은 B2 시안의 콤보박스 대신 글자.
- **리뷰 반영(2026-12-10)**:
  - 이 브라우저 울림(`RingRuntime`)은 라우트와 틀(플래그 분기)보다 위에 한 번만 둔다(`App.tsx`). 띠 공급자도 그 위로 올리고 틀 안의 것은 바깥 것을 쓴다(`layout/Bands`). 옛 화면과 v4 화면을 오가도 스케줄러와 소리가 다시 시작하지 않는다(`e2e/ringing.spec.ts`).
  - 로그인한 동안 화면 언어는 계정 언어다(PRD 개정 16, 플래그와 무관, 재리뷰에서 정한 규칙). 세션 동안만 적용하고 브라우저 저장값(`larmu.lang`)에는 쓰지 않는다. 다른 기기에서 바꾼 것도 프로필을 다시 읽을 때 따라간다(`I18nProvider.follow`). 계정 화면에서 직접 바꾼 경우에만 저장값도 바꾼다. 로그아웃하면 브라우저 언어(저장값, 없으면 브라우저 기본)로 돌아가고 랜딩도 그 언어로 간다(`browserLang`). 고정 언어(테스트, 카탈로그)는 그대로. 개발 목업의 계정 언어는 페이지가 열린 언어(`&accountLang=`로 바꿈).
  - 계정 화면의 언어 선택기는 페이지 언어 하나를 보이고, 바꾼 값은 PATCH 응답으로 정한다. 프로필을 다시 읽지 못해도 선택기와 화면이 같고 다음 변경은 응답의 리비전으로 보낸다.
  - 600 미만에서 토스트는 탭 막대 위에 뜬다(틀이 탭 막대 높이를 안전 영역까지 재서 `--v4-tabbar-top`으로 준다).

### 3.6 V3 구현 기록 (2026-12-10, 브랜치 `web-v4`)

- **훅 빼기(첫 커밋, 동작 변화 없음)**: `schedules/useSchedules.ts`(투영과 이 페이지의 쓰기, 분 시계, 목록과 주간, 피크와 작업 사본, 이탈 확인, 저장, 켜기, 참여, 동의 철회, 소리, 409 비교, 삭제와 실행 취소), `schedules/useAlarmEditor.ts`(편집 상태, 시간대 선택지, 다음 울림, 기기 적용 상태와 다시 보내기), `ConflictDialog`의 `useConflictView`. 옛 화면과 v4 화면이 같은 훅을 쓰고 옛 테스트는 그대로 통과한다.
- **화면**(`v4/SchedulesScreen.tsx`): 머리(제목, 목록/주간, 600 미만에만 `새 일정`), 오늘 띠(다음 울림, 남은 시간, 납작한 궤도: 오늘 울릴 알람이 별, 해는 지금. 서버가 준 시각을 계정 표시 시간대로 그리기만 한다), 새벽(0~6시), 아침, 낮, 밤(18시~)으로 나눈 행 목록(시각, 이름 = 편집 열기, 반복, 그룹, 다음 울림, 켜기나 내 참여 스위치. 주 영역이 720 미만이면 두 줄), 빈 상태, 오류(다시 시도), 로딩 뼈대.
- **편집기**(`v4/ScheduleEditor.tsx`): 시각(spinbutton), 이름, 반복 요일(계정 지역의 주 시작), 한 번 알람의 날(보기만), 그룹, 시간대(검색 콤보박스), 켜기나 내 참여, 알람음(미리듣기 목록), 스누즈 간격, 이 브라우저에서 울리기, 해제와 스누즈 범위와 원격 받기(읽기, `끄기`만), 다음 울림 3개, 기기별 적용 상태(아이콘 + 글자, 실패면 `다시 보내기`), 삭제와 취소와 저장. 그룹 일정 삭제 확인과 버리기 확인은 B2 확인 대화상자, 409 비교는 B2 대화상자(`v4/ConflictDialogV4.tsx`).
- **편집기 자리**: 1024 이상은 틀의 세 번째 칸(인스펙터, 모달 아님. `Shell`의 `insp-slot`에 portal), 600~1023과 높이 480 미만 창은 겹쳐 뜨는 패널(모달, 최대 420), 600 미만은 전체 화면. 폭이 바뀌어도 같은 요소라 입력 중인 칸의 초점이 남는다. 열면 제목으로, 닫으면 연 행으로 초점(옛 SidePeek 규칙). 1280 이상에서 아무것도 열지 않으면 오늘 목록과 단축키를 보인다(1024~1279는 편집할 때만 세 칸, U12).
- **단축키(U9 (a))**: N과 Alt+N은 새 일정(틀 어디서나, 입력 중이거나 대화상자, 선택기가 열려 있으면 아님. 일정 화면 밖이면 일정으로 가서 연다), Ctrl+Enter는 편집기 안에서 저장, Esc는 편집기 닫기(바뀐 게 있으면 묻는다). 사이드바 맨 위에 `새 일정` 단추(레일은 아이콘만).
- **주간**: V4까지 옛 주간을 v4 화면 안에 옛 스타일시트로(`data-v3`) 보인다. 일정을 누르면 v4 편집기.
- 문구: `web.newAlarm`, `web.tod.*`, `web.today.orbit`(.one), `web.today.none`, `web.kbd.title`, `web.p.date`(ja 포함). 개발 목업: `DELETE /alarms/{id}`, 그룹 일정 만들기, 소리와 스누즈 간격 저장, 알람마다 다른 회차 ID.
- **계획과 다르게 한 것**:
  - **한 번 알람의 날짜**: 5.1은 기능이 있고 컨트롤만 바꾼다고 적었지만, 웹과 앱(공용 `EditorModel.rule`) 모두 한 번 알람은 그 시각의 다음(오늘, 지났으면 내일)이고 날짜를 고르지 않는다. 웹만 날짜를 고르게 하면 플랫폼마다 규칙이 갈라지므로 v4는 그 날을 보여만 준다(달력 없음).
  - **그룹**: 5.1은 `같음`이라 적었지만 지금 웹은 개인 일정만 만들었다. V3 정의대로 새 일정에서 내가 소유자나 관리자인(닫히지 않은) 그룹을 고를 수 있게 했다. 웹에서 그룹 일정 만들기가 새로 생긴 것이다(서버는 웹 세션에도 허용, 만든 사람도 참여는 꺼짐으로 시작). 이미 있는 일정의 그룹은 바꾸지 않는다(API에 없음).
  - **스누즈 간격**: 시안의 1~30분 슬라이더 대신 5, 10, 15분 세그먼트(공용 `Participation.SNOOZE_MINUTES`). 알람음처럼 바꾸면 바로 참여 쓰기로 저장하고, 새 일정은 저장한 뒤에 보인다.
  - 기기 적용 상태는 행에서 빼고 편집기에만 둔다(시안 행에 없음, 5.2대로).
  - 시안 사이드바의 그룹별 표시 필터는 V3 정의에 없어 넣지 않았다(U12의 위치 결정만 있음).
- **리뷰 반영(2026-12-10)**:
  - 모달은 켜져 있는 동안 자기 층에 `data-modal-layer`를 단다(`a11y/useModal`). 선택기는 이 표시가 있는 가장 가까운 층 안에 열린다(`ds/Overlay` `popRoot`). 대화상자, 시트, 화면 위에 뜬 편집기가 같은 규칙이고, 넓은 창에서 먼저 만든 `#pop-root`가 inert여도 좁은 편집기의 선택기가 눌린다.
  - 다른 대화상자가 편집기 위에 떠 있는 동안(버리기 확인, 비교, 시트) 폭이 바뀌어도 편집기 표시 방식은 그 대화상자가 닫힐 때까지 기다린다(`useModalCount`). 편집기가 모달 스택 맨 위로 올라가 확인창을 inert로 만들지 않는다.
  - 편집기의 기기별 적용 상태는 내 참여의 리비전이 바뀌어도(참여, 소리, 스누즈 간격) 다시 읽는다(`useAlarmEditor`, 옛 피크도 같은 훅이라 같이 고쳐진다).
  - v4 화면은 `/plan`을 오늘 0시(계정 표시 시간대)부터 7일 뒤까지 요청한다(서버는 이미 `from`, `to`를 받음, 서버 변경 없음). 오늘 이미 지난 회차도 궤도와 인스펙터에 보인다. 옛 화면의 요청은 그대로(서버 기본, 지금부터).
- **V3 남은 이슈(V4 착수 때)**: 오늘 이미 지난 회차는 알람의 지금 상태(꺼짐, 울린 한 번 알람, 참여 안 함)와 상관없이 궤도와 인스펙터에 지난 것으로 보인다. 앞으로 올 회차만 나에게 울리는 알람으로 거른다.

### 3.7 V4 구현 기록 (2026-12-10, 브랜치 `web-v4`)

- **주간**(`v4/WeekView.tsx`): 옛 `WeekCalendar`와 같은 규칙. 서버가 준 회차를 서버가 말한 표시 날짜에 놓고(웹은 계산하지 않음), 참여하지 않은 알람은 `꺼진 일정도 보기`를 켰을 때만, 다른 시간대 알람은 이름(읽기)에 그 시간대와 현지 시각. 요청 창도 같다(주 앞뒤로 하루, 9일).
- **격자**(주 영역 560 이상): 요일 7열 × 24시간(시간당 44px, 스크롤), 머리에 요일과 날짜(오늘 강조), 오늘 열에 지금 시각 선과 해(1분마다), 처음에는 지금보다 한 시간 반 앞(다른 주는 5시 반)이 보이게 스크롤. 빈 곳 위로 포인터를 움직이면 `+ 시각`(15분 단위) 안내가 따라오고, 누르면 그 요일과 시각의 새 일정이 열린다(열린 그대로 저장 가능, `useSchedules.openNew`).
- **주 이동**: 머리의 이전 주, 다음 주, `오늘`(이번 주로, 이번 주면 비활성). 주 이름은 바뀌면 읽힌다(`aria-live`). 훅의 `weekShift`(옛 화면은 이번 주 고정).
- **좁을 때**(560 미만): 요일 띠(탭, ← → Home End, 이번 주면 오늘 먼저)와 고른 날의 목록. 빈 날은 `일정 없음`.
- **말줄임 이름(U10)**: 모든 일정 칸에 툴팁(시각과 전체 이름, 마우스와 키보드 초점).
- **틀**: 앱의 `.page-in` 감싸개가 주 패널 높이를 이어 받는다(`v4.css`). 주간은 주 패널 안에서 스크롤한다.
- 문구: `web.week.prev`, `web.week.next`(ja 포함).
- **계획과 다르게 한 것**:
  - **일정 칸 크기**: 시안은 22px이지만 저장소 규칙(누르는 영역 44, U5)대로 보이는 높이 36, 누르는 영역 44(위아래 4px 가상 요소). 누르는 영역이 겹치지 않게, 가까운 두 일정은 격자가 넓으면(열 96px 이상) 반쪽씩 나란히, 아니면 뒤의 것을 아래로 민다(`place`). 반쪽 칸에는 시각만 보이고 이름은 툴팁과 읽기 이름에 있다.
  - 빈 곳을 눌러 만들기는 마우스(포인터) 기능이다. 키보드는 N.
  - `꺼진 일정도 보기`(옛 주간의 참여 안 함 보기)는 시안에 없지만 옛 동작이라 격자 위에 둔다.

---

## 4. 테스트 전략

### 4.1 원칙

- 화면 로직은 훅으로 빼므로 기존 단위 테스트가 회귀 방지선이다. 훅 빼기 커밋은 테스트를 바꾸지 않고 통과해야 한다.
- 새 화면 테스트는 역할과 이름(`getByRole('button', { name: t('…') })`)으로 쓴다. 이름은 `strings.json` 키에서 오므로 문구를 바꿔도 키가 같으면 테스트가 따라온다.
- 클래스 셀렉터는 B2 클래스 이름만 쓴다(디자인 시스템 이름이라 안정적이다). `data-testid`는 지금처럼 쓰지 않는다.

### 4.2 기존 e2e 셀렉터 영향

| 셀렉터 | 쓰는 곳 | v4에서 |
| --- | --- | --- |
| `getByRole` 382곳 | 전체 | 이름이 같으면 대부분 그대로. 표(`role=table`)가 행 목록(`role=list`)으로, 서랍 메뉴 단추가 탭 막대로 바뀌는 곳은 고친다 |
| `.peek`, `.peek-title`, `.peek-top`, `.peek-layer`(15) | schedules, manage | 인스펙터를 `role="complementary"`(이름: 편집 제목) 또는 겹침 패널 `role="dialog"`로 찾는다 |
| `.nav-tip`, `.web-top`, `.web-nav`, `.rail-toggle`, `.top-help`, `.shell`(15) | nav | `nav.spec.ts`는 서랍과 접기 규칙을 시험한다. v4에는 서랍과 접기 단추가 없으므로(사이드바/레일/탭 막대가 폭으로 정해짐) **새로 쓴다**: 폭 360/390/600/768/900/1024/1200/1280/1440에서 틀 종류, 탭 막대 초점 순서, 현재 화면 `aria-current`, 링크 뒤 제목으로 초점 |
| `.band-slot`, `.wband`, `.bands-more`, `.missed-list`(10) | ringing, manage | B2 띠 이름(`.band-wrap`)으로. 띠는 `role="status"`/`alert` 유지 |
| `.tip`, `.tip-host`, `.infotip-pop`(9) | nav, copy | B2 `.tip`(이름 같음), InfoTip은 툴팁 또는 도움말 대화상자로 |
| `.qr-img`, `.si-open`, `.sched-panel`(3) | login, schedules | v4 구조에 맞춰 |
| `.lp-*`, `.site-*`(약 50) | landing, caddy, og | 변화 없음(V0의 토큰 이동만) |
| `#id` 27곳 | 여러 곳 | 하나씩 확인 |

운영 방법:
- V2~V7: 각 단계에서 그 화면의 spec을 v4판으로 복사(`e2e/v4/*.spec.ts`, 플래그를 켠 `test.use`)하고 옛 spec은 그대로 둔다. LXC 자원 때문에 e2e는 단계별로 그 화면 spec 두 벌만 돌린다(`larmu-heavy`).
- V8: 모든 v4 spec과 `responsive.spec.ts`(v4 기본값)를 한 번에 돌린다.
- V9: 옛 spec 삭제, `e2e/v4/`를 `e2e/`로 옮긴다.
- `responsive.spec.ts`의 검사 자체(넘침, 44px, 이름 없는 컨트롤)는 그대로 쓰고 폭 목록에 1280을 더한다(인스펙터 상시 경계).

### 4.3 단계별 검증 명령

- 모든 단계: `pnpm -C web build`, `pnpm -C web test`, `pnpm -C web test:gen`, `node ui-contract/scripts/strings.mjs --check && node ui-contract/scripts/check-tokens.mjs`.
- 문구 키를 더한 단계: 위 strings 검사, ja 번역(`l10n/ja.json`) 포함(ja는 shipped).
- API 타입을 건드린 단계(계획상 없음, U7이 열리면 `updatePreferences` 사용): `:server:test` 바로 뒤 `pnpm -C web test:contract`.
- e2e는 4.2대로 해당 spec만, V8에서 전체.
- 시각 확인: 시안 도구 `tools/capture.mjs` 방식으로 v4 화면 연락 시트(1440 라이트/다크, 1024, 390 라이트/다크)를 단계마다 찍어 보고에 붙인다. 픽셀 비교 테스트는 두지 않는다(유리와 하늘 때문에 흔들린다).

---

## 5. 시제품과 실제 기능(PRD) 차이

### 5.1 시제품에만 있거나 PRD와 다른 것

| 시제품 | PRD와 지금 웹 | 처리 |
| --- | --- | --- |
| 울림 화면에서 그룹 알람을 끄면 5초 보류 링과 `나만 끄기` | 6.5, 4절 150행, FR-029: 웹 범위는 `이 브라우저만`(기본)과 `내 기기 모두`(보조), 그룹 전체 없음 | **뺀다**. `--dur-hold` 토큰과 보류 링 그림도 옮기지 않는다 |
| 계정 화면에서 언어와 시간 형식을 바꿈 | 지금 웹은 읽기 전용(`AccountPage` `Prop`). API(`PATCH /account/preferences`, `updatePreferences`)는 있고 웹 UI만 안 쓴다. PRD 4절은 “계정/데이터 관리”로만 적음. 점검 보고(2026-12-03)가 로그인 뒤 언어 변경 공백을 지적 | 결정 U7 |
| 명령 팔레트(Ctrl+K, /), 단축키 N, Alt+N, W, L, ?, Ctrl+Enter, 울림 Enter, S | 없음 | 결정 U9 |
| 시간대 콤보박스, 소리 미리듣기 목록, 다시 울림 슬라이더, 한 번 알람 달력 | 기능은 있음(지금은 네이티브 선택기와 입력) | 같은 값을 새 컨트롤로 |
| 그룹 칸에 내가 관리할 수 있는 그룹만 | 같음 | 그대로 |
| 모든 일정 삭제 뒤 실행 취소 토스트 | 개인 알람만 실행 취소(같은 규칙으로 새로 만듦). 그룹 알람은 모든 멤버에게 가므로 먼저 확인 대화상자, 실행 취소 없음(`SchedulesPage` 298행) | 지금 규칙 유지 |
| Google 로그인 오버레이(FedCM 흉내), QR 확인 숫자와 승인 시뮬레이션 | 실제: GIS 단추와 FedCM(`session/fedcm.ts`, `gis.ts`), QR은 앱이 숫자 셋 중 하나를 골라 승인(FR-032) | 흉내는 버리고 실제 흐름에 B2 겉모양만. Google 단추는 Google 렌더 단추 그대로(브랜드 지침, CSP 허용 범위 유지) |
| 그룹 색 3색 + 개인 | 6색(서버 저장 번호 0~5) | 3색 추가(U8) |
| 시뮬레이션 패널, `처음으로`, `시간 ×60` | 없음 | 옮기지 않음. 상태 확인은 dev mock(`?mock=`)과 카탈로그로 |
| 지금 시각 고정(12월 9일 16:40), 한국어 가짜 데이터 | 서버 projection과 실제 시계 | 웹은 서버가 계산한 다음 회차와 현지 표시값만 보인다(PRD 4절). 궤도의 별과 해 위치는 그 값으로만 그린다 |
| 오른쪽 아래 `시안 A/B/C` 도구 | 없음 | 옮기지 않음 |

### 5.2 PRD와 지금 웹에 있는데 시제품에 없는 것 (v4에 넣어야 함)

| 기능 | 근거 | 들어갈 곳(단계) |
| --- | --- | --- |
| 알람별 참여 켜기/끄기, 내 소리(참여 쓰기) | FR-005, sound-plan 7, `participation.ts` | 편집 인스펙터 그룹 알람 절(V3), 그룹 알람 탭(V5) |
| 해제/스누즈 원격 수신 동의 읽기 전용 + 철회만 | 4절 150행, FR-029 | 편집 인스펙터(V3) |
| 알람별 기기 적용 상태(저장 대기, 서버 저장, 전달됨, 적용됨, 실패, 꺼짐, 확인 전) | 4절 기기 행 | 편집 인스펙터(V3), 아이콘 + 글자 |
| 알람별 `이 브라우저에서 끄기` | 4절 150행 | 편집 인스펙터(V3) |
| 충돌 대화상자(다른 기기에서 먼저 바뀜) | 6.4, `ConflictDialog` | V3 |
| 그룹 현황 탭(현재 회차 응답, 허용된 것만) | 4절 함께 행 | V5 |
| 응답 공유 켜기/끄기 | `GroupAlarms` `setSharing` | V5 |
| 승계 미리보기(“나가면 ○○님이 소유자가 돼요”) | 개정 13, `succession-preview` | V5(시제품의 넘겨받을 사람 고르기에 미리보기 문구) |
| 공개 초대 페이지(미리보기, 로그인/가입 뒤 수락, 앱에서 열기) | FR-005, 개정 8, 초대 열기 결정 | V5 |
| 웹 가입(이름 확인 후 계정 만들기) | FR-026 | V7 |
| 다른 브라우저 로그인으로 로그아웃된 사유 띠와 재로그인 안내 | FR-031, `ReplacedBand` | V2(띠), V7(로그인 화면) |
| 로그인 화면 웹 로그인 한도 한 줄 | FR-031 | V7 |
| 인앱 브라우저 안내 | `InAppNotice`, e2e `inapp.spec.ts` | V7 |
| 모바일 브라우저: 울림 설정과 그 안내 없음, 관리만 | 4절 150행, e2e `responsive.spec.ts` 185행 | V2(셸의 보조 울림 상태), V6. 시제품 390 화면은 울림 스위치를 보이므로 다르다 |
| 울림 설정 3단계의 권한 거부 시 브라우저별 되돌리는 법, 탭 잠재우기 예외 안내 | 4절 150행, `RingSetupDialog`, `browserName.ts` | V6 |
| 기기 다시 맞추기(resync) | `resyncDevice` | V6 |
| 여러 탭 중 한 탭만 울림(리더), 놓친 알람 띠, 스누즈 끝 재울림, 리더 탭 닫힘 이어 울림 | FR-030, `ringing/leader.ts`, `RingRuntime` | 로직 그대로, 겉모양만(V2 띠, V6 울림 화면) |
| 스누즈 남은 횟수와 `내 기기 모두`의 온라인 전용 | FR-030, `RingScreen` | V6 |
| 연결 띠(SSE 끊김, 다시 연결) | `ConnectionBand` | V2 |
| 도움말 페이지 | `help/help.tsx` | V2(셸의 도움말 진입), 단축키 도움말은 U9 |
| 브라우저 알림 본문에 알람 이름만 | 4절 156행 | 변화 없음(확인만) |
| 계정 내보내기 진행 상태, 삭제 진행 상태와 소유 그룹 정리 | FR-019, `ExportPanel`, `DeletePanel` | V2 |

---

## 6. 접근성과 성능 기준 (V8 병합 조건, 각 단계는 자기 화면 범위)

### 6.1 접근성

- 글자 대비 4.5:1 이상(유리 판을 하늘 세 지점에 합성한 색, 고름/호버/눌림/위험 면, 불투명 면, 반전 면, 울림 하늘과 받침). 비활성 글자만 예외. `check-b2-tokens.mjs`가 토큰으로, V8의 계산값 검사가 실제 화면으로 확인한다.
- 포커스 링 3:1 이상(모든 바탕: 하늘 세 지점, 유리 합성, 불투명, 고름, 반전). 라이트는 1.2의 `#A8411A`.
- 그룹 구슬, 상태 아이콘, 스위치 트랙 등 정보를 주는 비텍스트 3:1. 색만으로 상태를 말하지 않는다(아이콘 + 글자).
- 터치 목표 44px(U5 결과에 따라 시각 크기와 누르는 영역을 따로 잴 수 있음), 인라인 글 링크 예외.
- 200% 확대(1440 → 720×450)와 360, 390 폭에서 가로 넘침 0, 잘림 0. ko, en, ja, 의사 언어 en-XA로 확인.
- 키보드: README “키보드” 표 전부, 모든 겹침의 Esc와 초점 복귀, 시트는 모달(1.2), 화면 이동 뒤 제목으로 초점.
- 화면 읽기: 역할(listbox, combobox, radiogroup, grid, menu, tablist, switch, spinbutton, dialog, alertdialog), 토스트와 띠는 live region, QR 남은 시간은 1분 단위로만 읽힘.
- 모션 줄이기: 시스템 설정과 `:root.reduce-motion`, 지속 1ms, 페이드 120ms, 반복 멈춤, 이동 0. 울림 화면의 하늘 밝아짐과 해 떠오름과 숨쉬기도 멈춘다.
- 강제 색 모드(Windows 고대비): 유리와 그라데이션이 사라져도 판 경계와 포커스와 선택이 보이게 `@media (forced-colors: active)` 처리. 시안에는 없다(새로 더함).
- 실기기 스크린 리더(데스크톱 NVDA 또는 Orca 하나, 휴대폰 브라우저 TalkBack 하나)는 V8에서 실기 결과로 따로 적는다. LXC 헤드리스 결과와 섞지 않는다.

### 6.2 성능

- 프레임: 시안 녹화와 같은 10개 흐름을 LXC 헤드리스 Chrome(SwiftShader)에서 재서, 애니메이션 중 프레임 간격 중앙값 16.7ms, 95%값 33.4ms 이하. 유리 흐림은 정지 상태에서만(2.1).
- 시계: 1분에 한 번만 다시 그림, 그 사이는 transform만. React 전체 리렌더를 1초마다 하지 않는다.
- 번들: V0에서 지금 첫 진입 청크와 화면별 청크 크기(gzip)를 기록하고, V8에서 첫 진입 청크 증가 20KB 이하. 화면별 지연 로드는 지금처럼(`routes.tsx`). 새 런타임 의존성 0.
- 글꼴: Pretendard 하나(지금과 같음), ja/zh는 시스템 글꼴.
- 브라우저 기능: 컨테이너 쿼리, `:has()`, `inert`는 필수(결정 U11의 지원 범위 안에서 모두 지원). View Transitions(테마 교차 페이드)는 있으면 쓰고 없으면 바로 바꾼다. `@property`와 `linear()`는 지금처럼 대체값을 둔다.

---

## 7. 위험

| 위험 | 영향 | 대응 |
| --- | --- | --- |
| 옛 화면과 새 화면을 동시에 유지하는 기간이 길어짐 | 버그 수정을 두 번 함 | 로직은 훅 하나(3.1). V2~V7 사이 옛 화면에는 기능 추가를 멈춘다(버그 수정만) |
| 공용 CSS(`ds/b2-base.css`)로 사이트가 바뀜 | 랜딩 회귀 | V0에서 사이트 e2e(`landing.spec.ts`, `copy.spec.ts`, `i18n-sheets.spec.ts`) 통과 조건. 앱 전용 규칙은 `.v4` 아래로 |
| 1024~1279에서 인스펙터 때문에 주 영역이 좁음 | 목록이 340px까지 줄어듦 | 시안 규칙(그 폭에서는 편집할 때만 세 칸) 유지, 데스크톱 D1과 함께 확정(U12) |
| 바텀시트가 OS 선택기를 대신함 | 휴대폰 접근성 익숙함 상실 | 시트 모달 규칙(1.2), V8 실기기 TalkBack 확인 |
| 그룹 색 3색 추가가 대비를 깸 | 구슬과 그룹 이름 색 | 추가 색도 `check-b2-tokens.mjs`에 넣고 3:1(구슬), 4.5:1(글자로 쓰면) 검사 |
| 문구 키 증가와 ja 번역 | ja가 shipped라 en 폴백이 보임 | 단계마다 새 키는 ja까지 같은 커밋 묶음에서. 지금 키(`web.*` 475개)를 먼저 재사용 |
| 시안 녹화 성능은 LXC 소프트웨어 렌더링 값 | 실제 저사양 노트북과 다를 수 있음 | V8 실기 측정(사용자 PC 하나)을 따로 적음 |
| 플래그 판정 오류로 운영 사용자가 반쯤 만든 v4를 봄 | 혼란 | 기본값은 빌드 변수로만 켬, `?ui=v4`는 사용자가 직접 붙여야 함, V2~V7 배포 전 플래그 꺼짐 e2e 한 번 |
| LXC 디스크와 메모리 | 빌드 실패 | 모든 Gradle, e2e, docker는 `larmu-heavy`로 순차. 단계별 e2e는 해당 spec만 |

---

## 8. 사용자 결정 항목 (2026-12-10 모두 결정됨)

| ID | 질문 | 선택지 | 권장 | 결정 |
| --- | --- | --- | --- | --- |
| U1 | 교체 방식 | (a) 플래그 + 화면별 이동, V8에서 한 번에 전환 (b) 플래그 없이 화면 단위로 바로 운영 | (a). 운영에서 두 디자인이 섞이지 않는다 | 결정됨(2026-12-10): (a) |
| U2 | B2 토큰 원본 위치 | (a) `tokens.json`에 절 추가 (b) `ui-contract/b2-tokens.json` (c) 웹 전용 | (b). 데스크톱 넓은 배치가 같은 값을 쓴다 | 결정됨(2026-12-10): (b) |
| U3 | CSS 변수 접두사 | (a) `--b2-` 유지 (b) 옛 토큰 삭제 뒤 접두사 제거 | (a) | 결정됨(2026-12-10): (a) |
| U4 | 랜딩이 B2와 다르게 정한 것을 B2 원본에 반영 | (a) 원본에 반영, 사이트 덮어쓰기 삭제 (b) 원본은 두고 앱도 덮어쓰기 | (a). 1.2 표 전체(포커스, 44, 시트 모달, 위 막대, 스크롤바, 글꼴, 초기화 범위) | 결정됨(2026-12-10): (a) |
| U5 | 작은 컨트롤(세그먼트, 탭, `btn.sm`, 시각 ± 단추, 지금 32px) | (a) 모두 44 (b) 보이는 크기 36, 누르는 영역 44(가상 요소로 넓힘), `responsive.spec.ts`가 누르는 영역을 재게 고침 (c) 600 미만만 44, 600 이상은 32 | (b). 넓은 화면 밀도는 지키고 규칙(44)은 누르는 영역으로 지킨다 | 결정됨(2026-12-10): (b) |
| U6 | 시안 브랜치 병합 | (a) `design/web-v4/` 전체(A, B, C, B2, tools)를 master에 (b) B2와 tools만 (c) 병합하지 않고 `b2-tokens.json`의 `source`에 커밋 해시만 | (b). 원본 대조와 도구가 master에 있어야 하고, A, B, C는 기록용이라 브랜치에 남긴다 | 결정됨(2026-12-10): (b) |
| U7 | 웹 계정 화면에서 언어와 시간 형식 바꾸기 | (a) 허용(이미 있는 `PATCH /account/preferences`, 모든 기기에 반영) (b) 지금처럼 읽기 전용 | (a). 서버 변경 없음. PRD 4절 웹 행에 “계정 언어와 시간 형식 변경” 한 줄 개정 필요 | 결정됨(2026-12-10): (a), PRD 개정 16 |
| U8 | 그룹 색 6색 | (a) B2 언어로 3색 추가 디자인(Planning이 `orb.palette` 3~5에서 뽑아 대비 맞춤, 시스템 페이지에 전시 뒤 확인) (b) B2 3색만 쓰고 번호를 접음 | (a). 서버에 저장된 색 번호가 모든 기기에서 같아야 한다(PRD 4절) | 결정됨(2026-12-10): (a), 새 3색은 시스템 페이지 전시 뒤 사용자 확인 |
| U9 | 명령 팔레트와 한 글자 단축키 | (a) V3에 N, Alt+N, Ctrl+Enter, Esc만, 팔레트와 W, L, ?는 V10 (b) 전부 V3~V6에 (c) 안 함 | (a). 데스크톱 D5와 같은 순서 | 결정됨(2026-12-10): (a) |
| U10 | 주간에서 이름 말줄임(1440 + 인스펙터, 칸 약 100px) | (a) 칸에 올리거나 초점이면 툴팁 (b) 그 폭에서 인스펙터 접기 | (a) | 결정됨(2026-12-10): (a) |
| U11 | 지원 브라우저 | (a) Chrome, Edge, Firefox, Safari 최근 2개 판 + Firefox ESR (b) 더 넓게 | (a). 컨테이너 쿼리, `:has()`, `inert`가 모두 된다 | 결정됨(2026-12-10): (a) |
| U12 | 1024~1279 인스펙터, 600~1023 레일의 그룹 필터 위치 | 인스펙터: 시안대로 편집할 때만 세 칸. 필터: (a) 주 영역 머리의 필터 메뉴 (b) 레일에서는 필터 없음 | 인스펙터는 시안대로, 필터는 (a). 데스크톱 D1(600/1024)과 같은 경계 | 결정됨(2026-12-10): 인스펙터는 시안대로, 필터는 (a) |
| U13 | 배포 시점 | (a) V0~V7은 다른 배포에 묶어 플래그 꺼짐으로, V8에서 v4 공개 배포(승인 받음) (b) 단계마다 따로 배포 | (a). 배포 승인은 V8 때 다시 받는다 | 결정됨(2026-12-10): (a) |

사용자 결정(2026-12-10): U1~U13 모두 권장안. U7은 PRD 4절 웹 행 개정(개정 16), U8의 새 3색(앰버, 로즈, 블루)은 B2 시스템 페이지에 전시해 사용자 확인을 받는다.

결정 없이 진행할 수 있는 것: V0의 생성기와 검사, V1 컴포넌트(U5만 먼저 필요), 훅 빼기. U1, U2, U4, U5, U6은 V0 착수 전에 필요하다.

---

## 9. 문서와 다른 점, 함께 고칠 문서

- PRD 4절 웹 행: U7이 (a)면 계정 언어와 시간 형식 변경을 더한다. **V0에서 반영(개정 16).** 배치(사이드바, 레일, 탭 막대, 인스펙터)는 PRD에 적지 않아도 된다(데스크톱 계획 D11과 같이 한 줄로 묶을 수 있음).
- `docs/desktop-layout-plan.md`: D1(폭 경계 600/1024)은 웹 v4도 같은 값을 쓰므로 확정 쪽으로, D6(시각 방향)과 W8은 “B2 토큰(`ui-contract/b2-tokens.json`)”으로 갱신. 1024~1279 인스펙터 규칙(U12)을 데스크톱에도 쓸지 W8에서 정한다. **V0에서 반영.**
- `web/src/site/landing/README.md` “B2와 다르게 한 것”: U4가 (a)면 포커스와 44와 시트와 스크롤바 줄이 “B2 원본에 반영됨”으로 바뀐다. **V0에서 반영.**
- `AGENTS.md` 검증 목록: V0 뒤 `node ui-contract/scripts/check-b2-tokens.mjs`(또는 `test:gen` 안에 포함)를 더한다. **V0에서 반영(둘 다).**
- 시안 README의 “문서와 다른 점, 정해야 할 것”: 웹 일정 삭제는 이미 구현되어 있다(`SchedulesPage` `deleteAlarm`, 개인 알람은 실행 취소 토스트, 그룹 알람은 확인 대화상자). 그룹 나가기와 삭제도 구현되어 있다(개정 13). 시안 README의 이 두 줄은 지난 내용이다.
