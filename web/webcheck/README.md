# 웹 점검 하네스 (web check)

실제 로컬 스택(Caddy + 서버 + PostgreSQL, `deploy/compose.yaml` + `compose.webcheck.yaml`)에 Playwright로 웹 전체 흐름을
돌리고, 디자인 감사용 캡처, 연락 시트, 모션 프레임을 남긴다. 목 서버가 아니다. 결과 문서 예: `docs/web-check-2026-12-03.md`.

## 로그인 방식(운영 코드 우회 없음)

- 서버: 저장소에 있는 `AUTH_VERIFIER=dev-insecure`(`dev:<subject>:<인증 시각>` 토큰, `DEPLOY_ENV=production`이면 기동 거부).
- 웹: `App`의 기존 `tokenSource` 주입(단위 테스트, `?mock`이 쓰는 그 자리)에 `harness/devTokenSource.ts`를 넣은 점검 전용
  엔트리 `harness/app.html`. `pnpm build`의 입력이 아니며 운영 번들에 들어가지 않는다. Google 대신 localStorage
  `webcheck:subject`의 dev 토큰을 돌려주고, 운영(larmu.app)처럼 페이지를 떠났다 돌아오는 방식이 기본이다.
- `assemble.sh`가 운영 빌드(`pnpm build`, `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`) 위에 점검 엔트리를 얹는다.
  운영 앱 페이지는 `app.prod.html`로 함께 있고 `swap-app.sh <site> prod|webcheck`로 바꿀 수 있다.
- 다른 기기(Android)는 `flows/support.ts`의 `Phone`(같은 dev 토큰으로 `POST /devices`, Bearer)으로 흉내 낸다.

## 실행

```sh
R=~/device-runs/web-$(date +%F)
web/webcheck/stack.sh env $R                       # 600 권한 stack.env(무작위 비밀, 출력 안 함)
web/webcheck/assemble.sh $R/site                   # 운영 빌드 + 점검 엔트리
:server:installDist 후 web/webcheck/stack.sh up $R # larmu-heavy 경유: 런타임 이미지 + postgres/server/caddy
cd web && WEBCHECK_RUN=$R pnpm exec playwright test -c webcheck/playwright.config.ts
node webcheck/sheets.mjs $R                        # 연락 시트(디자인, 모션)
node webcheck/summarize.mjs $R                     # 콘솔, 네트워크 수집 요약
web/webcheck/stack.sh down $R                      # 이 프로젝트 컨테이너, 볼륨만 삭제
```

Caddy는 `127.0.0.1:18090`(`CADDY_PORT`), Compose 프로젝트 `larmu-webcheck`. 서버는 로그인을 주소당 10분 30회로 제한하므로 `support.ts`가
로그인 예산(`$R/logins.json`)을 세며 기다리고, 한 번 로그인한 세션은 `$R/state/`에 두고 다시 쓴다. axe-core는 `$R/tools/axe/package/axe.min.js`
(`npm pack axe-core`, 저장소에 넣지 않음)를 CDP로 주입한다(페이지 CSP는 그대로).

| 파일 | 내용 |
| --- | --- |
| `flows/05-public` | 공개 페이지 응답, 링크, axe, 언어 메뉴, 인앱 브라우저, 운영 번들 로그인 |
| `flows/10-account` | 가입, 로그아웃, 재로그인, Google 취소, 실패, 웹 로그인 한도, 휴대폰에서 원격 로그아웃 |
| `flows/20-schedules` | 빈 상태, 만들기, 피크 편집, 반복, 시간대, 한 번(지난, 미래), 주간, 삭제 수단, 두 탭 충돌 |
| `flows/30-groups` | 초대 링크, 로그아웃/로그인 상태 수락, 거절, 역할, 소유권, 참여, 공개, 원격 동의 철회, 보관 |
| `flows/40-devices-ring` | 기기 화면, 한도, 울림 설정(알림 허용/거부), 두 탭 리더, 해제, 스누즈, 휴대폰 해제, 놓친 알람, 모바일 |
| `flows/50-account-data` | 내보내기(재인증), 계정 삭제(승계자) |
| `flows/60-a11y-i18n` | ko/en/ja, 200% 확대, 키보드, 다크 |
| `flows/80-motion` | 전환 프레임(CDP 스크린캐스트), 애니메이션 값, 프레임 간격, 모션 줄이기 |
| `flows/90-design` | 화면 × 1280/1024/390 × 라이트/다크 × ko/ja 캡처 |
| `flows/91-empty`, `92-ring-design` | 새 계정(가입, 빈 상태)과 실제 울림 화면 캡처 |
| `flows/35-consent` | 원격 동의 철회, 초대 페이지 해시 변경 |
| `summarize.mjs` | 모든 시험의 콘솔, CSP, 4xx/5xx, axe를 `$R/summary.md`로 |
