# M1 계획 — shared 도메인 + 공통 fixture

기준: PRD-SRS 개정5 §3.1, §6.3, §6.4, §7.1~7.3, §9, §10(M1). M0 `RingingContract`/`RecoveryPolicy`(10분 지연 울림·60분 만료)를 유지·통합한다.
완료 조건: 정의/IANA/DST/회차 ID·멤버 reducer·effect/동의/epoch·멱등·프로토콜·SQLDelight 원장, JVM/Android/server에서 같은 fixture 결과, 서버 권위 경계.

## 모듈/파일

| 위치 | 파일 | 내용 |
|---|---|---|
| shared `domain` | `Uuids.kt`, `Sha1.kt`, `OccurrenceId.kt` | UUID 정규화, 순수 Kotlin SHA-1(외부 의존 없음), UUIDv5 회차 ID·고정 namespace |
| | `Schedule.kt` | `WeekdaySet`(비트셋), `ScheduleRule`, `ScheduleVersion`, `AlarmDefinition`, `AlarmScope`, tombstone |
| | `Occurrence.kt` | `WallTime`(gap→뒤로, overlap→먼저), `OccurrencePlanner`(버전 타임라인·창·다음 N회·중복 instant 제거) |
| | `Recovery.kt` | M0 계약 유지 + `Reconciler`(원장 desired/applied·대체/삭제 tombstone·지연 울림/누락/만료) |
| | `Revision.kt` | revision/eventId 멱등 guard, 삭제 high-watermark, epoch 비교 |
| | `Member.kt` | 회차×멤버 reducer(ownState·pending journal·effect 원장·기기 울림 주기), effective 상태 6종 |
| | `Consent.kt` | Participation·행동별 scope/allow/consentEpoch, 철회/재동의, 서버 fan-out 대상 선정, 단말 effect guard, 공개(share) 필터 |
| | `SnoozeGate.kt` | MemberActionGate: 총3/원격2·본인1회 보호·60초 cooldown·RINGING 30초 증거·baseRevision 409 |
| shared `protocol` | `Envelope.kt`, `Payloads.kt`, `PayloadBudget.kt` | PRD 7.3 봉투/타입별 본문(kotlinx.serialization, decimal-string), FCM data 3,500B 판정·SYNC_FETCH_HINT 강등, 수신 검증 |
| `shared/conformance`(테스트 전용 모듈) | `Conformance.kt` | fixture JSON→판정 러너. `:shared` commonTest·`:server` test만 의존(리뷰 반영으로 commonMain에서 분리) |
| shared:storage | `Ledger.sq` 등, `1.sqm`, `Ledger.kt` | 정의·스케줄 버전·회차 desired/applied·멤버 상태·행동 journal·outbox·effect 적용·동의·cursor, v1→v2 migration |
| server test | `SharedConformanceTest.kt` | `shared/fixtures` 원본을 서버 classpath에서 실행, BoundaryTest 유지 |

## fixture (shared/fixtures, 기대값은 Python zoneinfo/uuid·손계산으로 독립 산출)

`sha1.json`(FIPS 벡터) · `occurrenceId.json`(RFC 예시·namespace·정규화) · `plan.json`(Seoul/LA/London/Kolkata/Kathmandu, DST 시작/종료, 자정·요일·윤일, 일회성·종료일·비활성, 당일 수정·버전 경계, 삭제 tombstone, Apia 하루 건너뜀) ·
`reconcile.json`(대체/삭제 취소·시작 회차 버전 고정·지연/누락/만료·중복 울림 방지) · `memberReducer.json`(terminal 우선·역순/중복·pending journal·effect 분리) ·
`consent.json`(정책·pending revoke·fan-out·share 독립) · `consentMatrix.json`(DISMISS/SNOOZE × actor 동의/범위 × 요청 범위 × 수신 허용 × share 96조합) · `snoozeGate.json`(원격2/총3·cooldown·RINGING만·409) · `revision.json`(revision/eventId/epoch/삭제 high-watermark) ·
`protocol.json`(봉투 직렬화·decimal-string·3,500B 경계·hint 강등·수신 검증) + 기존 `wallTimeToUtc.json`/`recovery.json`/`stringEscaping.json`.

## PRD 매핑

| PRD | 구현 |
|---|---|
| §6.3.1, FR-017, §9.1 시간 | `OccurrenceId`(UUIDv5), `OccurrencePlanner`, plan/occurrenceId fixture |
| §6.3.8 DST, NFR-013 | `WallTime`, plan fixture(gap/overlap/30·45분) |
| §6.3 끝 단락(effectiveAt·당일 수정·tombstone·전역 플래그 금지) | `ScheduleVersion` 타임라인, `Reconciler` |
| §6.3.9, §3.1 종료 기준 | `RecoveryPolicy`(M0) + `Reconciler` |
| §6.4 순서·중복·행동 reducer·effect 분리, NFR-004 | `Revision.kt`, `Member.kt` |
| §3.1 행동별 범위/수신 동의/철회/공개, FR-010/012/025 | `Consent.kt` |
| §3.1 개인별 설정, FR-011, §7.1 MemberActionGate | `SnoozeGate.kt` |
| §7.3, FR-028, §6.4 payload | `protocol` |
| §6.2 로컬 원장, §7.1 로컬 전용 원장, NFR-012 migration | shared:storage |
| §9.1 KMP 동일성, NFR-012 | `conformance` + jvmTest/testDebugUnitTest/server:test |

결과: [m1-verification.md](m1-verification.md).

## 범위 밖(후속)

M2: 실제 AlarmManager/FGS/DE 어댑터와 원장 연결. M3: 서버 Exposed 테이블·API·워커가 `SnoozeGate`/`Consent` 판정을 트랜잭션으로 감싸는 부분, OpenAPI. 웹은 계산하지 않는다.
