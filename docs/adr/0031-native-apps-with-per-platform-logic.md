# 0031. 네이티브 앱과 플랫폼별 알람 로직

- 상태: 채택, 일부 대체됨(→ [0036](0036-firebase-id-token-verifier-stdlib.md): Go 서버의 Firebase ID 토큰 검증)
- 날짜: 2026-12-21(제안·채택, 사용자 결정: native D1~D12·server S1~S10 모두 권장안)
- 대체: [0002](0002-tech-stack.md) 전체, [0003](0003-module-boundaries.md)의 해당 줄(아래 "대체하는 0003의 줄"), [0006](0006-ui-contract.md)의 "공통 Compose 화면"·Compose 리소스 생성 줄,
  [0025](0025-desktop-client.md)의 macOS·iOS 순서와 "엔진·화면을 Android와 같은 코드로" 줄(리눅스·윈도우 부분은 [0032](0032-desktop-electron.md)가 대체).

## 맥락

앱 화면은 Compose Multiplatform으로 Android와 데스크톱이 `shared/ui`를 함께 썼고, 알람 계산은 Kotlin Multiplatform `shared` 한 벌을 서버·Android·데스크톱이 함께 썼다(0002).
화면 공유는 Android 표준에서 벗어난 우회(Compose MP 리소스, UI 포트, 직접 만든 화면 이동, 데스크톱 JVM UI 테스트)를 낳았다.
사용자는 점유율이 높고 사례가 많은 표준 스택을 원하고 이전 비용을 감수한다고 했다(2026-12-21). 같은 날 Android 완전 재작성, 플랫폼별 알람 로직, 서버 Go 재작성을 결정했다.

## 결정

- **화면은 플랫폼 네이티브.** Android는 빈 프로젝트에서 새로 쓰는 일반 네이티브 Kotlin 앱(Jetpack Compose, Navigation Compose, ViewModel, Hilt, Room, Retrofit + OkHttp, DataStore, WorkManager, strings.xml)이고,
  알람 핵심(예약, Direct Boot, FGS, 부팅 복구, 원장)도 새로 쓴다. iOS·macOS는 SwiftUI. 웹은 React 그대로. 리눅스·윈도우는 Electron + 웹 v4([0032](0032-desktop-electron.md)).
- **서버는 Go로 새로 쓴다**(0002의 "Kotlin Ktor 단일 JVM과 Exposed, Flyway" 대체). 표준 `net/http`, pgx + sqlc, `log/slog`, Firebase Admin Go SDK(인증 검증·FCM).
  PostgreSQL 스키마와 Flyway SQL(`V1`~`V13`, `V10` 비움)과 `flyway_schema_history`는 그대로 쓰고(마이그레이션은 Flyway CLI 일회성 컨테이너), `/api/v1` 계약·wire·환경 변수 이름을 바꾸지 않는다.
  단일 프로세스(API + 전달 워커 NOTIFY + `SKIP LOCKED` + 정기 작업), VM 한 대 Docker Compose와 Caddy 운영은 그대로다. 전환은 같은 DB에서 `server` 서비스만 바꿔 끼우고, 롤백은 Kotlin 이미지로 되돌린다.
- 0002에서 그대로 옮기는 것: 웹은 React·TypeScript·Vite로 시각 계산 없이 서버 투영만 보인다. 인증은 Firebase Auth(Google 로그인만), 푸시는 FCM이고 그 밖의 Firebase 기능은 쓰지 않는다. 운영은 VM 한 대(OCI Ampere A1 `oracle-test3`, 공용)의 Docker Compose와 Caddy다. 울림은 로컬 예약이라 서버가 죽어도 이미 예약된 알람은 울린다.
- **알람 로직은 구현마다 따로 둔다.** 서버(Go, `server-go/internal/domain`), 새 Android 앱(`android/core/logic`, Kotlin), iOS·macOS(`apple/LarmuKit`, Swift)가 각자 구현한다.
  새 앱은 `shared/*`에 의존하지 않는다.
- **일치는 공통 fixture로 판정한다.** `shared/fixtures`(언어 중립 JSON)가 모든 구현의 입력 원본이고, 의미는 `shared/fixtures/SPEC.md`에 둔다.
  구현마다 러너와 매니페스트(스위트 → 적용/해당 없음과 이유)를 두고 CI에서 돌린다. 매니페스트와 fixture 목록이 다르면 실패한다.
- **출시 차단 조건**: 그 구현의 적용 스위트 전부 통과(출시 커밋의 CI), 목록 일치, fixture·SPEC 변경은 모든 러너 통과 뒤 병합, 기대값은 손계산이나 별도 참조 구현에서(어느 구현의 출력을 복사하지 않음),
  단말 tzdb 판정은 실기기에서, `planAlgorithmVersion` 변경은 모든 구현과 함께. 실제 울림은 실기기 매트릭스로 따로 승인한다.
- 새 Android 앱은 `applicationId app.larmu`와 지금 릴리스 키([0027](0027-android-release-apk.md))로 옛 앱 위에 업데이트되고, 옛 매니페스트 진입점 이름·알림 채널 ID·설치 ID를 지키며 옛 원장을 읽기 전용으로 가져온다.
  울림 정책은 [0016](0016-android-ringing-policy.md)을 그대로 따른다.
- 문구·토큰 원본은 계속 `ui-contract/`이고 생성물을 플랫폼 표준 형식(Android `res`, Apple String Catalog, 웹)으로 낸다.
- `androidApp`, `shared/ui`·`appcore`·`engine`·`client`·`storage`, `desktopApp`은 동결(수정만)하고 새 앱 출시와 데스크톱 전환(0032)에 맞춰 지운다. 단계와 일정은 [native-migration-plan](../native-migration-plan.md)과 [server-go-plan](../server-go-plan.md). Kotlin `server/`는 Go 전환과 관찰 기간 뒤 지우고, `shared`(domain·protocol)·`conformance`는 Kotlin 서버와 옛 앱이 모두 없어진 뒤 지운다.

### 대체하는 0003의 줄

- "`shared`(domain·protocol): … 플랫폼에 복제하지 않는다" → 새 앱은 각자 구현하고 fixture로 판정한다. `shared`는 Go 전환 전 Kotlin 서버와 옛 앱의 Kotlin 도메인이다.
- "`shared/fixtures` … `shared/conformance`: 테스트 전용 판정 러너(`:shared` commonTest와 `:server` test만 의존)" → fixtures는 모든 구현의 원본, 러너는 구현마다 하나.
- `shared/storage`·`shared/client`·`shared/engine`·`shared/appcore`·`shared/ui`가 앱의 기반이라는 줄과 "Android와 데스크톱은 엔진, 계정, 동기화, 화면 모델을 같은 코드로 쓴다" → 옛 앱 전용(동결).
- "`server`: shared 도메인만 쓴다" → Go 서버는 자체 도메인(`internal/domain`)을 쓰고 `shared`에 의존하지 않는다.
- 남는 줄: 서버 런타임 경계(로컬 DB·UI·기기 SDK 없음), HTTP 응답 판정 규칙 하나(구현은 플랫폼마다, 판정은 서버 골든과 대조), "예약 성공을 실제 울림으로 보고하지 않는다", Boot Receiver는 예약만.

## 결과

- Android는 표준 라이브러리·리소스·테스트로 쓰이고 멀티플랫폼 우회가 사라진다. 대신 기능이 같아질 때까지 옛 앱과 새 앱을 함께 유지하고, 옛 앱 데이터 이전과 업데이트 시험을 해야 한다.
- 같은 계산이 여러 언어에 있게 되어 구현끼리 어긋날 수 있고(이전 Flutter 앱이 Dart와 Kotlin 두 벌로 실패한 방식), fixture가 덮지 못한 경로는 CI가 잡지 못한다. 도메인 규칙을 바꿀 때마다 모든 구현과 fixture를 함께 고친다.
- PRD 6.1 "공통 로직 1벌", NFR-012, 9.1 "KMP 동일성", 12절을 개정한다(개정 17).
- 서버는 Go 러너로 같은 fixture를 판정하고 출시 차단 조건을 그대로 따른다. 동등성은 두 서버 블랙박스 비교와 웹 계약 골든으로 확인하고, Go가 DB에 쓴 JSON·암호문을 Kotlin이 읽을 수 있어야 전환한다(롤백 게이트).
- 서버 상주 메모리가 줄어든다(지금 `mem_limit 2g`, Go는 실측으로 정함). 마이그레이션 때만 JVM 기반 Flyway CLI 컨테이너가 돈다.
- 리눅스·윈도우 데스크톱(Electron, TS 로직)도 같은 fixture·SPEC과 출시 차단 조건을 따른다([0032](0032-desktop-electron.md)).

## 출처

- 사용자 결정 2026-12-21(Compose Multiplatform 화면 공유 철회, Android 완전 재작성, 플랫폼별 알람 로직, 서버 Go 재작성), TASKS.md「스택 변경」
- [native-migration-plan](../native-migration-plan.md), [server-go-plan](../server-go-plan.md), `shared/fixtures/README.md`, PRD 개정 16의 6.1·9.1·12절
- [desktop-platform-review](../desktop-platform-review.md)(2026-12-21 결정: Electron + 웹 v4, PoC 먼저)
