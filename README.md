# Larmu

여러 사람과 한 사람의 여러 기기가 같은 시각을 함께 쓰는 알람 앱이다. 알람은 각 기기에서 로컬로 예약되어 서버나 인터넷이 없어도 울리고,
그 위에 동의 기반의 그룹 일정, 기기 사이 해제·스누즈 동기화, 응답 현황을 얹는다.
“함께 시간을 맞추되, 깨는 방식은 각자가 정한다.” 이름은 영문 `Larmu`만 쓴다. 패키지 `app.larmu`, 웹 [larmu.app](https://larmu.app).

기준 문서는 [PRD-SRS](docs/PRD-SRS.md)(개정 16)이고, PRD와 다르게 정한 것은 [ADR](docs/adr/README.md)에 있다.

## 플랫폼

| 플랫폼 | 상태 | 울림 |
|---|---|---|
| Android 10(API 29) 이상 | 릴리스 APK 직접 전달(0.2.3), Play 제출 준비 중 | 로컬 정확 알람(정시 목표) |
| 웹(PC 브라우저) | 운영 중, 일정·그룹·기기·계정 관리 | 탭이 열려 있을 때만 보조로(정시 보장 없음) |
| Linux 데스크톱(x86_64) | apt·rpm 저장소(0.1.1) | 앱이 실행 중이고 PC가 깨어 있을 때만 최선 노력으로 |
| iOS | 계획(M9, SwiftUI + KMP 공통 로직) | 미정 |

서버는 단일 Ktor JVM과 PostgreSQL이고 공용 VM 한 대에서 Docker Compose로 돈다. 로그인은 Google, 푸시는 FCM이다.

## 저장소 구조

| 경로 | 내용 |
|---|---|
| `shared/` | UI·OS 비의존 도메인: 시간·회차·reducer·epoch·프로토콜(KMP) |
| `shared/fixtures/` | 모든 플랫폼 공통 시험 입력 원본(JSON) |
| `shared/conformance/` | 테스트 전용 fixture 판정 러너 |
| `shared/storage/` | SQLDelight 로컬 원장(클라이언트 전용) |
| `shared/client/` | Android·Desktop API 클라이언트(ktor-client) |
| `shared/engine/` | 울림 엔진, 서버 계약, 계정 핵심, 메시지 처리와 동기화 |
| `shared/appcore/` | 엔진 상태 → 공통 화면 모델, 서버·엔진 기반 포트 |
| `shared/ui/` | 공통 Compose 화면·상태·토큰·문자열(Android·Desktop) |
| `androidApp/` | Android 앱: 예약·Direct Boot·울림 FGS 어댑터, 권한·알림·위젯 |
| `desktopApp/` | Linux Compose Desktop 앱, deb·rpm 패키징 |
| `server/` | Ktor 서버: `/api/v1`, 인가, Exposed/Flyway, 전달 워커 |
| `web/` | React·TypeScript·Vite 웹 앱과 공개 사이트(랜딩, 약관, 지원) |
| `ui-contract/` | 디자인 토큰·문구·언어 목록·알람음의 단일 출처 |
| `deploy/` | Compose, Caddy, Dockerfile, 백업, Linux 저장소 스크립트, 운영 기록 |
| `design/` | 시안(앱 최종 시안 `design/final`, 웹 v4 B2 `design/web-v4`) |
| `docs/` | PRD, 계획서, 검증 기록, ADR, 작업 기록, 법률 문서, Play 자료 |
| `tools/` | push·CI 도구(`push-branch.sh`, `ci-status.sh`), 소리 가공 |

모듈 사이 의존 규칙은 [AGENTS.md](AGENTS.md)와 [ADR 0003](docs/adr/0003-module-boundaries.md)에 있다.

## 빌드와 검증

필요한 것: JDK 17, Android SDK(플랫폼과 build-tools 버전은 [androidApp/build.gradle.kts](androidApp/build.gradle.kts)의 `compileSdk`와 CI의 [.github/actions/gradle/action.yml](.github/actions/gradle/action.yml) `sdkmanager` 줄을 따른다),
Node(CI 버전은 [.github/actions/web/action.yml](.github/actions/web/action.yml))와 [web/package.json](web/package.json)의 `packageManager`에 적힌 pnpm, Docker.
Android SDK는 `ANDROID_HOME` 또는 `local.properties`의 `sdk.dir`로 알려 준다. 빌드와 테스트는 메모리 때문에 하나씩 순차로 돌린다.

```bash
./gradlew :shared:jvmTest :shared:storage:jvmTest :server:test   # 공통 도메인·원장·서버
./gradlew :androidApp:assembleDebug -PlarmuFirebase=false        # google-services.json 없이 APK
pnpm -C web install --frozen-lockfile && pnpm -C web test && pnpm -C web build
```

검증 명령 전체, 플래그(서버만, 데스크톱, iOS), CI 흐름(`tools/push-branch.sh` → `tools/ci-status.sh`)은 [AGENTS.md](AGENTS.md)가 원본이다.
`web/`과 `desktopApp/` 안에만 해당하는 규칙은 [web/AGENTS.md](web/AGENTS.md), [desktopApp/AGENTS.md](desktopApp/AGENTS.md).
모든 브랜치 push마다 GitHub Actions(`.github/workflows/ci.yaml`)가 같은 검증을 돌린다.

## 문서 지도

| 문서 | 내용 |
|---|---|
| [docs/PRD-SRS.md](docs/PRD-SRS.md) | 요구사항·정책·아키텍처의 기준(변경 이력 포함) |
| [docs/adr/](docs/adr/README.md) | 지금 유효한 결정, 특히 PRD와 다르게 정한 것 |
| [docs/worklog.md](docs/worklog.md) | 작업 기록(시간순, 2026-12-14까지의 README 본문) |
| [TASKS.md](TASKS.md) | 결정 대기, 진행 중, 사용자 할 일 |
| [CHANGELOG.md](CHANGELOG.md) | 릴리스별 변경 |
| [AGENTS.md](AGENTS.md) | 저장소 규칙과 검증 명령(에이전트·사람 공용) |
| [deploy/README.md](deploy/README.md) | 배포·백업·롤백 절차와 운영 기록 |
| [docs/deploy-plan.md](docs/deploy-plan.md) | 운영 배포 계획 |
| [docs/m4-m5-plan.md](docs/m4-m5-plan.md) | Android 앱·웹 구현 계획(M4·M5) |
| [docs/m10-linux-plan.md](docs/m10-linux-plan.md) | Linux 데스크톱 계획(M10), 실기 결과는 [m10-linux-verification](docs/m10-linux-verification.md) |
| [docs/web-v4-plan.md](docs/web-v4-plan.md) | 웹 v4(B2) 재디자인 계획 |
| [docs/web-ringing-plan.md](docs/web-ringing-plan.md) | 웹 보조 울림 설계 |
| [docs/i18n-plan.md](docs/i18n-plan.md) | 다국어 계획 |
| [docs/sound-plan.md](docs/sound-plan.md) | 알람음 계획 |
| [docs/legal/README.md](docs/legal/README.md) | 약관·개인정보처리방침 원본과 결정 |
| [docs/play/](docs/play/release-checklist.md) | Play 제출 자료와 릴리스 체크리스트 |
| [ui-contract/README.md](ui-contract/README.md) | 토큰·문구 계약, 문구 추가 절차 |
| [design/final/README.md](design/final/README.md) | 앱 최종 시안(토큰, 모션, 접근성) |
| `docs/m*-verification.md`, `docs/s1-verification.md` | 마일스톤별 검증 기록 |

## 라이선스

라이선스를 정하지 않았다. 저장소는 공개([github.com/jjyn0215/larmu](https://github.com/jjyn0215/larmu))지만 `LICENSE` 파일이 없으므로
코드의 사용·수정·배포 권리를 주지 않는다. 앱에 넣은 서드파티 구성요소의 고지는 각 산출물에 있다
(웹 `third-party-notices.txt`, Android 설정 > 정보 > 오픈소스 라이선스, deb `/usr/share/doc/larmu/copyright`, 알람음 `design/sound/LICENSES.md`).
