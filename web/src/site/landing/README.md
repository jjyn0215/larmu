# 운영 랜딩 (시제품 3)

2026-12-02 사용자 결정으로 `design/web-v3/landing-motion/claude3`(앱 하늘 배경, 새 휴대폰 모델)를 운영 랜딩으로 옮겼다. HTML은 `web/scripts/site-pages.mjs`의 `landing()`이 빌드 때 만들고(ko `/`, en `/en/`), 이 폴더는 그 페이지의 스크립트, 스타일, 그림이다.

2026-12-09 사용자 결정(랜딩 개선 1번)으로 컨트롤을 웹 v4 B2 디자인 시스템으로 바꾸고 라이트 모드를 아침 하늘로 다시 그렸다(아래 “B2 디자인 시스템”, “라이트 모드 = 아침 하늘”, 캡처와 도구는 `design/landing-v4/`).

| 파일 | 하는 일 |
| --- | --- |
| `landing.ts` | 상단바, 달 버튼(어둡게), 장마다 바뀌는 하늘, 제목 떠오르기, Lenis 부드러운 스크롤, 3D 시작(한가할 때 또는 첫 스크롤), 라이트/다크 전환(정지 그림의 `<picture>`, 휴대폰 화면) |
| `stage.ts`, `phone.ts` | three.js 무대. 시제품 `stage3d.js`, `phone.js`를 TypeScript로 옮겼고 키프레임과 타이밍은 같다(포스터가 시제품에서 렌더되므로). 휴대폰 화면은 지금 라이트/다크의 캡처 묶음만 받는다 |
| `landing.css` | B2 컴포넌트(`../b2.css`), 랜딩 하늘(`generated/landing-sky.css`, `scripts/landing-sky.mjs`, 하늘 변수 등록 포함. 앱 토큰 `generated/tokens.css`는 더 읽지 않는다), Lenis CSS, 포스터 위치 |
| `heroText.ts` | 히어로 제목 줄 떠오르기와 큰 시계(이 기기의 지금 시각으로 롤링, 분마다 갱신). 결정과 원칙은 `design/landing-text-fx/README.md` |
| `../b2.css`, `../b2ui.ts` | 공개 사이트(랜딩과 정책 페이지)의 B2 컴포넌트와 동작: 버튼, 아이콘 버튼, 언어 선택(listbox, 팝오버/바텀시트), 툴팁, 대화상자, 입력, 포커스 링, 스크롤바. 토큰은 `scripts/site-b2.mjs` → `generated/site-b2.css` |
| `screens/` | 3D 휴대폰과 웹 창에 붙는 화면 캡처. `*-light.webp`가 라이트(앱 낮 하늘 화면) |
| `posters/` | 3D 장면에서 렌더한 정지 그림. 히어로는 첫 페인트(LCP)용, 나머지는 3D가 없을 때(모션 줄이기, WebGL 없음) 글 옆에 보인다. `*-light.webp`가 라이트(`ch8`은 휴대폰 뒷면이라 하나) |
| `badges/` | Google Play 공식 배지(ko `ko_badge_web_generic`, en `en_badge_web_generic`) 원본 그대로. 파일의 투명 여백과 주변 간격으로 배지 높이의 1/4 이상을 비운다 |

## 화면 캡처 목록

실제 앱의 울림 화면(시안 D 구현)이 들어오면 아래 표의 울림 캡처를 앱 캡처로 바꾼다. 휴대폰 캡처는 720×1600 webp, 웹 창은 1280×568 webp다.

| 파일 (`screens/`) | 쓰는 장 | 지금 출처 | 바꿀 것 |
| --- | --- | --- | --- |
| `ring-group.webp` | 히어로, 같은 시각에, 끄는 건 각자(양옆), 인터넷이 끊겨도 | 시안 D `design/ring-ux/shots/D/02-group-online.png` (ring-ux 브랜치) | 앱 그룹 알람 울림 화면 |
| `ring-personal.webp` | 일정은 웹에서(휴대폰) | 시안 D `01-personal.png` (개인 알람 "출근 준비") | 앱 개인 알람 울림 화면 |
| `today.webp` | 끄는 건 각자(가운데, 끈 뒤) | master `CopyDietShots` `02-today-group-hero` (dial-12h 병합본, 다이얼 없음), 위쪽 화면 비율로 자름 | 오늘 화면이 바뀌면 |
| `group.webp` | 받을 알람만 켜세요(스위치는 3D가 그림) | master `CopyDietShots` `04-group` | 그룹 화면이 바뀌면 |
| `together.webp` | 시작은 세 단계 | master `CopyDietShots` `04-together` | 같음 |
| `members.webp` | 시작은 세 단계 | master `CopyDietShots` `04-members` | 같음 |
| `sched-ko.webp`, `sched-en.webp` | 일정은 웹에서(웹 창) | `web/public/site/sched-{ko,en}-1280.webp` (웹 일정 목록) | 웹 일정 화면이 바뀌면 |

바꾸는 순서:

1. 새 캡처를 이 폴더 `screens/`와 `design/web-v3/landing-motion/claude3/src/screens/`에 같은 이름으로 넣는다(시제품은 `ring-group` 대신 `ring.webp`).
2. 시제품에서 포스터를 다시 렌더한다: `cd design/web-v3/landing-motion/claude3 && pnpm build && pnpm preview --port 4319`을 띄우고 `node scripts/posters.mjs`.
3. `claude3/src/posters/*.webp`를 `posters/`로 복사하고, `claude3/src/posters/posters.css`의 숫자를 `posters/posters.css`(클래스 `.lp-hero-still`)에 옮긴다.
4. `pnpm -C web build`, `pnpm -C web test`, 랜딩 e2e(`e2e/landing.spec.ts`, `e2e/v3.spec.ts`)를 돌린다.

## 실제 링크로 바꿀 곳

`web/scripts/site-pages.mjs`의 `DOWNLOADS`다. 값이 `null`인 동안 버튼은 같은 모양으로 보이지만 `href`가 없는 `<a>`(HTML의 자리표시 링크)라서 눌러도 아무 데도 가지 않고 Tab 순서에도 들어가지 않는다. 비활성 표시나 안내 문구는 넣지 않았다(사용자 결정).

| 키 | 버튼 |
| --- | --- |
| `play` | Google Play 배지(히어로, Larmu 받기) |
| `deb` | Linux .deb |
| `appimage` | Linux AppImage |

주소를 넣으면 그 버튼만 보통 링크가 된다(`site.test.ts`가 확인).

스크린 리더에도 링크로 읽히지 않게 그대로 두었다(Gemini 리뷰 9번 판단). 아무 데도 가지 않는 것을 링크라고 읽으면 누르고도 아무 일이 없어서 더 헷갈린다. 지금은 배지 그림의 이름("Google Play에서 다운로드")과 ".deb", "AppImage" 글자만 읽힌다.

## 시안과 다르게 정한 것

- **끈 뒤의 화면**: 시안 D의 끈 뒤 화면(`10-after-stop-group`)은 그룹에 전하는 카운트다운을 보여 줘서 "해제는 기본으로 내 기기에만"이라는 장의 글과 어긋난다. 그래서 끈 휴대폰은 오늘 화면으로 돌아간다.
- **인터넷이 끊겨도**: 시안 D의 오프라인 울림 화면(`03-group-offline`)은 온라인 화면과 같아서 `ring-group`을 그대로 쓴다.
- **QR**: QR은 PC 로그인용이라 초대 단계 글에는 "초대 링크"만 쓴다.
- **영어 랜딩의 휴대폰 화면**: 한국어 캡처다. 웹 창만 영어 캡처로 바뀐다. 시안 D의 영어 캡처(`09-en-12h-200pct`)는 글자 200%라 쓰지 않았다.
- **첫 햇살 하늘(`first-light`)**: 2026-12-09까지는 앱의 새벽과 낮 사이(앱 토큰에서 만든 값)였다. 지금은 라이트에서 아침 하늘의 한 단계, 다크에서 밤 하늘이다(아래 “라이트 모드 = 아침 하늘”).

## 스크립트가 없거나 3D를 못 쓸 때

| 상황 | 보이는 것 |
| --- | --- |
| 모션 줄이기 | 3D, Lenis 둘 다 받지 않는다. 장마다 자기 하늘과 정지 그림 |
| WebGL 없음, 3D 청크나 캡처 실패 | 같은 정지 그림 화면(`.static`) |
| 3D 도중 WebGL 컨텍스트를 잃음 | GPU 자원을 정리하고 정지 그림 화면으로 바뀐다 |
| 스크립트 꺼짐 | `@media (scripting: none)`으로 같은 정지 그림 배치, 상단바는 처음부터 어두운 글래스 |
| 탭 숨김, 뒤로 가기 캐시 | 프레임을 멈추고 돌아오면 다시 그린다. 페이지를 정말 떠나면 GPU 자원을 돌려준다 |

## 라이선스 고지

빌드가 `third-party-notices.txt`를 만든다(`scripts/third-party.mjs`). 출력에 실제로 들어간 패키지마다 버전, 라이선스, 그 패키지의 LICENSE와 NOTICE 원문을 싣고, 원문이 없는 @firebase 패키지를 위해 Apache License 2.0 전문을 끝에 붙인다. Pretendard 글꼴의 OFL도 들어간다. 랜딩과 정책 페이지 바닥글에 "오픈소스 라이선스"로 링크한다.

## B2 디자인 시스템 (2026-12-09, design/landing-v4)

랜딩과 정책 페이지의 상단 바, 버튼(주, 보조, 텍스트), 언어 선택, 질문 펼침, 푸터, 포커스 링, 스크롤바를 웹 v4 B2와 같게 했다.

- **출처**: `design/web-v4/b2/{tokens.css,components.css,components.js}`(web-v4-design 브랜치 `ce865c5e`). 값은 `web/scripts/site-b2.mjs`에 B2 이름 그대로 옮기고 앞에 `--b2-`를 붙였다(앱 토큰 `--focus`, `--danger`, `--scrim` 등과 부딪히지 않게). 빌드가 `src/generated/site-b2.css`로 쓴다(라이트는 `:root`, 다크는 고정 다크와 고정이 없을 때 시스템 다크).
- **나중 통합**: 제품 토큰(`ui-contract/tokens.json` → 생성물)은 아직 B2가 아니라서 손대지 않았다(앱 영향). B2가 `tokens.json`에 들어가면 `site-b2.mjs`를 지우고 생성된 토큰을 읽는다. 이름은 B2 그대로라 접두사만 바뀐다. 컴포넌트(`site/b2.css`, `site/b2ui.ts`)는 B2 클래스 이름(`.btn.primary`, `.pick`, `.listbox`, `.opt`, `.pop`, `.bsheet`, `.icon-btn`, `.tip`, `.dlg`, `.input`)을 그대로 써서 웹 v4 구현의 공용 CSS로 바꿀 수 있다.
- **언어 선택**: 네이티브 `<details>` 메뉴를 B2 드롭다운(버튼 + `role="listbox"`)으로 바꿨다. 600 이상은 버튼 아래 팝오버, 600 미만은 바텀시트(제목, 닫기)다. 키는 B2와 같다(닫힘 ↑↓ Enter Space, 열림 ↑↓ Home End PageUp PageDown, Enter/Space 고르기, Esc 닫고 버튼으로, Tab 닫고 다음, 글자 이동). 고르면 그 언어 페이지로 가고 앱 언어(`larmu.lang`)로도 저장한다. 스크립트가 없으면 버튼을 숨기고 다른 언어를 링크로 보인다(`<noscript>`).
- **질문**: B2에는 펼침 요소가 없어서 B2 행(경계선 `--b2-border`, 호버 `--b2-surface-sunken`, 모서리 `--b2-r`)과 B2 아래 화살표(돌아감 `--b2-dur`)로 만들었다.

### B2와 다르게 한 것

| 무엇 | B2 | 사이트 | 이유 |
| --- | --- | --- | --- |
| 라이트 포커스 링 | `--focus` `#FF946E` | `--text-link` `#A8411A` | B2 값은 밝은 하늘과 흰 면 위에서 2.2:1이라 포커스 표시에 필요한 3:1(WCAG 1.4.11)에 못 미친다. 링크 색은 가장 밝은 하늘에서 4.6:1 이상. 다크는 B2 그대로(밤 하늘 위 8:1 이상) |
| 컨트롤 높이 | `--control-h` 40 | 44 | 저장소 규칙(모든 폭에서 컨트롤 44 이상, `e2e/responsive.spec.ts`). 나머지 크기는 B2 그대로 |
| 바텀시트(600 미만 언어 선택) | `role="presentation"`, Tab이 닫음 | `role="dialog"` `aria-modal`, 열린 동안 뒤 페이지 `inert`, Tab/Shift+Tab은 목록과 닫기 버튼 사이에서만(포커스 가두기), Esc와 닫기와 바깥 누르기로 닫고 단추로 포커스 | 리뷰 2026-12-09: 화면 읽기 프로그램이 시트 뒤 페이지를 읽고 Tab이 시트를 닫았다. 팝오버(600 이상)는 B2 그대로 Tab이 닫는다 |
| 떠 있는 상단 바 | 유리 판(`--surface-glass`)은 하늘 위 판에만 쓴다 | B2 휴대폰 탭 바처럼 `--surface-solid` + `--border-glass` + `--shadow-overlay` | 상단 바는 스크롤되는 글 위에 떠 있다. 다크 유리(흰색 6%)로는 아래로 지나가는 흰 제목 위에서 글자가 읽히지 않는다 |
| 큰 제목, 시각 숫자 | 화면 제목까지만 정의(`--fs-6xl` 56, `--fw-bold`) | 랜딩의 큰 제목(크기, 굵기 650, 자간 -.03em)과 얇은 숫자는 그대로 | B2에는 마케팅용 표시 크기가 없다. B2 굵기(700)와 자간(-.02em)으로 바꾸면 일본어 히어로 제목이 한 줄 늘어 390 폭에서 버튼이 휴대폰과 겹쳤다 |
| 글꼴 | `--font-sans`(Pretendard, Noto Sans JP) | 랜딩의 `--lp-font`(ja, zh는 시스템 글꼴, `theme/lang.css`) | 다국어 결정(docs/i18n-plan.md)을 따른다 |
| B2 기본 초기화 | `ul, ol`의 여백과 글머리표 제거 등 | 옮기지 않음 | 정책 페이지의 목록과 표가 그대로여야 한다 |

정책 페이지는 바탕과 글자색(웹 토큰 `--w-*`)을 그대로 두고 상단 바의 로그인 버튼, 언어 선택, 포커스 링, 스크롤바만 B2로 바꿨다.

## 라이트 모드 = 아침 하늘 (2026-12-09 결정 A)

전에는 라이트에서도 히어로부터 대부분의 장이 새벽과 밤 하늘(다크 글자 테마)이라 13개 구역 중 2개만 밝았고, 밤에서 새벽으로 넘어가는 중간색이 탁했고, 휴대폰은 늘 다크 화면이었다. 이제 각 구역은 이야기의 단계(`data-sky`: dawn, first-light, day, night)만 이름으로 갖고, 그 단계가 어떻게 보이는지는 라이트/다크가 정한다(`scripts/landing-sky.mjs`, 구역마다의 `data-theme`는 없앴다).

| 단계 | 구역 | 라이트(아침 하늘, s1 → s4, 빛 번짐) | 다크 |
| --- | --- | --- | --- |
| `dawn` | 히어로, 같은 시각에 | 새벽빛 `#E2E4F6` `#EEE5F3` `#FBE8E2` `#FFE4D2`, 복숭아 빛 .50 | 앱 밤 하늘 |
| `first-light` | 받을 알람, 끄는 건 각자, 인터넷, 웹 | 이른 아침 `#D9E7F8` `#E9EFF9` `#F7EFEE` `#FCE8DB`, .45 | 앱 밤 하늘 |
| `day` | 세 단계, 이런 아침에 | 아침 파랑 `#CFE2F7` `#DFEBF9` `#EFF2F9` `#F9F0E8`, .55 | 앱 밤 하늘 |
| `night` | 다운로드, 질문, 푸터 | B2 웹 앱의 하늘 `#FDF4EC` `#F7EEF5` `#EDEFFA` `#E9ECFA`, .30 | 앱 밤 하늘 |

- **대비**: 하늘을 그리는 그대로(네 정지점, 빛 번짐 합성) 화면 높이 1%마다, 그리고 이웃 단계가 섞이는 25/50/75% 지점마다 B2 글자(`--b2-text`, `-2`, `-3`, 링크)가 4.5:1 이상, 포커스 링이 3:1 이상인지 `scripts/landing-sky.test.mjs`가 잰다. 가장 낮은 값은 링크 4.6(새벽빛 맨 아래, 아침 파랑 맨 위), 흐린 글자 5.1, 보조 7.2, 본문 13. 다크는 밤 하늘 위 B2 다크 글자를 같은 식으로 잰다.
- **다크**: 지금처럼 모든 구역이 앱 밤 하늘이다(`ui-contract/tokens.json` `sky.stages.night`). 글자는 B2 다크.
- **휴대폰 화면**: 라이트는 앱의 라이트 화면(낮 하늘) 캡처다. `shared/ui`의 `LandingShots`(desktopTest, `LARMU_SHOTS`가 있을 때만)가 어두운 캡처와 같은 화면과 데이터를 낮 12시(앱의 낮 단계 08–17시)에 그리고, 울림 화면은 낮 하늘 단계로 그린다. 3D 무대는 지금 라이트/다크의 묶음만 받고, 바뀌면 다른 묶음을 받아(달 버튼에 포인터나 포커스가 오면 미리) 한 프레임에 바꾼다. 웹 창(일정)은 두 모드 모두 웹의 라이트 캡처다.
- **정지 그림**: 각 그림은 `<picture>`로 라이트가 기본이고 시스템 다크면 다크 그림이다. 이 브라우저에 고정한 선택(`data-scheme`)은 미디어 쿼리가 모르므로 `landing.ts`가 다크 소스의 `media`를 고정에 맞게 바꾼다. 고정이 시스템과 반대일 때는 히어로 그림이 맞는 것으로 바뀔 때까지 CSS가 그림을 숨겨(`.lp-pics`) 다른 모드 그림이 한 프레임도 보이지 않는다. 이 경우에만 히어로 그림을 두 번 받는다(먼저 시스템 쪽, 다음 고정 쪽). 장의 그림은 늦게 받으므로 맞는 것 하나만 받는다.
- **깜빡임 없이, 다른 모드 그림 없이**: 하늘과 글자색은 CSS 변수라 한 번에 바뀌고, 바뀌는 한 프레임 동안 컨트롤의 색 전환(transition)을 끈다(`.lp-switching`). 첫 페인트는 `public/scheme.js`가 정한다. 그림은 리뷰(2026-12-09)에 따라 전환 순간 이전 모드 것을 보이지 않는다.
  - 3D: 요청마다 세대 번호를 붙여 마지막 요청만 화면을 정한다(`schemeSwitch.ts`, 단위 테스트 `schemeSwitch.test.ts`: 같은 모드 요청이 로딩 중 두 번 와도 한 번만 적용하고 해제하지 않는다). 휴대폰 화면을 바로 끈다(검은 유리, 캔버스 `data-screens="none"`). 새 묶음 6장이 모두 오면 한 프레임에 켜고(`light`/`dark`) 이전 묶음을 GPU에서 내린다. 하나라도 실패하면 받은 것을 내리고 무대를 끝내 정지 그림(새 모드 포스터)으로 바꾼다. 오는 도중 다시 원래 모드로 돌아가면 바로 다시 켜고 늦게 온 묶음은 내린다. 무대가 끝난 뒤 도착한 텍스처도 바로 내린다.
  - 정지 그림: 지금 그리고 있거나 받는 중인 그림이 새 모드 것이 아니면 그 그림을 숨기고(`data-wait`) 새 그림이 다 오면 보인다. 실패하면 빈 자리로 남는다(이전 모드 그림 대신). 아직 아무것도 그리지 않은 그림(늦게 받는 장 그림)은 그대로 새 모드 것을 받는다.
  - `e2e/landing.spec.ts`가 새 그림과 텍스처 응답을 붙잡아 두고(또는 실패시키고) 그동안 숨김과 꺼진 화면을 확인한다.

### 라이트 캡처 다시 만들기

1. `LARMU_SHOTS=/tmp/landing-light larmu-heavy ./gradlew :shared:ui:desktopTest --tests 'app.larmu.ui.LandingShots' -PenableAndroid=false -PenableDesktop=true`
2. `python3 design/landing-v4/tools/screens.py /tmp/landing-light web/src/site/landing/screens <시제품 사본>/src/screens` — 위 1600px를 잘라 `screens/*-light.webp`로 쓴다.
3. 라이트 포스터: 시제품 `design/web-v3/landing-motion/claude3`의 사본(저장소 밖)에 2의 화면을 넣고 위 “바꾸는 순서” 2단계대로 렌더해 `posters/<이름>-light.webp`로 옮긴다(`design/landing-v4/README.md`). 포스터 위치(`posters.css`)는 화면과 무관해서 그대로다.
