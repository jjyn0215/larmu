# release 스크립트 (oracle-test3)

비밀값은 출력하지 않는다(`.env`는 `cmp`·키 존재만). 공통: `snap.sh <label>`(다른 서비스 포함 컨테이너 ID·StartedAt·RestartCount, TCP, 리슨 소켓, 네트워크, 자원, 배포 전후 비교), `logs.sh <since>`(배포 뒤 ERROR·WARN 개수, caddy WARN 종류, backup 마지막 줄).

## 웹 배포 (Go 서버 뒤, caddy·backup만)

G8 뒤 Go release 위에서 `web/dist`와 Caddyfile·backup 스크립트만 바꾼다. 순서·확인·롤백은 `deploy/README.md` "웹 배포 (Go 서버 뒤)"다.
`prepare-web.sh`만 `records/<ID>-prepare-web.sh`로 보내고, 나머지는 release 안 `deploy/release/`에서 돌린다. CI 시험은 `.github/ci/web-release-trial.sh`(smoke go 잡).
Kotlin 시기의 웹 배포(현재 release의 `server/`를 복사하던 옛 `prepare-web.sh`, 운영 기록 (17))는 Go release에 `server/`가 없어서 쓸 수 없고, 이 스크립트로 바뀌었다.

| 스크립트 | 하는 일 |
|---|---|
| `make-web-release.sh <ID> [--dist <dir>]` (LXC) | 그 커밋의 배포 파일·마이그레이션(`git archive`, Go release와 같은 구성)과 `web/dist`(+파일마다 sha256 목록)를 tgz(+sha256)로, VM의 `releases/`와 `records/<ID>-prepare-web.sh`로. 커밋하지 않은 변경이 있으면 거부 |
| `prepare-web.sh <ID>` | release 검사·풀기, dist = 목록, current가 Go release인지, 마이그레이션·`compose.oracle.kotlin.yaml`·caddy/backup 밖의 서비스가 current와 같은지, `.env.bak-<ID>`, 실행 중인 postgres·server·cloudflared = 새 compose(postgres·server는 있어야 함, cloudflared는 프로필이라 없어도 됨), 실행 중인 caddy·backup = current가 주는 것(폴더만 다름), `--dry-run caddy backup`, `check-web.sh --before`, 마지막에 상태 파일 |
| `up-web.sh <ID>` | 가드(screen, 05~10시 KST, current·설정 해시), `up --no-deps --wait caddy backup`, `check-web.sh`, 실패하면 `rollback-web.sh <직전>`, 성공하면 `current` |
| `check-web.sh <ID> <since>` | caddy·backup 상태와 마운트(release), postgres·server·cloudflared 그대로, 공개 `/`·`/login`·`/api/health/ready`, Caddy 직접 주소에서는 release 파일과 바이트 비교, backup 첫 dump |
| `check-web.sh --before` | `prepare-web.sh`가 지금 웹에: 공개 확인(release 파일 비교 없이) |
| `rollback-web.sh <release ID>` | 그 release의 compose가 실행 중인 postgres·server·cloudflared와 같을 때만(Kotlin release, postgres·server 컨테이너 없음은 거부) `--no-deps caddy backup`, 마운트 확인, `current` |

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
