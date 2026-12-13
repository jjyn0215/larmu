# web 규칙

저장소 전역 규칙, 모듈 경계, 검증 명령(`pnpm -C web build`·`test`·`test:contract`·`test:gen`), CI 흐름은 [루트 AGENTS.md](../AGENTS.md)다. 이 파일은 `web/` 안에서 그보다 구체적이다. B2 토큰 원본(`ui-contract/b2-tokens.json`)과 그 검사는 `web/` 밖에도 걸리므로 루트에 있다.
관련 문서: [docs/web-v4-plan.md](../docs/web-v4-plan.md), [design/web-v4/README.md](../design/web-v4/README.md), [ui-contract/README.md](../ui-contract/README.md), 결정은 [ADR 0023](../docs/adr/0023-web-v4-b2.md).

웹 v4 화면은 `?ui=v4` 플래그 뒤(docs/web-v4-plan.md). v4 컴포넌트는 `web/src/ds`(개발 서버 `/v4-catalog.html`에서 상태별로 봄, e2e `e2e/v4/catalog.spec.ts`), 사이트 공용 규칙은 `ds/b2-base.css`. 옛 앱 CSS는 `theme/legacy.css`(`@layer legacy`)로만 읽고 새 규칙은 넣지 않는다. v4 화면은 `web/src/v4`, 옛 UI를 v4에 띄울 때는 `data-v3`로 감싼다(`v4/v4.css`).
