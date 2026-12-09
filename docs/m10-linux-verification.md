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
| Linux 저장소(2026-12-09, 브랜치 `linux-repo`, 계획 6.1) | 아래 1.1 |

### 1.1 Linux 저장소(apt·rpm) LXC 결과(2026-12-09)

환경: 이 LXC(Debian 12), rpm 도구는 `sudo` 암호가 필요해 설치하지 못해 같은 Debian 12 패키지(rpm 4.18, createrepo-c 0.17.3)를 `~/.local/opt/larmu-rpm-tools`에 풀어 씀(시스템 변경 없음, 계획 W6). 서명 키는 실제 저장소 키(`0B68…E594`), 컨테이너는 Docker 호스트 네트워크로 127.0.0.1의 로컬 HTTP 서버를 읽음(운영 주소 `https://larmu.app/…`는 설치 뒤 시험 주소로 바꿔 씀).

| 항목 | 결과 |
|---|---|
| Gradle(larmu-heavy, `-PenableAndroid=false -PenableDesktop=true`) | `:desktopApp:test` 100 통과(새 `UpdateCheckTest` 7: 첫 실행에서 "한 번도 안 읽음"의 다음 시각이 `Long.MIN_VALUE` 오버플로로 영영 오지 않는 버그를 잡아 고침), `checkDesktopBoundary` 통과, `:shared:ui:desktopTest` 445 통과(건너뜀 47은 캡처 전용, 새 `aNewerDesktopVersionIsSaidOnTodayAndInSettings`) |
| `packageDeb` | `larmu_0.1.0-1_amd64.deb` 82 MB, 설치 크기 165 MB. 컨트롤에 postinst·postrm(우리 것, 755), 파일 `/usr/share/keyrings/larmu.gpg`(644 root) |
| `packageRpm` | `larmu-0.1.0-1.x86_64.rpm` 84 MB(zstd 19, 파일 다이제스트 SHA-256), 파일 259개(deb와 같은 트리 + `/etc/pki/rpm-gpg/RPM-GPG-KEY-larmu`). Requires: `xdg-utils`와 soname 20개(`libGL` `libX11` `libXext` `libXi` `libXrender` `libXtst` `libasound` `libc` `libfontconfig` `libfreetype` `libgcc_s` `libgif` `libharfbuzz` `libjpeg.so.62` `liblcms2` `libm` `libpng16` `libstdc++` `libz` `ld-linux`), 번들 런타임 라이브러리 26개는 요구·제공에서 빠짐. Recommends `(google-noto-sans-cjk-fonts or google-noto-sans-cjk-vf-fonts)`. `packageChecksums`의 SHA256SUMS에 rpm 포함. 0.1.1 시험판은 `-PlarmuDesktopVersion=0.1.1` |
| `deploy/linux-repo/test-publish.sh` | 6항목 통과: 첫 게시, 4번 게시 뒤 최근 3개(pool·Packages·packages·primary.xml), by-hash, MD5/SHA1 없음, `linux.json`, 공개 키만으로 InRelease·repomd.xml.asc·rpm 서명 검증(다른 키로는 실패), 같은 파일 재게시는 패키지 불변, 같은 버전 다른 내용 거부(폴더 그대로, `.new` 안 남음), 고정 지문이 아닌 서명 키 거부 |
| 설치 스크립트(가짜 루트) | postinst: 처음 등록 → 지운 뒤 `configure 0.1.0`(업그레이드)엔 다시 안 씀 → `remove`에 표시 삭제 → 새 설치에 다시 등록. `dash -n` 통과(deb, rpm `%post`·`%postun`) |
| debian:12(apt 2.6.2) | (a) 파일로 0.1.0-1 설치 → `larmu.sources`(deb822, `Signed-By: /usr/share/keyrings/larmu.gpg`, 644 root), 키링은 패키지 파일. (c) 다른 키로 서명한 InRelease → `apt update` 실패(NO_PUBKEY, "is not signed"), 0.1.1 안 보임. 같은 InRelease 아래 Packages를 바꾼 사본 → "Hash Sum mismatch"로 실패, 0.1.1 안 보임. (b) 서명된 저장소 → `apt update`에 W/E 없음, `apt upgrade`로 0.1.0-1 → 0.1.1-1, 소스 파일 그대로, `--self-check` 통과. 소스를 지운 뒤 0.1.1 재설치 → 다시 생기지 않음. `remove` → 소스·키링·표시 삭제, 그 뒤 `apt update` 깨끗. 다시 설치 → 등록, `purge` → 없음 |
| ubuntu:24.04(apt 2.8.4ubuntu0.1) | debian:12와 같은 항목 전부 통과(t64 의존성 대체 그대로) |
| fedora:41(rpm 4.20.1, dnf5 5.2.17) | (a) 파일로 0.1.0-1 설치 → `larmu.repo`(`gpgcheck=1`, `repo_gpgcheck=1`, `gpgkey=file:///etc/pki/rpm-gpg/RPM-GPG-KEY-larmu`, 644 root), 키 파일은 패키지 것, Recommends가 `google-noto-sans-cjk-fonts`·`-vf-fonts`로 풀림. (c) 다른 키로 서명한 repomd.xml → "repomd.xml GPG signature verification error", Fedora 기본 `skip_if_unavailable=1`이라 저장소를 빼고(명령은 0으로 끝남) 아무것도 올리지 않음, `skip_if_unavailable=0`이면 "Failed to download metadata"로 실패. 메타데이터는 맞고 0.1.1 rpm만 다른 키 서명 → 0.1.1이 제시된 뒤 "OpenPGP check for package … has failed"로 거래 실패, 0.1.0 유지. (b) 서명된 저장소 → `dnf upgrade`가 키 지문을 보이고 패키지의 키 파일에서 가져와 0.1.0-1 → 0.1.1-1, `--self-check` 통과. 저장소 파일을 지운 뒤 재설치 → 다시 안 생김. 삭제 → 저장소·키 파일·표시 삭제, 다시 설치 → 등록 |
| 검증 중 고친 시험 | 첫 실행의 실패 둘은 제품이 아니라 시험 쪽: apt는 가장 강한 해시(SHA512)의 by-hash로 받는데 변조 사본이 SHA256 사본만 바꿔 원본을 받음 → 모든 by-hash 사본을 바꾸도록. dnf5는 서명이 틀려도 makecache가 0으로 끝남(저장소를 건너뜀) → 판정을 "아무것도 올리지 않음 + 엄격 모드 실패"로 |
| Caddy | 로컬 caddy 2.10.0(compose와 같은 판)으로 `pnpm -C web build` 뒤 `e2e/caddy.spec.ts` 11 통과. 새 시험: 두 리스너에서 `/apt`·`/rpm`·`/updates` 파일 16종의 Content-Type·캐시(이름이 내용·버전인 것 1년 immutable, 입구는 no-cache)·nosniff·CSP 없음·본문 동일, 디렉터리·루트·없는 파일 11곳 404(앱 화면 아님), 범위 요청 206, 터널만 HSTS, `/apt-guide`는 여전히 앱 |
| Gemini 리뷰 반영(2026-12-09) | M1 Caddy: 1년 immutable은 실제 파일에만(`file` 매처, 디렉터리 제외), 없는 파일·디렉터리 404는 `no-cache` → `caddy.spec.ts` 11 통과(404 14곳에 캐시 검사 추가). M2 `LARMU_LINUX_REPO_DIR` 선택값(없으면 release의 빈 `deploy/linux-repo/empty`) → `compose.yaml`·`compose.oracle.yaml` 각각 변수 있음·없음 `config --quiet` 통과. L3 `publish.sh`: 지문 40자리 검사(빈 파일 둘이 같다고 보지 않음), SHA-256 헤더 다이제스트 빈 값·`(none)` 거부, `rpmkeys --checksig`는 `LC_ALL=C` → `test-publish.sh` 7항목 통과. `UpdateCheck` 취소 재전파 → `:desktopApp:test` 101 통과(`aCancelledReadEndsWithTheCancellation`) |
| 그 밖 | `strings --check --release`(ja 1621/1621), `check-tokens`, `docker compose … compose.yaml config --quiet`·`compose.oracle.yaml config --quiet`(.env.example) 통과. 컨테이너 이미지 3개는 끝나고 지움(원래 없던 것), 전역 prune 없음 |

LXC에서 확인하지 못한 것(저장소): 운영 주소와 Cloudflare를 거친 캐시는 2026-12-09 배포 뒤 1.2에서 확인. 남은 것: Ubuntu 22.04·openSUSE·RHEL 계열, GNOME 소프트웨어·KDE Discover(PackageKit)의 업데이트 표시와 키 승인, 무인 업그레이드, 실제 PC에서 "새 버전이 있어요". 2절 33~36.

### 1.2 Linux 저장소 운영 확인(2026-12-09, 첫 운영 배포 뒤, deploy/README 운영 기록 (15))

운영: oracle-test3 caddy만 release `20261209T041822Z`(Caddyfile·compose `72da5faf`)로 재생성, `~/letsalarm/linux-repo`. 패키지는 데스크톱 0.1.1(master `72da5faf`). 아래는 LXC에서 운영 주소로 본 것이고, 실제 PC 확인(2절 33~36)은 아직이다.

| 항목 | 결과 |
|---|---|
| 빌드(시스템 rpm 도구) | `:desktopApp:test` 101 통과, `checkDesktopBoundary` 통과, deb 0.1.1-1 82 MB(sha256 `f9b46830…`), rpm 0.1.1-1 84 MB(시스템 `/usr/bin/rpmbuild` 4.18, `-Prpmbuild` 없음), `SHA256SUMS` 일치, 풀어서 `--self-check` 통과(“Larmu 0.1.1”) |
| publish.sh | 지문 고정 검사 통과, rpmsign(시스템 rpm 4.18·createrepo_c 0.17.3), 공개 키만으로 InRelease·Release.gpg·repomd.xml.asc·rpm 서명 검증, Release·by-hash·Packages·repomd 해시 일치, `linux.json` 0.1.1 |
| 운영 헤더 | 입구(InRelease·Release·Release.gpg·Packages·repomd.xml(.asc)·키·larmu.repo·linux.json) 200 `no-cache`, pool·by-hash·packages·해시 repodata 200 1년 immutable, Content-Type 고정값, `nosniff`, CSP 없음, 디렉터리·없는 파일 404 `no-cache`(앱 화면 아님). `.deb`·`.rpm`은 엣지 캐시 안 됨(DYNAMIC) |
| Cloudflare | `.gz` 입구(`Packages.gz`)와 없는 `.gz`의 404는 엣지가 `max-age=14400`으로 바꿈(영역 Browser Cache TTL 4시간, 원본은 `no-cache`). apt는 `Acquire-By-Hash`로 by-hash를, dnf는 repomd.xml의 해시 이름을 받으므로 영향 없음 |
| debian:12(apt 2.6.2) | 운영 pool의 deb(sha256 일치)를 파일로 설치 → `larmu.sources` 자동 등록(`https://larmu.app/apt`, `Signed-By: /usr/share/keyrings/larmu.gpg`) → `apt-get update`가 운영 InRelease를 패키지 키로 검증, W:/E: 없음 → 후보 0.1.1-1(`https://larmu.app/apt stable/main`) → `apt-get download`가 같은 파일 → `--self-check` 통과 |
| fedora:41(rpm 4.20.1, dnf5 5.2.17) | 운영 packages의 서명된 rpm(sha256 일치)을 파일로 설치 → `larmu.repo` 자동 등록(`gpgcheck=1`, `repo_gpgcheck=1`, 패키지 키 파일) → `dnf makecache`(`skip_if_unavailable=0`): 처음엔 “Signing key not found” 뒤 패키지 키 파일에서 `0B68…E594`를 가져와 다시 읽어 성공(dnf5의 정상 흐름, 메타데이터 키는 rpmdb가 아니라 저장소 키링) → `--refresh makecache` 오류 없음, 저장소가 larmu-0.1.1-1 제시 → `dnf reinstall larmu`가 저장소 rpm의 서명을 gpgcheck로 통과(키 rpmdb 등록) → `--self-check` 통과. 처음 두 번의 실패는 임시 검증 스크립트 판정 오류(위 두 가지)였다 |
| 회귀 | 랜딩·정책·앱 주소·assetlinks·`/__/auth/handler`·`/api/health` 200, 본문·CSP 배포 전과 같음, Tailscale `:80`도 저장소 경로 응답(HSTS 없음) |

검증 스크립트는 `deploy/linux-repo/clients/*.sh`(로컬 서버용)와 달리 운영 주소에서 직접 받는 임시 스크립트로 돌렸다(저장소에 넣지 않음). 컨테이너 이미지는 끝나고 지웠다.

LXC에서 확인하지 못한 것: 실제 소리 출력, 실제 logind 절전 신호, 실제 Secret Service, 트레이, Wayland, Google 로그인(W1/W2 설정 없음), 서버 왕복. 모두 2절 실기 항목.

### 1.3 ubuntu-vm 0.1.1 실기 결함 수정 LXC 결과(2026-12-09, 브랜치 `desktop-fixes`, 계획 D23~D26)

발단은 사용자 실기(ubuntu-vm, Ubuntu 24.04 GNOME Wayland, 소프트웨어 렌더링, 0.1.1) 보고다: QR 로그인 창 CPU 약 18%와 메모리 573→588MiB 증가, 다시 실행 시 '주의 요청'만, 트레이 아이콘 잘림과 메뉴가 화면 가운데 근처, Google 설정 없는 빌드의 "Google로 로그인", "Dec 9일 Wed", `larmu.db` 664. 아래는 LXC(헤드리스, X 서버·GNOME 없음) 결과이고, 실기 재확인은 2절 9·19·37~40이다.

| 항목 | 결과 |
|---|---|
| QR 창 부하(`SignInLoadTest`, 가상 시계 1분, 420×680 헤드리스) | 수정 전(master 9aeac23a): 프레임 231, 재구성 231, 이 스레드 할당 2,417KiB. 수정 뒤(두 번 실행): 프레임 29·22, 재구성 0, 할당 187·180KiB(막대는 2초 단계라 실제 창은 분당 약 30프레임). 수정 전 빌드는 Google 버튼(유리 블러)과 하늘 두 번까지 그려 프레임당 할당이 약 10KiB, 수정 뒤(Google 설정 없는 빌드라 버튼 없음) 6~8KiB. 실제 CPU·RSS는 실기(2절 37) |
| 날짜 언어 원인 재현 | `java --limit-modules java.base,java.desktop`(패키지 런타임과 같은 상태)에서 `MMM d일 (E)`·ko → "Dec 9일 (Wed)", 전체 JDK는 "12월 9일 (수)". 수정 뒤 패키지 런타임 `release`의 모듈 19개에 `jdk.localedata`, `--self-check`에 `ok locale data` |
| 트레이 SNI(`StatusNotifierTest`, 사설 dbus-daemon + 가짜 감시자, busctl로 읽음) | 감시자에 `org.kde.StatusNotifierItem-<pid>-1` 등록, `GetAll` 16개 속성의 서명·값(`IconPixmap` `a(iiay)`, `ToolTip` `(sa(iiay)ss)`, `Menu` `o`, `ItemIsMenu` false), 속성 하나씩 `Get`(첫 실행에서 dbus-java 5.2.2 바운드 속성의 `Get`이 variant 없이 답해 busctl이 거부 → `Properties`를 직접 구현), `GetLayout` `u(ia{sv}av)`(루트 `children-display` submenu, 열기·종료, 밑줄은 `__`), `Activate` → 열기, 메뉴 `clicked` → 종료, 문구 바꿈 → `LayoutUpdated`와 revision 2, 감시자가 다시 뜨면 다시 등록, 감시자가 없으면 null(AWT 트레이로), 표식 픽스맵 렌더. GNOME 확장에서 보이는 모양과 메뉴 위치는 실기(2절 9) |
| 다시 실행 활성화 | X 서버가 없어 실제 활성화는 못 봄. 단위 시험: 시작 ID 전달(두 번째 실행 → 첫 프로세스), 0.1.1 형식 호환(앞 16바이트 trim이 `show`), 시작 ID 정리·`_TIME` 추출, startup-notification `remove` 메시지와 20바이트 분할. 런처 `larmu.cfg`에 `--add-opens java.desktop/sun.awt`와 `sun.awt.X11` 둘 다 |
| 원장 권한 | 664로 미리 만든 `larmu.db`와 `-journal`이 열고 난 뒤 600, 새 원장도 600(`DesktopBasicsTest`) |
| 시험 | 한 Gradle 호출로 `:desktopApp:test` 116(첫 실행 1건은 시험 쪽 busctl 인자 `-1` 문제, 고친 뒤 위 `Get` 건 → 수정 후 116 통과), `:desktopApp:checkDesktopBoundary` 통과, `:shared:ui:desktopTest` 445(건너뜀 47은 캡처 전용) 통과 |
| 패키지 | `packageDeb` `larmu_0.1.1-1_amd64.deb` 82.6MB(SHA-256 `a92150f4…1b9f52`)(설치 크기 168MB, 0.2.2 병합 때 82MB·165MB), 풀어서 `--self-check` 전부 ok(ledger v15, engine, timer, locale data, alarm sounds, runtime 17.0.19) |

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
| 9 | 트레이 | KDE·Ubuntu GNOME: 트레이 아이콘, 열기/종료. 순정 GNOME: 첫 닫기 때 안내 알림 1회. desktop-fixes 뒤(D25): 아이콘이 다른 앱 아이콘과 같은 크기로 잘리지 않음, 왼쪽 클릭은 열기, 오른쪽 클릭 메뉴가 아이콘 아래 패널에 뜸, 언어를 바꾸면 메뉴 문구도 바뀜, `~/.local/state/larmu/engine.log`에 `TRAY_SNI` | |
| 10 | 자동 시작 | 로그아웃/로그인 뒤 창 없이 실행됨(`~/.config/autostart/app.larmu.desktop`) | |
| 11 | 절전 복귀 5분 | 알람 5분 전 절전 → 정시+5분에 깨움: 한 번 늦게 울림 | |
| 12 | 절전 복귀 15분 이상 | 놓친 알람으로 기록, 울리지 않음 | |
| 13 | 시계/시간대 변경 | 시간대 변경 뒤 표시 갱신, 울림 시각(알람의 IANA 시간대 기준)은 그대로 | |
| 14 | 잠금 화면 | 잠근 상태 알림에 알람 이름 대신 "알람". autostart로 시작한 경우(자기 세션 없음)에도 잠금 해제 상태면 이름이 보임 | |
| 15 | 방해 금지 | 켠 상태에서 준비 상태에 "방해 금지" 제한, 소리와 창은 울림 | |
| 16 | 볼륨 0/음소거 | 준비 상태 "알람 음량" 꺼짐 표시 | |
| 17 | Wayland/X11 | 두 세션에서 울림 창 표시 위치, 포커스(Wayland에선 뒤에 뜰 수 있음: 소리와 알림이 1차) | |
| 18 | 다른 기기 해제 반영 | 휴대폰에서 그룹 해제 → PC 울림이 SSE로 멈춤(수 초 이내) | |
| 19 | 단일 인스턴스 | 실행 중 다시 실행하면 창만 앞으로. desktop-fixes 뒤(D24): 다른 앱 창을 앞에 두고 메뉴·독·바로가기로 다시 실행 → '주의 요청' 없이 Larmu 창이 앞으로 오고 입력 포커스, 실행 중 표시(회전)가 바로 끝남. 창을 트레이로 숨긴 뒤와 `--background` 시작 뒤에도 같음. 터미널에서 `larmu` 다시 실행, 트레이 열기도 앞으로 | |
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
| 33 | 저장소 첫 등록(운영 배포 뒤) | Ubuntu 24.04에서 새 deb를 파일로 설치 → `/etc/apt/sources.list.d/larmu.sources`, `sudo apt update`에 경고 없음. Fedora는 `larmu.repo`, `sudo dnf upgrade`에서 키 지문 `0B68 2A42 52B3 1A46 5651 E9BA DA49 ED1E 10B5 E594` 확인 | |
| 34 | 시스템 업데이트로 받기 | 다음 버전 게시 뒤 GNOME 소프트웨어(또는 Discover)·`apt upgrade`·`dnf upgrade`에 Larmu가 보이고 설치됨, 앱 다시 시작 뒤 설정의 버전 | |
| 35 | 새 버전이 있어요 | 게시 뒤 하루 안에(또는 앱 재시작) 오늘에 한 줄, 누르면 설정의 "시스템 업데이트로 설치하세요". 업데이트 뒤 사라짐 | |
| 36 | 지운 저장소 | 저장소 파일을 지우고 다음 deb/rpm을 손으로 설치 → 다시 생기지 않음, 패키지 제거 → 저장소 파일 없음 | |
| 37 | QR 로그인 창 부하(D23) | 로그인 창(QR)을 띄운 채 1분 이상 `top -p $(pgrep -f larmu)`: CPU가 첫 화면과 비슷(0.1.1은 약 18%), RSS가 계속 늘지 않음. 막대는 2초마다 한 칸 | |
| 38 | 날짜 언어(D26) | 한국어: 오늘의 날짜가 "12월 9일 (수)"처럼, 일본어 "12月9日(水)", 영어 "Wed, Dec 9". 섞이지 않음. `--self-check`에 `ok locale data` | |
| 39 | Google 버튼 | Google 설정 없이 만든 deb에서 QR 화면에 "Google로 로그인"이 없음(설정한 빌드에는 있음) | |
| 40 | 원장 권한 | 0.1.1에서 쓰던 `~/.local/share/larmu/larmu.db`가 업그레이드 뒤 첫 실행에서 600(`stat -c %a`), 새로 만든 것도 600 | |
| 26 | 상주 측정 | 실제 GPU 세션에서 `--background`와 창 표시 RSS·CPU(LXC 소프트웨어 렌더 값과 비교) | |
