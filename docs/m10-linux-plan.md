# M10 Linux 데스크톱 클라이언트 — 구현 계획

작성 2026-12-01(사용자 지시: "리눅스 클라이언트를 지금 계획해 제작에 들어간다"). 기준 PRD-SRS 개정 8: 1절 플랫폼 표, 3절 FR-024/FR-031, 4절 Desktop 화면, 6.3-9 지연 규칙, 6.5 Desktop, NFR-001/002/010/012, 10절 M10(Windows, Linux 먼저).
범위: **Linux x86_64 Compose Desktop 앱**. Windows는 같은 모듈에 어댑터만 추가하는 후속, macOS 화면 방식 결정과 arm64는 범위 밖(11절).
계약: 실행 중이고 PC가 깨어 있을 때만 **최선 노력 울림**. 종료, 절전 중에는 울리지 않고, 깨어나면 6.3-9 지연 규칙. 정시 SLI 제외(NFR-002).

## 0. 출발점(2026-12-01 저장소 확인)

| 자산 | 상태 | M10 영향 |
|---|---|---|
| `:shared:ui` | commonMain + `jvm("desktop")`, desktopTest 30여 개, `PlatformPorts` 20개 포트 | 화면 재작성 없음. `PreviewPorts`(desktopMain)는 테스트에서만 쓰임 → desktopTest로 옮겨 배포물에서 뺀다 |
| `:shared:storage` | `jvm()` 타깃 있음, jvmTest가 `sqlite-driver` 사용 | JVM SQLite 드라이버로 바로 사용. settings가 `enableAndroid/enableIos`일 때만 include → `enableDesktop` 추가 필요 |
| `:shared:client` | `jvm()` 타깃, `LarmuApi`, `OutboxSender`, `SessionAuth` | **SSE 리더 없음** → 추가 |
| 엔진 | `androidApp/engine/EngineCore.kt`(1,685줄), `Ports.kt`, `sync/ServerContract.kt`, `LedgerOutboxStore.kt`는 `android.*` import 없음 | 데스크톱이 쓰려면 **새 공용 모듈로 이동**(복제 금지 규칙) |
| 계정 | `AccountService`, `SessionStore`, `AccountLedger`, `IdTokens`가 `Activity`/`Context`에 묶임 | 플랫폼 무관 핵심만 이동, 저장소와 토큰 공급은 포트 |
| 서버 기기 | `Platform.DESKTOP` 있음, Flyway V2 CHECK에 `DESKTOP` 포함, `POST /devices`가 DESKTOP 등록과 NATIVE 세션(90일)을 이미 발급, 기기 한도 계산도 플랫폼 무관 | **Flyway 불필요**. 단 `requireAndroidActor`가 DESKTOP을 403 `PLATFORM_NOT_SUPPORTED`로 막음(`/sync/acks`, 회차 행동) → 서버 변경 필요 |
| 서버 실시간 | `GET /events` SSE가 Bearer(NATIVE) 허용, `session-revoked` 이벤트, 사용자당 SSE 3개 상한 | 데스크톱 동기화 경로로 사용. FCM 대상은 `platform='ANDROID'`만이라 데스크톱엔 FCM 없음(의도와 일치) |
| 로컬 원장 | `reservation.api` CHECK가 `ALARM_CLOCK`, `ALLOW_WHILE_IDLE`만 | 데스크톱 예약 표시용 `IN_PROCESS` 추가 → SQLDelight v14 마이그레이션 |
| 시간 규칙 | `RingingContract`(10분 울림, 10분 지연 창, 60분 만료), `Reconciler.decide`는 shared | 지연 규칙 그대로 재사용 |
| 웹 | 기기 목록에 `DESKTOP` → "PC 앱" 문구 있음 | 웹 변경 없음 |
| 소리 | `androidApp/src/main/res/raw/alarm_tone.wav` | Gradle 복사로 단일 원본 유지 |
| 이 LXC | x86_64, JDK 17, `jpackage`, `dpkg-deb`, `fakeroot`, `dbus-daemon` 있음. `rpmbuild`, `Xvfb`, `appimagetool`, 오디오 도구 없음, 헤드리스 | deb 빌드와 D-Bus 모의 시험은 가능, 창/소리/트레이 실검증은 사용자 PC |

## 1. 모듈 구조

| 모듈 | 대상 | 의존 | 내용 |
|---|---|---|---|
| `:shared:engine`(신규) | KMP `jvm()` + Android library | `:shared`, `:shared:storage`, `:shared:client` | `EngineCore`, 엔진 포트(`OsAlarmPort`, `RingingPort`, `EngineEnv`, `EngineLog`, `DirectBootStore` 인터페이스), `RemoteApplier`, `PushMessageAdapter`, `LedgerOutboxStore`, 계정 세션 핵심(`AccountCore`: 로그인, 갱신, 철회, 로그아웃 순서). Android/데스크톱 구현은 각 앱에 |
| `:desktopApp`(신규) | Kotlin JVM + Compose Desktop `application {}` | `:shared`, `:shared:storage`, `:shared:client`, `:shared:engine`, `:shared:ui` | `main()`, 데스크톱 `PlatformPorts`, 엔진/울림/알림/D-Bus/인증/동기화/상주 어댑터, 패키징. 패키지 `app.larmu.desktop`, 하위 `linux/`에 Linux 전용(Windows 때 `windows/` 추가) |
| `androidApp` | 기존 | + `:shared:engine` | 이동한 코드 import만 바뀜, 동작 변화 없음 |

경계 규칙(AGENTS.md에 추가):

| 검사 | 방법 |
|---|---|
| `:desktopApp`은 서버, `:shared:conformance` 런타임 미의존 | `checkDesktopBoundary`: runtimeClasspath에 `:server`, `:shared:conformance` 없음 + `createDistributable` 산출 jar에 `app/larmu/server/`, `app/larmu/shared/conformance/`, `PreviewPorts`, `android/` 클래스 없음, `app/larmu/ui/platform/PlatformPorts`와 `app/larmu/client/OutboxSender` 있음(스캔이 진짜임을 증명, APK 검사와 같은 방식) |
| `:shared:engine`은 UI, 서버, Android SDK 미의존 | 모듈 내 `checkEngineBoundary`(android*/ 밖 `android.` import 0, 프로젝트 의존 허용 목록) |
| 서버 | 기존 BoundaryTest에 `:shared:engine`, `:desktopApp` 클래스 부재 추가 |
| `:shared:ui` | 기존 `checkUiBoundary` 유지(엔진 미의존, 포트로만) |
| APK | 기존 `checkApkBoundary`에 `Lapp/larmu/desktop/` 부재 추가 |

Gradle 플래그: `enableDesktop` 기본값을 `enableAndroid`와 같게(현재 `:shared:ui`와 동일 규칙). settings에서 `:shared:storage`, `:shared:engine`, `:desktopApp` include 조건에 `enableDesktop` 추가. Android SDK 없이: `-PenableAndroid=false -PenableDesktop=true`.

## 2. 울림 엔진

| 항목 | 결정 |
|---|---|
| 재사용 범위 | 계획, 회차 ID, reducer, 지연/누락 판정, 10분 종료, 스누즈, 원격 effect 적용은 전부 `EngineCore` + shared. 데스크톱은 포트 구현만 |
| `OsAlarmPort` | `InProcessScheduler`: 원장 예약을 메모리 우선순위 큐로. `arm()`은 `ReservationApi.IN_PROCESS` 반환. 프로세스가 없으면 예약도 없음(앱 시작 때 원장 대사로 복구) |
| 타이머 | 단일 코루틴. `min(다음 트리거, 30초)`만큼 대기 후 **벽시계(UTC)로 재판정**. JVM `nanoTime`(CLOCK_MONOTONIC)은 Linux 절전 중 멈추므로 대기 길이에만 쓰고 도달 판정은 UTC. 30초 주기는 CPU 깨움이 미미하고 절전을 막지 않음(NFR-010) |
| 절전 복귀 | ① logind 시스템 버스 `org.freedesktop.login1.Manager.PrepareForSleep(false)` 신호 → 즉시 대사. 권한 불필요, inhibitor lock은 잡지 않음(절전 방해 금지). ② 보조: 주기마다 `벽시계 경과 - 단조 경과 > 5초`면 절전 또는 시계 변경으로 보고 대사(logind 없는 환경 대비) |
| 시계/시간대 변경 | ②와 같은 점프 감지 → 미래 회차만 재계산(6.3-9). 알람은 고정 IANA라 울림 시각 불변, 표시용 시스템 시간대는 `timedate1` 신호 또는 `/etc/localtime` 변경 감지로 다시 읽음(JVM 기본 시간대 캐시 주의) |
| 늦은 회차 | `Reconciler.decide` 그대로: 최초+10분 이내 한 번 `LATE_RING`, 이후 60분까지 누락 기록과 놓친 알람 표시, 종료된 회차는 다시 울리지 않음 |
| 10분 자동 종료 | `RingRequest.ringUntil`을 스케줄러가 관리, 미응답 기록(사용자 해제 아님) |
| `EngineEnv` | `exactAlarmAllowed()=true`(의미상 "제한 없음", 정시 보장은 아님), `isUserUnlocked()=true`, `bootCount()`=`/proc/sys/kernel/random/boot_id` 해시, `elapsedRealtimeMs()`=`/proc/uptime`(절전 포함 경과, Android elapsedRealtime 대응. 실측으로 확인, 실패 시 null → UTC 대체) |
| `DirectBootStore` | Direct Boot 개념 없음 → 원장만 쓰는 no-op 구현(로드는 빈 스냅숏) |
| 원장 | SQLDelight JVM 드라이버, `$XDG_DATA_HOME/larmu/larmu.db`(기본 `~/.local/share/larmu`), 디렉터리 700 |
| 단일 인스턴스 | `$XDG_RUNTIME_DIR/larmu.lock` 파일 잠금 + 로컬 소켓. 두 번째 실행은 첫 인스턴스 창을 앞으로 부르고 종료(자동 시작과 수동 실행 겹침으로 두 번 울리는 것 방지) |
| 앱을 닫아도 울리기 | **권장안**: 창 닫기 = 창만 숨기고 프로세스 상주(설정 "창을 닫아도 울리기", 기본 켬). 로그인 시 자동 시작은 **XDG autostart**(`~/.config/autostart/app.larmu.desktop`, `--background`). 첫 실행 준비 화면에서 묻고 기본 선택 켬. `systemd --user`는 그래픽 세션 환경 변수(표시, 오디오)가 늦게 잡히고 세션 밖 프로세스가 되어 비권장. 완전 종료는 트레이 메뉴 또는 설정의 "종료" |

## 3. 울림 표시

| 항목 | 결정 |
|---|---|
| 울림 창 | `RingingPort.start` → 전용 Compose `Window`(shared `RingScreen` 그대로), `alwaysOnTop=true`, 화면 가운데 큰 창, 전체 화면 아님(다른 작업 강제 가림 방지). Wayland는 앱이 포커스/최상위를 강제할 수 없어 뒤에 열릴 수 있음 → 소리와 알림이 1차 신호 |
| 알림 | D-Bus `org.freedesktop.Notifications.Notify`, `urgency=2(critical)`, `resident=true`, 액션 `dismiss`, `snooze`(서버가 스누즈 불가면 생략), `ActionInvoked` 신호로 `EngineCore` 행동 호출. 본문은 알람 이름만(그룹, 멤버 정보 없음). 잠금 상태(`login1 Session.LockedHint`)면 일반 이름. 알림 서버 없음/실패는 울림 창과 소리로 계속, 준비 상태에 표시 |
| 오디오 | `javax.sound.sampled.Clip` 반복(WAV PCM, ALSA 기본 장치 → PipeWire/PulseAudio ALSA 플러그인 경유). 열기 실패 시 `pw-play` → `paplay` 외부 프로세스 대체. 앱 내 볼륨만 서서히 올림, **시스템 볼륨, 음소거, 방해 금지는 바꾸지 않음** |
| 볼륨/방해금지 확인 | 준비 상태 점검만: `wpctl` 또는 `pactl`이 있으면 기본 싱크 음소거/0% 감지 → `ALARM_VOLUME` 확인 필요. GNOME `show-banners=false` 또는 알림 서버 `Inhibited` 속성 → `DO_NOT_DISTURB`(알림이 안 보일 수 있음, 소리와 창은 그대로) |
| 진동 전용 모드 | 데스크톱에서 진동 불가 → 소리 없이 창과 알림만(설정 화면에 그 의미로 표시) |
| 시험 울림 | `EnginePort.startTestRing` 데스크톱 구현(같은 창, 소리, 알림), 들렸는지 묻는 기존 흐름 재사용 |

## 4. 동기화, 푸시, 서버 변경

| 항목 | 결정 |
|---|---|
| 실시간 | `GET /api/v1/events` SSE(Bearer). `:shared:client`에 `EventStream` 추가(ktor 스트리밍 + 줄 파서, `Last-Event-ID`, `retry`, heartbeat 30초 무응답 시 재연결, `session-revoked` → `SessionAuth.sessionRevoked`). `envelope`는 Android FCM과 같은 `PushMessageAdapter` → `EngineCore`(RemoteApplier)로 |
| 백업 | SSE 끊김 동안 지수 백오프 재연결 + `GET /sync?cursor` 15분 주기, 시작, 절전 복귀, 온라인 복귀 때 즉시. `410 FULL_SYNC_REQUIRED` → `/sync/snapshot` |
| 오프라인 | 로컬 원장에서 계속 계획(NFR-001, 서버 회차 목록 의존 아님 — 웹과 다름). 본인 행동은 원장 기록 후 즉시, outbox는 `OutboxSender` |
| 실행 보고, ACK | `POST /sync/acks`(적용 ACK, RINGING 실행 보고). 원격 스누즈의 "30초 이내 RINGING 증거"가 이 보고에 의존 |
| 기기 등록 | `POST /devices` `platform=DESKTOP`, `capabilities=["bestEffort"]`, `engineVersion`, `tzdbVersion`(번들 JRE tzdata), `osVersion`(`/etc/os-release` PRETTY_NAME), `displayName` 기본 호스트 이름(G3 규칙). 설치 ID는 원장 파일에 생성 |
| 기기 한도 | DESKTOP은 **알람 기기**: "알람 받을 기기" 확인 후 `alarmEnabled=true`, 무료 3대에 포함, 초과 시 422 `DEVICE_LIMIT_EXCEEDED` 기존 화면. 웹 로그인 상한(FR-031)과 무관(NATIVE 세션) |
| 서버 변경 | ① `requireAndroidActor` → `requireNativeAlarmActor`(ANDROID 또는 DESKTOP, IOS는 계속 403): `/sync/acks`, 회차 행동(SELF, GROUP), `acks()` 내부. ② 세션 철회 시 `emitSessionRevoked`를 DESKTOP에도(durable 이벤트, FCM 행은 토큰 없으니 생기지 않음). ③ Flyway 없음, 웹 계약 골든 변화 없음 예상(테스트로 확인). 운영 배포는 별도 사용자 승인 후 `--no-deps` |
| SSE 상한 | 사용자당 3개: 데스크톱 1 + 웹 탭 2. 넘으면 429 `SSE_LIMIT` → 데스크톱은 REST 폴링으로 내려가고 재시도(값 조정은 위험 표 참고) |

## 5. 인증

| 단계 | 내용 |
|---|---|
| 1 | 시스템 브라우저(`xdg-open`, 실패 시 URL 표시와 복사)로 Google OAuth, **loopback redirect `http://127.0.0.1:<임의 포트>`** + PKCE S256 + `state`, scope `openid email profile` |
| 2 | 코드 → Google 토큰 엔드포인트 → Google ID 토큰 |
| 3 | Android와 같은 `accounts:signInWithIdp`(Identity Toolkit REST, `GoogleIdTokens.firebaseToken` 로직을 `:shared:engine` 또는 `:shared:client`로 옮겨 공유) → Firebase ID 토큰 + Firebase refresh token |
| 4 | `POST /devices`로 서버 NATIVE 세션(90일) |
| 갱신 | 세션 재인증(`/sessions/reauth`, 만료 전 재로그인)은 Firebase refresh token(`securetoken.googleapis.com`)으로 브라우저 없이 새 ID 토큰. 실패하면 브라우저 로그인 다시 |
| 저장 | 서버 세션 토큰 + Firebase refresh token: **Secret Service**(D-Bus `org.freedesktop.secrets`, GNOME Keyring/KWallet) 우선. 없으면 `$XDG_CONFIG_HOME/larmu/credentials`(파일 600, 디렉터리 700) + 설정에 "키링 없음, 파일에 저장" 표시. 로그 출력 금지 |
| 개발 | debug 실행 플래그 `larmu.devAuth`(로컬 서버 `dev:<subject>` 토큰, Android `DevIdTokens`와 같은 규칙, 배포물에서 제외를 경계 검사에 포함) |
| 설정 주입 | 데스크톱 OAuth 클라이언트 ID/비밀, Firebase API 키는 gitignore된 로컬 파일 또는 Gradle 속성에서 빌드 시 주입. 설치형 앱의 클라이언트 비밀은 Google 기준 기밀 아님이지만 저장소에는 넣지 않음 |

사용자 작업(구현과 분리): 12절.

## 6. 패키징, 배포

| 항목 | 결정 |
|---|---|
| 형식 | Compose `nativeDistributions` **Deb**(이 LXC에서 `dpkg-deb`, `fakeroot`로 빌드 가능). **AppImage**는 Compose `AppImage`(앱 이미지 디렉터리) + `appimagetool` 포장 별도 태스크(도구는 버전/해시 고정해 받아 격리 디렉터리에서 실행). rpm은 `rpmbuild` 없음 → 범위 밖(Fedora는 AppImage) |
| 런타임 | jlink 최소 모듈(`java.desktop`, `java.sql`, `java.naming`, `jdk.unsupported`, `jdk.crypto.ec`, `java.net.http` 등 `suggestRuntimeModules`로 확정). 예상 deb 70~100MB(Skiko 포함), L11에서 실측해 README 기록 |
| 아이콘 | `design/icon/v3-gemini/dawn-bell` SVG → 16~512px PNG. LXC에 SVG 변환 도구가 없으므로 desktopApp 내부 Gradle 태스크에서 Compose/Skia로 렌더(새 외부 도구 없음) |
| .desktop | `Name=Larmu`, `Categories=Utility;Clock;`, `StartupWMClass` 일치, `Exec=… %U`, 아이콘 hicolor. autostart 파일은 앱이 사용자 디렉터리에 씀(패키지가 전역 autostart 설치 안 함) |
| 서명 | 베타: `SHA256SUMS` 동봉. 출시 전: 사용자 보관 GPG 키로 분리 서명(비용 0, PRD 6.5 Linux 서명 관리 항목) |
| 자동 업데이트 | 범위 밖. 앱이 서버 `minAppVersion` 류 안내만 할지는 후속 |
| 배포 채널 | 베타는 파일 직접 전달. `larmu.app` 다운로드 페이지는 서버(Caddy) 변경이라 출시 전 별도 결정 |
| 빌드 장소 | 이 LXC(amd64)에서 linux-x64만. jpackage는 교차 빌드 불가 → arm64는 arm64 Linux 빌더 필요(공용 VM `oracle-test3`에서 빌드 금지) → 범위 밖 |
| 최소 지원(권장) | x86_64, glibc 2.35+: Ubuntu 22.04+, Debian 12+, Fedora 40+(AppImage). GNOME/KDE, Wayland(XWayland 경유)와 X11 |

## 7. UI

| 항목 | 결정 |
|---|---|
| 화면 | `:shared:ui` 그대로(`LarmuApp`). 첫 릴리스는 휴대폰 레이아웃을 최대 폭 제한 가운데 열로, 창 기본 480x800, 최소 400x640. PRD 4절의 넓은 관리 화면은 후속 |
| 뒤로 | 예측형 뒤로 없음. `BackPort` 데스크톱: Esc, Alt+←, 마우스 뒤로 버튼, `drawsBackArrow=true`(상단 뒤로 화살표) |
| 키보드 | Tab 순서, Enter/Space 실행, 포커스 링 토큰 확인. 울림 창에서 키 하나로 해제되지 않게(포커스된 버튼만) |
| 트레이 | Compose `Tray`(AWT SystemTray). KDE, Ubuntu GNOME(AppIndicator 기본 탑재)은 표시, 순정 GNOME은 없음 → 없으면 창 닫을 때 한 번 "창을 닫아도 울려요" 안내 |
| 기타 포트 | `Haptics` no-op, `GlassCapability` Skia 블러 가능(`PreviewPorts` 기준 재확인), `SharePort` 클립보드 복사, `FileSavePort` AWT `FileDialog`, `LocaleFormat` JVM 로캘, `PermissionPort.openFix`는 안내만 |
| 준비 상태 | `ReadinessIssue`에 데스크톱 항목 추가: `AUTOSTART`(자동 시작 꺼짐), `BACKGROUND`(창 닫으면 안 울림), 기존 `NOTIFICATIONS`, `ALARM_VOLUME`, `DO_NOT_DISTURB` 재사용, 항상 `LIMITED`인 "PC가 잠자거나 꺼지면 울리지 않아요, 휴대폰도 함께 켜 두세요"(PRD 4절). 문구는 `ui-contract/i18n/strings.json` 절차로, 짧게 |
| 취향 | 긴 설명문, 알약 배지, 가운데 점 구분자 금지. 전환은 공용 X축 전환 그대로. 메뉴바(MenuBar) 없음 |

## 8. 테스트, 검증

| 층 | 내용 | 어디서 |
|---|---|---|
| 엔진 단위 | 이동한 `EngineCoreTest` 등 + 데스크톱 스케줄러: 가짜 시계로 정시, 절전 점프(5분/15분/2시간), 시계 앞뒤 변경, 지연 울림 한 번, 10분 종료, 스누즈가 절전을 넘을 때, 두 번째 인스턴스 | LXC `:shared:engine:jvmTest`, `:desktopApp:test` |
| D-Bus | 사설 `dbus-daemon --session`에 모의 알림 서버, 모의 logind(`PrepareForSleep` 송신)를 띄워 어댑터 시험(시스템 버스 이름은 주소 주입으로 대체) | LXC |
| 인증 | PKCE, state 불일치, loopback 파서, ktor mock 토큰/Identity Toolkit, 파일 600 확인, Secret Service 없음 대체 | LXC |
| 동기화 | `EventStream` 파서(재연결, `Last-Event-ID`, `session-revoked`), `:server:test`에 DESKTOP acks/행동 허용, IOS 403 유지, 세션 철회 이벤트 | LXC |
| UI | `:shared:ui:desktopTest` 회귀 + 울림 창, 준비 상태 데스크톱 항목 | LXC(헤드리스) |
| fixture(NFR-012) | 데스크톱은 서버와 같은 JVM 경로라 `:shared:jvmTest`가 같은 결과를 보증. 추가로 배포 런타임(jlink JRE)의 tzdata 버전을 등록에 보내고, `:desktopApp:test`에서 공통 fixture 러너 1회(12절 U9 승인 시) | LXC |
| 패키지 | `packageDeb` 후 `dpkg-deb -I/-c` 내용 검사, `dpkg-deb -x`로 풀어 `--self-check`(헤드리스: 원장 열기, 스케줄러 1틱, 종료) 실행. 시스템 설치는 하지 않음 | LXC |
| 실기 | 설치/제거, 로그인, 알람 기기 등록, 정시 울림(창, 소리, 알림 액션), 창 닫은 뒤 울림, 자동 시작, 절전 복귀 지연 울림/누락, 잠금 화면, 방해 금지, Wayland와 X11, 트레이, 다른 기기 해제의 SSE 반영 | **사용자 PC**(12절). 결과는 `docs/m10-linux-verification.md`에 LXC 결과와 분리 기록. 예약 성공을 실제 울림으로 보고하지 않음 |

## 9. 단계(커밋 단위, 순서)

Gradle은 한 번에 하나, `--max-workers=2`. 각 단계 끝에 표의 검증 명령. 공통 회귀: `./gradlew :shared:jvmTest :shared:storage:jvmTest :shared:client:jvmTest`.

| # | 커밋 내용 | 검증 | 크기 |
|---|---|---|---|
| L1 | `:shared:engine` 신설, `EngineCore`/엔진 포트/`ServerContract`/`LedgerOutboxStore` 이동(내용 무변경, 패키지 유지), 관련 테스트 이동, androidApp 의존 추가, 경계 검사 | `./gradlew :shared:engine:jvmTest :androidApp:testDebugUnitTest :androidApp:assembleDebug`(APK 경계 포함) | L |
| L2 | 계정 핵심 이동: `AccountCore`(세션 시작, 갱신, 철회 순서), `IdTokenSource`의 `Activity`를 불투명 `SignInHost`로, `SessionStore`/`AccountLedger` 인터페이스화(Android 구현은 남김), `firebaseToken` 공유 | L1과 같음 | M |
| L3 | 서버: `requireNativeAlarmActor`(DESKTOP 허용), DESKTOP 세션 철회 이벤트, 테스트(DESKTOP acks/SELF/GROUP 허용, IOS 403 유지) | `./gradlew :server:test` 직후 `pnpm -C web test:contract`, `docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .` | S |
| L4 | storage v14: `ReservationApi.IN_PROCESS`(CHECK 재작성 마이그레이션), 마이그레이션 시험 | `./gradlew :shared:storage:jvmTest :shared:testAndroidHostTest :androidApp:testDebugUnitTest` | S |
| L5 | `:desktopApp` 골격: settings 플래그, `main()`, 원장 경로, 단일 인스턴스, 데스크톱 `PlatformPorts`(로그인 전 로컬 알람까지), `PreviewPorts` → desktopTest 이동, `checkDesktopBoundary`, 서버 BoundaryTest/APK 검사 갱신 | `./gradlew :desktopApp:test :desktopApp:checkDesktopBoundary :shared:ui:desktopTest -PenableAndroid=false -PenableDesktop=true`, `./gradlew :androidApp:assembleDebug` | M |
| L6 | 엔진 어댑터: `InProcessScheduler`, `EngineEnv`(boot_id, uptime), 점프 감지, logind 신호(dbus-java, JDK 유닉스 소켓 전송), 대사 트리거 | `./gradlew :desktopApp:test`(가짜 시계, 사설 D-Bus) | M |
| L7a | shared/ui: 데스크톱 준비 상태 항목, 문구(ui-contract 절차) | `node ui-contract/scripts/strings.mjs --check && node ui-contract/scripts/check-tokens.mjs && pnpm -C web test:gen`, `./gradlew :shared:ui:desktopTest`, `:androidApp:assembleDebug` | S |
| L7b | 울림 표시: 울림 창, 오디오(Clip + 외부 대체), D-Bus 알림 액션, 잠금 감지, 시험 울림, 볼륨/방해금지 점검 | `./gradlew :desktopApp:test` | M |
| L8 | 인증: loopback OAuth PKCE, Identity Toolkit, refresh 갱신, Secret Service/600 파일, devAuth | `./gradlew :desktopApp:test :desktopApp:checkDesktopBoundary` | M |
| L9 | 동기화: `:shared:client` `EventStream`, 데스크톱 SyncLoop(SSE, REST 백업, 410, acks/실행 보고, outbox), DESKTOP 기기 등록과 한도 처리 | `./gradlew :shared:client:jvmTest :desktopApp:test`. 선택: 로컬 서버(dev 인증) 대상 수동 e2e | M |
| L10 | 상주, 자동 시작: 창 닫기 동작, 트레이(없을 때 안내), XDG autostart 토글, `--background` | `./gradlew :desktopApp:test` | S |
| L11 | 패키징: 아이콘 렌더 태스크, `.desktop`, Deb, AppImage 태스크, `SHA256SUMS`, `--self-check`, 크기 실측 | `./gradlew :desktopApp:packageDeb`, `dpkg-deb -I/-c`, 풀어서 `--self-check` | M |
| L12 | 문서: README M10 절(결정, 한계, 크기), AGENTS.md(모듈 규칙, 검증 명령), `docs/m10-linux-verification.md` 실기 체크리스트, PRD 다른 결정 기록 | 문서 검토 | S |

L3은 L1과 독립이라 먼저 해도 된다. 서버 운영 반영(배포)은 L9 실기 검증 전에 사용자 승인으로 한 번.

## 10. 위험

| 위험 | 영향 | 대응 |
|---|---|---|
| L1/L2 대형 이동이 Android 회귀를 부름 | 출시된 Android 엔진 손상 | 이동만 하는 커밋, 테스트 그대로 이동, APK 경계와 Android 단위 테스트 통과 후 다음 단계 |
| Wayland에서 울림 창이 뒤에 뜸 | 사용자가 창을 못 봄 | 소리 + critical 알림을 1차로, 창은 보조. 실기에서 GNOME/KDE 확인 |
| 순정 GNOME에 트레이 없음 | 상주 중인지 모름, 종료 경로 숨음 | 창 닫기 안내 1회, 설정에 "종료", 앱 재실행 시 단일 인스턴스가 창 복귀 |
| javax.sound가 PipeWire 환경에서 장치 못 엶 | 무음 울림 | `pw-play`/`paplay` 대체, 시험 울림에서 들렸는지 확인, 실패는 준비 상태에 표시 |
| CLOCK_MONOTONIC이 절전 중 멈춤 | 복귀 뒤 늦게 울림 | UTC 재판정 30초 주기 + logind 신호 + 점프 감지 |
| 자동 시작과 수동 실행 겹침 | 두 번 울림, 원장 경합 | 파일 잠금 단일 인스턴스 |
| SSE 사용자당 3개 상한 | 웹 탭 여러 개와 경합 시 데스크톱 실시간 끊김 | REST 백업으로 내려감. 실측 후 상한 4 상향 여부 결정(서버 변경) |
| Firebase API 키가 Android 앱 제한 | 데스크톱 `signInWithIdp` 403 | 사용자 작업 W2로 확인, 필요 시 Identity Toolkit 전용 키 |
| 키링 없음(경량 WM) | 토큰이 파일에 저장 | 600 권한, 화면 표시, 로그아웃 시 삭제 |
| 패키지 크기, LXC 메모리 | 빌드 실패, 공유 자원 압박 | 순차 실행, desktopTest 30분 제한 유지, 크기 실측 기록 |
| JVM 기본 시간대 캐시 | 표시 시각 오래됨(울림 시각은 불변) | 시간대 변경 감지 후 재설정 |

## 11. 사용자 결정 필요(권장안)

| # | 질문 | 권장안 | 대안 |
|---|---|---|---|
| U1 | 앱 창을 닫아도 울릴지 | 기본 상주(창만 숨김), 설정에서 끌 수 있음 | 닫으면 완전 종료 |
| U2 | 로그인 시 자동 시작 | XDG autostart, 첫 실행 때 묻고 기본 선택 켬 | systemd --user, 자동 시작 없음 |
| U3 | 데스크톱의 GROUP 해제/스누즈 | Android와 같게 허용(동의, epoch 규칙 동일) | SELF만(웹과 같음) |
| U4 | 패키지와 배포 | Deb + AppImage, rpm 제외, 베타는 파일 직접 전달 | larmu.app 다운로드 페이지(서버 변경) 함께 |
| U5 | 서명 | 베타 SHA256SUMS, 출시 전 GPG 분리 서명 | 처음부터 GPG |
| U6 | arm64 Linux | 범위 밖 | arm64 빌더 확보 후 추가 |
| U7 | 최소 지원 | x86_64 Ubuntu 22.04+, Debian 12+, Fedora 40+, GNOME/KDE | 더 넓게(검증 비용 증가) |
| U8 | 첫 릴리스 화면 배치 | 휴대폰 레이아웃 가운데 열 | 넓은 2단 레이아웃 먼저(일정 +1~2주) |
| U9 | 공통 fixture 러너를 `:desktopApp` 테스트에 연결 | 허용(테스트 전용, 배포물 부재를 경계 검사로 보증), AGENTS.md 갱신 | `:shared:jvmTest`만으로 갈음 |
| U10 | 이 LXC에 Xvfb 설치(sudo apt) | 설치해 창 스모크 스크린샷 자동화 | 설치 없이 헤드리스 UI 테스트 + 실기만 |
| U11 | 토큰 저장 | Secret Service 우선, 없으면 600 파일 | 파일만, 또는 키링 없으면 로그인 거부 |

## 12. 사용자 작업 항목

| # | 작업 | 필요 시점 |
|---|---|---|
| W1 | Google Cloud 콘솔(프로젝트 letsalarm-dev)에서 OAuth 클라이언트 유형 **데스크톱 앱** 생성, 클라이언트 ID와 비밀을 저장소 밖 로컬 파일로 전달 | L8 |
| W2 | Firebase 웹 API 키의 제한 확인(Android 앱 제한이면 Identity Toolkit API 허용 키 추가). Firebase Authentication Google 제공자가 같은 프로젝트 클라이언트를 받는지 첫 로그인으로 확인 | L8 |
| W3 | 실기 Linux PC: 최소 Ubuntu 24.04 GNOME(Wayland) 1대, 가능하면 KDE 또는 X11 1대. 절전 복귀 시험 가능해야 함 | L9 이후 |
| W4 | L3 서버 변경의 oracle-test3 배포 승인(`--no-deps`, letsalarm만) | L9 실기 전 |
| W5 | U1~U11 결정 | L5 착수 전(U3은 L3 전) |
