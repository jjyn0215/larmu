# 0032. 리눅스·윈도우 데스크톱은 Electron + 웹 v4, PoC 먼저

- 상태: 채택
- 날짜: 2026-12-21(사용자 결정)
- 대체: [0025](0025-desktop-client.md)의 리눅스·윈도우 부분(Compose Desktop, `shared/ui`·`shared/engine` 공유, 넓은 배치 방향). macOS·화면 공유 철회는 [0031](0031-native-apps-with-per-platform-logic.md).

## 맥락

리눅스 0.1.x는 Compose Desktop/JVM으로 나갔다(약 615MB RSS 보고, deb 82MB·rpm 84MB). [0031](0031-native-apps-with-per-platform-logic.md)로 화면 공유를 그만두면서 데스크톱 스택을 다시 봤다.
후보(Compose 유지, 웹 v4 + Tauri 2, 웹 v4 + Electron, Flutter, GTK·WinUI) 비교는 [desktop-platform-review](../desktop-platform-review.md)에 있다.

## 결정

- 리눅스·윈도우 데스크톱은 **Electron + 웹 v4 React 화면**으로 간다. 울림 엔진은 Electron **메인 프로세스의 TypeScript**(로컬 SQLite 원장, 스케줄러 하나, 동기화·outbox)이고 소리는 OS 오디오 어댑터가 낸다.
  렌더러는 화면과 입력만 맡고, 로컬 번들만 로드하며 sandbox·context isolation·좁은 preload IPC를 쓴다. 자격 증명은 메인 프로세스와 OS 보안 저장소(Linux Secret Service, `basic_text` 폴백 피함; Windows DPAPI 또는 Credential Manager)에 둔다.
- 로그인은 외부 브라우저 PKCE loopback, QR 로그인은 기기 계약 `POST /pairings`. 웹의 쿠키 세션·`/pairings/web`은 웹 경로에만 둔다.
- **PoC를 먼저 하고, 착수는 새 Android 앱과 Go 서버 뒤**다. PoC 통과 기준([desktop-platform-review](../desktop-platform-review.md) 3절):
  같은 장비·빌드 유형에서 0.1.1과 비교해 트레이 무창 총 PSS 25% 감소(잠정 목표), 깨어 있는 정상 부하에서 계획 시각 → 오디오 시작 p95 2초 이내, 환경마다 30회 중 중복·누락 0회.
  환경은 Ubuntu GNOME Wayland(확장 있음·없음), Plasma Wayland, X11 하나, Windows 11, 그리고 Debian·Fedora 설치·서명·업데이트. 절전(10분 경계 전후), 창 해제·렌더러 종료, 로그인 직후 자동 시작(키링 잠김), 오프라인, 시계 이동, 멀티모니터·DPI·Snap, 음소거·알림 제한은 별도 시나리오.
  기능·이전 게이트에 못 미치면 Compose 0.1.x 운영판을 유지한 채 다음 투자 범위를 다시 정한다.
- 알람 로직(계획, 회차 ID, reducer, 대사)은 TS 순수 모듈로 따로 구현하고 `shared/fixtures` TS 러너로 판정한다. 출시 차단 조건은 [native-migration-plan](../native-migration-plan.md) 3.4절 그대로다.
- 리눅스를 먼저 검증·이전하고 Windows 11 x64는 같은 화면·엔진으로 뒤따른다.
- 배포: 리눅스는 같은 패키지 이름 `larmu`·런처 `app.larmu.desktop`·같은 apt·rpm 저장소와 GPG 키([0026](0026-linux-distribution.md) 유지)로 0.1.x 위에 업그레이드한다. Windows 첫 채널은 코드 서명한 사용자 단위 Squirrel.Windows와 HTTPS 피드.
- 0.1.x 사용자 데이터(`larmu.db`, 설치 ID, 세션, 자동 시작)는 첫 실행 때 읽기 전용으로 가져오고, 새·옛 앱이 같은 원장을 동시에 쓰지 않게 하며, 실패하면 원본을 보존한다.
- 제목 표시줄은 앱이 그리고 시스템 표시줄 옵션을 둔다(데스크톱 D12 유지). Wayland에서는 창 포커스가 보장되지 않으므로 소리와 알림을 1차 신호로 둔다.

## 결과

- 웹 v4 화면을 재사용하고(재사용 추정 75~90%), 상주 메모리·패키지 크기는 PoC 실측으로 판단한다. Chromium·Node 번들이라 패키지는 커질 가능성이 높다.
- Compose Desktop 넓은 배치 계획(desktop-layout-plan W0~W8)은 대체됐다. `desktopApp`과 `shared/ui`·`appcore`·`engine`·`client`·`storage`는 0.1.x 사용자 이전이 끝나면 지운다([native-migration-plan](../native-migration-plan.md) 6절).
- 데스크톱 패키지 버전은 Android와 따로 세고 한 번 낸 버전은 다시 쓰지 않는다(0025에서 이어짐).

## 출처

- 사용자 결정 2026-12-21(Electron + 웹 v4, PoC 먼저, PoC 기준은 desktop-platform-review, 착수는 Android·Go 뒤)
- [desktop-platform-review](../desktop-platform-review.md)(커밋 `c25c6b98`), [0025](0025-desktop-client.md), [0026](0026-linux-distribution.md)
