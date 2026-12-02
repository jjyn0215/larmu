# 운영 랜딩 (시제품 3)

2026-12-02 사용자 결정으로 `design/web-v3/landing-motion/claude3`(앱 하늘 배경, 새 휴대폰 모델)를 운영 랜딩으로 옮겼다. HTML은 `web/scripts/site-pages.mjs`의 `landing()`이 빌드 때 만들고(ko `/`, en `/en/`), 이 폴더는 그 페이지의 스크립트, 스타일, 그림이다.

| 파일 | 하는 일 |
| --- | --- |
| `landing.ts` | 상단바, 달 버튼(어둡게), 장마다 바뀌는 하늘, 제목 떠오르기, Lenis 부드러운 스크롤, 3D 시작(한가할 때 또는 첫 스크롤) |
| `stage.ts`, `phone.ts` | three.js 무대. 시제품 `stage3d.js`, `phone.js`를 TypeScript로 옮겼고 키프레임과 타이밍은 같다(포스터가 시제품에서 렌더되므로) |
| `landing.css` | 앱 토큰(`generated/tokens.css`), 랜딩 하늘(`generated/landing-sky.css`, `scripts/landing-sky.mjs`), Lenis CSS, 포스터 위치 |
| `screens/` | 3D 휴대폰과 웹 창에 붙는 화면 캡처 |
| `posters/` | 3D 장면에서 렌더한 정지 그림. 히어로는 첫 페인트(LCP)용, 나머지는 3D가 없을 때(모션 줄이기, WebGL 없음) 글 옆에 보인다 |
| `badges/` | Google Play 공식 배지(ko, en), 투명 여백만 잘라냄 |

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

## 시안과 다르게 정한 것

- **끈 뒤의 화면**: 시안 D의 끈 뒤 화면(`10-after-stop-group`)은 그룹에 전하는 카운트다운을 보여 줘서 "해제는 기본으로 내 기기에만"이라는 장의 글과 어긋난다. 그래서 끈 휴대폰은 오늘 화면으로 돌아간다.
- **인터넷이 끊겨도**: 시안 D의 오프라인 울림 화면(`03-group-offline`)은 온라인 화면과 같아서 `ring-group`을 그대로 쓴다.
- **QR**: QR은 PC 로그인용이라 초대 단계 글에는 "초대 링크"만 쓴다.
- **영어 랜딩의 휴대폰 화면**: 한국어 캡처다. 웹 창만 영어 캡처로 바뀐다. 시안 D의 영어 캡처(`09-en-12h-200pct`)는 글자 200%라 쓰지 않았다.
