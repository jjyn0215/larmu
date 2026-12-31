# 저장소 규칙

역할은 구현 담당. 기준 docs/PRD-SRS.md 개정 18, 특히6/9/10절을 우선한다.
로컬 커밋은 작업 단위로 알아서 한다(2026-10-22 사용자 지시). 커밋 전 비밀 파일이 gitignore로 빠졌는지 확인한다.
원격은 공개 저장소 github.com/jjyn0215/larmu 하나(2026-12-13 사용자 결정): 작업 브랜치는 묻지 않고 `tools/push-branch.sh <branch>`로 push해도 된다. main 반영(`tools/push-branch.sh --main`, master→main)은 사용자 요청 때만.
force push·원격 브랜치 삭제는 작업 브랜치에서만. 로컬 이력에는 개인정보(presentation/ 등)가 있으므로 `git push`를 직접 쓰지 않고 언제나 이 도구로만 올린다.
도구는 클론을 presentation/ 없이, 개인정보 패턴을 `<redacted>`로 바꿔 필터하고, 도달 가능한 모든 객체(병합 포함)에 패턴·presentation/·비밀 파일이 0건일 때만 push한다. 패턴은 필드마다 따로 대조한다(커밋·태그 메시지, 작성자·커미터·태거 이름과 이메일, ref 이름, 파일·폴더 전체 경로, 내용). 비밀 파일은 .gitignore의 비밀 구역(`# >>> secrets`~`# <<< secrets`, 비밀 규칙은 이 안에만 둔다)을 git check-ignore로 판정한다.
개인정보 패턴은 저장소 밖 `~/.config/larmu/private-patterns`(600, 한 줄에 정규식 하나)에만 두고, 내용은 저장소·로그·보고·커밋 메시지·검사 코드에 쓰지 않는다. 파일이 없거나 비면 push하지 않는다. 오류는 줄 번호로만 알린다.
push 전에 같은 명령에 `--dry-run`을 붙여 먼저 확인한다. 원격 main 이력 교체(`--main --rewrite-main`, force)는 사용자 승인 때만. 도구를 고치면 `tools/push-tools-test.sh`(임시 저장소·가짜 gh)를 돌린다.
oracle-test3(100.89.229.73)는 기존 서비스와 공용 VM. 우리 앱(~/letsalarm, Compose 프로젝트 letsalarm)만 배포/변경. 기존 컨테이너·포트·방화벽·호스트 패키지 변경 금지, 전역 prune 금지. sudo·파괴적 작업은 사용자 승인 후에만.
teamproject1 코드 복사 금지.
결정은 docs/adr에 새 ADR로(기존 ADR을 조용히 뒤집지 말고 대체 ADR로), 작업 기록은 docs/worklog.md, 할 일·결정 대기는 TASKS.md에 기록하고, 보고에도 적는다. 비밀/env/토큰/키 원문 출력 금지.
하위 폴더의 AGENTS.md가 그 폴더 안에서는 더 구체적이다: `web/` 안의 규칙(v4 화면·컴포넌트·CSS)은 [web/AGENTS.md](web/AGENTS.md), 데스크톱 패키지 명령은 [desktopApp/AGENTS.md](desktopApp/AGENTS.md). 폴더 밖에도 걸리는 규칙(B2 토큰 원본, Linux 저장소, 패키지 워크플로 등)은 이 파일에 둔다.

문서 지도: [TASKS.md](TASKS.md)(결정 대기·진행 중·사용자 할 일), [docs/adr/](docs/adr/README.md)(지금 유효한 결정), [docs/worklog.md](docs/worklog.md)(작업 기록, 시간순),
[docs/PRD-SRS.md](docs/PRD-SRS.md)(기준), [CHANGELOG.md](CHANGELOG.md)(릴리스), [deploy/README.md](deploy/README.md)(배포·운영 기록), 계획서 [native-migration](docs/native-migration-plan.md)·[server-go](docs/server-go-plan.md)·[desktop-platform-review](docs/desktop-platform-review.md)(2026-12-21 스택 전환, 확정)·[m4-m5](docs/m4-m5-plan.md)·[m10-linux](docs/m10-linux-plan.md)·[web-v4](docs/web-v4-plan.md)·[i18n](docs/i18n-plan.md)·[sound](docs/sound-plan.md)·[web-ringing](docs/web-ringing-plan.md)·[deploy](docs/deploy-plan.md),
법률 [docs/legal/README.md](docs/legal/README.md), Play [docs/play/](docs/play/release-checklist.md), UI 계약 [ui-contract/README.md](ui-contract/README.md).

모듈 지위(2026-12-21, ADR [0031](docs/adr/0031-native-apps-with-per-platform-logic.md)·[0032](docs/adr/0032-desktop-electron.md)): **동결**이라고 적은 모듈은 옛 Android 0.2.x·데스크톱 0.1.x·Go 전환 전 서버용이다. 새 기능을 넣지 않고 울림·보안·서버 계약 대응 수정만 한다(삭제 시점은 native-migration-plan 6절, server-go-plan 6절).
새 앱·서버의 폴더: `android/`(아래 줄, R0부터 있음), 예정(아직 없음) `server-go/`(Go 서버: net/http·pgx+sqlc·slog, 스키마는 Flyway SQL 그대로·`/api/v1` 고정, 전환·삭제 뒤 `server/`로),
`apple/`(iOS·macOS SwiftUI와 Swift 로직 패키지 `LarmuKit`), 데스크톱 Electron은 PoC 뒤 위치를 정한다.
알람 로직은 구현마다 따로 두고 `shared/fixtures` 러너로 판정한다(출시 차단 조건 native-migration-plan 3.4). 폴더가 생기면 그 검증 명령을 아래 검증 목록에 더한다.
- android/(새 Android 앱, ADR [0034](docs/adr/0034-android-app-modules.md), [android/README.md](android/README.md)): 루트와 따로 도는 독립 Gradle 빌드(자체 wrapper·카탈로그). Compose·Navigation Compose·ViewModel·Hilt·Room·Retrofit·strings.xml, `applicationId app.larmu`·릴리스 키 ADR 0027, 울림 정책 ADR 0016.
  `:shared*` 의존 금지(빌드가 달라 의존할 길도 없음). 모듈은 `:app`, `:feature:*`(서로 의존 금지), `:core:alarm`·`:core:data`, `:core:designsystem`(계약 문구·토큰), `:core:logic`(순수 JVM, Android SDK 없음, 알람 로직과 fixture 러너·매니페스트 `android/core/logic/fixture-manifest.json`). 계약 생성물 `core/designsystem/src/generated/`는 손으로 고치지 않는다(ADR [0033](docs/adr/0033-ui-contract-platform-outputs.md)).
- shared/domain(**동결**): Go 전환 전 Kotlin 서버와 옛 앱이 쓰는 Kotlin 도메인(시간·회차·reducer·epoch·프로토콜). 새 앱·Go 서버는 의존하지 않고 각자 구현한다.
- shared/storage(**동결**): SQLDelight 로컬 원장. 서버에는 로컬 DB 드라이버/UI/인증 SDK 의존 금지.
- androidApp(**동결**, 옛 0.2.x, 새 앱은 `android/`): 네이티브 예약/DE/FGS 어댑터와 Android 전용 연동(권한·예측형 뒤로·블러·알림·위젯). Boot Receiver는 예약만.
  공통 Compose 화면·상태·토큰은 shared/ui(commonMain, Android·Desktop 공용)에 둔다.
- shared/ui(**동결**): 공통 Compose 화면·상태·토큰·문자열(commonMain), 플랫폼 기능은 포트 인터페이스 뒤로. `:shared`·`:shared:storage`·`:shared:client`만 의존,
  `android.*`/`androidx.activity` 직접 import는 androidMain에서만. 서버는 shared/ui 미의존.
- server(**동결**, Go 전환 전 운영 서버, server-go-plan): shared 도메인 의존, 인가/Exposed/Flyway, 단일 JVM 워커. 웹은 projection만.
- fixtures: shared/fixtures가 모든 구현(서버, 새 Android, Swift, 데스크톱 TS, 옛 앱)의 공통 입력 원본. 의미(입력·출력·경계 규칙·값 표기·미정 목록)는 `shared/fixtures/SPEC.md`, 러너마다 자기 폴더의 `fixture-manifest.json`으로 적용 스위트를 선언한다(형식 SPEC.md 7). fixture를 고치면 `python3 -I shared/fixtures/tools/reference.py`(diff 없어야 함)와 `python3 -I shared/fixtures/tools/lint.py`를 돌리고, 모든 러너(지금 `shared/conformance`, `android/gradlew -p android :core:logic:test`, `cd server-go && go test -run TestFixtureConformance ./internal/domain`)가 CI에서 통과해야 병합한다. 예약 성공을 실제 울림으로 보고 금지.
- shared/client(**동결**): Android·Desktop API 클라이언트(P9). `:shared`·ktor-client만 의존(저장소는 `OutboxStore` 포트 뒤로), 서버 미의존(BoundaryTest).
  HTTP 응답 판정은 shared `protocol/ApiStatus` 하나(storage `OutboxRouting`·웹 `web/src/api`도 같은 규칙).
- shared/engine(M10, **동결**): 울림 엔진(`EngineCore`, 엔진 포트), 서버 계약(`RemoteApplier`, `PushMessageAdapter`), 계정 핵심(`AccountCore`, `AccountLedger`, `SessionStore` 포트),
  메시지 처리와 동기화(`MessageHandler`, `SyncFetcher`). `:shared`·`:shared:storage`·`:shared:client`만 의존, UI/서버/Android SDK 금지(`checkEngineBoundary`). OS 구현(예약·울림·환경)은 각 앱.
- shared/appcore(M10, **동결**): 엔진 상태를 공통 화면 모델로 바꾸는 층과 서버·엔진 기반 포트(그룹·일정·기기·참여·충돌). `:shared:engine`·`:shared:ui`만 의존(`checkAppcoreBoundary`).
- desktopApp(M10, **동결**, 0.1.x, Electron 이전까지): Compose Desktop 앱. 데스크톱 포트, 프로세스 내 예약(`InProcessAlarms`/`WallTimer`), 울림 창·소리·D-Bus 알림, 인증(PKCE loopback, Secret Service/600 파일),
  SSE 동기화, 트레이·자동 시작, 패키징. Linux 전용은 `app.larmu.desktop.linux`. 서버·conformance·미리보기 가짜·dev 로그인 미포함(`checkDesktopBoundary`).
- shared/conformance(**동결**, Kotlin 러너): 테스트 전용 fixture 판정 러너. :shared commonTest·:server test만 의존, 앱/서버 런타임 의존 금지(APK dex·서버 runtime classpath 검사).
- 메모리/빌드/테스트는 순차 실행한다. 실기기와 서버 운영 검증을 로컬 결과와 구분한다.

검증: `./gradlew :shared:jvmTest :shared:testAndroidHostTest :shared:client:jvmTest :server:test`,
`./gradlew :androidApp:assembleDebug`, `pnpm -C web build`, `pnpm -C web test`,
`pnpm -C web test:contract`(`:server:test` 또는 `--tests app.larmu.server.WebContractTest` 바로 뒤, 골든이 소스보다 오래되면 실패),
`docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet`,
`docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .`.
새 Android(`android/`): `android/gradlew -p android test assembleDebug`(이 폴더의 wrapper, Firebase 없음, 플랫폼 `android-37.2` 필요), 계약 생성물 `node ui-contract/scripts/android-res.mjs --check`(고친 뒤 `--write`)와 `node --test ui-contract/scripts/android-res.test.mjs`, 계정 계약 시험 `.github/ci/android-contract.sh`(배포 compose의 Go 서버 이미지·PostgreSQL 이미지가 있어야 함, CI `android contract (go)` 잡, ADR 0043).
Go 서버(`server-go/`, G1~): `cd server-go && gofmt -l . && go vet ./... && go test ./...`(DB 시험은 testcontainers-go·Docker, `-short`면 건너뜀, Flyway 실제 적용은 `LARMU_FLYWAY_TEST=1`), 이미지 `docker build -f deploy/server-go.Dockerfile -t lets-alarm-server-go:local .`, migrate 초안 `docker compose --env-file deploy/.env.example -f deploy/compose.yaml -f deploy/compose.server-go.yaml config --quiet`(CI `server-go` 잡, image 잡의 `.github/ci/server-go-smoke.sh`), Go 웹 계약 골든은 비교 시험 `web-contract`가 `PARITY_WEB_CONTRACT_DIR`에 쓰고 `LARMU_WEB_CONTRACT_DIR=<그 폴더> pnpm -C web test:contract`로 대조(CI `parity` 잡). 실서버 스모크 e2e는 `.github/ci/server-e2e.sh kotlin|go`(이미지와 `web/dist`가 있어야 함, 배포 compose 스택에 `web/playwright.smoke.config.ts`를 돌림, CI `smoke` 잡). 부하·메모리 측정은 손으로 `gh workflow run load.yaml -R jjyn0215/larmu --ref <branch> -f server=both`(`.github/ci/server-load.sh kotlin|go`, 생성기 `server-go/cmd/loadgen`, 결과는 run 요약과 아티팩트 `load-<server>`, 게이트 아님). G8 운영 데이터 리허설 스크립트(`deploy/rehearsal/`)는 `python3 -I deploy/rehearsal/compare_reads_test.py`(CI checks 잡)와 `.github/ci/rehearsal-trial.sh <go image> <kotlin image>`(VM 모양의 가짜에 끝까지, CI image arm64 잡)로 확인하고, VM 실행은 deploy/README "G8 운영 데이터 리허설". Go 서버 전환 스크립트(`deploy/release/*-go.sh`)는 `.github/ci/cutover-trial.sh <go image> <kotlin image>`(VM 모양의 가짜에 전환·롤백·실패 롤백, CI image amd64 잡)로 확인하고, VM 실행은 deploy/README "Go 서버 전환 런북". 웹만 바꾸는 배포 스크립트(`deploy/release/*-web.sh`, G8 뒤)는 `.github/ci/web-release-trial.sh <go image> web/dist`(VM 모양의 가짜에 배포·롤백·실패 롤백·거부, CI smoke go 잡, Caddy가 VM의 Tailscale 주소에 붙으므로 그 주소를 loopback에 먼저 더함)로 확인하고, VM 실행은 deploy/README "웹 배포 (Go 서버 뒤)".
데스크톱(M10): `./gradlew :shared:engine:jvmTest :desktopApp:test :desktopApp:checkDesktopBoundary`(Android SDK 없이 `-PenableAndroid=false -PenableDesktop=true`).
rpm `:desktopApp:packageRpm`(시스템 rpmbuild·createrepo_c, 이 LXC에 설치됨), Linux 저장소 스크립트는 `deploy/linux-repo/test-publish.sh`(VM 반영은 `vm-sync.sh`, VM에 rsync 없음), 클라이언트 검증 `larmu-heavy deploy/linux-repo/check-clients.sh`(docker). 저장소 서명 키는 `~/.larmu-signing/`에만. 실기 결과는 `docs/m10-linux-verification.md`에 LXC 결과와 나눠 적는다.
서버만: `-PenableAndroid=false -PenableIos=false`. iOS는 Mac에서 `-PenableIos=true`.
KMP 모듈은 `com.android.kotlin.multiplatform.library`(P11): Android 단위는 `:shared:testAndroidHostTest`, 계측 APK는 `:shared:assembleAndroidDeviceTest`·`:androidApp:assembleDebugAndroidTest`.
공유 UI·UI 계약(P4·P10): `./gradlew :shared:ui:desktopTest`(Android SDK 없이: `-PenableAndroid=false -PenableDesktop=true`),
`node ui-contract/scripts/strings.mjs --check && node ui-contract/scripts/check-tokens.mjs && pnpm -C web test:gen`.
웹 v4 B2 토큰 원본은 `ui-contract/b2-tokens.json`(`design/web-v4/b2/tokens.css`와 같아야 함, `node ui-contract/scripts/check-b2-tokens.mjs`, test:gen에 포함), 생성물 `web/src/generated/b2.css`(`--b2-*`), B2 CSS 날값 검사 `node web/scripts/lint-b2.mjs`(test:gen에 포함). 문구 원본은 `ui-contract/i18n/strings.json`(ko/en, 추가 절차는 ui-contract/README).
언어 목록은 `ui-contract/i18n/languages.json`(draft/shipped), 번역은 `ui-contract/i18n/l10n/<id>.json`(키 단위 en 폴백, docs/i18n-plan.md). 키 추가·en 수정은 strings.json에서만, 번역 파일은 그 언어 작업만 쓴다.

API 경로: 제품 API는 `/api/v1/...`, 프로세스 health는 `/api/health`.
Caddy `handle /api/*`는 prefix를 보존한다. 웹 API base는 `/api/v1`.
저장소 검증에는 `./gradlew :shared:storage:jvmTest`를 포함한다. 서버만 플래그에서는 이 태스크가 없으므로 플래그 없이 따로 실행한다(예: `./gradlew :shared:jvmTest :shared:storage:jvmTest :server:test` 또는 `./gradlew :shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false` 후 `./gradlew :shared:storage:jvmTest`).

CI 검증 흐름(2026-12-13): 무거운 검증은 LXC의 larmu-heavy 대신 GitHub Actions에서 한다.
- 가벼운 검사(문구·토큰 스크립트, vitest 일부 파일, 단일 테스트 클래스 등)는 로컬에서 바로 한다.
- 무거운 것(Gradle 전체, shared UI desktopTest, e2e, docker build, 패키징)은 커밋 → `tools/push-branch.sh <branch>` → `tools/ci-status.sh <branch>` → 초록이면 병합.
  ci-status는 그 브랜치의 그 커밋 실행만 골라 끝날 때까지 기다리고, 잡별 결과·시간, 실패 스텝, 실패 줄(Gradle은 CI에서 실패 테스트 메시지 전체를 찍음)과 로그 꼬리, 아티팩트를 보여 준다.
  종료 0은 `CI` 워크플로가 돌았고 모두 초록일 때만, 1 실패, 2 진행 중·시간 초과·API 실패 지속, 3 `CI` 실행 없음.
  실패 리포트(테스트 결과 XML·HTML, Playwright trace)는 `gh run download <run-id> -R jjyn0215/larmu -n <artifact> -D <dir>`. 같은 브랜치에 새로 push하면 이전 run은 취소된다.
- `.github/workflows/ci.yaml`이 위 검증 목록 전부를 모든 브랜치 push마다 병렬로 돌린다: 웹·계약 검사(fixtures, 문구·토큰, Android 계약 생성물, test:gen, test, build, build:release 가드, compose config),
  JVM 테스트 바로 뒤 test:contract, Android 단위·assembleDebug·계측 APK 빌드(`-PlarmuFirebase=false`), 새 Android(`android/` 테스트·assembleDebug, 디버그 APK 아티팩트), 새 Android 계정 계약 시험(Go 서버), shared UI 3샤드(LXC와 같은 Noto Sans JP), 데스크톱, e2e 6샤드(테스트 단위, 한글은 Noto Sans KR), 서버 이미지 amd64·arm64, push·CI 도구 시험(`tools/push-tools-test.sh`).
  Gradle 빌드 캐시를 쓰므로 입력이 그대로인 테스트는 FROM-CACHE로 끝난다. 캐시가 의심되면 `gh workflow run ci.yaml -R jjyn0215/larmu --ref <branch> -f build_cache=false`(결과는 그 run이 목록에 뜬 뒤 `tools/ci-status.sh <branch>`: 같은 커밋의 새 run이 그 워크플로의 이전 run을 대신한다).
  build:release는 시행일 가드에 걸리면 경고로만 두고 가짜 날짜로 다시 빌드해 나머지를 확인한다. shared UI 샤드는 패키지로 나누며 마지막 샤드가 나머지 전부를 돈다(샤드를 바꾸면 제외 목록을 함께 고친다).
- 패키지(.deb/.rpm, dpkg-deb, 풀어서 `--self-check`, test-publish.sh)는 `.github/workflows/package.yaml`(수동, `v*` 태그, desktopApp·deploy/linux-repo 변경 때), 패키지는 아티팩트 `linux-packages`.
- 로컬 larmu-heavy는 CI에서 못 하는 것에만 쓴다: 실기기·에뮬레이터용 APK(Firebase 설정 필요), 패키지 설치 시험(check-clients.sh), 서버 운영 검증. 보고에는 CI run 링크와 결과를 로컬 결과와 나눠 적는다.
- 병합 뒤 원격 작업 브랜치는 `tools/push-branch.sh --delete <branch>`로 지운다(`--list`로 확인).
