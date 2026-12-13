# 0022. 운영 로그는 기간이 아니라 크기로 지운다

- 상태: 채택
- 날짜: 2026-12-09(PRD 개정 15)

## 맥락

PRD는 운영 로그 14일을 설계로 적었지만 운영 Compose는 크기로 로그를 돌리고 있었고, 14일을 지키는 장치가 없었다. Play 제출 전 앱 문구와 처리방침이 사실과 같아야 했다.

## 결정

- 서버 구성요소(Caddy, 서버, Postgres, 백업, cloudflared)마다 Docker `json-file` 10MB × 3에서 오래된 것부터 지운다(`deploy/compose.oracle.yaml`). 14일 장치는 두지 않는다.
- 운영 로그에는 개인정보를 남기지 않는다(오류 종류, 코드 위치, 요청 번호만).
- 앱 문구(`data.retention`)와 처리방침 4절이 같은 사실을 말한다.

## 결과

- 14일로 바꾸려면 로그 수집 방식을 바꿔야 한다(TASKS.md “알려진 문제”).

## 출처

- PRD 개정 15, [worklog](../worklog.md) 「Play 제출 전 정리」의 D3
- 커밋 `4afa267b`(play-fixes)
