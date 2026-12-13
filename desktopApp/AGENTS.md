# desktopApp 규칙

저장소 전역 규칙, 모듈 경계(`checkDesktopBoundary`), 데스크톱 테스트 명령, CI 흐름은 [루트 AGENTS.md](../AGENTS.md)다. 이 파일은 `desktopApp/` 안에서 그보다 구체적이다. `deploy/linux-repo/`(Linux 저장소)와 패키지 워크플로(`package.yaml`) 규칙은 `desktopApp/` 밖에도 걸리므로 루트에 있다.
관련 문서: [docs/m10-linux-plan.md](../docs/m10-linux-plan.md), [docs/m10-linux-verification.md](../docs/m10-linux-verification.md), [deploy/README.md](../deploy/README.md) “Linux 저장소”, 결정은 [ADR 0025](../docs/adr/0025-desktop-client.md)·[ADR 0026](../docs/adr/0026-linux-distribution.md).

패키지 `./gradlew :desktopApp:packageDeb :desktopApp:packageChecksums` 후 `dpkg-deb -I/-c`, 풀어서 `opt/larmu/bin/larmu --self-check`.
