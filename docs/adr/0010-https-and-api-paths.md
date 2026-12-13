# 0010. HTTPS 진입과 API 경로

- 상태: 채택
- 날짜: 2026-10-25(I4 구현, 사용자 승인), 2026-10-29(HTTPS 켬), 2026-11-30(Access 해제)

## 맥락

웹 로그인(Secure 쿠키, Firebase 승인 도메인)과 웹 보조 울림(알림, Web Locks)은 secure context가 필요하다. VM에는 공인 포트를 열지 않는다.

## 결정

- `https://larmu.app`은 Cloudflare 엣지 → 터널 `cloudflared`(Compose 프로필 `tunnel`, 토큰은 파일로만) → Caddy `:8081`(HSTS) → 서버다.
- 제품 API는 `/api/v1/...`, 프로세스 health는 `/api/health`(`/api/health/ready`는 DB와 LISTEN까지). Caddy `handle /api/*`는 prefix를 보존하고 웹 API base는 `/api/v1`이다.
- 웹 세션은 `__Host-` Secure 쿠키, 허용 Origin은 `https://larmu.app`. Tailscale HTTP 주소는 health, 운영 점검, Android bearer 용이고 그 출처의 웹 로그인은 막는다.
- 클라이언트 주소는 Caddy가 `CF-Connecting-IP`로 정해 `X-Forwarded-For` 한 줄로 덮고, 서버는 마지막 항목만 믿는다.
- `/.well-known/*`는 정적 파일만 내준다.
- Cloudflare Access는 2026-11-30 사용자가 해제했다. 사이트와 API는 의도적으로 공개 상태다.

## 결과

- HTTP 출처에서는 웹 보조 울림을 켤 수 없고 화면이 그 이유를 말한다.
- 공개 상태의 남용 대비는 서버의 기존 한도와 Origin 검사다. 별도 보호(WAF, 속도 제한)는 사용자 결정 몫이다.

## 출처

- AGENTS.md “API 경로”, [worklog](../worklog.md) 「HTTP 출처에서 되는 것·안 되는 것」·「I4 HTTPS 구현에서 정한 것」
- deploy/README.md HTTPS 요약·운영 기록 (4)·(6), docs/deploy-plan.md 3.8
