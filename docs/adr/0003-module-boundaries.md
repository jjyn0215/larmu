# 0003. 모듈 경계

- 상태: 채택, 일부 대체됨(→ [0031](0031-native-apps-with-per-platform-logic.md): `shared` 복제 금지·공유 모듈·서버의 shared 의존 줄)
- 날짜: 2026-10-15(M1), 2026-10-23(P9·P10), 2026-12-01(M10)

## 맥락

같은 판정을 플랫폼마다 복제하면 어긋나고, 서버나 APK에 쓰지 않는 SDK가 섞이면 크기와 경계가 무너진다.

## 결정

- `shared`(domain·protocol): UI·OS 비의존 시간, 회차, reducer, epoch, 프로토콜. 플랫폼에 복제하지 않는다.
- `shared/fixtures`: 모든 플랫폼 공통 시험 입력 원본. `shared/conformance`: 테스트 전용 판정 러너(`:shared` commonTest와 `:server` test만 의존).
- `shared/storage`: 클라이언트 전용 SQLDelight 원장. `shared/client`: Android·Desktop API 클라이언트(`:shared`와 ktor-client만, 원장은 `OutboxStore` 포트 뒤로).
- `shared/engine`: 울림 엔진, 서버 계약, 계정 핵심, 메시지 처리와 동기화(`:shared`·`:shared:storage`·`:shared:client`만, UI·서버·Android SDK 없음).
- `shared/appcore`: 엔진 상태를 공통 화면 모델로 바꾸는 층과 서버·엔진 기반 포트(`:shared:engine`·`:shared:ui`만).
- `shared/ui`: 공통 Compose 화면·상태·토큰·문자열. 플랫폼 기능은 포트 뒤로, `android.*`·`androidx.activity`는 androidMain에서만.
- `androidApp`·`desktopApp`: OS 구현(예약, 울림, 환경, 인증 저장)만. Boot Receiver는 예약만 한다.
- `server`: shared 도메인만 쓰고 로컬 DB·UI·기기 SDK를 싣지 않는다. 웹은 서버 투영만 쓴다.
- HTTP 응답 판정은 shared `protocol/ApiStatus` 하나다(storage `OutboxRouting`, `shared/client`, 웹 `web/src/api`가 같은 규칙, 웹은 서버 테스트가 쓴 골든과 대조).
- 예약 성공을 실제 울림으로 보고하지 않는다.

## 결과

- 경계는 빌드가 검사한다: 서버 `BoundaryTest`, APK dex 검사(`checkReleaseApkBoundary`), `checkUiBoundary`, `checkEngineBoundary`, `checkAppcoreBoundary`, `checkDesktopBoundary`.
- Android와 데스크톱은 엔진, 계정, 동기화, 화면 모델을 같은 코드로 쓴다. 새 모듈이나 의존을 더하려면 이 ADR을 대체하는 ADR과 AGENTS.md를 함께 고친다.

## 출처

- AGENTS.md 모듈 목록, [worklog](../worklog.md) 「M1 shared 도메인 + 공통 fixture」, 「결정/한계」의 P9(API 클라이언트)·P10(공유 UI 모듈), 「M10 Linux 데스크톱」
- 커밋 `db137b57`(m10-desktop 병합)
