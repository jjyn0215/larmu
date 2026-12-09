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
