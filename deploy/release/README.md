# 웹 release 스크립트 (caddy·backup만, oracle-test3)

서버 변경 없는 웹(·Caddyfile) 배포에 쓴다. VM의 `~/letsalarm/records/<ID>-*.sh`로 복사해 실행하고, 출력은 같은 이름의 `.txt`에 남긴다.
비밀값은 출력하지 않는다(`.env`는 `cmp`·키 존재만).

| 스크립트 | 하는 일 |
|---|---|
| `snap.sh <label>` | 다른 서비스 포함 컨테이너 ID·StartedAt·RestartCount, TCP, 리슨 소켓, 네트워크, 자원(배포 전후 비교) |
| `prepare-web.sh <ID>` | `releases/letsalarm-<ID>.tgz` 검사·풀기, `server/`는 현재 release에서 복사, 비교, `.env.bak-<ID>`, `config`, 설정 해시, `--dry-run caddy backup` |
| `up-web.sh <ID>` | `up -d --no-build --no-deps --wait caddy backup`, 성공하면 바로 `current` 교체, 그 뒤 inspect(실패해도 멈추지 않음) |
| `logs.sh <since>` | 배포 뒤 ERROR·WARN 개수, caddy WARN 종류, backup 마지막 줄 |

순서와 롤백은 `deploy/README.md`의 운영 기록 (17)을 본다.

## Go 서버 전환 (G8, server만)

Kotlin 서버를 Go 서버로 바꾸고 되돌리는 스크립트다. 순서·확인 항목·롤백·사용자 확인 목록은 `deploy/README.md` "Go 서버 전환 런북"이다.
`prepare-go.sh`만 `records/<ID>-prepare-go.sh`로 보내고(release를 푸는 스크립트라서), 나머지는 release 안 `deploy/release/`에서 돌린다. CI 시험은 `.github/ci/cutover-trial.sh`.

| 스크립트 | 하는 일 |
|---|---|
| `make-go-release.sh <ID>` (LXC) | 그 커밋의 배포 파일과 마이그레이션만 `git archive`로 tgz(+sha256), VM의 `releases/`와 `records/<ID>-prepare-go.sh`로 |
| `prepare-go.sh <ID> <tag> <image id>` | release 검사·풀기, 마이그레이션 = Kotlin jar, 이미지, `.env.bak-<ID>`와 `SERVER_GO_IMAGE`, 설정 해시, `--dry-run server`, Kotlin 상대 `check-go.sh --before`, Flyway `info`·`validate`, 마지막에 상태 파일 |
| `cutover-go.sh <ID>` | 가드, 수동 dump, `run --rm --no-deps migrate`(적용할 것 없음), `up --no-deps --wait server`, `check-go.sh`, 실패하면 롤백, 성공하면 `current` |
| `check-go.sh <ID> <since>` | 컨테이너, 로그(tzdb, 스키마, Firebase, ERROR, 정기 작업), 워커 큐, 메모리, 공개 API·웹 |
| `check-go.sh --before <auth>` | `prepare-go.sh`가 실행 중인 Kotlin 서버에: 공개 API·웹 확인 전부와 이미지 ID 규칙(containerd 저장소) |
| `rollback-go.sh <release ID> [compose]` | Kotlin compose로 `--no-deps server`, 확인, `current` |
