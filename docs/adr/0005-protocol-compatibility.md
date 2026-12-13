# 0005. 프로토콜과 API 호환

- 상태: 채택
- 날짜: 2026-10-15(M1 리뷰), 2026-10-23(P9 리뷰)

## 맥락

옛 앱이 오래 남는다(PRD 10절 90일 호환). 서버 메시지(FCM data, sync, SSE, snapshot)와 REST 응답을 옛 클라이언트가 읽을 수 있어야 하고,
서버는 클라이언트가 보낸 필드를 그대로 믿으면 안 된다.

## 결정

- 클라이언트는 서버 메시지를 `ProtocolJson.tolerant`(모르는 키 무시)로, 서버는 요청을 `ProtocolJson.strict`(모르는 키 거부)로 읽는다.
- 같은 `schemaVersion` 안에서는 기본값이 있거나 nullable인 선택 필드 추가만 한다. 필드 삭제, 이름·타입·의미 변경, enum 값·메시지 타입 추가는 `schemaVersion`을 올린다.
  옛 앱은 더 높은 버전을 `UNSUPPORTED`로 ACK하고 기존 예약을 지킨 채 REST로 복구한다. 서버는 옛 설치에 90일 동안 이전 스키마를 보낸다.
- 새 요청 필드는 서버를 먼저 배포한 뒤 클라이언트가 보낸다.
- REST 응답에는 `schemaVersion`이 없다. 객체 필드 추가는 호환되지만 **응답 enum 값 추가는 호환되지 않는다**(Kotlin과 웹 zod 모두 응답 전체를 못 읽는다).
  새 enum 값은 그 값을 아는 클라이언트가 배포된 뒤에만 보내거나 새 필드로 낸다.
- API DTO는 shared `protocol/Api.kt`에 선택 필드로만 더한다.

## 결과

- 배포 순서는 늘 서버 먼저다([0009](0009-deployment-principles.md)).
- 모르는 enum 값을 `UNKNOWN`으로 받는 방식(Kotlin `coerceInputValues`, zod `.catch`)은 아직 정하지 않았다(docs/m4-m5-plan.md O7).

## 출처

- [worklog](../worklog.md) 「M1 shared 도메인 + 공통 fixture」의 “프로토콜 호환 규칙”과 “REST 응답 enum 확장”
- docs/m1-verification.md, docs/m4-m5-plan.md O7
