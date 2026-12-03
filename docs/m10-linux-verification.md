# M10 Linux 데스크톱 검증 기록

기준: `docs/m10-linux-plan.md` 8절. **LXC 결과와 실기(사용자 PC) 결과를 섞지 않는다.** 예약 성공을 실제 울림으로 적지 않는다(AGENTS.md).

## 1. LXC에서 확인한 것(자동)

2026-12-02 LXC 결과(이 작업 트리, Debian 12 x86_64, JDK 17.0.19, Xvfb 있음, 사운드 장치·키링·logind 없음):

| 항목 | 결과 |
|---|---|
| `:shared:engine:jvmTest` | 107 통과 |
| `:androidApp:testDebugUnitTest`, `assembleDebug`(`-PlarmuApiBaseUrl=http://100.89.229.73/api/v1`), `assembleDebugAndroidTest` | 162 통과, APK 경계 통과 |
| `:server:test`, `pnpm -C web test:contract` | 220 통과(데스크톱 행위자 4 포함), 계약 59 통과(골든 변화 없음) |
| `:shared:jvmTest`, `:shared:client:jvmTest` | 39, 31 통과(SSE 파서·스트림 포함) |
| `:shared:storage:jvmTest`, `:shared:testAndroidHostTest` | 161(v13→v14 마이그레이션 포함), 37 통과 |
| `:shared:ui:desktopTest` | 280 중 278 통과 → 실패 2건: 새 준비 상태 테스트의 단언(수정 후 통과), `BackGestureUiTest` 1건(부하 중 애니메이션 시점, 단독 재실행 13/13 통과) |
| `:desktopApp:test`, `checkDesktopBoundary` | 34 통과(사설 dbus-daemon으로 logind 신호·알림 액션·Secret Service 모의 포함), 경계 통과 |
| 서버 이미지 | `docker build -f deploy/server.Dockerfile` 성공(첫 시도는 부하 중 실패, 재시도 성공) |
| `packageDeb` | `larmu_0.1.0-1_amd64.deb` 74 MB, 설치 크기 155 MB, `SHA256SUMS` 생성 |
| 풀어서 `--self-check` | ledger v14, engine, timer, alarm tone, runtime 17.0.19 전부 ok |
| Xvfb 창 스모크 | 첫 시도에서 `Dispatchers.Main` 없음 발견(coroutines-swing 누락) → 추가, 경계 검사가 패키지에 있는지 확인. 다시 풀어 실행: 첫 시작 화면 표시(`docs/m10-shots/desktop-first-start-xvfb.png`, Xvfb라 GL 없이 소프트웨어 렌더, 창 장식 없음) |
| Xvfb 울림 창 스모크 | 버린 HOME에 1회 알람을 심고(`tools` 소스셋 `SeedAlarm`, 패키지 미포함) 풀어놓은 패키지 실행: `ARMED`(IN_PROCESS) → 정시 `TRIGGER`(lateMs 0) → `RING_STARTED`, 울림 창이 메인 창 위 가운데에 항상 위로 뜸(`docs/m10-shots/desktop-today-xvfb.png`, `desktop-ring-window-xvfb.png`). 소리는 LXC에 장치가 없어 `RING_SOUND_FAILED`(정상, 실기 21번) |
| 트레이 없음 안내 | Xvfb에 창 관리자·xdotool이 없어 실제 닫기는 못 보냄 → `WindowCloseTest`(트레이 없을 때 1회만, 꺼짐이면 종료)와 `NotificationsTest`(사설 버스 가짜 알림 서버에 normal 긴급도 알림 1건)로 대체 |
| QR 로그인(Q3) | `QrSignInTest`(가짜 서버: 스캔→승인→세션, 거절·410·만료 임박 시 새 QR과 이전 것 취소, 창을 내리면 요청 없음, QR 왕복 해석, 페어링 세션 저장과 `/sessions/refresh` 교체), `SignInShotTest`(로그인 창 두 화면을 디스플레이 없이 그려 `docs/m10-shots/desktop-signin-*.png`) |
| Q3 리뷰 반영(2026-12-02) | `QrSignInTest` 13건 추가: 1초 미만이면 한 번 보고 교체(wait=0 반복 없음), 같은 답 사이 간격, 스캔된 QR은 만료까지 유지·취소 없음, 교체 직전 승인은 완료, 429 Retry-After·5xx 두 배 백오프·완료 요청 유실 재시도, 창 숨김 시 롱폴 중단, 종료 시 QR 지움·오프라인 취소 3초 안, 창 닫기·다시 열기·Google 전환·"내 계정이 아니에요", 로그인 직후 401에도 NPE 없음, refresh 같은 키 재시도와 실패 시 세션 보존, 7일 기준, SSE 사유 없는 `session-revoked`는 로그아웃 안 함. 서버 `PairingTest`: 교체된 토큰의 SSE는 `session-revoked` 없이 닫힘. 결과: `:shared:engine:jvmTest` 116, `:desktopApp:test` 56, `:server:test` 241, `:androidApp:testDebugUnitTest --tests *Account*` 48, `pnpm -C web test:contract` 59, `checkDesktopBoundary` 통과 |
| deb `Depends`(2026-12-02) | 빌드 호스트(Debian 12 OpenJDK)의 이름 중 4개가 배포판마다 다름. 각 배포판 공식 이미지의 apt 색인(`apt-cache policy`·`showpkg`)으로 확인: Debian 12는 `libasound2`·`libglib2.0-0`·`libpng16-16`·`libjpeg62-turbo`, Ubuntu 22.04는 앞 3개와 `libjpeg62`(libjpeg6b, `libjpeg62-turbo` 없음), Ubuntu 24.04는 `libasound2t64`·`libglib2.0-0t64`·`libpng16-16t64`(옛 이름은 가상 패키지, `libasound2`는 `liboss4-salsa-asound2`도 제공)와 `libjpeg62`. 나머지 27개는 세 곳 모두 같은 이름. `fixDebDepends`가 `t64 \| 옛 이름`, `libjpeg62-turbo \| libjpeg62`로 재작성(파일 소유 root/root 유지, 74 MB 그대로) |
| deb 설치(컨테이너) | debian:12·ubuntu:22.04·ubuntu:24.04에서 `apt-get install ./larmu_0.1.0-1_amd64.deb` 성공, 고른 대체: Debian 12 옛 이름+`libjpeg62-turbo`, 22.04 옛 이름+`libjpeg62`, 24.04 t64 3개+`libjpeg62`. 설치 후 `/opt/larmu/bin/larmu --self-check` 세 곳 모두 통과, `ldd`의 not found는 런처가 직접 여는 `libjvm.so`뿐, `ldd -r`(libjavajpeg·libsplashscreen·libjsound·liblcms·libfontmanager)에 jpeg·png·alsa 심볼·버전 오류 없음. 최소 이미지엔 `/usr/share/applications`가 없어 jpackage postinst의 `xdg-desktop-menu`가 실패 → 데스크톱처럼 디렉터리를 만든 뒤 설치. 이미지·컨테이너는 정리 |

| 리뷰 2 반영(2026-12-02) | `:desktopApp:test` 72 통과(16 추가: TonePlayer 실패·폴백·중지 경합·톤 파일 1개, SessionLock 사설 버스 가짜 logind, 런타임 디렉터리 검사, 표시 중 창 재실행 복귀 EDT, 키링 기본 컬렉션 없음→파일, 세션 비동기 로드, 동기화 뒤 화면 갱신, 연결 감지, URL 디코드 오류, 음량 도구 없음·소리 실패 준비 상태), `:shared:ui:desktopTest` 356(짧은 울림 창 버튼, 오늘 SLEEP 안내, 데스크톱 설정), `:androidApp:testDebugUnitTest` 213, `pnpm -C web test:gen` 5, `checkDesktopBoundary`·APK 경계 통과 |
| 상주 메모리·CPU(리뷰 2-10) | Xvfb 1366×768, 패키지 실행 30초 뒤 60초 측정: `--background`(창·컴포지션 없음) RSS 131 MB, CPU 0.13%, 창 표시 RSS 409 MB, CPU 0.23%(소프트웨어 렌더). 숨기면 창 표시 상태를 들고 있지 않음. 런타임 디렉터리 `$XDG_RUNTIME_DIR/larmu` 700 |
| 1366×768 울림 스모크 | 심은 1회 알람이 정시 `TRIGGER`·`RING_STARTED`, 울림 창 440×736이 화면 안에 들어오고 버튼 셋이 보임(`docs/m10-shots/desktop-ring-window-1366x768-xvfb.png`), 오늘 화면에 "PC가 잠자거나 꺼지면 울리지 않아요", 소리 장치 없음 → `RING_SOUND_FAILED`, 준비 상태 알람 음량 확인 필요 |
| deb 재검사(리뷰 2-5·2-7) | debian:12·ubuntu:24.04에서 메뉴 디렉터리를 만들지 않고 `apt-get install` 성공(postinst에 `xdg-desktop-menu` 없음), `/usr/share/applications/app.larmu.desktop`(Icon·StartupWMClass `app.larmu`), hicolor PNG·SVG, `/usr/share/doc/larmu/copyright`(Files 32), `larmu-larmu.desktop` 없음, `--self-check` 통과, `apt-get remove` 뒤 메뉴 항목 사라짐. 이미지 정리 |

| 메인 창·작은 화면(WIP 62e490d 검증) | `fitWindow`·`mainMinimum` 단위 시험, Xvfb 912×512(1366×768·150% 상당): 메인 창 480×480·울림 창 440×480이 화면 안, 울림 화면 D의 끄기와 다시 알약이 보임(`docs/m10-shots/desktop-today-912x512-xvfb.png`, `desktop-ring-window-912x512-xvfb.png`). 고지의 jbr-api는 `2000-2024 JetBrains s.r.o.`(Apache-2.0, 원 저장소 LICENSE). 연결 감지는 첫 읽기도 백그라운드, 닫을 때 버스 연결 해제(시험) |
| 0.2.0 뒤 master 병합(2026-12-02) | `:shared:jvmTest` 43, `:shared:storage:jvmTest` 169(v13→v14 sound, v14→v15 `IN_PROCESS`), `:shared:client:jvmTest` 35, `:shared:engine:jvmTest` 130(sound의 엔진 시험을 옮겨 옴), `:shared:ui:desktopTest` 370, `:androidApp:testDebugUnitTest` 218(SoundSource 시험은 Android에 남김), `:desktopApp:test` 77, `:server:test` 250(마이그레이션 목록 1~9·11·12), `pnpm -C web test:contract` 59, `test:gen` 11, 경계(엔진·appcore·UI·데스크톱·APK) 통과, `packageDeb` 성공. 울림 스모크: 알람 소리 WAV(풍경) 재생 시도 → LXC는 장치 없어 `RING_SOUND_FAILED`(정상) |
| 0.2.2와 ja 뒤 master 병합(2026-12-03, a61383c) | 한 Gradle 호출로 `:shared:jvmTest` 52, `:shared:testAndroidHostTest` 46, `:shared:client:jvmTest` 35, `:shared:storage:jvmTest` 174, `:shared:engine:jvmTest` 144(옮긴 `RingReporterTest` 포함), `:server:test` 265, `:shared:ui:desktopTest` 412(건너뜀 47은 캡처 전용 Shots), `:androidApp:testDebugUnitTest` 266, `:desktopApp:test` 82(보인 울림만 보고, DI-05 꺼짐 표시, 앱 언어 태그), `assembleDebug`, 경계(엔진, appcore, UI, 데스크톱, APK) 전부 통과. 이어서 `pnpm -C web test:contract` 59, `test:gen` 25, `strings --check --release`(ja 1639/1639), `check-tokens` 통과. `packageDeb` 82 MB, 설치 크기 165 MB, `Recommends: fonts-noto-cjk`, 풀어서 `--self-check`(ledger v15, engine, timer, alarm sounds, runtime 17.0.19) 통과. 실기 PC 확인은 2절 29~32 |

LXC에서 확인하지 못한 것: 실제 소리 출력, 실제 logind 절전 신호, 실제 Secret Service, 트레이, Wayland, Google 로그인(W1/W2 설정 없음), 서버 왕복. 모두 2절 실기 항목.

## 2. 사용자 PC에서 확인할 것(실기 체크리스트)

환경: Ubuntu 24.04 GNOME(Wayland) 1대 필수, 가능하면 KDE 또는 X11 1대(W3). 각 줄에 날짜, 배포판/세션, 결과를 적는다.

| # | 확인 | 방법 | 결과 |
|---|---|---|---|
| 1 | 설치/제거 | `sudo apt install ./larmu_*.deb`, 메뉴에 Larmu, `sudo apt remove larmu` 뒤 `~/.local/share/larmu`는 남음 | |
| 2 | `--self-check` | `/opt/larmu/bin/larmu --self-check` 전부 ok | |
| 3 | 로그인(Google) | 브라우저가 열리고 돌아온 뒤 계정 이름 표시. W1/W2 설정 필요 | |
| 4 | 로그인(QR, Q3) | PC 로그인 창의 QR을 Android 앱 "PC에서 로그인"으로 스캔, 숫자 고르고 승인 → PC에 계정 이름 표시. 다른 네트워크 경고, 거절 시 새 QR, "내 계정이 아니에요"로 로그아웃. 서버에 L3·Q1 배포(W4) 필요 | |
| 5 | 알람 기기 등록 | 웹/Android 기기 목록에 PC가 "PC 앱"으로 보임, 알람 받기 켬 | |
| 6 | 정시 울림 | 2분 뒤 알람: 울림 창(가운데, 항상 위), 소리, critical 알림(해제/스누즈 버튼) | |
| 7 | 알림에서 해제/스누즈 | 알림 버튼으로 해제·스누즈, 다른 기기 기록 반영 | |
| 8 | 창 닫은 뒤 울림 | 창 닫기 → 알람 시각에 울림 | |
| 9 | 트레이 | KDE·Ubuntu GNOME: 트레이 아이콘, 열기/종료. 순정 GNOME: 첫 닫기 때 안내 알림 1회 | |
| 10 | 자동 시작 | 로그아웃/로그인 뒤 창 없이 실행됨(`~/.config/autostart/app.larmu.desktop`) | |
| 11 | 절전 복귀 5분 | 알람 5분 전 절전 → 정시+5분에 깨움: 한 번 늦게 울림 | |
| 12 | 절전 복귀 15분 이상 | 놓친 알람으로 기록, 울리지 않음 | |
| 13 | 시계/시간대 변경 | 시간대 변경 뒤 표시 갱신, 울림 시각(알람의 IANA 시간대 기준)은 그대로 | |
| 14 | 잠금 화면 | 잠근 상태 알림에 알람 이름 대신 "알람". autostart로 시작한 경우(자기 세션 없음)에도 잠금 해제 상태면 이름이 보임 | |
| 15 | 방해 금지 | 켠 상태에서 준비 상태에 "방해 금지" 제한, 소리와 창은 울림 | |
| 16 | 볼륨 0/음소거 | 준비 상태 "알람 음량" 꺼짐 표시 | |
| 17 | Wayland/X11 | 두 세션에서 울림 창 표시 위치, 포커스(Wayland에선 뒤에 뜰 수 있음: 소리와 알림이 1차) | |
| 18 | 다른 기기 해제 반영 | 휴대폰에서 그룹 해제 → PC 울림이 SSE로 멈춤(수 초 이내) | |
| 19 | 단일 인스턴스 | 실행 중 다시 실행하면 창만 앞으로 | |
| 20 | 키링 | GNOME Keyring 있을 때 Secret Service에 저장(`secret-tool search application app.larmu`), 없으면 `~/.config/larmu/credentials` 600 | |
| 21 | 오디오 대체 | PipeWire에서 javax.sound 실패 시 `pw-play`로 재생(로그 `RING_SOUND_FAILED` 없음) | |
| 22 | 작은 화면 | 1366×768·150% 배율에서 울림 창이 화면 안, 버튼이 스크롤 없이 보임 | |
| 23 | 창 묶음·아이콘 | 독·작업 표시줄에서 Larmu 창이 메뉴 항목(`app.larmu`) 아이콘 아래로 묶임, 알림 아이콘도 같음 | |
| 24 | 종료 확인 | 알람이 있을 때 트레이·설정의 "Larmu 종료" → "종료하면 알람이 울리지 않아요" 확인, 취소하면 계속 실행 | |
| 25 | 키링 잠김 시작 | 키링이 잠긴 채 자동 시작: 창이 바로 뜨고 로그인 정보는 잠금 해제 뒤 반영, 그동안 계정 알람 유지. 키링이 없으면 설정에 "키링 없음, 파일에 저장" | |
| 27 | 알람 소리 | 고른 소리(예: 검은지빠귀)가 PC에서 그 소리로 울림, 소리 고르기에서 미리듣기 5초 | |
| 28 | 그룹 보류 | 그룹 알람 끄기 → 5초 세는 동안 "나만 끄기", 누르면 그룹에 안 감(휴대폰 쪽 계속 울림) | |
| 29 | 울리는 중 보고(2026-12-03 병합) | PC에서 그룹 알람이 울리는 동안 다른 멤버가 그룹 스누즈 → PC도 스누즈됨(서버가 PC의 RINGING을 증거로 받음). 로그에 `RING_REPORT_END` | |
| 30 | 보류 생략(reach) | 다른 참여자가 없는 그룹 알람이 PC에서 울릴 때 끄기 → 5초 보류 없이 바로 꺼짐 | |
| 31 | 언어 전환 | 설정에서 언어를 바꾸면 열린 화면과 스크롤이 그대로, 일본어는 `fonts-noto-cjk`가 있으면 네모 없이 보임(없는 시스템에서는 네모) | |
| 32 | 시간대 즉시 반영 | 앱을 띄운 채 시간대 변경 → 1분 안 기다리지 않고 오늘 시각이 바뀜, 창을 앞으로 가져와도 다시 읽음 | |
| 26 | 상주 측정 | 실제 GPU 세션에서 `--background`와 창 표시 RSS·CPU(LXC 소프트웨어 렌더 값과 비교) | |
