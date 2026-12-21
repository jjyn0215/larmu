# M10 Linux 데스크톱 클라이언트 — 구현 계획

> **대체됨(2026-12-21, ADR [0031](adr/0031-native-apps-with-per-platform-logic.md)·[0032](adr/0032-desktop-electron.md)):** 새 데스크톱 작업은 Electron + 웹 v4([desktop-platform-review](desktop-platform-review.md)). 이 문서는 동결된 0.1.x(Compose Desktop) 유지보수와 이전 때 참고로만 쓴다.

작성 2026-12-01(사용자 지시: "리눅스 클라이언트를 지금 계획해 제작에 들어간다"). 기준 PRD-SRS 개정 8: 1절 플랫폼 표, 3절 FR-024/FR-031, 4절 Desktop 화면, 6.3-9 지연 규칙, 6.5 Desktop, NFR-001/002/010/012, 10절 M10(Windows, Linux 먼저).
플랫폼은 **Compose Desktop 확정**(사용자 결정 2026-12-01: Rust/Tauri는 공통 로직 복제 금지 규칙 때문에 기각). 로그인은 **QR 로그인 기본 + Google 브라우저 로그인 대안**(같은 날 사용자 결정, 5.1절).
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
| 서버 기기 | `Platform.DESKTOP` 있음, Flyway V2 CHECK에 `DESKTOP` 포함, `POST /devices`가 DESKTOP 등록과 NATIVE 세션(90일)을 이미 발급, 기기 한도 계산도 플랫폼 무관 | 데스크톱 기기 자체는 **Flyway 불필요**(QR 로그인만 V9 필요, 5.1절). 단 `requireAndroidActor`가 DESKTOP을 403 `PLATFORM_NOT_SUPPORTED`로 막음(`/sync/acks`, 회차 행동) → 서버 변경 필요 |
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
| 서버 변경 | ① `requireAndroidActor` → `requireNativeAlarmActor`(ANDROID 또는 DESKTOP, IOS는 계속 403): `/sync/acks`, 회차 행동(SELF, GROUP), `acks()` 내부. ② 세션 철회 시 `emitSessionRevoked`를 DESKTOP에도(durable 이벤트, FCM 행은 토큰 없으니 생기지 않음). ③ 이 변경은 Flyway 없음(QR 페어링 테이블 V9는 5.1절 Q1), 웹 계약 골든 변화 없음 예상(테스트로 확인). 운영 배포는 별도 사용자 승인 후 `--no-deps` |
| SSE 상한 | 사용자당 3개: 데스크톱 1 + 웹 탭 2. 넘으면 429 `SSE_LIMIT` → 데스크톱은 REST 폴링으로 내려가고 재시도(값 조정은 위험 표 참고) |

## 5. 인증

로그인 화면은 QR(5.1)을 먼저 보이고, 아래에 "Google로 로그인"(이 절의 브라우저 경로)을 둔다. 브라우저 경로는 휴대폰이 없거나 로그인되지 않은 사람, 그리고 재인증이 필요한 작업(내보내기 다운로드, 계정 삭제, 서버 `REAUTH_REQUIRED`)에 쓴다.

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

## 5.1 QR 로그인(사용자 결정 2026-12-01)

흐름: 데스크톱이 페어링 요청을 만들고 QR과 확인 코드를 보인다. 이미 로그인된 Android 앱이 스캔하고, 사용자가 승인 화면에서 기기 정보를 확인한 뒤 코드를 골라 승인한다. 그러면 데스크톱이 자기만 가진 비밀로 결과를 받아 DESKTOP 기기 세션을 얻는다.

```
데스크톱                          서버                               Android(로그인됨)
POST /pairings  ───────────────▶ PENDING 생성(2분)
◀── pairingId, pollSecret, qrToken, code
QR(https://larmu.app/pair#qrToken)와 code 표시
GET /pairings/{id}?wait=25 ────▶ (long-poll)
                                                ◀── POST /pairings/preview {qrToken}   스캔
                                 SCANNED ──────────▶ 이름, OS, 같은 네트워크 여부, 시각, 코드 후보 3개
◀── SCANNED("휴대폰에서 확인 중")
                                                ◀── POST /pairings/approve {qrToken, code, alarmEnabled}
                                 APPROVED(userId, 선택값)
◀── APPROVED
POST /pairings/{id}/complete ──▶ 기기 행 생성/재사용, NATIVE 세션 발급, CONSUMED
◀── DeviceLoginResponse(POST /devices와 같은 형태)
```

### 서버

| 항목 | 설계 |
|---|---|
| 테이블 | **Flyway V9 필요**: `device_pairings`(id, qr_token_hash, poll_secret_hash, code, status `PENDING/SCANNED/APPROVED/REJECTED/CONSUMED/EXPIRED`, platform, installation_id, display_name, os_version, app_version, 등록 필드 JSON, requester_ip_ref(HMAC), approver_user_id, approver_device_id, alarm_enabled, created_at, expires_at, approved_at, consumed_at). 토큰은 초대 토큰처럼 HMAC만 저장 |
| `POST /pairings`(무인증) | 본문은 `DeviceRegistration`에서 `idToken`을 뺀 것(`platform=DESKTOP`만 허용, IOS/ANDROID/WEB 400). 응답 `pairingId`, `qrToken`(256비트), `pollSecret`(256비트, 데스크톱만 보관), `code`(2자리 숫자), `expiresAt`(생성+2분) |
| 대기 | `GET /pairings/{id}?wait=25`, 헤더 `Authorization: Pairing <pollSecret>`. 상태가 바뀌거나 25초면 응답. SSE 대신 long-poll(무인증 SSE 상한 관리 불필요, Caddy `/api/*` 그대로). 실패 시 2초 폴링 |
| `POST /pairings/preview`(Android 세션) | `qrToken` → 데스크톱 이름, OS, 요청 시각, **같은 네트워크 여부**(데스크톱 생성 IP와 승인 요청 IP의 공인 IP 비교), 코드 후보 3개(정답 1개). 상태 `SCANNED`. 원래 IP는 응답하지 않음 |
| `POST /pairings/approve`(Android 세션, 멱등 키) | `qrToken` + 고른 `code` + `alarmEnabled`. 코드가 틀리면 즉시 `REJECTED`(재사용 불가, 데스크톱은 새 QR). `alarmEnabled=true`면 이 시점에 기기 한도 검사(422 `DEVICE_LIMIT_EXCEEDED` → 휴대폰에 "알람 받지 않고 로그인" 선택지) |
| `POST /pairings/{id}/complete`(pollSecret) | `APPROVED`일 때만 한 번. 사용자 행 잠금 아래 `registerDevice`와 같은 공용 함수(`loginDevice`)로 기기 행 생성/재사용, epoch 증가, 이전 세션 철회, 한도 재검사. 세션 토큰은 이 응답으로만 전달(서버에 평문 저장 안 함). 상태 `CONSUMED` |
| `POST /pairings/{id}/cancel` | 데스크톱(pollSecret) 또는 승인자 세션, 거절도 여기 |
| 승인자 | ANDROID NATIVE 세션만(웹, DESKTOP은 403 `PAIRING_APPROVER_UNSUPPORTED`). 서비스는 승인자 Principal을 받는 플랫폼 무관 함수라 나중에 웹 승인(세션 + CSRF)이나 데스크톱 승인으로 허용 범위만 넓히면 됨 |
| 만료, 재사용 | 2분 TTL, 모든 전이는 조건부 갱신(`status` 비교) 1회, 만료 뒤 모든 호출 410 `PAIRING_EXPIRED`. Housekeeping이 24시간 뒤 행 삭제 |
| 요청 한도 | `limitIp`: 생성 IP당 10회/10분, 대기 중 PENDING IP당 3개. preview/approve 사용자당 10회/10분. long-poll 동시 연결 전체 상한(기존 SSE 상한과 별도 값) |
| 감사 | `PAIRING_CREATE`(IP는 HMAC 참조), `PAIRING_PREVIEW`, `PAIRING_APPROVE`, `PAIRING_REJECT`, `PAIRING_COMPLETE`(+ 기존 `DEVICE_LOGIN`), `PAIRING_EXPIRE` |
| 알림 | complete 때 `notifyUserDevices`(기기 목록 갱신 힌트)와 사용자 이벤트 "새 PC가 로그인했어요"를 다른 기기 기기 화면에 반영 |
| CSRF/Origin | 쿠키를 쓰지 않는 기기 API라 CSRF, `requireWebOrigin` 대상 아님. 웹 승인을 열 때만 웹 세션 규칙 적용 |
| 계약 | 공용 DTO는 `:shared` protocol(`PairingCreate`, `PairingStatus`, `PairingPreview`, `PairingApprove`), `LarmuApi`에 메서드 추가, `WebContractTest` 골든 갱신 여부 확인 |

### 구현 메모(Q1, 2026-12-01, 브랜치 `m10-qr`)

위 설계를 구현하며 정하거나 바꾼 것. 코드는 `server/.../service/Pairings.kt`, `Accounts.loginDevice`/`refreshSession`, `shared/.../protocol/Pairing.kt`, `LarmuApi`.

| 항목 | 구현 |
|---|---|
| 생성 본문 | `PairingCreate` = `DeviceRegistration`에서 `idToken`과 함께 `alarmEnabled`, `pushToken`, `pushEnvironment`도 뺌(받기는 휴대폰이 정하고, PC는 FCM 없음). `platform` 기본 DESKTOP, 다른 값 400 `PAIRING_PLATFORM_UNSUPPORTED`. G3에 어긋난 이름은 400이 아니라 버림 |
| 대기 | `GET /pairings/{id}?wait=0..25&seen=<상태>`(기본 0초, PENDING). 상태가 `seen`과 다르거나 끝난 상태면 기다리지 않고 즉시 응답. REJECTED는 200으로 알리고, EXPIRED와 CONSUMED는 410 `PAIRING_EXPIRED`. 서버 전체 대기 상한(`maxPairingWaits` 100)이나 페어링당 동시 대기 2개를 넘으면 기다리지 않고 바로 응답(PC는 약 2초 뒤 다시, 리뷰 2). 깨우기는 같은 JVM 안 신호 + 5초마다 재확인 |
| 스캔 묶기 | 처음 preview한 계정에 묶임(SCANNED). 다른 계정의 preview, approve는 409 `PAIRING_IN_USE`, 같은 계정은 몇 번이든 같은 코드 3개. preview 없이 approve는 409 `PAIRING_NOT_SCANNED` |
| 코드 불일치 | 422 `PAIRING_CODE_MISMATCH`이지만 REJECTED 전이는 커밋(같은 멱등 키로 같은 422 재생) |
| 완료 | 계정 행을 잠근 뒤 승인한 휴대폰 세션이 아직 유효한지 확인(로그아웃, 기기 삭제, 계정 전체 로그아웃이면 410). 승인 때 같은 설치 ID의 다른 플랫폼 기기는 알람 받기와 관계없이 409 `PLATFORM_MISMATCH`(리뷰 6). 승인 뒤 다른 기기가 자리를 채웠으면 422 대신 **알람 받지 않고 로그인**(승인 때 이미 검사했으므로 경합으로 승인을 버리지 않음). 두 번째 완료는 410 |
| 취소 | PC(`Authorization: Pairing`) 또는 스캔한 계정(Bearer, 멱등 키). 끝난 페어링은 204 그대로, 이미 쓴 것은 410 |
| 같은 네트워크 | IPv4는 주소 자체, IPv6는 /64를 HMAC 참조로 비교. PC는 IPv4, 휴대폰은 IPv6인 같은 집은 "다른 네트워크"로 보임(경고일 뿐) |
| 한도 | 요청자 네트워크(IPv4 주소, IPv6 /64, 주소 회전으로 우회 불가, 리뷰 4) 기준: 생성 10회/10분, 열린 페어링 3개(advisory lock으로 경합 없음), 세션 없는 PC 호출(대기, 완료, 취소) 300회/10분을 DB 조회 전에. 승인자 계정당 preview, approve, 거절 합계 10회/10분, 페어링당 상태 조회 120회. 한도 키는 창이 지나면 Housekeeping이 정리(리뷰 5) |
| 감사 결과값 | CREATE=IP HMAC 참조, PREVIEW=`SAME_NETWORK`/`OTHER_NETWORK`, APPROVE=`ALARM_ON`/`ALARM_OFF`, REJECT=`CODE_MISMATCH`/`BY_APPROVER`/`BY_REQUESTER`, COMPLETE=`ALARM_ON`/`ALARM_OFF`(+ `DEVICE_LOGIN`), EXPIRE=만료 직전 상태(Housekeeping) |
| 알림 | 완료 때 `notifyUserDevices`(기기 화면 갱신 힌트)만. 영속 이벤트 "새 PC가 로그인했어요"는 만들지 않음(승인한 휴대폰은 자기 화면에서 결과를 보임) |
| 저장 | QR 토큰은 HMAC(`keys.pairing`), pollSecret은 SHA-256만. 계정 삭제 때 승인자 기준으로 행 삭제 |
| U14 갱신 | `POST /sessions/refresh`(Bearer, 멱등 키 필수, DESKTOP만, 기기당 10회/시간). 같은 기기, 같은 epoch, 새 90일, `reauth_at` 유지. 이전 토큰은 즉시 401 `UNAUTHENTICATED`(재로그인 가능 신호, `SESSION_REVOKED` 아님). 응답을 잃었을 때 **그 이전 토큰 + 같은 멱등 키**로 2분 안이면 같은 응답 재생. 재생용 응답은 `action_receipts`(30일)가 아니라 이전 세션 행에만 봉인(AES-GCM, 행 ID와 키 해시에 묶음, `keys.sessionReplay`)해 두고 2분 뒤 Housekeeping이 지움(리뷰 1, 3: 다른 세션이나 이전 회전의 키로 재생 불가, 유효 토큰은 지난 키를 다시 써도 새로 회전, `unseal-receipts` 대상 아님). V9에 `sessions.rotated_to`, `rotated_key_hash`, `rotated_grant` 추가. 갱신 체인에 상한은 없음: 토큰을 훔친 쪽이 갱신하면 원래 PC가 로그아웃되어 드러나고, 기기 삭제로 끊김 |
| QR 링크 | `PairingLink.url` = `https://larmu.app/pair#<qrToken>`, `tokenOf`는 다른 호스트의 `/pair#…`도 읽음(개발 서버). 토큰은 로그인된 서버로만 감 |
| 웹 계약 | 웹이 쓰는 경로 변화 없음(골든 변화 없음) |

### 보안

| 위협 | 대응 |
|---|---|
| QR만 찍힌 경우(어깨너머, 사진) | QR 토큰만으로는 세션이 생기지 않음: 승인은 로그인된 휴대폰 세션, 세션 수령은 데스크톱만 가진 `pollSecret`이 필요. 2분 만료, 1회용 |
| 피싱(공격자 PC의 QR을 피해자가 승인) | 승인 화면에 PC 이름, OS, 시각, **"다른 네트워크에서 요청했어요" 경고**(같은 네트워크면 표시 없음), 코드 고르기(무심코 누르는 승인 방지), 명시 버튼. 승인 뒤 기기 목록에 즉시 나타나고 기존 기기 삭제(세션 철회)로 끊을 수 있음 |
| 반대 방향(공격자 휴대폰이 피해자 PC를 공격자 계정으로 로그인) | 로그인 직후 데스크톱에 계정 이름과 가린 이메일, "내 계정이 아니에요"(즉시 로그아웃) 표시 |
| 무차별 대입 | 256비트 토큰, 2자리 코드는 1회 틀리면 폐기, IP/사용자 요청 한도 |
| 로그 | 토큰, pollSecret, 세션 토큰은 로그와 감사 본문에 남기지 않음(기존 redaction 규칙) |
| 대략 위치 | GeoIP DB가 없어 이번 범위는 같은 네트워크 여부만. 도시/국가 표시는 GeoIP 도입 결정 후(U13) |

### Android 변경

| 항목 | 결정 |
|---|---|
| 진입 | 기기 화면 "PC에서 로그인" → 스캐너. 시스템 카메라로 찍어도 되도록 App Links에 `/pair` 경로 추가(초대 링크와 같은 `larmu.app` assetlinks 재사용, fragment라 토큰은 서버 로그에 안 남음) |
| 스캐너 | **권장 CameraX + zxing-core**(순수 Java, GMS 불필요, QR만 필요, 작음). ML Kit은 번들 모델이면 GMS 없이 되지만 ABI당 수 MB 증가, Google 코드 스캐너는 GMS 필요라 J2 Pro(Lineage, GMS 없음)에서 불가 → 제외 |
| 권한 | `CAMERA` 런타임 권한을 스캐너를 열 때만 요청, `uses-feature camera required=false`. 거부 시 "시스템 카메라로 찍어도 돼요" 한 줄. 프레임은 기기 안에서만 해석(데이터 보안 양식 갱신) |
| 화면 | 공통 UI(`:shared:ui`)에 승인 화면, 스캐너는 `QrScanPort` 포트(Android 구현만). 문구는 짧게: 제목 "이 PC에 로그인할까요?", PC 이름과 OS, 시각, 경고 한 줄, 코드 3개, "이 PC에서도 알람 받기" 토글, 승인/거절 |
| 결과 | 승인 뒤 "PC에 로그인했어요", 한도 초과면 "알람 받지 않고 로그인" 선택지. 비로그인 앱은 "먼저 로그인하세요" |
| 시험 기기 | J2 Pro는 GMS 없이 Google 로그인이 안 되므로 debug dev 인증으로 스캐너, 승인만 확인 |

구현 메모(Q2, 2026-12-01, 브랜치 `m10-qr`):

| 항목 | 구현 |
|---|---|
| 공통 UI | `:shared:ui` `PcSignInScreen`(경로 `Route.PcSignIn(ref)`, 키 `pc-signin`/`pc-signin/<ref>`), 포트 `PairingPort`(preview, approve, decline)와 `QrScanPort`(`@Composable Scanner`, 권한 거부 시 화면이 준 문구 슬롯). 둘 다 `PlatformPorts` 기본값 `None`이라 데스크톱과 미리보기는 그대로 |
| 토큰 | 초대 토큰과 같은 메모리 보관(`HeldTokens`, `PairingTokens`), 경로 키와 저장 상태, 인텐트에 남기지 않음. 화면을 떠나면 잊고, 로그아웃과 계정 삭제 접수 때 초대 토큰과 함께 지움 |
| 화면 순서 | 기기 화면 맨 아래 "PC에서 로그인"(휴대폰이 승인할 수 있을 때만) → 카메라 → 읽은 QR이 페어링 링크면 승인 화면으로 교체(뒤로 가면 기기 화면). 다른 QR은 "Larmu 로그인 QR이 아니에요" 후 카메라 유지 |
| 승인 화면 | (2분이 지나면 한도 대화상자도 닫고 만료 안내로) PC 아이콘, "이 PC에 로그인할까요?", PC 이름(없으면 "이름 없는 PC")과 OS, "{시각}에 요청", 다른 네트워크면 경고 한 줄, "PC에 보이는 숫자를 고르세요" + 숫자 칸 3개(라디오, 알약 아님), "이 PC에서도 알람 받기"(기본 켬), "로그인 허용"(숫자를 골라야 켜짐)과 "거절". 만료 시각이 지나면 화면이 스스로 만료 안내로 바뀜 |
| 한도 | 422 `DEVICE_LIMIT_EXCEEDED` → "알람 받을 기기는 n대까지예요" 대화상자, "알람 받지 않고 로그인"(새 멱등 키로 같은 승인, 받기 끔) |
| 거절 | 네트워크를 기다리지 않고 닫음(앱 네트워크 범위에서 보냄). 이 계정에 묶여 다른 계정은 승인할 수 없고 2분이면 끝나므로 |
| 스캐너 | `AndroidQrScanPort`: CameraX 1.7.0(Preview + ImageAnalysis, 최신 프레임만) + zxing-core 3.5.4 `QRCodeReader`(Y 평면, 행 stride 채움, 거울상도 읽음). 뒤 카메라, 없으면 앞 카메라. 권한은 스캐너가 처음 보일 때 묻고, 돌아올 때마다 다시 읽음(설정에서 회수하면 거부와 같은 안내). 카메라를 열 수 없거나 연결에 실패해도 같은 안내("시스템 카메라로 찍어도 돼요"). 화면이 떠난 뒤 분석 스레드가 읽은 프레임은 버리고, 셸도 카메라가 맨 위일 때만 승인 화면으로 바꿈(리뷰 1). 프레임 버퍼 재사용. GMS 불필요 |
| 크기 | `camera-view`가 끌어오는 `camera-video`와 Guava 전체는 쓰지 않아(PreviewView만) 의존성에서 제외. 디버그 APK 압축 기준 약 +2.2MB(제외 전 dex +10MB). 릴리스에 R8이 아직 없어 그대로 반영됨 |
| 매니페스트 | `CAMERA` 권한, `android.hardware.camera.any` required=false, App Links `https://larmu.app/pair`(초대와 같은 호스트, 별도 intent-filter). `assetlinks.json`은 도메인 단위라 경로 추가로 바뀔 것 없음 |
| 기기 목록 | `DeviceKind.DESKTOP`과 PC 아이콘(시안 스냅숏에 없는 앱 추가 아이콘, 같은 선 굵기) |
| 미검증 | 실기기 카메라 스캔(S24+, A40, K11, J2 Pro), 시스템 카메라 앱에서 링크 열기(App Links 검증은 운영 assetlinks 필요). Play 데이터 보안 양식의 카메라 항목 갱신은 출시 작업 |

### 데스크톱 변경

| 항목 | 결정 |
|---|---|
| QR 렌더 | zxing-core `QRCodeWriter` → Compose `ImageBitmap`(desktopApp, 오류 정정 M, 여백 4모듈, 밝은 배경 고정 대비) |
| 화면 | QR, 큰 확인 코드, 남은 시간 막대(숫자 초 카운트다운 없이), 상태 한 줄("휴대폰으로 스캔하세요" → "휴대폰에서 확인 중" → 로그인됨). 아래 "Google로 로그인" |
| 갱신 | 만료 10초 전에 창이 보이면 새 요청으로 교체, 창이 숨겨지면 대기 중단(요청 낭비 방지). 거절, 코드 불일치, 만료는 새 QR로 |
| 저장 | 받은 세션 토큰은 5절 저장 규칙(Secret Service 또는 600 파일) |
| 세션 수명 | QR 세션은 Firebase 토큰이 없어 Android처럼 조용히 다시 로그인할 수 없음 → U14(권장: DESKTOP 세션 갱신 엔드포인트) |
| 재인증 작업 | 내보내기 다운로드, 계정 삭제는 "Google로 다시 확인"(브라우저 경로)으로. 원치 않으면 휴대폰에서 하도록 안내 |

### 기기 한도, 세션 철회와의 관계

| 상황 | 동작 |
|---|---|
| 한도 | QR로 로그인해도 같은 DESKTOP 기기 행. 알람 받기를 켜면 무료 3대에 포함, 끄면 미포함(나중에 기기 화면에서 켤 때 검사). 웹 로그인 상한(FR-031)과 무관 |
| 같은 PC 재페어링 | 같은 `installationId` → 같은 기기 행, epoch 증가, 이전 세션 철회 |
| 승인한 휴대폰 로그아웃/철회 | 데스크톱 세션은 독립이라 유지. 계정 전체 로그아웃(account epoch)이면 함께 끝남 |
| 데스크톱 철회 | 기기 목록 삭제 → 기존 `revokeDevice`, SSE `session-revoked`(L3에서 DESKTOP 이벤트 추가) |

### 웹 QR 로그인(사용자 결정 2026-12-09, 브랜치 `web-qr`, PRD 개정 14 FR-032)

웹 로그인 화면에도 PC와 같은 QR을 보인다. 휴대폰 Larmu의 기기 화면 '웹이나 PC에서 로그인'으로 스캔하고 숫자를 골라 승인하면 그 브라우저가 로그인된다. Google 로그인(FedCM → 리디렉트)은 그대로 두고 그 아래에 둔다.

| 항목 | 결정 |
|---|---|
| 생성 | 새 경로 `POST /pairings/web`(본문 `WebPairingCreate{deviceName?}`, 세션 없음). `POST /sessions/web`처럼 웹 Origin 허용 목록 필수(다른 사이트가 이 브라우저의 로그인을 시작 못 함). 이름은 G3 규칙(어기면 버림). PC 경로 `POST /pairings`는 그대로 DESKTOP만(WEB 400) |
| 저장 | Flyway **V13**: `device_pairings.platform` CHECK에 WEB 추가(그 밖 변경 없음). `installation_id`는 완료 때 만들 웹 기기 행의 설치 ID(`web-` + 난수), `registration`은 `WebPairingCreate` JSON. 마이그레이션 없이 DESKTOP 행에 표시를 숨기는 방법은 감사·만료·미리보기가 모두 그 표시를 읽어야 해서 버림 |
| 한도 | PC와 같은 네트워크 한도를 함께 씀(생성 10회/10분, 열린 요청 3개, 세션 없는 호출 300회/10분). 승인 계정 한도도 같음 |
| 승인 | 승인자는 그대로 Android 앱 세션만. 브라우저 요청은 알람을 받지 않으므로 승인의 `alarmEnabled`를 읽지 않고(0.2.3 앱은 스위치를 켠 채 보냄) 플랜 기기 한도·설치 ID 검사도 하지 않음. 감사 `PAIRING_APPROVE:WEB` |
| 완료 | 같은 `POST /pairings/{id}/complete`가 행의 플랫폼으로 갈림. WEB 행은 웹 Origin 필수(상태를 바꾸기 전에 검사), `Accounts.loginWeb`(= `POST /sessions/web`의 세션 부분: 만료된 웹 행 정리, 새 WEB 기기 행, 쿠키 세션, FR-031 교체, 기기 화면 갱신 힌트)으로 HttpOnly·SameSite=Strict 쿠키와 `WebSessionResponse`(`replaced[]` 포함). 감사 `WEB_LOGIN:QR`, `PAIRING_COMPLETE:WEB` |
| 웹 흐름 | `web/src/session/qrSignIn.ts`(데스크톱 `QrSignIn`과 같은 규칙): pollSecret은 객체 메모리에만, 20초 long-poll, 상태가 그대로면 2초 간격, 429·5xx·무응답은 2초부터 두 배(최대 1분, Retry-After가 길면 그 값). 탭이 숨으면 대기 중인 poll을 끊고 아무것도 묻지 않으며, 돌아오면 남은 시간이 있는 같은 QR로 이어 감. 스캔 전 QR은 만료 10초 전에 한 번 더 보고 새것으로(스캔된 것은 만료까지 유지). 아무도 스캔하지 않은 QR이 3개 이어지면 '새 QR 보기'를 누르거나 탭이 다시 보일 때까지 쉼. 페이지를 떠나면(언마운트·pagehide) 쓰지 않은 요청을 keepalive로 취소. 2분은 서버 `expiresAt`이 아니라 생성 응답을 받은 시각부터 셈(PC 시계가 틀려도 됨) |
| 세션 연결 | 완료 응답을 받으면 `SessionProvider.qrSignedIn`이 Google 로그인의 세션 응답과 똑같이 처리(다른 탭에 알림, 쿠키 재확인, 다른 계정 데이터 정리, `replaced[]` 띠). 그 사이 다른 방법으로 로그인됐으면 승인된 요청을 취소하고 완료하지 않음 |
| 화면 | 로그인 화면 Google 버튼 아래 얇은 선, '휴대폰으로 로그인' 제목, 흰 바탕 QR(오류 정정 M, 여백 4모듈, SVG 경로), 큰 두 자리 숫자, 남은 시간 막대, 상태 한 줄('휴대폰 Larmu에서 스캔하세요' → '휴대폰에서 확인 중'). QR 라이브러리는 `uqr` 0.1.3(MIT, 의존성 없음, 번들). 휴대폰 브라우저(자기 화면을 찍을 수 없음)·앱 내 브라우저·가입 단계에는 보이지 않음. 웹 재디자인(web-v4)이 진행 중이라 구조만 둠 |
| Android | 승인 화면이 브라우저 요청을 구분: 지구본 아이콘, '이 브라우저에 로그인할까요?', 브라우저 이름(없으면 '이름 없는 브라우저'), OS 줄 없음, 알람 스위치 없음(항상 받지 않음으로 승인), 완료 문구 '브라우저에 로그인했어요'. 진입 문구 'PC에서 로그인' → '웹이나 PC에서 로그인'(가운데 점 금지라 '웹·PC' 대신). PC와 브라우저에 같이 쓰는 문구는 'PC'를 빼고 '화면'으로(스캔 안내, 숫자 고르기, 만료·불일치 안내). 다른 네트워크 경고는 그대로 |
| 남은 것 | 휴대폰 카메라 앱으로 QR을 찍었는데 앱이 없거나 App Links가 확인되지 않으면 `https://larmu.app/pair#…` 웹 페이지가 없다(지금도 PC QR과 같음). 초대 페이지(로그인 전)에는 QR을 두지 않음 |

### PRD 개정 필요(개정 10 후보, README(지금 worklog.md)에 결정 기록)

| 위치 | 내용 |
|---|---|
| 3절 FR | 새 FR "PC QR 로그인(P2)": G 로그인된 Android / W PC QR 스캔과 코드 선택 승인 / T PC가 DESKTOP 기기로 로그인, 2분 1회용, 거절 또는 만료 시 세션 없음 |
| 4절 화면 | Desktop 로그인 화면(QR 기본, Google 대안), Android 기기 화면의 "PC에서 로그인"과 승인 화면 |
| 7.1 API 표 | `/pairings` 5개 엔드포인트, 무인증 생성과 pollSecret 인증 |
| 7.2 보안 | QR 탈취, 피싱 대응, 요청 한도, 감사 항목, "단말 인증 SDK 없는 세션 발급 경로"(Google 단독 로그인 원칙의 예외: 계정 생성은 여전히 Google만, QR은 기존 계정의 기기 추가만) |
| 8절 데이터 | `device_pairings` 보존 24시간 |
| 6.5 Desktop | 로그인 방식과 QR 세션 수명 |
| 개인정보 | 카메라 사용(기기 안에서만 해석), 요청 IP 비교만 하고 저장은 HMAC |

## 6. 패키징, 배포

| 항목 | 결정 |
|---|---|
| 형식 | Compose `nativeDistributions` **Deb**(이 LXC에서 `dpkg-deb`, `fakeroot`로 빌드 가능). **rpm**은 6.1(2026-12-09, deb와 같은 파일 트리를 `rpmbuild`로). **AppImage**는 Compose `AppImage`(앱 이미지 디렉터리) + `appimagetool` 포장 별도 태스크(도구는 버전/해시 고정해 받아 격리 디렉터리에서 실행), 저장소를 못 쓰는 배포판용 보조 |
| 런타임 | jlink 최소 모듈(`java.desktop`, `java.sql`, `java.naming`, `jdk.unsupported`, `jdk.crypto.ec`, `java.net.http` 등 `suggestRuntimeModules`로 확정). 예상 deb 70~100MB(Skiko 포함), L11에서 실측해 README(지금 worklog.md) 기록 |
| 아이콘 | `design/icon/v3-gemini/dawn-bell` SVG → 16~512px PNG. LXC에 SVG 변환 도구가 없으므로 desktopApp 내부 Gradle 태스크에서 Compose/Skia로 렌더(새 외부 도구 없음) |
| .desktop | `Name=Larmu`, `Categories=Utility;Clock;`, `StartupWMClass` 일치, `Exec=… %U`, 아이콘 hicolor. autostart 파일은 앱이 사용자 디렉터리에 씀(패키지가 전역 autostart 설치 안 함) |
| 서명 | 베타: `SHA256SUMS` 동봉. 출시: 저장소 GPG 키(6.1)로 apt 색인(InRelease)·rpm 패키지·rpm 색인 서명 |
| 자동 업데이트 | 6.1: apt·rpm 저장소로 시스템 업데이트에 실림, 앱은 하루 한 번 `updates/linux.json`을 읽어 "새 버전이 있어요"만 알림 |
| 배포 채널 | 첫 설치는 파일(deb/rpm), 그 뒤는 `https://larmu.app/apt`·`/rpm` 저장소(6.1). 다운로드 페이지는 별도 |
| 빌드 장소 | 이 LXC(amd64)에서 linux-x64만. jpackage는 교차 빌드 불가 → arm64는 arm64 Linux 빌더 필요(공용 VM `oracle-test3`에서 빌드 금지) → 범위 밖 |
| 최소 지원(권장) | x86_64, glibc 2.35+: Ubuntu 22.04+, Debian 12+, Fedora 40+(AppImage). GNOME/KDE, Wayland(XWayland 경유)와 X11 |
| 글꼴(i18n, 2026-12-03 병합) | 시간 숫자만 번들 Pretendard. 일본어·중국어 본문은 **시스템 글꼴**이라 CJK 글꼴이 있어야 한다(없으면 네모). deb는 `Recommends: fonts-noto-cjk`(apt 기본 설치, 끌 수 있음). AppImage는 의존성을 못 적으므로 지원 안내에 "일본어·중국어로 쓰려면 Noto Sans CJK 같은 CJK 글꼴 설치"를 적는다(Fedora `google-noto-sans-cjk-fonts`) |

## 6.1 Linux 저장소(apt·rpm, 사용자 결정 2026-12-09)

AppImage는 시스템에 등록되지 않고 시스템 업데이트에도 안 나온다. 알람 앱에 옛 버전이 남으면 위험하므로 apt·rpm 자체 저장소로 업데이트를 시스템에 맡긴다.
첫 설치 패키지가 저장소와 키를 등록한다(Chrome 방식). AppImage는 저장소를 못 쓰는 배포판용 보조로 남는다(이번 범위 밖, 아래 "AppImage").

**정적 폴더 하나**(`deploy/linux-repo/publish.sh`가 만듦, VM `~/letsalarm/linux-repo`, Caddy `/linux-repo` 읽기 전용):

```
apt/  larmu.gpg larmu.asc                      공개 키(수동 설정용, 패키지가 넣는 것과 같음)
      dists/stable/{InRelease,Release,Release.gpg}
      dists/stable/main/binary-amd64/{Packages,Packages.gz,by-hash/SHA256/…}
      pool/main/l/larmu/larmu_<버전>-1_amd64.deb
rpm/  larmu.asc larmu.repo                     키와 수동 설정용 .repo
      repodata/{repomd.xml,repomd.xml.asc,<해시>-primary.xml.gz,…}
      packages/larmu-<버전>-1.x86_64.rpm      (rpmsign 서명)
updates/linux.json                             {"version":"0.1.1"} 앱 알림용
```

| 항목 | 결정 |
|---|---|
| 서명 키 | **RSA 4096**(서명·인증 겸용 주 키 하나, 부 키 없음, 만료 없음), 지문 `0B68 2A42 52B3 1A46 5651  E9BA DA49 ED1E 10B5 E594`. ed25519 대신 RSA: apt(gpgv·sqv)와 Fedora rpm-sequoia는 둘 다 되지만 RHEL 8 계열 rpm·옛 PackageKit은 EdDSA를 못 읽는다. 부 키 없이 한 키: rpm의 부 키 처리 차이를 피함. 만료 없음: 만료가 지나면 모든 사용자의 업데이트가 멈추는데 새 키도 업데이트로만 전달되므로 기한을 두지 않고 회전으로 대신함 |
| 비밀 키 | `~/.larmu-signing/`(700, 안의 파일 600)에만: `gnupg/`(키, 폐기 인증서 `openpgp-revocs.d/`), `fingerprint`. git·VM·CI에 두지 않는다. 암호 없음(스크립트 서명), 백업은 사용자가 이 폴더를 암호화해 저장소 밖 두 곳에 |
| 지문 고정 | 공개 키는 `desktopApp/packaging/linux/larmu.gpg`·`larmu.asc`, 지문은 같은 폴더 `fingerprint`(git). `publish.sh`는 서명 키·공개 키 파일·지문 파일이 한 키가 아니면 아무것도 쓰기 전에 멈추고, 끝에 공개 키만으로(gpgv 빈 홈, rpmkeys 빈 DB) 모든 서명을 검증한 뒤 바꿔 넣는다 |
| apt 등록 | deb가 `/usr/share/keyrings/larmu.gpg`를 **패키지 파일**로 갖고, postinst가 `/etc/apt/sources.list.d/larmu.sources`(deb822, `Signed-By: /usr/share/keyrings/larmu.gpg`, `Architectures: amd64`)를 쓴다. 전역 trusted.gpg.d에 넣지 않으므로 이 키는 Larmu 저장소에만 유효 |
| dnf 등록 | rpm이 `/etc/pki/rpm-gpg/RPM-GPG-KEY-larmu`를 패키지 파일로 갖고, `%post`가 `/etc/yum.repos.d/larmu.repo`(`gpgcheck=1`, `repo_gpgcheck=1`, `gpgkey=file:///…`, `metadata_expire=1d`)를 쓴다. 키는 dnf가 첫 업데이트 때 지문을 보이고 가져온다 |
| 한 번만 등록 | 등록하면 `/var/lib/larmu/repo-added` 표시를 남긴다. 표시가 있으면 업그레이드·재설치 때 다시 쓰지 않는다: 사용자가 지우거나 끈(`Enabled: no`) 저장소는 그대로. 다른 이름으로 이미 `larmu.app/apt`(`/rpm`)를 등록해 두었으면 쓰지 않고 표시만 남긴다. 0.1.0(저장소 없던 deb) 사용자는 다음 deb를 손으로 한 번 설치할 때 등록된다 |
| 제거 | deb `remove`·`purge`, rpm 삭제(`$1 = 0`)에 저장소 파일과 표시를 지운다(키가 패키지와 함께 사라지므로 남기면 `apt update`가 실패). 업그레이드(`upgrade`, `$1 ≥ 1`)에는 건드리지 않는다. 지웠다가 다시 설치하면 새 설치로 보고 다시 등록 |
| rpm 의존성 | jpackage rpm 대신 deb의 완성 트리(fixDebDepends)를 `packaging/rpm/larmu.spec`으로 `rpmbuild`: 같은 파일, DEBIAN과 apt 키 빼고 dnf 키 더함. 시스템 라이브러리는 rpm 생성기가 ELF에서 뽑은 soname(`libasound.so.2()(64bit)` 등, Fedora·RHEL·openSUSE 공통)이고, 번들 런타임의 라이브러리는 요구·제공에서 뺀다. `Requires: xdg-utils`, `Recommends: (google-noto-sans-cjk-fonts or google-noto-sans-cjk-vf-fonts)`(약한 의존성), build-id 링크·strip 없음, zstd 19 |
| 보관 | 형식마다 **최근 3개 버전**. 한 번 낸 버전의 파일은 같은 이름으로 바꾸지 않는다(같은 파일 재게시는 무시, 내용이 다르면 실패 → 버전을 올림). 지난 색인 파일은 apt by-hash 3세대, rpm repodata 2일 남겨 갱신 중인 클라이언트가 404를 받지 않게 |
| 캐시(Caddy) | 내용·버전이 이름인 파일(`pool/`, `by-hash/`, `packages/`, `repodata/<해시>-…`) `public, max-age=31536000, immutable`. 그것을 가리키는 입구(InRelease·Release·Release.gpg·Packages·repomd.xml(.asc)·키·`linux.json`)는 `no-cache`(매번 ETag 확인, 새 릴리스를 바로 보고 옛 색인과 새 서명이 섞이지 않음). 디렉터리 목록 없음, 없는 파일·디렉터리는 앱 화면이 아니라 404. Content-Type은 Caddyfile에서 고정 |
| 앱 알림 | 패키지로 설치된 앱(`/opt/larmu`)만 `https://larmu.app/updates/linux.json`(API와 같은 출처)을 하루 한 번 읽는다(실패면 1시간 뒤, 계정·쿠키·식별자 없음). 더 새 버전이면 오늘에 "새 버전이 있어요" 한 줄(누르면 설정), 설정에 같은 줄과 "시스템 업데이트로 설치하세요". 설치는 앱이 하지 않는다 |

**릴리스 절차**(로컬 LXC, 운영 반영은 deploy/README "Linux 저장소"):
1. `desktopApp/build.gradle.kts` `appVersion`을 올린다(한 번 낸 버전은 다시 못 씀. 첫 저장소 릴리스도 0.1.0에서 올림: 이미 나간 0.1.0 deb와 같은 버전이면 그 사용자에게 아무것도 뜨지 않음).
2. `larmu-heavy ./gradlew :desktopApp:packageDeb :desktopApp:packageRpm :desktopApp:packageChecksums`.
3. `deploy/linux-repo/publish.sh ~/larmu-linux-repo desktopApp/build/compose/binaries/main/deb/*.deb desktopApp/build/compose/binaries/main/rpm/*.rpm`(서명·검증·최근 3개).
4. 처음이거나 스크립트가 바뀌었으면 `deploy/linux-repo/test-publish.sh`, 컨테이너 검증 `larmu-heavy deploy/linux-repo/check-clients.sh …`.
5. VM으로 `tar`로 보내 `~/letsalarm/linux-repo.in`에 풀고 `deploy/linux-repo/vm-sync.sh`로 제자리에서 맞춘다(새 파일 먼저, 입구 파일은 이름 바꾸기, 지울 것은 마지막. 명령은 deploy/README “Linux 저장소”). 처음 계획한 `rsync`는 VM에 없어 바꿨다(2026-12-09, 호스트 패키지 설치 금지).

**키 회전**(정기 회전은 없음, 의심·알고리즘 교체 때): 새 키를 만들고 ① 두 키를 모두 담은 keyring(`larmu.gpg`, rpm은 `gpgkey=`에 두 파일)으로 패키지를 내되 서명은 옛 키로 → ② 대부분이 받은 뒤(릴리스 2번 이상, 1~2개월) 새 키로 서명 전환 → ③ 그다음 릴리스에서 옛 키를 뺀다. `fingerprint`는 ②에서 바꾼다.
**분실**(비밀 키를 잃음, 유출 아님): 기존 설치본은 새 서명을 믿지 못한다. 새 키로 저장소를 다시 만들고, 새 키를 담은 패키지를 웹에서 내려받아 손으로 한 번 설치하도록 안내한다(앱 알림 문구를 그 안내로 바꾼 버전을 옛 키 없이는 저장소로 못 보내므로 웹·공지로). 백업이 유일한 예방이다.
**유출**: 즉시 새 키로 저장소를 다시 서명하고, 옛 키를 뺀 keyring을 담은 패키지를 낸다. 공격자도 옛 키로 서명할 수 있으므로 공지와 함께 손 설치 안내, 폐기 인증서(`openpgp-revocs.d/`)를 공개 키와 함께 게시한다.

**보안 메모**: `Signed-By`로 이 키는 Larmu 저장소에만 쓰인다(다른 저장소 서명에 쓰일 수 없음). 저장소 파일은 HTTPS지만 신뢰는 서명에서 온다(HTTP로 받아도 검증됨, 컨테이너 검증은 HTTP). `linux.json`은 서명하지 않는다: 알림 문구만 바꾸고 설치는 서명된 저장소로만 일어나므로 위조돼도 "새 버전이 있어요"가 잘못 보이는 것뿐이다.
Fedora의 dnf는 `skip_if_unavailable=1`이 기본이라 repomd.xml 서명이 맞지 않거나 없는 저장소는 읽지 않고 건너뛴다(명령은 0으로 끝나고 그 저장소의 패키지는 보이지 않음, 컨테이너 검증).
`larmu.repo`에 `skip_if_unavailable=0`을 두지 않는다: larmu.app이 잠시 안 될 때 사용자의 `dnf upgrade` 전체가 멈추지 않게.

**AppImage(계획만)**: 저장소를 못 쓰는 배포판용. 업데이트는 AppImageUpdate의 zsync(`gh-releases-zsync` 대신 `zsync|https://larmu.app/appimage/Larmu-latest-x86_64.AppImage.zsync`) 또는 앱 알림에서 다운로드 페이지를 여는 방식 중 택일, 서명은 같은 키로 분리 서명. 앱 알림의 "시스템 업데이트로" 문구는 AppImage에서는 쓰지 않는다(지금은 `/opt/larmu`가 아니면 확인하지 않음).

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
| QR 로그인 | 서버: 생성/대기/preview/approve/complete 전이, 2분 만료, 재사용 410, 코드 불일치 폐기, pollSecret 없는 complete 401, 한도 422와 "알람 받지 않고" 경로, 같은 installationId 재페어링, IP/사용자 한도, 감사 행, 승인자 플랫폼 제한. Android: 스캐너 해석(정적 QR 이미지), 승인 화면 UI, 권한 거부. 데스크톱: QR 렌더 왕복 해석(zxing 디코더), 갱신과 만료 표시 | LXC `:server:test`, `:androidApp:testDebugUnitTest`, `:shared:ui:desktopTest`, `:desktopApp:test`. 실제 카메라 스캔은 실기기 |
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
| Q1 | **서버 페어링 API**: Flyway V9 `device_pairings`, `/pairings` 5개, `loginDevice` 공용 함수 추출(`registerDevice`와 공유), 한도, 감사, Housekeeping 삭제, protocol DTO와 `LarmuApi` 메서드 | `./gradlew :shared:jvmTest :shared:client:jvmTest :server:test` 직후 `pnpm -C web test:contract`, 서버 이미지 빌드 | M |
| Q2 | **Android 승인**: CameraX + zxing-core 스캐너(`QrScanPort`), App Links `/pair`, 공통 승인 화면과 문구(ui-contract 절차), 기기 화면 진입, 카메라 권한 | `node ui-contract/scripts/strings.mjs --check && node ui-contract/scripts/check-tokens.mjs && pnpm -C web test:gen`, `./gradlew :shared:ui:desktopTest :androidApp:testDebugUnitTest :androidApp:assembleDebug`. 실기기(S24+, A40, K11) 스캔은 Q3 뒤 | M |
| L4 | storage v14: `ReservationApi.IN_PROCESS`(CHECK 재작성 마이그레이션), 마이그레이션 시험 | `./gradlew :shared:storage:jvmTest :shared:testAndroidHostTest :androidApp:testDebugUnitTest` | S |
| L5 | `:desktopApp` 골격: settings 플래그, `main()`, 원장 경로, 단일 인스턴스, 데스크톱 `PlatformPorts`(로그인 전 로컬 알람까지), `PreviewPorts` → desktopTest 이동, `checkDesktopBoundary`, 서버 BoundaryTest/APK 검사 갱신 | `./gradlew :desktopApp:test :desktopApp:checkDesktopBoundary :shared:ui:desktopTest -PenableAndroid=false -PenableDesktop=true`, `./gradlew :androidApp:assembleDebug` | M |
| L6 | 엔진 어댑터: `InProcessScheduler`, `EngineEnv`(boot_id, uptime), 점프 감지, logind 신호(dbus-java, JDK 유닉스 소켓 전송), 대사 트리거 | `./gradlew :desktopApp:test`(가짜 시계, 사설 D-Bus) | M |
| L7a | shared/ui: 데스크톱 준비 상태 항목, 문구(ui-contract 절차) | `node ui-contract/scripts/strings.mjs --check && node ui-contract/scripts/check-tokens.mjs && pnpm -C web test:gen`, `./gradlew :shared:ui:desktopTest`, `:androidApp:assembleDebug` | S |
| L7b | 울림 표시: 울림 창, 오디오(Clip + 외부 대체), D-Bus 알림 액션, 잠금 감지, 시험 울림, 볼륨/방해금지 점검 | `./gradlew :desktopApp:test` | M |
| L8 | 인증: loopback OAuth PKCE, Identity Toolkit, refresh 갱신, Secret Service/600 파일, devAuth | `./gradlew :desktopApp:test :desktopApp:checkDesktopBoundary` | M |
| Q3 | **데스크톱 QR 화면**: 로그인 화면(QR 기본, Google 대안), QR 렌더, long-poll 대기, 갱신/만료, complete 후 세션 저장, "내 계정이 아니에요" | `./gradlew :desktopApp:test :desktopApp:checkDesktopBoundary`. 로컬 서버(dev 인증) + Android debug로 수동 왕복 | M |
| L9 | 동기화: `:shared:client` `EventStream`, 데스크톱 SyncLoop(SSE, REST 백업, 410, acks/실행 보고, outbox), DESKTOP 기기 등록과 한도 처리 | `./gradlew :shared:client:jvmTest :desktopApp:test`. 선택: 로컬 서버(dev 인증) 대상 수동 e2e | M |
| L10 | 상주, 자동 시작: 창 닫기 동작, 트레이(없을 때 안내), XDG autostart 토글, `--background` | `./gradlew :desktopApp:test` | S |
| L11 | 패키징: 아이콘 렌더 태스크, `.desktop`, Deb, AppImage 태스크, `SHA256SUMS`, `--self-check`, 크기 실측 | `./gradlew :desktopApp:packageDeb`, `dpkg-deb -I/-c`, 풀어서 `--self-check` | M |
| L12 | 문서: README(지금 worklog.md) M10 절(결정, 한계, 크기), AGENTS.md(모듈 규칙, 검증 명령), `docs/m10-linux-verification.md` 실기 체크리스트, PRD 다른 결정 기록 | 문서 검토 | S |

순서: L1 → L2 → L3 → **Q1(서버 페어링 API) → Q2(Android 승인)** → L4 → L5 → L6 → L7a → L7b → L8 → **Q3(데스크톱 QR 화면)** → L9 → L10 → L11 → L12. Q1은 L1, L2와 독립이라 L3 바로 뒤에 두고, Q2는 Q1의 DTO와 서버 테스트가 끝난 뒤, Q3는 데스크톱 골격(L5)과 토큰 저장(L8) 뒤. 서버 운영 반영(L3 + Q1, Flyway V9 실행 포함)은 Q3 실기 왕복 전에 사용자 승인으로 한 번.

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
| QR 피싱(공격자 PC QR을 피해자가 승인) | 계정 세션 탈취 | 다른 네트워크 경고, PC 이름/OS/시각, 코드 고르기, 2분 1회용, 기기 목록 즉시 반영과 삭제. 남는 위험은 PRD 7.2에 명시 |
| QR 세션은 조용한 재로그인 불가 | 90일 뒤 동기화 끊김(울림은 로컬 원장으로 계속) | U14 갱신 엔드포인트 또는 만료 7일 전 준비 상태 표시 |
| 페어링 무인증 생성 남용 | 서버 행, 연결 증가 | IP 한도, IP당 PENDING 3개, long-poll 전체 상한, 24시간 삭제 |
| 키링 없음(경량 WM) | 토큰이 파일에 저장 | 600 권한, 화면 표시, 로그아웃 시 삭제 |
| 패키지 크기, LXC 메모리 | 빌드 실패, 공유 자원 압박 | 순차 실행, desktopTest 30분 제한 유지, 크기 실측 기록 |
| JVM 기본 시간대 캐시 | 표시 시각 오래됨(울림 시각은 불변) | 시간대 변경 감지 후 재설정 |

## 11. 사용자 결정(확정(2026-12-01): U1~U16 전부 권장안)

| # | 질문 | 권장안, 확정(2026-12-01) | 대안(기각) |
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
| U12 | 승인 화면 확인 방식 | 코드 3개 중 PC 화면 코드 고르기 | 코드 눈으로 대조 후 승인 버튼만(빠르지만 무심코 승인 위험) |
| U13 | 승인 화면 "대략 위치" | 같은 네트워크 여부만(GeoIP 없음) | GeoIP DB 도입해 국가/도시 표시(라이선스, 서버 용량 검토 필요) |
| U14 | QR 세션 수명 | DESKTOP 세션 갱신 엔드포인트(유효 토큰으로 새 토큰, 이전 토큰 즉시 무효, Flyway 불필요) | 90일 만료 시 QR 다시 스캔 |
| U15 | 스캐너 | CameraX + zxing-core | ML Kit 번들 모델(인식률 좋음, APK 증가), 앱 내 스캐너 없이 시스템 카메라 + App Links만 |
| U16 | QR 승인 가능 주체 | 이번엔 Android만, 웹 승인은 서비스 함수만 준비 | 웹(로그인된 브라우저)도 바로 허용 |

## 12. 사용자 작업 항목

| # | 작업 | 필요 시점 |
|---|---|---|
| W1 | Google Cloud 콘솔(프로젝트 letsalarm-dev)에서 OAuth 클라이언트 유형 **데스크톱 앱** 생성, 클라이언트 ID와 비밀을 저장소 밖 로컬 파일로 전달 | L8 |
| W2 | Firebase 웹 API 키의 제한 확인(Android 앱 제한이면 Identity Toolkit API 허용 키 추가). Firebase Authentication Google 제공자가 같은 프로젝트 클라이언트를 받는지 첫 로그인으로 확인 | L8 |
| W3 | 실기 Linux PC: 최소 Ubuntu 24.04 GNOME(Wayland) 1대, 가능하면 KDE 또는 X11 1대. 절전 복귀 시험 가능해야 함 | L9 이후 |
| W4 | L3와 Q1 서버 변경의 oracle-test3 배포 승인(`--no-deps`, letsalarm만, **Flyway V9 운영 DB 실행 포함**) | Q3 실기 왕복 전 |
| W5 | U1~U16 결정 | 완료: 확정(2026-12-01), 전부 권장안 |
| W6 | ~~LXC에 `sudo apt install rpm createrepo-c`~~ **완료(2026-12-09, 사용자)**: 시스템 `/usr/bin/rpmbuild`·`createrepo_c`를 쓴다. 임시로 풀어 쓰던 `~/.local/opt/larmu-rpm-tools`는 첫 저장소 릴리스 빌드 뒤 지움 | 완료 |
| W7 | 저장소 서명 키 백업: `~/.larmu-signing/` 폴더 전체(키, 폐기 인증서, 지문)를 암호화해 저장소·VM 밖 두 곳에 | 지금 |
| W8 | ~~Linux 저장소 첫 운영 배포 승인~~ **완료(승인·배포 2026-12-09, 데스크톱 0.1.1, deploy/README 운영 기록 (15))**. 원래 내용: Linux 저장소 첫 운영 배포 승인(deploy/README "Linux 저장소": VM 폴더, `.env` `LARMU_LINUX_REPO_DIR`(선택값), caddy만 재생성). **첫 저장소 릴리스는 `appVersion`을 0.1.0에서 반드시 올린 뒤 빌드**: 그대로면 기존 0.1.0 사용자에게 업데이트·알림이 뜨지 않고, 불변 규칙 때문에 0.1.0-1을 다른 내용으로 다시 쓸 수 없다 | 완료 |

## 13. 구현 중 결정(2026-12-01, 구현 에이전트, 문서와 다른 점)

| # | 계획 | 구현 | 이유 |
|---|---|---|---|
| D1 | 모듈 3개(`:shared:engine`, `:desktopApp`, androidApp) | `:shared:appcore` 추가: 엔진 상태 → 공통 화면 모델(`toItem` 등)과 서버·엔진 기반 포트(그룹, 일정, 기기, 참여, 충돌) | `:shared:ui`는 엔진을, 엔진은 UI를 볼 수 없어 둘 다 보는 층이 필요. 데스크톱에 Android 포트를 복제하지 않기 위해 옮김(Android는 typealias·팩토리로 이름 유지) |
| D2 | L2 계정 핵심만 이동 | `AccountLedger` 전체와 메시지 처리(`MessageHandler`, Android `PushReceiver.handle`), `SyncFetcher`도 `:shared:engine`으로 | 데스크톱 동기화가 같은 검증·reducer·커서·ACK 규칙을 써야 함. 플랫폼 차이는 `EngineAccess`, `Memberships`, `AccountGraph` 포트 |
| D3 | SSE `envelope`을 바로 적용 | SSE는 깨우는 신호만, 적용은 REST `SyncFetcher`(원장 커서부터) | 커서 전진과 ACK를 한 단계로 하는 기존 규칙을 그대로 재사용. 지연은 REST 1회 왕복 |
| D4 | `DirectBootStore` no-op | 메모리 보관 | 같은 프로세스 안 스누즈 단조 시계를 잃지 않음. 재시작은 원장 기준 |
| D5 | `BackPort.drawsBackArrow=true` | 기본값 false 유지 | 포트 정의상 false가 "앱이 자기 뒤로 화살표를 그림"이라 데스크톱에 맞음 |
| D6 | 첫 실행 때 자동 시작 질문(기본 켬) | 설치본 첫 시작에 자동 시작을 켜고(U2 기본값), 설정·준비 상태에서 끔 | 질문 화면 없이 같은 기본값. 끄는 경로는 설정 "로그인할 때 시작" |
| D7 | `ReadinessIssue`에 데스크톱 항목 | `AUTOSTART`, `BACKGROUND`, `SLEEP(notice)` 추가. `SLEEP`은 항상 제한됨이지만 문제 수와 저장 뒤 위험 표시에서 제외 | 고칠 수 없는 항목이 늘 경고로 남지 않게 |
| D8 | 데스크톱 기기 표시 | `DeviceKind.DESKTOP`(키보드 아이콘) 추가 | 휴대폰으로 보이던 PC 기기 |
| D9 | AppImage 도구를 받아 실행 | 받지 않음: `-Pappimagetool=<경로> -Pappimagetool.sha256=<hex>`로 준 도구만 해시 확인 후 실행 | 외부 실행 파일 다운로드를 빌드에서 하지 않음 |
| D10 | Compose Desktop 기본 의존 | `kotlinx-coroutines-swing` 명시 추가, 경계 검사가 패키지에 있는지 확인 | Compose 1.9는 더 이상 가져오지 않아 Xvfb 스모크에서 창 코루틴이 `Dispatchers.Main` 없음으로 실패 |
| D11 | deb 의존성 | jpackage 자동 계산 뒤 `fixDebDepends`가 4개를 대체 의존성으로 재작성(해결 2026-12-02): `libasound2t64 \| libasound2`, `libglib2.0-0t64 \| libglib2.0-0`, `libpng16-16t64 \| libpng16-16`, `libjpeg62-turbo \| libjpeg62` | 빌드 JDK(Debian 12 OpenJDK)가 시스템 라이브러리를 링크해 Debian 이름이 들어감. Ubuntu 24.04는 t64 전환으로 옛 이름이 가상 패키지(libasound2는 공급자 2개라 apt가 못 고름), Ubuntu 22.04는 `libjpeg62-turbo` 없음(`libjpeg62`가 같은 `libjpeg.so.62`). 세 배포판 설치는 컨테이너에서 확인(검증 기록 1절) |
| D12 | Q3 화면 위치 | 공통 UI 경로 대신 `:desktopApp`의 로그인 창(`AccountPort.signIn`이 열고 결과를 기다림), 문구는 ui-contract `app.desk.*` | 공통 화면(Android 승인 화면)과 PC 쪽은 흐름이 달라 데스크톱 포트 안에서 끝냄 |
| D13 | long-poll 대기 | `wait=20`(계획 25) | 데스크톱 HTTP 요청 제한 30초보다 10초 이상 짧아야 함(Q1 클라이언트 주석) |
| D14 | QR 교체·폴링(Q3 리뷰 1·2·4·5, 2026-12-02) | 스캔 전 QR만 만료 10초 전 교체하고 교체 전 상태를 한 번 더 봄(스캔·승인된 것은 취소 안 함, 스캔된 QR은 만료까지 유지). 1초 미만 대기는 보내지 않고, 바로 돌아온 같은 답 뒤에는 2초 이상 쉼. 429·5xx·오프라인은 2초부터 1분까지 두 배 백오프(Retry-After가 더 길면 그것), 승인 뒤 완료 요청은 서버가 답할 때까지 재시도. 창을 내리면 진행 중 롱폴도 끊음, 끝나면 QR 상태를 지우고 취소 요청은 3초까지만 | 서버 폴링 한도(페어링당 120, 네트워크당 10분 300)와 승인 폐기 경합 |
| D15 | 세션 교체(U14)와 SSE(Q3 리뷰 3) | 교체 멱등 키를 토큰과 함께 보관해 답을 받을 때까지 같은 키로 재사용(1·3·10·30초 재시도, 서버 재생 창 2분 안). SSE `session-revoked`는 사유가 있을 때만 계정 종료, 서버는 교체된 토큰의 스트림을 이 이벤트 없이 닫음 | 교체 커밋 직후 끊기거나 SSE가 먼저 오면 PC가 로그아웃되던 경합. 웹 세션은 교체가 없고 Android는 SSE를 쓰지 않아 영향 없음 |
| D16 | 잠금 판정(리뷰 2-4) | logind 세션을 `XDG_SESSION_ID` → 사용자 Display 세션(`loginctl show-user <uid> -p Display`) → `session/auto` 순서로 찾고, 없으면 세션 버스 화면보호기 `GetActive`. 모두 모르면 계속 "잠김"(일반 이름) | autostart·런처는 systemd 사용자 서비스라 자기 세션이 없어 `session/auto`가 실패. 모름 기본값은 사생활 쪽으로 유지 |
| D17 | 숨김 상태(리뷰 2-10) | 창을 숨기면 Window를 컴포지션에서 빼고, application이 effect 없이 끝나지 않게 대기 effect 하나 유지. 다시 열면 오늘부터. 트레이는 AWT `TrayIcon`(추가 실패는 로그만) | 상주 메모리·CPU 절감(측정값은 검증 기록), Compose `Tray`는 실패 시 예외 |
| D18 | 데스크톱 ID(리뷰 2-5·2-7) | `app.larmu` 하나: `/usr/share/applications/app.larmu.desktop`, hicolor `app.larmu`, WM_CLASS(`--add-opens java.desktop/sun.awt.X11` + `awtAppClassName`), postinst/prerm의 `xdg-desktop-menu` 제거(dpkg 트리거) | jpackage의 `larmu-larmu.desktop`(소문자 이름, 아이콘 /opt 경로)과 알림·autostart 이름 불일치, 메뉴 디렉터리 없을 때 설치 실패 |
| D19 | 키링(리뷰 2-8) | 세션은 시작 뒤 비동기로 읽고(그동안 원장의 계정은 그대로 로그인으로 봄), 기본 컬렉션이 없으면 600 파일, 설정에 "키링 없음, 파일에 저장" | 잠긴 키링 프롬프트가 시작을 최대 60초 막음, session 컬렉션은 로그아웃 때 지워짐 |
| D20 | 종료 확인(리뷰 2-9) | 이 PC에서 울릴 알람이 있을 때만 "종료하면 알람이 울리지 않아요" 대화상자(종료/취소, Esc·닫기는 취소) | 트레이·설정 종료가 알람을 조용히 끄던 문제 |
| D21 | 창 크기(리뷰 2-3, 후속) | 울림 창은 포인터가 있는 화면의 작업 영역에 맞춰 최대 440×760, 크기 조절 가능, 아이콘. 메인 창도 같은 방식으로 최대 480×800, 최소 360×480(작업 영역이 더 작으면 그만큼). 공용 `RingScreen`은 높이 620dp 미만에서 작은 다이얼, 560dp 미만에서 버튼을 아래에 고정(위쪽만 스크롤) | 1366×768·150%에서 버튼 잘림. Android는 그 높이 미만(가로 화면·분할)에서만 바뀜 |
| D22 | 연결·고지(리뷰 2-10·2-7) | 연결은 NetworkManager `State`≥50(LAN·tailnet 서버 가능), 없으면 인터페이스. 고지의 Larmu 자체 라이선스는 "All rights reserved"로 적음(사용자에게 별도 보고). jbr-api는 원 저장소 JetBrains/JetBrainsRuntimeApi의 LICENSE(Apache-2.0)와 소스 머리말(Copyright 2000-2024 JetBrains s.r.o.)을 확인해 적음 | 항상 온라인이던 포트. Larmu 자체 라이선스는 사용자 결정 필요 |
| D23 | QR 로그인 창 부하(ubuntu-vm 0.1.1, desktop-fixes) | 남은 시간 막대는 60단계(서버의 2분이면 2초마다, 최소 1초)로 움직이고 그리는 단계에서만 읽음(재구성 없음). 로그인 창의 하늘은 `LarmuRoot` 것 하나 | 250ms마다 창 전체를 다시 그림: 소프트웨어 렌더에서 CPU 약 18%. `SignInLoadTest`가 가상 시계 1분의 프레임·재구성·할당을 잼 |
| D24 | 다시 실행 시 창 앞으로(ubuntu-vm 0.1.1) | 두 번째 실행이 시작 ID(`DESKTOP_STARTUP_ID`, 없으면 `XDG_ACTIVATION_TOKEN`, GNOME은 같은 값)를 첫 프로세스에 넘기고, 첫 프로세스가 창의 `_NET_STARTUP_ID`, `_NET_ACTIVE_WINDOW`(실행 시각, 시작 ID가 없거나 열기면 X 서버 현재 시각), 시작 알림 `remove`를 보냄. AWT 내부 X11 호출을 리플렉션으로(`--add-opens java.desktop/sun.awt` 추가, 클래스·생성자·메서드는 시그니처로 한 번 찾아 모두 접근 허용, 단위 테스트도 같은 `--add-opens`로 바인딩과 ClientMessage 생성·해제를 확인, `--self-check`의 `x11 activation`), 실패하거나 X11이 아니면 `toFront`만(실패는 stderr에 한 번 경고). 요청은 `show`를 16바이트로 채운 뒤 시작 ID(0.1.1이 16바이트만 읽어 trim하므로 업그레이드 중에도 창이 뜸) | AWT `toFront`는 직접 올리고 포커스를 요청해 Mutter가 '주의 요청'으로만 답함. JDK 17 AWT는 Wayland 세션에서도 X11(XWayland) 창이라 Wayland `xdg_activation_v1`은 직접 못 쓰고 같은 실행의 X11 쪽(EWMH, startup-notification)을 씀 |
| D25 | 트레이(D17의 AWT 트레이를 바꿈, ubuntu-vm 0.1.1) | 세션 버스에 `org.kde.StatusNotifierWatcher`가 있으면 StatusNotifierItem과 dbusmenu(앱에 이미 있는 dbus-java로 직접 구현, 새 의존성 없음, 속성은 `org.freedesktop.DBus.Properties`를 직접 구현: dbus-java 5.2.2의 바운드 속성은 `Get`을 variant 없이 답해 GDBus·busctl이 거부): 아이콘은 설치된 hicolor `app.larmu`, 없으면 16~64px 픽스맵, 왼쪽 클릭은 열기, 메뉴는 호스트가 그림, 감시자가 다시 뜨면 다시 등록. 호스트 판정은 감시자 + `IsStatusNotifierHostRegistered`(false면 호스트 없음). 없을 때만 AWT XEmbed 트레이. 감시자의 `NameOwnerChanged`와 호스트 등록·해제 신호를 계속 보고 호스트가 나타나면 SNI로 바꾸고 AWT 아이콘을 내리며, 5초 넘게 사라지면 AWT로 돌아감(GNOME Shell 재시작처럼 짧은 공백은 그대로) | AWT 트레이 아이콘은 24×24로 고정된 XEmbed 창이라 GNOME AppIndicator 확장이 잘라 확대해 보이고, 팝업은 호스트가 화면 밖에 두는 임베드 창 기준 좌표라 화면 가운데 근처(x≈712)에 뜸. dorkbox SystemTray 같은 라이브러리는 의존성과 크기에 비해 필요한 것이 SNI 두 인터페이스뿐이라 쓰지 않음 |
| D26 | 런타임 로캘 데이터(ubuntu-vm 0.1.1) | jlink 모듈에 `jdk.localedata`, `--include-locales`로 `languages.json` 언어(언어 부분 태그: ko, en, ja, zh, es, de, fr)만. `--self-check`에 `locale data` | 패키지 런타임에 영어 이름만 있어 한국어 패턴에 영어 월·요일("Dec 9일 Wed"). 요일 이름, 12/24시간, 주 첫날도 같은 원인 |



### 0.2.0 뒤 master 병합(2026-12-02, 완료)

- 원장: sound가 같은 번호 `13.sqm`(v13→v14, 0.2.0에 실림)을 먼저 냈으므로 데스크톱의 `IN_PROCESS` 재작성은 `14.sqm`(v14→v15)로 옮김. `LedgerMigrationTest`는 둘 다 시험.
- 울림 화면: 시안 D를 그대로 쓰고, 높이 560dp 미만에서 위·가운데 여백만 줄여 끄기와 알람 알약이 스크롤 없이 보이게 함(이전의 작은 다이얼·버튼 고정 방식은 D에 맞지 않아 버림).
- 데스크톱 울림 창: D의 그룹 5초 보류와 "나만"(`DesktopRings.take/justMe`, 나만은 보내는 중이 아닐 때만 좁힘 `betweenPasses`), 자기 행동 바로 전송, 알림 버튼 문구도 끄기·N분 뒤 다시.
- 소리(L7b 몫): 알람별 WAV 재생과 소리 고르기 미리듣기(`DesktopSoundPort`). 데스크톱은 시스템 소리와 기기 소리 고르기가 없음.

### 0.2.0 병합 준비(ring-ux, 2026-12-02 `git merge-tree`로 확인)

- 충돌은 `RingScreen.kt`와 `RingScreenUiTest.kt` 둘. 시안 D 레이아웃을 기준으로 하고, 짧은 높이 적응(620dp 미만 작은 다이얼, 560dp 미만 버튼 아래 고정)과 `aShortWindowKeepsTheButtonsInView`만 다시 얹는다.
- ring-ux는 androidApp의 `EngineCore.kt`·`Ports.kt`·`DirectBootState.kt`를 바꾼다. 이 파일들은 `:shared:engine`으로 옮겨졌으므로 이름 변경 추적 결과를 확인하고, 안 따라오면 손으로 옮겨 적용한다.
- `ActionSend.kt`의 `SessionStore.get` → `AndroidSessionStore.get`, 새 테스트의 `IdTokenSource.token(activity, …)` → `token(host: SignInHost?, …)`(이번 master 병합과 같은 수정).