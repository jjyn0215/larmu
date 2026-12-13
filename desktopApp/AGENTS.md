# desktopApp 규칙

저장소 전역 규칙, 모듈 경계(`checkDesktopBoundary`), 데스크톱 테스트 명령, CI 흐름은 [루트 AGENTS.md](../AGENTS.md)다. 이 파일은 `desktopApp/`과 `deploy/linux-repo/`(Linux 저장소) 작업에서 그보다 구체적이다.
관련 문서: [docs/m10-linux-plan.md](../docs/m10-linux-plan.md), [docs/m10-linux-verification.md](../docs/m10-linux-verification.md), [deploy/README.md](../deploy/README.md) “Linux 저장소”, 결정은 [ADR 0025](../docs/adr/0025-desktop-client.md)·[ADR 0026](../docs/adr/0026-linux-distribution.md).

패키지 `./gradlew :desktopApp:packageDeb :desktopApp:packageChecksums` 후 `dpkg-deb -I/-c`, 풀어서 `opt/larmu/bin/larmu --self-check`.
rpm `:desktopApp:packageRpm`(시스템 rpmbuild·createrepo_c, 이 LXC에 설치됨), Linux 저장소 스크립트는 `deploy/linux-repo/test-publish.sh`(VM 반영은 `vm-sync.sh`, VM에 rsync 없음), 클라이언트 검증 `larmu-heavy deploy/linux-repo/check-clients.sh`(docker). 저장소 서명 키는 `~/.larmu-signing/`에만. 실기 결과는 `docs/m10-linux-verification.md`에 LXC 결과와 나눠 적는다.

CI:
- 패키지(.deb/.rpm, dpkg-deb, 풀어서 `--self-check`, test-publish.sh)는 `.github/workflows/package.yaml`(수동, `v*` 태그, desktopApp·deploy/linux-repo 변경 때), 패키지는 아티팩트 `linux-packages`.