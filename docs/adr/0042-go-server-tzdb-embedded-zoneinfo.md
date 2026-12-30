# 0042. Go 서버의 tzdb는 빌드에 쓴 Go의 zoneinfo.zip으로 고정한다

- 상태: 채택
- 날짜: 2026-12-30(사용자 결정, server-go G8 1부)
- 관련: [0031](0031-native-apps-with-per-platform-logic.md)(서버 Go), [server-go-plan](../server-go-plan.md) 2절(도메인 행)·7절 아래(운영 tzdb 결정)·4.2 4(저장된 시간대 이름 대조), `server-go/README.md` "도메인과 fixture 러너"(tzdb 출처와 버전, 시간대 이름)
- 기존 ADR을 대체하지 않는다. 계획서 7절 아래에 G8 결정 대기로 남았던 항목을 정한다.

## 맥락

Go의 `time.LoadLocation`은 이름마다 `$ZONEINFO` → 시스템 디렉터리(`/usr/share/zoneinfo/` 등) → `time/tzdata` 내장본 순으로 찾고 처음 찾은 곳의 데이터를 쓴다. 읽지 못하는 출처는 조용히 건너뛴다. 그래서 `time/tzdata` 임포트만으로는 버전이 고정되지 않고, 한 프로세스에서 출처가 섞일 수 있다(G2 1단계 리뷰, 계획서 2절 정정).

운영 이미지(`deploy/server-go.Dockerfile`, distroless static)에는 Debian tzdata가 있어서, 따로 정하지 않으면 그 판이 쓰인다. 한편 서버가 받는 시간대 이름 목록(`internal/domain/zonenames.go`, 595개)은 `go generate`가 빌드에 쓰는 Go의 `lib/time/zoneinfo.zip`(Go 1.27.5 = tzdb 2026c)에서 만든다. 계획서 7절 아래는 두 선택지를 두었고, 구현 담당은 Go 내장본을 권했다.

## 결정

운영 이미지의 tzdb는 **빌드에 쓴 Go의 `lib/time/zoneinfo.zip`**이다(사용자 결정, 2026-12-30).

- 이미지: 빌드 단계에서 Go의 `update.bash`에 적힌 tzdb 판(`DATA=`)이 `zonenames.go`의 `zoneNamesTzdb`와 같은지 확인하고, 다르면 빌드를 멈춘다. 같으면 그 zip을 `/app/zoneinfo.zip`(0644)으로 복사하고 `ENV ZONEINFO=/app/zoneinfo.zip`을 둔다. 기반 이미지의 tzdata는 쓰지 않는다.
- 기동 검사(`cmd/server` `checkTzdb`, `serve`의 설정 읽기 바로 뒤, DB 연결 전): `ZONEINFO`의 zip이 이름 목록의 모든 이름을 비압축 항목으로 갖고 그 데이터를 Go가 읽는지 확인한다(`domain.CheckZoneinfo`). 실패하면 기동하지 않는다. `DEPLOY_ENV=production`에서는 `ZONEINFO`가 없어도 기동하지 않는다. 성공하면 로그 한 줄(`"msg":"tzdb"`)에 출처 경로, tzdb 판, 이름 수, zip의 sha256, Go 판을 남긴다.
- 확인 명령 `server check-zone-names`: 표준 입력의 이름마다 `ok`·`write-refused`(S10까지 쓰기 거부하는 `EST`·`HST`·`MST`·`ROC`)·`unknown`을 낸다. G8 리허설(4.2 4)이 저장된 시간대 이름을 운영 이미지 자신으로 판정하는 데 쓴다.
- CI: 이미지 스모크(`.github/ci/server-go-smoke.sh`)가 이미지 안의 zip(경로·권한), `ZONEINFO` 환경, `check-zone-names`의 판정, 서버 로그의 tzdb 줄(판은 `zonenames.go`와 같아야 함), `ZONEINFO`가 가리키는 파일이 없을 때 운영 설정이 기동하지 않는 것을 확인한다.
- tzdb를 올리려면 Go를 올리고 `go generate ./internal/domain`으로 이름 목록을 다시 만든다. 둘 중 하나만 바뀌면 이미지 빌드나 `zonenames_test.go`가 실패한다.

## 대안: 기반 이미지의 시스템 tzdata(지금 상태)

- 장점: 따로 할 일이 없다. Debian 보안 갱신으로 tzdb가 따라 올라간다(이미지를 다시 만들 때).
- 단점: 판이 distroless 이미지 digest에 묶여 이미지마다 확인해 기록해야 한다. 이름 목록(Go zip에서 생성)과 출처가 달라, 목록에 있는 이름의 데이터가 다른 판에서 오거나 시스템에 없는 이름이 내장본으로 넘어가 출처가 섞일 수 있다. fixture 러너가 CI에서 판정하는 데이터(Go zip으로 한 번 더 돈다)와 운영 데이터가 다를 수 있다.

## 결과

- 운영과 CI(fixture 러너의 Go zip 실행, 스모크)가 같은 tzdb 바이트를 쓴다. 이름 목록과 데이터의 출처가 하나다.
- 이미지가 zip 하나(408,467바이트, Go 1.27.5)만큼 커진다.
- tzdb 갱신(나라의 시간대 변경)은 Go 판 갱신을 따라간다. Go 패치 릴리스가 tzdb를 올리지 않는 사이에 급한 변경이 있으면 그때 따로 정한다(Go를 올리거나 이 ADR을 대체).
- 옛 Kotlin 서버(JDK 17의 tzdb 2026a)와의 판 차이는 S10까지 그대로다. 이름 집합의 차이는 `server-go/README.md` 알려진 차이 17에 있다.
