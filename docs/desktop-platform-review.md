# Linux·Windows 데스크톱 플랫폼 재검토

2026-12-21 · Planning 교차 검토 · master 기준 `a2a84c40` · **결정(2026-12-21): Electron + 웹 v4, PoC 먼저, 착수는 Android·Go 뒤**([ADR 0032](adr/0032-desktop-electron.md))

**권장안은 React/TypeScript 웹 v4 + Electron이다.** 화면은 v4 컴포넌트를 재사용하고, 데스크톱 울림 엔진은 Electron 메인 프로세스에서 실행한다. 소리는 OS 오디오 어댑터가 재생한다. Windows까지 검증된 상용 채택 사례, 단일 Chromium 버전으로 화면을 검증할 수 있는 점, 기존 React/TS 역량과 결합하기 쉬운 점을 우선했다. 메모리 절감은 측정으로 판정하며, 초기 실기 검증을 통과한 뒤 0.1.x 배포 계열을 전환한다.

## 1. 확인한 사실

- 2026-12-21 사용자 결정으로 Android는 Kotlin + Jetpack Compose, iOS·macOS는 SwiftUI를 쓴다. 이 검토 범위는 Linux와 Windows다. Linux 0.1.1은 Compose Desktop/JVM으로 출시됐다. 앱과 PC가 깨어 있을 때 최선 노력으로 울리고, 절전 복귀 시 같은 회차는 10분 창 안에서 한 번만 지연 울린다. Linux는 서명된 apt·rpm 자체 저장소를 사용한다. [TASKS](../TASKS.md) · [ADR 0025](adr/0025-desktop-client.md) · [ADR 0026](adr/0026-linux-distribution.md) · [PRD §§6·9·10](PRD-SRS.md)
- 약 615 MB RSS는 기존 작업 기록의 수치이며 측정 조건은 함께 기록돼 있지 않다. 별도 기록에는 Ubuntu 24.04 GNOME Wayland 소프트웨어 렌더링에서 QR 화면 573→588 MiB 보고가 있다. 0.1.1 운영 패키지는 deb 82 MB, rpm 84 MB였다. LXC의 설치·서명 검증과 실제 PC의 창·트레이·오디오 검증은 증거 범위가 다르다. [TASKS](../TASKS.md) · [검증 기록 §§1.2–2](m10-linux-verification.md)
- 기존 Compose 넓은 배치 W0~W7 추정치를 합하면 약 13~14일이며 W8 B2 적용은 별도다. D12는 앱이 제목 표시줄을 그리고 설정에서 시스템 제목 표시줄을 선택할 수 있게 한다. [넓은 배치 계획 §§6–7](desktop-layout-plan.md)
- 웹 v4에는 B2 셸, 넓은 배치, 울림 화면, QR 화면이 있다. 웹 보조 울림은 쿠키 세션, 서버 `/ring-plan`, SSE, Worker·Web Locks·IndexedDB, 사용자 제스처에 따른 오디오를 전제로 한다. 데스크톱은 기기 세션, 로컬 계획·원장·outbox, 오프라인 울림, OS 오디오·알림을 갖는다. [웹 v4 계획](web-v4-plan.md) · [웹 울림 ADR](adr/0011-web-secondary-ringing.md) · [웹 울림 코드](../web/src/ringing) · [Linux 계획](m10-linux-plan.md)

## 2. 후보 비교

공개 자료에서 Linux·Windows 설치 기반과 다섯 후보를 같은 분모로 집계한 2026년 점유율은 확인하지 못했다. 아래는 실사용 사례와 공식 지원 범위를 근거로 한 채택 판단이다. 개발자 설문 응답률도 제품 설치 점유율과 분모가 다르다. [Stack Overflow 2026 기술 조사](https://survey.stackoverflow.co/2026/technology/data)

| 후보 | 상용·배포 사례와 생태계 | 숨김·절전·소리 | Linux·Windows와 D12 | 패키지·업데이트 |
| --- | --- | --- | --- | --- |
| **Compose Desktop 유지** | JetBrains Toolbox의 실제 전환 사례. Larmu에 검증된 Kotlin 도메인·원장·Linux 어댑터가 있고, 앞으로 `shared/ui`는 데스크톱 전용으로 유지한다. | 현재 JVM 타이머, logind 복귀 및 재대사, JVM 오디오 경로를 재사용한다. 웹 자동 재생 제약은 적용되지 않는다. Windows 복귀·알림·키 저장 어댑터는 추가한다. | Linux X11/XWayland와 SNI 경로는 기존 구현 활용. JBR Wayland 지원 발표는 Larmu 런타임 검증을 대신할 수 없다. D12는 JBR 사용자 지정 장식부터 시험하고, 프레임리스 경로와 Windows Snap을 별도 실측한다. | jpackage 계열 deb/rpm·기존 GPG 저장소 유지. Windows MSI/EXE 패키징과 서명·업데이트 채널 추가. [Toolbox 사례](https://blog.jetbrains.com/kotlin/2021/12/compose-multiplatform-toolbox-case-study/) · [JBR Wayland](https://blog.jetbrains.com/platform/2026/02/wayland-by-default-in-2026-1-eap/) · [제목 표시줄 이슈](https://youtrack.jetbrains.com/issue/CMP-5220/Desktop-Customizable-title-bar) · [Compose 패키징](https://www.jetbrains.com/help/kotlin-multiplatform-dev/compose-native-distribution.html) |
| **웹 v4 + Tauri 2** | GitButler 실사용 사례, Rust 호스트와 공식 플러그인 생태계. 배포판의 WebKitGTK와 Windows WebView2를 사용해 두 엔진에 대한 호환성 검증이 필요하다. | 숨긴 WebView의 TS 타이머·자동 재생은 엔진과 상태에 따라 달라진다. 제안된 렌더러 TS 엔진을 그대로 쓰면 무창 상주가 검증되지 않는다. 출시 형태는 Rust가 타이머·복귀·오디오·원장을 소유하고 TS에 상태를 전달하도록 설계하거나, TS 규칙 실행 위치를 WebView 밖으로 옮겨야 한다. 두 경우 모두 추가 작업이다. | Linux SNI/트레이·XDG 자동 시작과 Windows 트레이·시작 등록을 쓸 수 있다. Secret Service와 Windows OS 자격 증명 저장소 연동은 직접 검증한다. 프레임리스+드래그 영역을 적용하고 GNOME/KDE·Windows Snap을 시험한다. | 공식 deb/rpm 번들에 기존 GPG 저장소 연결. 업데이터의 Linux 대상은 AppImage이고 Windows는 MSI/NSIS로 updater 서명과 Windows 코드 서명을 각각 적용할 수 있다. [GitButler 개발 문서](https://github.com/gitbutlerapp/gitbutler/blob/master/DEVELOPMENT.md) · [WebView 버전](https://v2.tauri.app/reference/webview-versions/) · [WebView2 수명주기](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/performance) · [WebKitGTK 미디어 설정](https://webkitgtk.org/reference/webkit2gtk/stable/property.Settings.media-playback-requires-user-gesture.html) · [제목 표시줄](https://v2.tauri.app/learn/window-customization/) · [트레이](https://v2.tauri.app/learn/system-tray/) · [자동 시작](https://v2.tauri.app/plugin/autostart/) · [RPM](https://v2.tauri.app/distribute/rpm/) · [업데이터](https://v2.tauri.app/plugin/updater/) |
| **웹 v4 + Electron** | VS Code·Slack 등 채택 사례와 Microsoft·Slack/Salesforce 등의 유지보수 참여. npm·Chromium 도구를 활용하고 출시물의 Chromium 버전을 고정할 수 있다. | 렌더러는 기본적으로 숨김 상태에서 타이머 제한이 있으며 완화 옵션과 자동 재생 설정이 있다. 메인 프로세스 타이머와 `powerMonitor` 복귀, OS 오디오 사용을 권장한다. 메인 이벤트 루프 지연과 OS 알림 억제는 실측한다. | Windows·Linux 공식 지원. Linux SNI 및 XDG 자동 시작, Windows 트레이·로그인 시작 사용. Linux는 Secret Service를 우선하고 `safeStorage`의 `basic_text` 폴백을 피한다. Windows는 DPAPI 기반 저장이나 Credential Manager. 자체 제목 표시줄은 프레임리스/Window Controls Overlay 검토. Wayland 강제 포커스는 보장되지 않는다. | deb/rpm 생성 후 기존 GPG 저장소 연결. Electron 내장 업데이터는 Linux에서 패키지 관리자를 권장하며 Windows에서는 서명한 Squirrel.Windows 설치본이나 MSIX 업데이트 경로를 검토할 수 있다. [채택과 유지보수](https://www.electronjs.org/docs/latest/why-electron) · [VS Code 프로젝트](https://github.com/microsoft/vscode) · [BrowserWindow](https://www.electronjs.org/docs/latest/api/browser-window) · [절전 신호](https://www.electronjs.org/docs/latest/api/power-monitor) · [트레이](https://www.electronjs.org/docs/latest/api/tray) · [자격 증명 저장](https://www.electronjs.org/docs/latest/api/safe-storage) · [업데이트](https://www.electronjs.org/docs/latest/api/auto-updater) |
| **Flutter desktop** | Canonical의 Ubuntu 설치 도구·App Center 도입 사례. Windows·Linux 공식 데스크톱 지원과 pub.dev 플러그인이 있으나 각 플러그인의 두 OS 지원을 따로 확인해야 한다. | Dart 타이머는 창 가시성과 분리할 수 있다. UI isolate 정체와 절전 복귀를 고려해 백그라운드 isolate 및 플랫폼 채널로 복귀·소리를 연결한다. 웹 자동 재생 제약은 적용되지 않는다. | Linux GTK 임베더에서 Wayland/X11·GNOME/KDE, Windows 데스크톱 러너에서 트레이·키링·자동 시작을 플러그인 또는 네이티브 채널로 연결. D12는 커스텀 위젯과 창 플러그인/러너 조합, 울림 창의 다중 창 동작을 먼저 검증한다. | Linux 빌드 번들을 deb/rpm으로 포장해 기존 서명 운영 적용. Windows는 서명한 MSIX+App Installer 후보. [Canonical 사례](https://canonical.com/blog/ubuntu-desktop-24-04-noble-numbat-deep-dive) · [데스크톱 지원](https://docs.flutter.dev/platform-integration/desktop) · [창 API](https://flutter.dev/blog/desktop-windowing-apis) · [Windows 배포](https://docs.flutter.dev/deployment/windows) |
| **GTK 4·WinUI 3** | GTK는 Linux에서 오래 쓰인 툴킷이며 GIMP가 실제 사례다. WinUI 3는 Microsoft의 Windows App SDK UI 프레임워크로 PowerToys 설정에 쓰인다. UI·접근성·릴리스 기술을 OS별로 유지한다. | GTK/WinUI 프로세스의 백그라운드 작업, logind/Windows 전원 이벤트, OS 오디오를 연결한다. 웹 자동 재생 제약은 적용되지 않는다. 두 구현에서 동일한 타이머·절전 복구 불변식을 검증한다. | GTK/GDK는 Wayland·X11 백엔드 활용, GNOME/KDE SNI·XDG 자동 시작·libsecret 연동. Windows는 트레이 Win32 연동, 시작 앱·DPAPI/Credential Manager. D12는 `GtkHeaderBar`와 WinUI `AppWindowTitleBar`를 사용한다. | Linux 배포판별 의존성을 선언한 deb/rpm과 기존 서명 저장소. Windows는 서명 MSIX와 App Installer/Store, Windows App SDK 의존성 배포 방식 결정. [GTK](https://www.gtk.org/) · [GIMP 3의 GTK 3 채택](https://www.gimp.org/release-notes/gimp-3.0.html) · [GTK 4 HeaderBar](https://docs.gtk.org/gtk4/class.HeaderBar.html) · [PowerToys 설정](https://microsoft.github.io/PowerToys/core/settings/project-overview/) · [WinUI 제목 표시줄](https://learn.microsoft.com/en-us/windows/apps/develop/title-bar?tabs=winui3) · [MSIX 업데이트](https://learn.microsoft.com/en-us/windows/msix/app-installer/auto-update-and-repair--overview) |

**모든 Linux 후보의 공통 제약.** Wayland 컴포지터는 활성화 요청을 거절할 수 있다. 울림 창이 뒤에 있어도 소리와 알림을 각각 시도하고, 알림 클릭·트레이 클릭처럼 사용자가 동작한 경로로 창을 연다. GNOME은 SNI 호스트/확장 유무에 따라 트레이가 없을 수 있다. 이때 닫은 뒤에도 앱이 실행 중임을 안내하고 앱 목록에서 재진입할 수 있게 한다. 자동 시작은 XDG 사용자 설정을 따르고 Windows는 설치 형태에 맞는 시작 앱 등록을 사용한다. [GNOME 포커스 정책](https://blogs.gnome.org/shell-dev/2024/09/20/understanding-gnome-shells-focus-stealing-prevention/) · [GNOME AppIndicator 확장](https://extensions.gnome.org/extension/615/appindicator-support/) · [SNI](https://specifications.freedesktop.org/status-notifier-item/latest/status-notifier-item.html) · [XDG 자동 시작](https://specifications.freedesktop.org/autostart-spec/latest/)

## 3. 메모리·크기·비용 추정

실측은 §1의 Compose 수치까지다. 다른 안의 메모리·패키지는 런타임 구성에 근거한 상대 추정이며 같은 조건의 공개 Larmu 수치는 없다. 시스템 WebView·공유 라이브러리·별도 오디오 어댑터까지 합산해야 한다.

| 후보 | 메모리·패키지 추정 | 웹 v4 화면 코드 재사용 추정 | 검증·통합 → 화면 → 엔진·OS → 이전·출시 | 합계 |
| --- | --- | --- | --- | --- |
| Compose | JVM·그래픽 런타임 번들. 기준 deb 82/rpm 84 MB이며 성능 튜닝 효과는 실측 필요 | 0~5%. B2 토큰·문구·레이아웃 참고 | 3~5 → 15~20 → 8~13 → 3~5일 | **29~43일** |
| Tauri | 시스템 WebView 전제 시 배포 파일이 가장 작을 후보. WebView/GPU 포함 상주 메모리는 배포판과 창 수에 좌우 | 70~85%. CSS·React 화면 우선, WebKit 차이 수정 | 5~8 → 4~8 → 20~32 → 8~13일 | **37~61일** |
| Electron | Chromium/Node 번들로 배포 파일이 커질 가능성이 높다. 창을 해제하면 상주 비용을 줄일 여지가 있으나 첫 울림 창 표시 지연과 함께 측정 | 75~90%. CSS·React 화면 우선, 로그인·울림·설정 데이터 연결 교체 | 4~6 → 4~7 → 15~24 → 8~12일 | **31~49일** |
| Flutter | Flutter 엔진·Dart AOT 번들. Chromium 번들 대비 작은 편으로 예상, UI isolate·울림 창 포함 RAM은 미확인 | 0~5%. 토큰·문구 활용, Dart 위젯 재작성 | 5~8 → 18~27 → 20~32 → 8~13일 | **51~80일** |
| GTK + WinUI | GTK 시스템 의존 사용 시 작은 Linux 패키지 예상. WinUI 런타임 종속/자체 포함 여부에 따라 Windows 패키지 크기 차이가 큼 | 0~5%. 토큰·문구 활용, 화면 두 벌 작성 | 6~10 → 28~42 → 24~40 → 10~17일 | **68~109일** |

추정은 숙련 개발자 1인 작업일 기준이며 Linux x86_64 기존 기능과 Windows 11 x64 첫 정식판을 포함한다. 화면 재사용률의 분모는 데스크톱에 들어가는 웹 v4 제품 화면의 JSX/CSS이며 웹 랜딩·브라우저 등록 경로, 자동화 테스트, 데스크톱 엔진은 제외한다. 이 수치는 파일별 계측이나 견적 계약이 아니다. 인증서 발급·실기기 확보 대기, macOS·ARM64, 서버 기능 확장은 별도다. Linux를 먼저 검증·출시하고 Windows는 같은 화면과 엔진을 연결하되 별도 검증한다.

**초기 실기 검증 제안.** 동일 장비·빌드 유형에서 0.1.1과 Electron을 비교한다. 총 PSS(Linux)·private working set(Windows)을 주 프로세스와 자식 프로세스 합으로 집계하고 RSS도 함께 기록한다. 트레이 무창 10분, 넓은 목록 표시, QR 대기, 울림 창에서 중앙값과 피크, 유휴 CPU, 시작 지연, 압축/설치 크기, 필요한 시스템 런타임을 기록한다. 같은 Linux 장비에서 무창 PSS 25% 감소를 잠정 목표로 삼고, 늦게 뜨는 울림 창·과도한 유휴 CPU·패키지 증가는 별도 판정한다. 제품의 기존 최선 노력 계약은 유지하되, PoC 목표는 깨어 있는 정상 부하에서 계획 시각→오디오 시작 p95 2초 이내, 각 환경 30회 중 중복·누락 0회로 둔다. Ubuntu GNOME Wayland(확장 유무), Plasma Wayland, X11 한 환경, Windows 11을 포함하고 Debian/Fedora는 설치·서명·업데이트도 확인한다. 절전(10분 경계 전후), 창 해제·렌더러 종료, 로그인 직후 자동 시작(키링 잠김 포함), 오프라인, 시계 전후 이동, 멀티모니터/DPI·Snap, 음소거·알림 제한은 별도 시나리오로 확인한다.

## 4. 권장안의 동작 계약과 검증

1. **React에는 화면과 사용자 입력을 둔다.** 셸·목록·인스펙터·B2 토큰·링 화면·QR 렌더링을 공유하고 데스크톱 포트로 데이터와 명령을 연결한다. 로컬 번들만 로드하고 sandbox/context isolation, 좁은 preload IPC, 발신 창·payload 검증을 적용한다. 외부 브라우저에서 PKCE loopback을 수행하며 QR은 `POST /pairings` 기기 계약을 쓴다. 기존 웹의 `/pairings/web`, 쿠키 세션과 브라우저 알림 등록은 웹 경로에 둔다. 자격 증명은 메인 프로세스와 OS 보안 저장소에 둔다. [PRD §§6·7·9](PRD-SRS.md) · [Electron 보안 가이드](https://www.electronjs.org/docs/latest/tutorial/security)
2. **메인 프로세스가 울림을 소유한다.** TS 엔진은 로컬 SQLite 원장, 하나의 스케줄러, 동기화와 outbox를 가동한다. 절전 복귀, 시작, 네트워크 복구, 시계 변화 감지 시 현재 UTC로 대사한다. 단일 인스턴스와 회차 ID+스누즈 차수의 원자적 선점으로 동시 대사를 막는다. 상태 전이와 효과를 기록하고 비정상 종료 뒤 대사한다. 오디오 시작 전후 크래시 경계에서는 소리의 정확히 한 번을 단언할 수 없으므로 이미 선점한 회차를 재시작할지 결정하는 복구 규칙을 실기 검증한다. 소리·알림·창을 독립 효과로 처리하고 예약 성공은 울림 성공으로 집계하지 않는다. 울림은 기존 10분 자동 종료·정책상 최대 시각을 따르고, 미처 시작 못 한 회차는 지연 창 내 한 번, 이후 60분까지 누락, 그 뒤 만료 처리한다. 같은 부팅의 스누즈는 단조 시간, 재시작 복구는 저장한 UTC를 쓴다. 로그아웃·철회·epoch 변경 시 타이머와 진행 중 출력도 대사한다. [PRD §§6·9·10](PRD-SRS.md) · [Linux 클라이언트 계약](m10-linux-plan.md)
3. **서버의 Kotlin 의미를 TS 출시 게이트로 고정한다.** 현행 버전의 `/api/v1`, 기기 설치 ID·세션·epoch, SSE cursor 및 재연결/스냅샷, outbox receipt·멱등, scope/동의, 울림 보고, 상태 코드 계약을 사용한다. Kotlin 서버와 `shared` 구현은 규칙 기준으로 유지하고 TS는 UI와 독립된 순수 모듈로 계획·회차 ID·reducer·대사를 옮긴다. 서버 확정 UTC와 호환되는 계획 알고리즘 버전을 따르며, 오프라인에서는 로컬 정의·원장으로 계획한다. DST gap/overlap과 tzdb 버전 차이를 기록하고, 지원하지 않는 알고리즘 버전/확정 UTC 불일치는 기존 계약의 복구 경로로 보낸다. JS 숫자로 큰 정수를 읽지 않고 계약의 decimal-string을 유지한다.
4. **같은 입력을 양쪽 CI에서 실행한다.** `shared/fixtures`를 직접 읽어 TS 메인 엔진과 기존 JVM conformance를 모두 판정한다. 우선 `wallTimeToUtc`, `plan`, `occurrenceId`, `recovery`, `reconcile`, `memberReducer`, `revision`, `protocol`, `snoozeGate`, `consentMatrix`를 적용하고 나머지 입력도 적용 여부와 이유를 목록으로 관리한다. 파일/케이스 누락·미등록 입력·결과 불일치는 CI 실패로 둔다. 고정 시계로 JVM/TS 결과와 서버 wire 골든을 비교하고, 추가로 복귀 경계·역순 SSE·중복 이벤트·계정 전환·타이머 재시도·스누즈를 실제 서버 계약으로 확인한다. 기능 불일치가 있는 동안 새 데스크톱 동작을 배포하지 않는다. Compose는 기존 Kotlin conformance를 그대로 활용하며, Tauri Rust·Flutter Dart·네이티브 구현에도 같은 게이트를 적용한다. UI 화면 스택 변경과 별개로 TS 도메인 포팅은 현행 PRD의 ‘공통 로직 1벌’에 대한 예외다. 채택 시 대체 ADR과 PRD §§6·9·10 개정에 명시한다. [공통 fixture 목록](../shared/fixtures/README.md) · [호환성 ADR](adr/0005-protocol-compatibility.md)

## 5. 0.1.x 사용자 이전과 업데이트

- **같은 패키지 이름·저장소·신뢰 키로 업그레이드한다.** `larmu`, 런처 `app.larmu.desktop`, 기존 apt/dnf 등록과 삭제 여부를 유지하고 발행 이력보다 높은 미사용 버전을 택한다. 기존 GPG 서명·리포지토리 메타데이터 검증·업데이트 알림을 연결한다. OS 정책에 따른 자동 업그레이드가 가능하며 앱 안에서는 알림까지 맡긴다. Windows는 첫 채널로 코드 서명한 사용자 단위 Squirrel.Windows와 서명된 배포물을 쓰는 HTTPS 피드를 권장한다. 업데이트 설치는 활성 울림/스누즈와 미기록 효과를 확인하고 사용자 재시작 또는 다음 안전한 시작에 적용한다. [Linux 배포 ADR](adr/0026-linux-distribution.md) · [Electron Windows 업데이트](https://www.electronjs.org/docs/latest/api/auto-updater) · [Electron 코드 서명](https://www.electronjs.org/docs/latest/tutorial/code-signing)
- **설치기와 사용자 데이터 이전을 분리한다.** 첫 실행에 기존 JVM 프로세스와 새 앱의 동시 울림을 차단한 뒤 사용자 권한으로 기존 XDG 경로의 `settings.properties`, `larmu.db`, 설치 ID, 자동 시작 설정을 확인한다. SQLite 정합 백업으로 원장·활성/종료 회차·스누즈·outbox와 멱등 ID·계정 귀속을 가져온다. 동일 계정 확인 전에 이전 outbox 전송을 막는다. 키링 호환이 확인되면 기존 세션을 유지한다. 읽을 수 없거나 만료이면 동일 설치 ID로 PKCE/QR 재인증해 기기 행을 재사용하고 서버가 준 새 epoch로 대사한다. 파일 폴백은 기존 제한 권한과 고지를 명시적으로 적용한다. 마이그레이션 완료 마커와 교체를 원자화하고, 실패하면 이전 원본을 보존해 반복 실행을 안전하게 한다. [Linux 저장·인증 계약](m10-linux-plan.md) · [기존 자격 증명 저장 코드](../desktopApp/src/main/kotlin/app/larmu/desktop/auth/DesktopSessionStore.kt)
- **전환 검증은 운영 채널 전에 한다.** 서명 시험 저장소에서 0.1.1→후속 버전 업그레이드, 키링 잠금·없음, 오프라인, 보류 outbox/스누즈/활성 울림, 재실행·강제 종료 도중 재개, 사용자가 지운 저장소·자동 시작, 서명 오류를 확인한다. 구버전과 신버전이 같은 원장을 동시에 쓰지 않게 한다. 롤백은 별도 데이터 백업과 패키지 복원 절차로 준비한다. 신버전에서 발생한 로컬 변경이 기존 DB로 자동 역이전된다고 가정하지 않는다. 같은 0.1.x 이전 의무는 Tauri·Flutter·GTK 전환에도 적용된다. Compose 유지 시 기존 저장 포맷과 업그레이드 경로의 호환 검증이 중심이다. [Linux 저장소 검증 기록](m10-linux-verification.md)

## 6. 사용자 결정 항목

**사용자 결정(2026-12-21): 모두 권장안(Electron + 웹 v4, PoC 먼저). PoC 기준은 3절, 착수는 새 Android 앱과 Go 서버 뒤.** 아래 "Compose 유지"·"Compose 운영판" 언급은 PoC 미달 때의 대안이다. §4-3의 "서버 Kotlin과 `shared`를 규칙 기준으로" 전제는 서버 Go 결정으로 "fixture와 SPEC을 기준으로"가 됐다([native-migration-plan](native-migration-plan.md) 5절).

**Electron을 우선 채택할 것을 권장한다.** Linux·Windows 상용 사례와 배포 도구가 풍부하고 기존 v4 화면을 두 OS에 같은 렌더링 엔진으로 제공할 수 있다. 메인 프로세스의 TS 엔진과 OS 오디오로 브라우저 백그라운드 정책을 울림 경로에서 분리할 수 있다. 런타임 비용을 감수할 만한지는 실제 상주 메모리와 울림 결과로 결정한다.

| 결정 항목 | 권장안 |
| --- | --- |
| Linux·Windows UI 스택과 순서 | Electron + React v4 하나로 진행. Linux x86_64 검증·이전 먼저, Windows 11 x64 후속. |
| 엔진 포팅과 PRD 경계 | 메인 프로세스 TS + OS 오디오 승인. 서버 Kotlin 기준, 동일 fixtures와 wire 계약을 릴리스 필수 조건으로 명시. |
| 제목 표시줄과 포커스 | D12 유지. 앱이 직접 그리고 시스템 표시줄 옵션 제공. Wayland에서는 소리·알림과 사용자 동작을 우선. |
| 상주 자원·울림 승인 기준 | 동일 환경 무창 PSS 25% 감소와 정상 부하 p95 2초 기준을 PoC 목표로 채택. 기능·이전 게이트 미달이면 Compose 운영판을 유지한 채 다음 투자 범위를 결정. |
| 업데이트와 서명 | Linux ADR 0026 유지. Windows는 사용자 단위 서명 Squirrel.Windows + HTTPS 피드로 시작. |
| 기존 사용자 로그인·이전 | 동일 기기 설치 ID와 로컬 원장 보존. 키링 호환을 검증해 세션 승계, 실패·만료 시 동일 설치 ID로 재인증. |
| 결정 기록과 기존 일정 | 채택 시 ADR 0025를 대체하는 새 ADR과 PRD를 갱신하고 W0~W8 착수 항목을 전환 계획으로 교체. ADR 0026의 저장소 정책을 유지. |

검토 근거는 master의 문서·코드와 2026-12-21 기준 공개 자료다. 후보별 실행·벤치마크·빌드·실기 결과는 후속 PoC에서 확보한다.
