이 디렉터리가 알람 로직을 구현하는 모든 곳(서버, 새 Android, Swift, 데스크톱 TS, 옛 앱)의 공통 입력 원본이다.
각 연산의 입력·출력·의미·경계 규칙과 값의 표기, 러너 매니페스트 형식은 [SPEC.md](SPEC.md)에 있다. 구현은 SPEC.md와 fixture로 만들고 판정한다.

- 스위트는 최상위 `*.json`이고, `data/`에는 스위트가 경로로 가리키는 표(`data/zone-coordinates.json`)를 둔다.
- 64비트 정수(revision, epoch, version)는 10진 문자열, 32비트 개수·분·바이트는 JSON 숫자다(SPEC.md 2.2).
- 러너는 자기 폴더에 `fixture-manifest.json`을 두고 적용·제외할 스위트를 선언한다(SPEC.md 7). 지금은 Kotlin 러너 `shared/conformance/fixture-manifest.json`, 새 Android `android/core/logic/fixture-manifest.json`, Go 서버 `server-go/internal/domain/fixture-manifest.json`이다(SPEC.md 7.3).
- `python3 -I shared/fixtures/tools/lint.py`가 표기 규칙, 스위트별 섹션 목록(모르는·빠진·빈 섹션, 빈 `steps`·`cases` 같은 항목 목록), `data/` 참조, 추적되는 모든 매니페스트를 검사한다(CI 웹·계약 검사).
  러너는 섹션마다 실제로 판정한 항목 수를 fixture와 대조한다(SPEC.md 7.1).

Kotlin 러너: Gradle `generateFixtures`가 JSON과 `data/`, 매니페스트의 원문 UTF-8 바이트를 hex 청크로 commonTest에 생성하고(문자열 보간 없음),
서버는 `:server:test`에서 이 디렉터리를 직접 읽는다. 판정 코드는 테스트 전용 모듈 `shared/conformance`의
`app.larmu.shared.conformance.Conformance` 1벌이며 fixture 파일, 매니페스트, 러너 목록이 다르면 테스트가 실패한다.

| 파일 | 내용 (PRD) | 기대값 출처 |
|---|---|---|
| wallTimeToUtc.json | 고정 IANA 벽시계→UTC, 30/45분 오프셋·DST gap/overlap (6.3.8) | M0 손계산, reference.py가 재검사 |
| recovery.json | SCHEDULE/LATE_RING/MISSED/EXPIRED/ALREADY_HANDLED, 0·10·60분 경계 (3.1, 6.3.9) | M0 손계산 |
| stringEscaping.json | `$`·삼중 따옴표·역슬래시·한글/개행 원문 보존 | 고정 문자열 |
| sha1.json | FIPS 180 SHA-1 벡터·패딩 경계·멀티바이트 | `tools/reference.py`(hashlib) |
| merge.json | 409 3-way 비교: 한쪽만 바뀐 필드는 그쪽, 양쪽이 다르게 바꾸면 충돌(기본 최신), 요일+종료일은 한 필드, 무효 조합은 최신 그대로, 유효성 목록(오프셋·모르는 시간대, 초 있는 시각) (P8 DefinitionMerge) | 손계산 |
| occurrenceId.json | UUIDv5 namespace·정규화 이름/바이트·RFC 예시·effect ID·거부 입력 (6.3.1) | reference.py(uuid) |
| plan.json | Seoul/LA/London/Kolkata/Kathmandu, DST 시작/종료, 자정·요일·윤일, 일회성/종료일/비활성, 당일 수정, 버전 경계(수락·삭제 순간과 같은 회차 포함), 삭제 tombstone, Apia 하루 건너뜀, LA/Kolkata/Seoul 표시, 질의 한도(창 0~366일·`next` 0~100 경계, 거부할 질의 `invalid`, 거부할 규칙 `invalidRules`(일회성 + 끝 날짜, 끝 날짜 < 시작 날짜)) (6.3, FR-017) | reference.py(zoneinfo, 별도 계획 구현) |
| reconcile.json | 대체/삭제 취소·시작 회차 버전 고정·같은 instant 중복 방지·지연 울림/누락/만료·스누즈/울림 복구 (6.3.6/6.3.9, FR-014), 규칙 없는 Direct Boot 사본 `pinned` (6.3.7, M2), 같은 부팅 monotonic 스누즈 (6.3.9, M2 리뷰), 서버에 생기기 전 회차 `ringableFrom` (S1-d9) | 손계산 |
| draft.json | 대기 초안 전이: 시작 시 base 복사·재편집/재시도/재전송에 base 고정·신규 초안 rev 0 생성·3-way 해결 뒤에만 최신 base, 응답(상태·코드) → 확정/충돌/재시도/거절 (P8, design/final 대기 초안) | 손계산 |
| memberReducer.json | terminal 우선·역순/중복·journal/ack·effect 분리·동의 guard·철회(철회로 거부된 effect도 횟수 집계, 적용 뒤 재전달 `revokedRedelivery`)·확정 스누즈 동점·스누즈 상한·만료·epoch 격리·eventId 기억 64개 (6.4, 7.1), **이 기기만 해제**(로컬 끝 상태 — 뒤에 온 본인 기기 SELF·그룹 스누즈로 다시 울리지 않음, 보내지 않음, 울림·스누즈 중에만, A5), 서버 투영 `serverView`(확정 본인 상태 + 적용된 그룹 effect → 상태·dismissSource, 그룹 현황·기록, FR-012·FR-013) | 손계산, `serverView`와 serverState만으로 된 시나리오는 reference.py가 재검사 |
| consent.json | 동의/범위 정책·pending revoke(미전송 철회는 자기 응답 `revokeSettled`·종결 `revokeDropped`로만 풀리고 서버 값은 풀지 못함, 응답 순서·역전·중복)·서버 fan-out(대상 선정·RINGING 30초·원격2/총3·60초)·공개 독립 (3.1, 6.4), 그룹 현황 보기(비공개 행 제외·hiddenCount·publicUpdatedAt, D4·G5) | 손계산 |
| consentMatrix.json | DISMISS/SNOOZE × actor 동의/범위 × 요청 범위 × 수신자 해제/스누즈 동의 × share 96조합 (9.1) | reference.py(독립 공식) |
| snoozeGate.json | MemberActionGate 행렬·cooldown·본인 행동 서버 수락(409/422/30일/시계) (7.1, FR-011) | 손계산 |
| reconsent.json | 오프라인 재동의 CAS: 철회 응답 revision = R0 + 실제로 꺼진 종류 수일 때만 새 base, 아니면 거절·서버 값 채택(OFF·SELF·서버 epoch, 출처 SNAPSHOT), 서버 ConsentPolicy 모사(m4-api-gap 2.3-2, D6), 기기 쪽 임시 동의 전이(LocalConsent 철회·임시 켜기·철회 응답 뒤에만 CAS·수락·거절 채택·409 채택, 다른 participation의 응답은 오류) | 손계산 |
| revision.json | revision/epoch guard·삭제 high-watermark·CAS 편집(제목 1~80 code point 경계: 이모지·결합 문자)·멱등 receipt·버전 보존 (6.4) | 손계산 |
| succession.json | 소유권 자동 승계: Admin → Member, 가입 순, 삭제 진행 중·30일 이상 미접속 제외(경계 포함), 없으면 보관 (D1) | 손계산 |
| sound.json | 알람음 id: 묶음 목록과 순서, 기본음과 대체음(`constants`), 쓰기 허용(known)과 보존(형식), 플랫폼별 재생 해석, 데스크톱 자원 경로 (sound-plan) | 손계산 |
| protocol.json | 봉투/본문 wire 바이트·FCM data·3,500B 경계·hint 강등·decimal-string·수신 검증(멤버십 없는 그룹 메시지 `leftGroup`)·우선순위·targetUserIds 거부·미지 필드 전방 호환 (7.3, FR-028) | reference.py(명시 필드 순서로 직렬화) |
| sunTimes.json | 편집 다이얼의 해·달 위치: 서울·뉴욕 DST 시작/종료·레이캬비크(자정 넘어 일몰)·트롬쇠 백야/극야/춘분·롱이어비엔·오클랜드(UTC+13) 일출·일몰 현지 시각(±2분), 시간대 대표 위치 표 `data/zone-coordinates.json`과 그 ISO 6709 읽기 (2026-12-02 다이얼 결정) | sunrise-sunset.org API(초→분 반올림), timeanddate.com과 1분 이내 교차 확인. 대표 위치 표는 tzdb zone.tab에서 `tools/zone-coordinates/generate.py`로 생성, places 위도·경도는 손계산 |

`python3 -I shared/fixtures/tools/reference.py`는 생성 대상 파일을 다시 쓰고 wallTimeToUtc, memberReducer의 `serverView`와 serverState만으로 된 시나리오를 검사한다. 결과 diff가 없어야 한다.
`python3 -I shared/fixtures/tools/lint.py`는 파일을 고치지 않고 검사만 한다. fixture를 바꾸는 절차는 SPEC.md 9절.
Android unit test는 호스트 JVM tzdb로 실행되므로 단말 tzdb 동일성은 별도 계측 시험(M2)이 필요하다. 웹에는 계획 로직을 복제하지 않는다(웹은 merge만 읽는다, SPEC.md 7.3).
