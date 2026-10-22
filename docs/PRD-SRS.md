# Larmu — PRD + SRS

작성일: 2026-10-07 · 개정일: 2026-10-22 · 버전: 7.0 · 상태: 글로벌 출시·연령·전파 정책·1인 개발 계획 확정 / 구현·출시 검증 대기

변경 이력 — **개정 7, 2026-10-22: 웹 보조 울림(사용자 결정 W-D1~W-D10).** 웹을 ‘관리 전용, 울리지 않음’에서 ‘탭이 열려 있을 때만(백그라운드 탭 포함) 울리는 보조 알람’으로 바꿨다. 브라우저 알림·소리·웹 울림 화면, 해제·스누즈 기본 범위 ‘이 브라우저만’과 보조 ‘내 기기 모두’(SELF, 온라인 전용), 그룹 전체는 웹에서 불허(P2 유지), 휴대폰과 동시 울림, 휴대폰 SELF 행동·유효한 그룹 명령이면 탭도 멈춤, 이 브라우저 설정은 브라우저 로컬·기본 꺼짐·알람별 끄기, 5대 제한·적용 상태 제외, 모바일 브라우저는 울림 설정 숨김. 서버가 다가올 회차 목록(`GET /ring-plan`, S1-c)을 주고 웹 푸시·서버 정시 푸시는 없으며 정시 SLI에서 뺀다. FR-030 신설(P0 보조, 정시성은 출시 게이트 아님), FR-029 재작성, M5 2~3주 → 4~5주(버퍼에서 약 3주), S1-c는 S1-b와 같은 창. 1·2·3.1·3.2·4·5.1·6.1·6.2·6.5·7.1·7.2·8·9·10·11·12절 갱신. 근거: [web-ringing-plan](web-ringing-plan.md).

변경 이력 — **개정 6, 2026-10-22: 사용자 결정(M4 API 공백 D1~D9·로드맵).** 앱 이름 Larmu(영문 표기만, 작업명 Let's alarm)·패키지 `app.larmu`·도메인 `larmu.app`, 초대 링크 `https://larmu.app/invite#<token>`(토큰은 fragment). 그룹 소유권은 **자동 승계**(D1, FR-006의 ‘동의받은 이전’을 대체: 거절 대신 받은 사람의 즉시 다시 넘기기 권리), 그룹 색 서버 저장(D2), 그룹별 표시 이름 없음(D3), 비공개 참여자 행 미전송(D4), 409 비교의 수정자 표시(D5), participation CAS 보수 유지(D6), 초대 수락 재인증 없음(D7), 내보내기 10~15분 다시 받기는 재인증(D8), 웹은 범위·수신 동의 읽기 전용·철회만(D9). 로드맵은 MVP 뒤 Desktop(M10, Windows·Linux 먼저)을 iOS(M9)보다 먼저, iOS 화면은 SwiftUI. 1·3.1·3.2(FR-006·FR-008)·4·5.3·6.5·7.1·7.2·8·10·11·12절을 갱신. 서버 S1 구현 결정(기기 적용 상태 ‘확인 전’(UNKNOWN), 참여 끄기 = 원격 수신 동의 철회, 승계 결과는 Owner 전용 미리보기, 지정 후계자 무효 422, 웹 동의 켜기 서버 403, 내보내기 실패 422)도 반영. 근거: [m4-api-gap 2.2](m4-api-gap.md), [m4-m5-plan 5.2](m4-m5-plan.md), [s1-verification 3·4절](s1-verification.md).

변경 이력 — **개정 5 보완, 2026-10-15: 사용자 결정(구현 중).** M0를 redroid 스파이크·로컬/배포 검증으로 완료 처리하고, Direct Boot/잠금·API29~35 에뮬레이터·실제 소리/진동·OEM 실기기 증거는 M0 완료 조건에서 M2 완료 조건으로 옮겼다(5.2의 "M0 실기기 spike" 항목 포함). 10절 M0/M2 행을 갱신.

변경 이력 — **개정 5, 2026-10-12: 독립 리뷰 반영.** 원격 현재 울림 제어 HIGH/KPI 구분·단일 Ktor JVM/NOTIFY 워커·systemExempted 진동 FGS·본인 전용/크기 제한 payload·스누즈 남용 방지·Direct Boot 절대 규칙을 반영. 웹 행동 제어/메시지 서명/2단계 스누즈 예약을 MVP에서 제거하고 5대 제한·공용 예산·시험/출시 gate를 갱신했다.

변경 이력 — **개정 4, 2026-10-12:** Play/FCM 제공 국가 전체 출시·ko/en/RTL 대비, 무연령 로컬 사용·계정/그룹 16+·개인 개발자 운영 확정. 1인 풀타임 약 7~8개월 일정·비용 표·권리 대응 체크리스트, 기본 OFF 응답 공유와 수신자 동의 기반 그룹 해제/스누즈, Google 단독 로그인·Android 10+를 반영했다. 관련 FR/NFR·동의 모델/API·fan-out·시험·OQ를 갱신했다.

변경 이력 — **개정 3, 2026-10-12:** 춘천의 기존 `oracle-test3` 공용 VM 사용 확정, 기존 서비스 여유분·모든 컨테이너 자원 상한·전용 VM 분리 게이트 추가. 관측은 개발 중 외부 SaaS 미사용→베타 전 외부 업타임→출시 전 대시보드 결정. iOS의 Mac/iPhone 부재·CI 빌드와 실기기 확보·1~2주 스파이크, Desktop Windows/Linux/macOS 지원·패키징/서명 비용을 반영하고 관련 OQ를 해결/갱신했다.

변경 이력 — **개정 2, 2026-10-12:** KMP/shared·Compose Multiplatform, Kotlin/Ktor 서버, OCI A1 단일 VM으로 변경. MVP는 Android+관리 웹, 출시 후 iOS AlarmKit·Compose Desktop 추가. A1 무료 용량은 2 OCPU/12GB로 보수적 계획하고 PAYG 적용 불확실성·리소스 예산·경량 관측·PITR 복구·이전 경로를 반영했다.

이 문서는 제품 요구사항과 시스템 계약을 함께 정의한다. 수치는 출시 목표이며 측정 결과가 아니다. **Android에서 이미 예약된 알람은 서버·네트워크 없이 울린다. 사람 간 공유와 한 사람의 여러 기기 동기화를 별개의 권한·상태로 다룬다.** MVP는 Android의 실제 Play 출시와 웹(관리·탭 열림 동안 보조 울림, 개정 7)이며, KMP 기반 iOS·PC는 출시 후 단계적으로 추가한다. 기존 수업 프로젝트는 아이디어와 실패 사례만 참고하며 코드는 재사용하지 않는다.

## 1. 문제, 비전, 범위, 성공 지표

| 항목 | 정의 |
|---|---|
| 문제 | 공유 시간표를 매번 따로 설정하고, 여러 기기에서 중복 울림을 수동으로 끄며, 상대방의 알람 해제를 실제 기상으로 오인한다. 푸시·서버에 의존하면 인터넷 단절 때 기본 알람도 실패한다. |
| 비전 | “함께 시간을 맞추되, 깨는 방식은 각자가 정한다.” 신뢰할 수 있는 개인 알람 위에 참여 동의 기반의 그룹 경험을 얹는다. |
| 주요 목표 | 정확한 로컬 울림, 동일 계정 기기 간 해제·스누즈 동기화, 그룹 일정 공유, 동의한 멤버의 응답 현황, 사용자 스스로 해결할 수 있는 권한 진단, 지속 운영 가능한 출시 |
| 플랫폼 | MVP: Android 10/API 29 이상 + React 웹(PC 브라우저): 관리 + **탭이 열려 있을 때만 울리는 보조 알람**(최선 노력, 정시 보장 없음, 모바일 브라우저 울림 미지원, 개정 7). 출시 후 P1: iOS 26+ AlarmKit, P2: Compose Desktop(Windows/Linux/macOS, 최선 노력 울림). 착수 순서는 Desktop(M10, Windows·Linux 먼저) → iOS(M9)(개정 6). 앱 로직은 KMP 공통, 화면은 Android·Desktop이 Compose Multiplatform 공유 UI·iOS는 SwiftUI, macOS 화면 방식은 M10 착수 시 결정. targetSdk는 Play 제출 시 확정. |
| 출시 국가·언어 | Google Play가 제공되는 가능한 모든 국가. Play/FCM 미제공 지역은 배포/공유 지원에서 자연 제외, 현지 우회 경로 없음. ko/en 시작, 추가 언어는 출시 후. 계정 없는 로컬 사용은 서버 지역 가용성과 무관. |
| 연령·운영 | 로컬 알람은 연령 제한 없음. 계정/그룹은 전 세계 공통 만 16세 이상 자기 확인. Play 대상 13+·아동 대상 아님/Families 비적용으로 신고. 운영자는 사용자 본인(개인 개발자), 1인 개발/운영. |
| 비목표 | 실제 기상 판정·의료/재난/업무 안전 경보·사전 동의 없는 타인의 원격 강제 기상/강제 해제·iOS26 미만 정확 알람 대체·**웹 정시 보장·탭이 닫히거나 잠든 브라우저의 울림·웹 푸시(서비스워커 Push)**·PC 정시 보장·수면 분석·채팅/광고 |
| 제품 약속 | 로컬 예약의 자립성. 전원 꺼짐·강제종료·OS/OEM 제한·권한 거부·음량 0에서는 울림을 보장할 수 없으며 앱이 그 제한을 설명한다. 원격 변경은 수신·적용된 기기에서만 확정된다. |

| KPI | 정의 / 목표 | 측정과 판정 |
|---|---|---|
| 정시 울림률 | MVP Android에서 예약 시각부터 5초 이내 실제 오디오 또는 선택된 진동 시작 ≥99.9% | 지원 실기기의 예약 원장 대비 관측. powered-on, 강제종료 아님, 정확 권한·알람 채널 정상인 표본. 제한 조건은 별도 실패 분모로 공개. iOS는 P1 실측 뒤 별도 SLI·지원 조건 확정; Web/Desktop은 정시 SLI 제외. |
| 전체 예약 결과 확인율 | 기한이 지난 예약 중 울림/제한/미확인 결과를 식별한 비율 ≥99% | 예약 전에 원장 기록, 다음 실행 시 미완료를 미확인으로 집계. “예약 성공”을 “울림 성공”으로 계산하지 않는다. |
| 원격 해제 전파 지연 | 네트워크 연결+해당 회차가 현재 울리는 중인 Android 기기에 탭→실제 소리/진동 정지 p95≤3초·p99≤10초 목표 | 앱 foreground 여부와 무관, 잠금/울림 FGS 포함. HIGH STOP/SNOOZE·서버 수락/수신/적용 ACK/실측 정지 분리, eligible 요청 미도달도 실패로 집계. 잠금 해제 전 등 제약 코호트 별도 표시·실측 전 보장 아님. **웹 탭은 원격 KPI 코호트가 아니다**(SSE 연결 시 최선 노력, 개정 7) |
| 일정 동기화 | 활성 온라인 클라이언트의 서버 확정→로컬 예약 반영 p95≤3초 목표 | 일반 State NORMAL. Doze 대기 기기의 미래 회차 반영/재접속 복구/미도달률은 별도 코호트 p95·최대 지연 보고, 원격 현재 울림 KPI와 합치지 않음 |
| 복구 / 사용성 | 재접속 후 30초 이내 일치 ≥99%; 신규 사용자의 로컬 알람 설정·시험 완료 ≥85% | 100개 알람 이하·정상 네트워크 기준 / 사용자 테스트와 동의한 최소 이벤트 |
| 운영 | 단일 VM의 API 월 가용성 목표 ≥99.5%; Android crash-free 세션 ≥99.8% | 5xx/timeout·외부 합성 점검, 계획 점검도 포함. 4시간 RTO 장애 발생 월에는 SLO 미달 가능; HA/SLA 보장 없음. 로컬 울림 SLI는 별도 관리 |

표본 수, OS/OEM, 앱 버전, 권한 상태, 네트워크 조건을 KPI와 함께 보고한다. 베타에서 표본 부족 시 출시 판정을 유보한다. 알람 해제는 “응답”이며 생체적 기상 증명이 아니다.

## 2. 사용자와 핵심 시나리오

| 페르소나 | 필요 | 핵심 스토리 |
|---|---|---|
| 휴대폰·태블릿을 쓰는 개인 | 한 기기에서 끄면 자기 기기들만 멈춤 | “로그인 없이 오늘 알람을 만들고, 로그인 후에도 잃지 않고 두 기기에서 사용한다.” |
| 16+ 가족·룸메이트 | 각자 참여·공유/원격 제어 동의 | “기본은 나만 스누즈하고, 허용한 멤버들끼리만 그룹 해제·스누즈를 사용한다.” 미성년 가족/보호자 관리 계정은 범위 밖. |
| 스터디 운영자 | 참여자의 응답 현황, 일정 변경 확인 | “08:00 시작 시간을 바꾸고 누가 새 일정을 적용했는지 확인한다.” |
| 권한에 익숙하지 않은 사용자 | 무엇이 울림을 막는지 진단 | “배터리·알림·정확 권한 상태를 이해하고 1분 시험 알람으로 확인한다.” |

핵심 흐름: 로컬 첫 알람 → 시험 울림 → 선택적 로그인·이전 → 그룹 초대 수락 → 알람별 참여 선택 → 각자의 기기에 예약 → 로컬 울림 → 본인 해제/스누즈 → 본인 기기 전파 → 동의한 그룹 응답 현황. 웹은 일정/참여/그룹/계정·데이터 관리와 현황 조회를 보조하고, 열려 있는 탭에서 보조 알람으로 울릴 수 있다(개정 7). 웹 울림은 Android 알람을 대신하지 않는다.

## 3. 제품 정책과 기능 요구사항

### 3.1 소유·참여·행동 정책

| 결정 | 계약 / 근거 |
|---|---|
| 개인 알람 | 비로그인에서는 설치 단위 로컬 소유. 로그인 후 사용자 소유로 이전하면 본인의 선택된 알람 지원 기기에 동기화(MVP Android, 이후 iOS/Desktop). 그룹에 노출하지 않는다. |
| 그룹 알람 | 그룹 소유·Owner/Admin 정의 관리. Member도 자기 행동과 동의 기반 그룹 전파 가능, 관리자 지위가 타인 제어 동의를 대신하지 않음. 작성자 탈퇴로 일정 자동 소실 없음. |
| 그룹 소유권(개정 6) | active Owner는 항상 1명. **자동 승계:** Owner가 그룹을 나가거나 계정을 삭제하면 Admin 중 가입 순 → 없으면 Member 중 가입 순으로 즉시 이전. 계정 삭제 진행 중이거나 **장기 미접속(모든 기기·웹 세션의 최근 접속으로부터 30일 이상 — 정확히 30일도 제외, 서버 설정값)**인 멤버는 자동 대상에서 제외하고, 대상이 없으면 그룹을 보관(미래 회차 취소). 새 Owner에게 알리고 새 Owner도 바로 다른 멤버에게 넘길 수 있다. **직접 넘기기:** Owner가 고른 현재 멤버에게 즉시 이전하고 이전 Owner는 Admin이 된다. 받은 사람의 수락·거절·대기 상태와 사전 동의 스위치는 두지 않으며, 원치 않는 사람은 즉시 다시 넘겨 보호한다. 계정 삭제 흐름에서 그룹마다 승계자를 고를 수 있고 고르지 않으면 자동 규칙을 쓴다. 나갈 때 고른 사람이 그사이 대상이 아니게 되면 다시 고르게 하고(자동으로 넘기지 않음), 계정 삭제에서는 자동 규칙으로 대체한다. 자동 대상은 Owner에게만 나가기·삭제 흐름의 미리보기로 보이며(24시간 유지, 멤버 구성이 바뀔 때만 갱신) 다른 멤버의 접속 시각이나 제외 사유는 보이지 않는다. 실제 판정은 실시간 규칙이므로 클라이언트는 확인 화면에 보인 사람을 지정으로 보낸다. Owner는 승계 대신 그룹 보관 후 나가기를 고를 수 있다. 30일 기준은 제안값이며 베타(M7) 데이터로 재검토한다. |
| 참여 | 그룹 가입만으로 알람을 활성화하지 않는다. 알람별 opt-in 기본 OFF. 참여 시 “앞으로 생성되는 알람 자동 참여” 옵션은 제공하지 않는다. 시간 변경에도 참여는 유지하되 변경 알림·기기 적용 상태를 표시한다. 참여를 끄면 그 알람의 원격 해제·스누즈 수신 동의도 철회한다(새 epoch·SELF·대기 명령 취소, 웹 포함). 다시 참여해도 동의는 되살아나지 않고 앱 2단계로 다시 받는다(개정 6). |
| 개인별 설정 | 기기별 소리/진동/음량·수신자별 스누즈5/10/15분(기본5), 회차 총3회. 다른 멤버의 원격은 현재 RINGING만·최대2회(한도-1), 본인 직접1회 보호·SNOOZED 연쇄 금지·동일 발신자/대상/회차60초 cooldown. 카운트 접수 소비·미적용 환급 없음(7.1), 타인 정의 변경 없음 |
| 행동별 전파 범위 | 알람별 본인 설정을 **dismissScope / snoozeScope로 분리**, 각각 SELF_DEVICES(내 기기만, 기본) 또는 CONSENTED_GROUP(그룹 전체). 개인 알람은 SELF만. 그룹 전체라는 UI 명칭에도 ‘동의한 참여 멤버만’ 설명을 고정. 해제 동의가 스누즈 동의를 포함하지 않도록 분리한다. |
| 수신 동의·늦잠 안전장치 | 참여자가 알람별 allowRemoteDismiss / allowRemoteSnooze를 각각 선택, 기본 false. ‘다른 멤버가 내 알람을 해제/스누즈하는 것 허용’의 효과·늦잠 위험 설명 후 동의. 해당 동의 OFF인 멤버는 그 행동을 본인 기기 범위로만 사용; 동의 ON+범위 GROUP인 발신자의 행동만 해당 유형에 동의한 수신자에게 적용. 그룹 전체 성공/즉시 반영 보장 없음. |
| 철회 | 본인만 동의 수정. 철회는 해당 기기 로컬 즉시 차단·서버 수락 즉시 후속 fan-out/미적용 effect 차단. 오프라인 다른 기기에 철회가 도달하기 전 기존 명령 적용은 막을 수 없음을 표시. 재동의는 새 consentEpoch, 과거 명령 되살림 없음. 이미 적용된 해제를 자동 재울림으로 되돌리지 않음. |
| 일정과 현재 울림 | 정의 수정/비활성화/삭제는 앞으로의 회차에 적용한다. 이미 시작된 울림·스누즈 회차는 본인의 행동으로 종료한다. 본인이 실행한 탈퇴/로그아웃은 로컬 즉시 취소한다. 원격 세션 만료/탈퇴는 DE 잠금·offline 중 추정하지 않고 USER_UNLOCKED/재연결 뒤 검증한다. |
| 기기 참여 | 새 알람 지원 기기는 ‘알람 받을 기기’ 확인 후 활성화. Web은 알람 기기(5대 제한·적용 상태 대상)가 아니다(개정 7). 사용자가 그 브라우저에서 ‘이 브라우저에서 울리기’를 켜면 탭이 열려 있는 동안 서버가 준 회차 목록으로 **보조 울림**한다: 설정은 브라우저 로컬·기본 꺼짐, 켜면 참여 중인 모든 알람이 대상이고 알람별로 끈다. 휴대폰 등 알람 기기와 **동시에** 울리고, 본인의 다른 기기 SELF 해제·스누즈와 서버가 유효하다고 본 그룹 명령(내 동의 epoch 일치·철회/만료 아님)이면 탭도 멈춘다(웹은 적용 ACK를 보내지 않음). 모바일 브라우저는 울림 설정을 숨긴다. iOS/Desktop도 출시 후 같은 opt-in·epoch 적용. 동시 울림은 명시적 선택; 대표 기기 자동 선출은 MVP 제외. |
| 응답 공유 | 멤버별 그룹 설정 ‘내 해제·스누즈를 그룹에 공개’ 토글 shareResponse, 기본 OFF. 행동 전파/수신 동의와 독립. 철회 뒤 과거 기록도 그룹 조회/스트림에서 숨긴다. 본인 이력·기기 동기화는 유지, 참여/표시 이름은 가입 전에 공개 범위를 설명. 표시 이름은 계정 단위 하나이며 그룹별 이름은 두지 않는다(개정 6). |
| 기록 표현 | 본인 해제/스누즈와 ‘그룹 명령 적용’을 구분. 타인 명령 수신을 본인의 기상 응답으로 추론하지 않음. 비공개 멤버는 ‘현황 비공개’, 기기 울림은 최근 실행 보고가 있을 때만 표시. 서버는 비공개 멤버의 현황 행 자체를 내려주지 않고 인원 수만 준다(개정 6). |
| 종료 기준 | Android/Desktop/Web 한 번의 울림은 최대 10분 후 자동 종료(미응답), 최초 시각+60분 뒤 도메인 회차 종료. 웹은 탭 복귀·PC 깨어남으로 늦게 안 회차를 6.3-9의 지연 규칙(10분 이내 한 번 지연 울림, 그 뒤 60분까지는 놓친 알람 표시)으로 처리한다(개정 7). iOS 시스템 울림 지속/자동 종료 제어는 P1 PoC 게이트이며 이 규칙과 동등하다고 가정하지 않는다. 종료된 회차를 재접속으로 새로 울리지 않는다. |

### 3.2 기능 명세

P0: Android+Web MVP부터 필수, 출시 차단 조건. P1: 개선·출시 후 iOS, P2: 출시 후 Desktop 등 후보. 플랫폼 추가는 별도 게이트이며 Android의 전용 Activity·Direct Boot 계약을 iOS에 강제하지 않는다. 아래 G/W/T는 Given/When/Then 수용 기준이다.

| ID / 우선순위 | 요구사항 | G / W / T |
|---|---|---|
| FR-001 P0 | 계정 없이 로컬 알람 생성·편집·삭제·반복·비활성화 | G 비로그인·오프라인 / W 07:00 평일 알람 저장 / T 로컬 원장과 예약 생성, 앱 재실행 뒤 보존; 편집으로 비활성 알람이 자동 활성화되지 않음 |
| FR-002 P0 | 온보딩·권한 진단·시험 알람 | G 첫 저장 / W 권한 확인 / T 기능별 이유와 제한 표시, 거부해도 편집 가능; 1분 시험의 실제 울림 확인 제공 |
| FR-003 P0 | MVP Google 단독 로그인·16+ 확인·안전 이전 | G 로컬 N개 / W 16+ 자기 확인 후 Google 로그인·이전 동의 / T 멱등 이전·ACK 후 소유 전환. 미확인/16 미만은 계정·그룹 진입/생성 거부하고 로컬 N개 유지 |
| FR-004 P0 | 기기 등록·활성화·철회·5대 제한 | G 본인 활성 알람 기기 5대 / W 추가 수신 기기 POST / T 422 DEVICE_LIMIT_EXCEEDED·기기 관리 화면 유도, 자동 축출 없음. 같은 설치 재시도는 멱등, 명시 철회 후 새 기기 활성화 |
| FR-005 P0 | 그룹 생성·초대·가입·탈퇴 | G 유효 초대 / W 로그인·그룹 미리보기 후 수락 / T 서버만 멤버십 생성, 알람 참여 OFF; 만료·회수·중복 초대 안전 처리 |
| FR-006 P0 | Owner/Admin/Member 권한·소유권 승계 | G Member / W 남의 일정 수정·토큰 수정 요청 / T 403, 데이터·예약 불변; Owner는 Admin 임명/해제와 고른 멤버에게 소유권 즉시 이전 가능(받은 사람은 거절 대신 즉시 다시 넘길 수 있음). G Owner·Admin/Member 있음 / W Owner가 나가거나 계정 삭제 / T 3.1 자동 승계(삭제 시 고른 승계자 우선)·새 Owner 알림, 후보 없으면 보관·삭제를 막지 않음(개정 6, 이전 ‘동의받은 이전’ 대체) |
| FR-007 P0 | 그룹 알람 작성·반복·수정·삭제 | G Admin·최신 revision / W 서버에 저장 / T 정의·revision·effectiveAt 확정, 참여 기기에 배포; 오래된 revision 수정은 409와 비교 화면(최신 변경의 수정자·시각 표시) |
| FR-008 P0 | 멤버별 참여/탈퇴 및 기기별 수신 | G 그룹 알람 참여 OFF / W opt-in, 이후 opt-out / T 본인 예약만 생성/취소; 오프라인 opt-out도 해당 기기에서 즉시 반영. opt-out은 그 알람의 원격 수신 동의도 철회하고 재참여로 되살리지 않음(개정 6) |
| FR-009 P0 | 오프라인/Direct Boot·소리/진동 정확 울림 | G DE 예약·권한 정상, CE 잠금/네트워크 없음 / W 시각 도달 / T 세션 만료/탈퇴 미확인을 이유로 취소하지 않고 같은 울림 FGS·반복 진동/소리·허용 FSI·10분 timeout. 재연결/USER_UNLOCKED 검증 후 제거/대사 |
| FR-010 P0 | 해제 범위 선택·동의 기반 전파 | G A/B는 해제 수신 허용, C는 불허 / W A가 GROUP 범위로 현재 회차 해제 / T A 즉시 정지·B만 원격 대상·C/다음 회차 불변. SELF면 A의 기기만, A 동의 OFF면 GROUP 거부 |
| FR-011 P0 | 현재 울림만 원격 스누즈·본인 1회 보호 | G 동의한 B가 RINGING/대기 상태·총 한도3 / W A GROUP 스누즈 / T 현재 RINGING B만 적용, SNOOZED/B가 쓰는 로컬 스누즈 불변. 원격 최대2·총3·중복1회·발신자60초 cooldown, 본인이 아직 쓰지 않은 직접1회를 보호 |
| FR-012 P0 | 기본 OFF 응답 공유 | G 그룹 shareResponse OFF / W 해제·스누즈 또는 그룹 명령 수신 / T 본인 기록만 유지, 그룹 API/이벤트에 개인 응답 미노출. ON이면 본인 행동과 원격 적용 구분, OFF 철회 뒤 과거 현황도 숨김 |
| FR-013 P0 | 실사용 가능한 기록 | G 로컬/서버 회차 기록 / W 기록 보기 / T 날짜·알람·해제/스누즈/미응답 구분, 중복 이벤트 한 번 표시; 미구현 탭 없음 |
| FR-014 P0 | 재접속·재부팅·시간 변경 복구 | G 로컬 원장 보유 / W 재부팅, 앱 업데이트, 시간대/시각 변경 또는 재접속 / T 원장과 OS 예약 재대사, 중복 울림 없이 다음 회차 재계산 |
| FR-015 P0 | 동기화 확인과 오프라인 편집 | G 네트워크 단절 / W 개인 알람 편집/그룹 일정 수정 / T 개인은 로컬 반영·대기 표시, 그룹 정의는 초안으로만 보관; 서버 확정 전 ‘공유 완료’ 미표시 |
| FR-016 P0 | 세션 종료와 데이터 삭제 | G 동기화 활성 / W 로그아웃·탈퇴 / T 세션 epoch 무효화·계정 예약/토큰 로컬 제거, 이전 푸시 무시; 탈퇴는 서버 삭제 작업 추적 가능 |
| FR-017 P0 | 다국가 IANA/DST·로캘 형식 | G Seoul/LA/Kolkata·서로 다른 날짜/12·24시간 형식 / W 같은 그룹 알람 참여 / T 같은 UTC/회차 ID·각 현지 날짜/시간/시간대 표시, DST 규칙 6.3 일치 |
| FR-018 P0 | ko/en·접근성·RTL 대비 | G TalkBack/200% 글꼴·ko/en·RTL 의사 로캘 / W 생성→울림→설정 / T 잘림 없는 조작/순서, 문자열 외부화·start/end 정렬, 추가 언어 미지원은 ko/en fallback |
| FR-019 P0 | 본인 정보 열람·정정·JSON 이전·삭제 | G 본인 재인증 / W 앱/웹 권리 요청 / T 본인 정의/설정/응답 export, 타인 데이터/토큰 제외·진행 상태 안내·삭제 완료 검증. 비로그인 기록은 로컬에서만 열람/삭제 |
| FR-020 P1 | 그룹 일정 일시 중단/개별 날짜 건너뛰기 | G 시작 전 미래 회차 / W Admin 취소 확정 / T 취소 tombstone 배포·적용 ACK 표시; 이미 시작된 타인 울림을 닫지 않음 |
| FR-021 P2 | 비Google 로그인(출시 후 후보) | G MVP Google 단독 / W 다른 로그인 경로 탐색 / T 미구현 옵션 미노출·로컬 사용 유지. 추가 제공 시 기존 보안/삭제/계정 연결 수용 기준 별도 검증 |
| FR-022 P2 | 주기적 기기 준비 상태 알림·여행 모드 | G 권한 문제/시간대 이동 / W 사용자 동의 / T 점검 안내 또는 시간대 변경 제안만 제공, 자동 일정 변경 없음 |
| FR-023 P1 | iOS 26+ AlarmKit 클라이언트(출시 후) | G 승인된 AlarmKit·shared 계획 / W 오프라인 예정 시각 도달 / T 시스템 울림 사용, 로컬 행동을 shared reducer에 반영; 원격 미적용·시스템 UI/예약 제약 표시, 공통 fixture 통과 |
| FR-024 P2 | Compose Desktop 클라이언트(출시 후) | G PC 실행·깨어 있음 / W 회차 도달 또는 절전 복귀 / T 최선 노력 울림·지연 복구 정책 적용, 정시 보장 없음 표시; Web과 별도 기기 유형 |
| FR-025 P0 | 행동별 동의·즉시 철회·재동의 격리 | G B에게 group effect 전달 대기 / W B가 해제/스누즈 동의 철회 / T 로컬 즉시 차단·서버 수락 후 대기 effect/command 무효화. 재동의 새 epoch에도 과거 명령 미적용, 타인은 B의 동의 수정 불가 |
| FR-026 P0 | 계정 연령 게이트와 무연령 로컬 사용 | G 16 미만/자기 확인 미제공 / W 로그인·초대 수락 시도 / T OAuth 전 16+ 안내/서버 account 게이트, 로컬 알람 사용 가능·생년월일/신분증 미수집 |
| FR-027 P0 | 글로벌 배포·서비스 지원 안내 | G Play/FCM 지원 여부가 다른 지역 / W 스토어/공유 기능 접근 / T 가능한 모든 지원 국가 배포·비지원 상태 설명, FCM 장애 때 로컬 예약 유지·공유 성공 오표시 없음 |
| FR-028 P0 | 푸시 우선순위·수신자 최소 payload | G 현재 울림 Android/Doze 미래 회차·20명 그룹 / W STOP/SNOOZE 또는 정의 변경 전달 / T 현재 제어 HIGH/가시 알림 변경·일반 NORMAL, 타인 현황0·3,500B 초과 fetch hint·기존 예약 유지 |
| FR-029 P0 | 웹 제어 경계(개정 7 재작성) | G Web 세션 / W 일정·참여 저장, 본인 회차 SELF 해제·스누즈, GROUP 행동·실행/적용 ACK·원격 동의 켜기·범위 넓히기 요청 / T 앞의 둘은 CSRF/인가 검증 후 정상(SELF는 온라인 전용), 뒤의 셋은 403(`WEB_ACTION_NOT_SUPPORTED`/`WEB_GRANT_NOT_SUPPORTED`)·웹 UI에 그룹 전체 해제/스누즈 없음 |
| FR-030 P0(보조) | 웹 보조 울림(개정 7) | G 이 브라우저에서 울리기 ON·알림 권한·탭 열림(백그라운드 포함) / W 회차 시각 도달 / T 알림+소리(허용된 경우)+울림 화면, 같은 브라우저 탭이 여러 개여도 한 번, 해제·스누즈 기본 ‘이 브라우저만’(서버 기록·그룹 현황에 남지 않음, 스누즈 횟수는 이 브라우저에서 따로 세고 서버 스누즈 횟수와 합치지 않음)·보조 ‘내 기기 모두’(SELF, 서버 횟수). 스누즈는 끝나는 시각에 다음 차수로 다시 울리고, 울리는 중 리더 탭이 닫혀도 다른 탭이 10분 안에서 이어 울린다. 휴대폰·그룹 명령으로 이미 해제됐거나 스누즈 중인 차수는 울리지 않는다(차수 시작 직전 서버 상태 확인). 탭 잠재우기·종료·절전 뒤 복귀 시 10분 이내는 한 번 지연 울림, 60분 이내는 놓친 알람 표시. **출시 게이트는 오표시(울린 것처럼 기록)·중복 울림 0·놓친 알람 표시·권한 거부 처리**이고 정시성은 게이트가 아니다 |

계정당 알람 지원 활성 기기 합계 5대(MVP Android), 가입 그룹 10개, 그룹당 멤버 20명·활성 알람 50개, 개인 활성 알람 100개를 초기 상한으로 둔다. 서버·shared에서 같은 제한을 적용하고 422로 설명한다. 제한 상향은 부하·비용 검증 후 결정한다.

## 4. UX: 정보구조와 화면 흐름

탭은 **오늘 / 함께 / 기록**, 설정은 상단 프로필·기기 진단 진입점으로 배치한다. 기존 화면 구조는 계승하지 않는다.

Android와 향후 Desktop의 앱 UI는 Compose Multiplatform 공유 UI 모듈로 공유하되 권한 안내·울림·OS 설정 이동은 플랫폼 어댑터를 사용한다. iOS 화면은 SwiftUI로 만들고 로직은 KMP shared를 그대로 쓴다(개정 6). macOS 화면 방식(SwiftUI 또는 Compose Desktop)은 M10 착수 시 정한다. shared 모듈은 UI를 참조하지 않는다. 웹은 별도 React UI이며 서버가 계산한 다음 회차·현지 표시값을 보여줄 뿐 알람 계획/회차 ID를 계산하지 않는다.

| 화면 | 내용 / 행동 |
|---|---|
| 첫 시작 | 무연령 ‘바로 알람 만들기’ 우선. 계정/그룹 진입 때만 ‘만 16세 이상’ 자기 확인→Google 로그인, 생년월일·신분증·Google 연령 추정 없음. 미확인이면 로컬로 돌아감. |
| 오늘 | 다음 울림 시각·남은 시간·개인/그룹 구분·참여 기기·준비 상태. ‘추가’ 버튼과 OFF/동기화 대기/원격 미확인 배지. |
| 알람 편집 | 시간·요일·이름·시간대 → 개인/그룹 선택 → 개인 소리·스누즈 미리보기. 그룹 선택 시 권한 확인·참여자별 설정이 분리됨을 설명. 저장 후 ‘다음 울림’과 적용 기기 표시. |
| 함께 | 그룹 목록, 그룹별 다음 알람·참여 상태. 상세에는 일정과 현재 회차 응답·업데이트 시각. 정확한 수면 상태·랭킹·미응답 비난 문구 없음. 그룹 색(6색 중 하나)은 만들 때 고르고 서버에 저장해 모든 기기·웹에서 같게 보인다. |
| 초대 미리보기 | 그룹 이름·초대자·멤버 수·공유 정보 설명 → 가입 확인 → 원하는 알람만 참여. 초대 링크 클릭만으로 가입/울림 활성화 금지. 그룹 만들기·초대 수락의 이름 칸은 계정 표시 이름을 고치며 “모든 그룹에 같은 이름”을 안내한다. |
| 그룹 소유권 | 소유자 나가기: 자동 승계 대상(“나가면 ○○님이 소유자가 돼요”)·다른 멤버에게 넘기고 나가기·보관하고 나가기. 직접 넘기기는 확인 후 즉시. 넘겨받은 사람에게 “이 그룹의 소유자가 되었어요” 알림·배너와 “다른 멤버에게 넘기기”. 요청·수락 대기 화면 없음(3.1). |
| 기기 / 준비 상태 | 기기별 수신 ON/OFF, 마지막 적용 revision·접속, 정확 알람/알림/전체 화면/음량/배터리 상태. 문제별 해결 버튼과 시험 울림. 알람별 기기 적용 상태는 저장 대기·서버 저장·전달됨·적용됨·실패·꺼짐에 **확인 전**(서버에 그 기기의 현재 세션 증거가 없음: 아직 보고 전·푸시 주소 없음·스냅숏만 받음·로그아웃 등)을 더하고, 확인 전은 미적용으로 세지 않는다(개정 6). 웹 브라우저는 기기 목록에 ‘보조 알람 · 탭이 열려 있을 때만’으로 표시하고 적용 상태 아이콘·5대 계산이 없다(개정 7). |
| 기록 | 오늘/이전 날짜별 본인 응답·스누즈·자동 종료·미확인. 그룹 상세에서는 허용된 멤버 응답만. |
| 계정·설정 | ko/en·지역 형식/시간대, 운영자·문의 이메일·정보 열람/JSON 이전·삭제. 그룹별 응답 공개 기본 OFF, 알람별 해제/스누즈 범위·수신 허용 각각 OFF/SELF 기본. 철회·원격 미확인 설명. 계정 삭제는 소유 그룹마다 “소유권이 △△님에게 넘어가요. 다른 사람을 고를까요?” 단계(고르지 않으면 자동 승계, 대상 없으면 보관). |
| Web / PC 브라우저 | 일정·참여·그룹·계정/데이터 관리와 허용된 현황 조회 + **보조 울림**(개정 7): 기기 화면 ‘이 브라우저에서 울리기’ 켜기 → 보조 알람 한계·알림 권한·소리 시험 3단계, 권한 거부 시 브라우저별 되돌리는 법, 탭 잠재우기 예외 안내, 알람별 끄기(일정 피크). 울림 화면은 ‘이 브라우저만’ 해제/스누즈가 기본이고 ‘내 기기 모두’는 보조 버튼(온라인 전용), 그룹 전체 없음. 서버 저장/Android 적용 상태 표시. 해제/스누즈 범위·원격 수신 동의는 읽기 전용이고 철회(끄기)만 허용, 켜기는 Android 앱의 위험 설명을 거친다(개정 6 D9 유지). 상단 배너는 ‘탭이 열려 있을 때만 보조로 울려요’(꺼짐·알림 차단·모바일 브라우저면 그에 맞는 문구). 모바일 브라우저는 울림 설정 없이 관리만. |
| iOS 앱(P1) | 평상시 SwiftUI 화면(로직은 shared), 울림은 AlarmKit 시스템 UI의 제한된 제목/버튼 구성. 사용자 정의 전체 울림 화면을 대체 UI로 강제하지 않고 ‘원격 정지 미확인’ 상태 제공. |
| Desktop 앱(P2) | Compose Desktop의 넓은 관리 화면·최선 노력 울림. ‘PC 절전/종료 시 울리지 않음’과 휴대폰 병행 안내. |

**울림 화면 원칙:** 해제/스누즈별 현재 범위 ‘내 기기만’ 또는 ‘그룹 전체(동의한 멤버)’를 표시, 큰 해제와 스누즈 버튼 분리. 로컬 행동은 네트워크를 기다리지 않고 그룹 범위는 동의 위험을 설정 단계에서 설명하며 울림 화면에서 기본값을 몰래 바꾸지 않는다. 항상 ‘이 기기만 해제’ 탈출 동작을 제공하고 그룹 대상 pending/미확인·오프라인 한계를 표시한다. 공개 OFF 수신자의 개별 행동/적용 결과는 그룹 화면에 노출하지 않는다. 잠금화면은 일반 이름만, 세부 정보는 잠금 해제 후. 여러 알람 ‘내 현재 알람 모두 해제’는 자기 기기에만 적용하고 그룹 fan-out을 만들지 않는다.

위 울림 화면 원칙의 전용 화면·동시 재생 처리는 Android 계약이다. 웹 울림 화면은 같은 원칙(큰 해제·스누즈 분리, 범위 표시, 기본값을 몰래 바꾸지 않음)을 따르되 기본 범위는 ‘이 브라우저만’이고 ‘그룹 전체’는 제공하지 않는다. 브라우저 알림 본문에는 알람 이름만 넣고 그룹 이름·멤버 정보는 넣지 않는다(개정 7). iOS는 시스템 울림 UI가 고정된 틀을 가지므로 제목·버튼 등 허용 요소만 구성하며 스누즈 횟수·자동 종료의 실행 가능성은 P1에서 검증한다. 접근성: 최소 48dp 터치 영역, WCAG AA 대비 목표, Android TalkBack·향후 iOS VoiceOver/Desktop 키보드 탐색, 모션 축소·200% 글꼴. 앱 ko/en은 Compose 리소스, 웹은 React 리소스, 시스템 울림/AppIntent 문자열은 플랫폼 리소스로 분리한다. 언어 변경이 시각·ID를 바꾸지 않는다.

글로벌 형식: 사용자 UI 언어(ko/en)와 날짜/숫자 로캘·12/24시간·IANA 시간대 선택을 분리한다. 날짜 경계·반시간/45분 오프셋·DST·주 시작 요일을 표시하며 계획은 로캘에 의해 바뀌지 않는다. 문자열 조합/하드코딩 금지·복수형/자리표시자 리소스, start/end 레이아웃·bidi 격리로 RTL 대비. 추가 언어 번역/RTL 정식 지원은 출시 후, MVP는 RTL 의사 로캘 회귀만 수행. 웹은 locale/displayZoneId를 서버에 보내 형식화 projection을 받으며 계획을 계산하지 않는다.

## 5. 비기능 요구사항과 출시 정책

### 5.1 품질·운영 계약

| ID | 요구사항 / 목표 | 검증 |
|---|---|---|
| NFR-001 신뢰성 | Android 적용 정의는 shared로 다음 회차 계속 계산; 서버 장애·오프라인 7일 시험 누락 0. 서버에서 미래 회차를 받아야만 작동하는 구조 금지(Android 등 알람 기기 계약. **웹 보조 울림은 서버 회차 목록에 의존**하며 마지막으로 받은 목록의 기간(48시간)까지만 오프라인 울림, 개정 7). iOS의 등록/보충·오프라인 기간은 P1 실측 계약, Desktop은 실행 중 최선 노력 | 로컬 원장·OS 예약·실제 울림 비교; 플랫폼별 조건/제약 공개 |
| NFR-002 정확도 | MVP Android 정상 조건 정시율 99.9%; 불가능하면 ‘정확도 제한’·inexact fallback 구분. iOS는 별도 실측 SLI, Desktop/Web 정시 SLI 제외 | OS/OEM 장시간·권한 회수·음량·DND, 향후 플랫폼별 제약 시험 |
| NFR-003 반응성 | 로컬 소리/진동 정지 p95≤200ms·저장≤100ms·API≤500ms(웹 탭 로컬 정지도 같은 목표, 측정은 수동). 네트워크 연결+현재 울리는 Android 원격 정지 p95≤3초 목표 | HIGH 현재 울림 제어·NOTIFY 즉시 깨우기, 일반 State/Doze 미래 예약 별도 지표. 코호트/미도달 포함 실측 |
| NFR-004 일관성 | 중복 적용/삭제·철회 뒤 부활0, 서버 접수 snooze_count≤3·remote≤2·원격 SNOOZED 연쇄0 | 조건부 원자 UPDATE+멱등·단말 guard, 여러 오프라인 기기의 본인 선실행 총합은 사전 제한 불가(7.1)·재접속 대사/제한 공개 |
| NFR-005 가용성/복구 | 단일 VM API 월 ≥99.5% 목표, RPO ≤5분·RTO ≤4시간. 장애 시 적용된 Android 로컬 알람 유지, 동기화·원격 전파 저하 수용 | pgBackRest→OCI Object Storage PITR·블록 백업·분기 복원. 삭제/철회 원장·epoch 재적용 전 서비스 개방 금지; A1 재할당 실패 시 대체 VM 복구 시간 포함 |
| NFR-006 확장성 | 공용 2 OCPU/12GB에서 1,000 DAU·동시 SSE 200·API 20 req/s·fan-out 100건/s 버스트는 검증 목표일 뿐 확정 용량 아님. 10,000 DAU/2,000 SSE는 전용/상향 후 목표 | 기존 서비스 부하·WAL 백업 병행 ARM64 시험. 6.6 자원/분리 게이트 실패 시 모집 상한·전용 VM 분리, 기존 서비스 성능을 희생하지 않음 |
| NFR-007 보안 | TLS/암호화·타인 소유권 보호·16+ 서버 게이트·행동별 동의/epoch·전송/수신 재인가, 직접 타인 상태 쓰기 금지 | 위협 회귀·인가/철회 레이스·의존성 검사·출시 체크리스트. 법률 자문을 필수 gate로 두지 않음 |
| NFR-008 개인정보 | 생년월일/수면 프로파일 미수집·응답 공개 OFF·원격 동의 별도·30일 최소 기록·열람/삭제/이전. GDPR/PIPA/CCPA 권리·국외 이전/SDK 공개 checklist | 앱/웹 계정 삭제·export·토글 철회·Data safety 검증, 법 적용 범위/권리 기한 확인 |
| NFR-009 관측성 | MVP 개발 중 외부 SaaS 미사용, 로컬 로그/집계·호스트/컨테이너 통계로 진단. 베타 전 무료 외부 업타임 도입, 출시 전 Grafana Cloud 무료 등 대시보드/경량 대안 결정. 로그 14일·보안 감사 90일 | metric은 저카디널리티·PII 미전송. 공용 VM에 full 관측 스택 추가 금지, 베타 외부 장애 탐지·출시 자원/큐/WAL 경보 검증 |
| NFR-010 전력 | Android 알람/오디오를 제외한 24시간 유휴 추가 배터리 ≤1%p 목표; 백그라운드 지속 연결·상시 FGS 금지. 향후 iOS는 OS 허용 작업만, Desktop은 절전 방해 금지. Web도 무음 오디오 루프·화면 Wake Lock으로 탭/PC를 깨워 두지 않는다(개정 7) | 기기 대조군·배터리 통계, WorkManager는 Android 어댑터만 사용 |
| NFR-011 비용 | 1인 운영·OCI/Firebase Google Auth/FCM 무료 한도 중심, 월 예측/실제 US$10 경보(하드 차단 아님). 2/12·1,500/9,000시간/PAYG 출시 전 확인은 유지, 초과 저장/백업/요청/CI 비용 감시 | 5.4 비용 표·계정 계량기·월 비용 집계, 무료 정책 확대 선반영 금지·데이터/울림 중단 금지 |
| NFR-012 호환성 | KMP 공통 fixture가 서버 JVM/Android/향후 iOS·Desktop에서 동일 결과, SQLDelight migration 검증. 서버 arm64/amd64 이미지 동등성; MVP OS/API 범위 유지 | 플랫폼 네이티브 동작은 별도 실기기 시험. amd64 Proxmox 통과만으로 운영 ARM64 통과 주장 금지 |
| NFR-013 글로벌·현지화 | Play/FCM 지원 가능한 전 국가·ko/en, 문자열 외부화/RTL 대비·로캘 형식·다국가 시간대. Android 10+ 확정, 지역 미지원/FCM 장애는 로컬 알람 중단 이유 아님 | Console 배포 국가·비지원 안내·UTC/DST/형식/RTL fixture·장거리 지연 분리 측정 |

### 5.2 Android·Play 권한 결정

기존 Play 권한 정책 기준은 2026-10-07, FGS/FCM 우선순위 공식 근거는 개정 5의 2026-10-12 조회다. 제출 직전에 재확인한다. 권한 선언 적격성은 Play 심사를 대신하지 않는다.

| 권한/정책 | 선정과 사용자 경험 | 출시 증거 |
|---|---|---|
| 정확 알람 | API 33+는 핵심 기능이 알람인 앱에 적합한 `USE_EXACT_ALARM` 선정. API 31~32는 `SCHEDULE_EXACT_ALARM`을 maxSdkVersion=32로 선언·사용자 승인. 두 권한을 최신 OS에서 중복 요청하지 않는다. API 31+ 예약 전 `canScheduleExactAlarms()` 검사·예외 처리. 제한 시 명시적 부정확 fallback/설정 안내 | 핵심 알람 기능 스토어 설명·동영상, OS별 허용/거부 시험. 심사 불허 시 API 33+를 `SCHEDULE_EXACT_ALARM` 방식으로 변경해 재검증 후 제출 |
| 전체 화면 | `USE_FULL_SCREEN_INTENT`를 실제 예약 알람 울림에만 사용. Android 14+ `canUseFullScreenIntent()` 확인. 불허 시 소리·알림과 사용자 탭 진입, 앱 활성 시 내부 전환. 잠금 해제 상태에서 heads-up만 나올 수 있음을 수용 | Play Console 선언, 핵심 알람 기능·사용 흐름·권한 거부 시 동작 증빙 |
| 알림 | API 33+ `POST_NOTIFICATIONS`는 첫 시험/알람 활성화 맥락에서 요청. 채널 차단·알람 음량·DND 정책도 각각 진단 | 거부 시 제한 배지·시험; 자동으로 설정을 되돌리거나 DND를 우회하지 않음 |
| 울림 FGS | 소리/진동 동일 AlarmRingingService. API34+ 진동 전용 systemExempted·FOREGROUND_SERVICE_SYSTEM_EXEMPTED, 실제 오디오는 systemExempted+mediaPlayback/해당 권한. 무음 오디오 루프는 채택하지 않음 | 정확 권한 적격성·유형 선언/조합은 아래 공식 근거, 권한 거부/API29~33·모드 전환·DE 울림은 M0 실기기 spike/Play 제출 검증 |
| 배터리 | MVP는 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 직접 면제 요청을 사용하지 않는다. 제조사별 진단에서 사용자가 설정 페이지를 여는 안내 제공. 면제 없이 먼저 검증 | 시스템 최적화를 존중; 직접 면제 기능은 핵심 기능 장애 증거·정책 적격성 검토 후 별도 결정 |
| 불필요 권한 | 연락처·위치·마이크·광고 ID·전체 파일·화면 위 표시 권한 미사용. 기본 제공 소리만 MVP 지원 | manifest·SDK 권한·네트워크 목적 검사 |

정확 알람의 OS 동작은 [Android 예약 공식 문서](https://developer.android.com/develop/background-work/services/alarms), 제한 권한 적격성은 [Play 민감 권한 정책](https://support.google.com/googleplay/android-developer/answer/16558241?hl=en)을 따른다. 전체 화면/FGS 제출 요건은 [Play 선언 안내](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en), 배터리 직접 면제 제한은 [Doze 공식 안내](https://developer.android.com/training/monitoring-device-state/doze-standby)를 근거로 한다.

FGS 확인 결과: [현재 foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types#system-exempted)는 정확 알람 권한 보유 앱의 systemExempted 적격성·전용 권한/예외를 명시하고, [Android14 유형 안내](https://developer.android.com/about/versions/14/changes/fgs-types-required#system-exempted)는 haptics-only 알람 지속 용도를 명시한다. 진동 전용은 systemExempted, 실제 소리 재생은 [FGS 타입 조합 방법](https://developer.android.com/develop/background-work/services/fgs/launch)에 따라 systemExempted|mediaPlayback을 선언/전달하고 양쪽 적격성을 충족한다. API29~33은 미지원 타입을 전달하지 않고 같은 FGS를 실행한다. 권한 회수/fallback·OEM별 10분 반복·모드 전환/오디오 포커스·잠금 해제 전 재개·Play 심사 허용은 문서 조회만으로 확인되지 않아 M0 spike gate에 남긴다. 불허 경로를 무음 오디오로 우회하지 않고 준비 상태를 제한으로 표시한다.

### 5.3 개인정보·약관·삭제

| 데이터 | 목적 / 접근 / 보유 설계 |
|---|---|
| 인증 UID·이메일·표시 이름 | 인증·지원; 그룹에는 계정 표시 이름만(그룹별 이름 없음). 탈퇴 시 인증 제공자와 서비스 모두 삭제. Google 프로필 사진은 수집하지 않음 |
| 연령 자기 확인·동의 | age16ConfirmedAt·policyVersion만, 실제 생년월일/연령/신분증 미수집. 그룹 공유/행동별 허용·철회 epoch는 현재 설정+최소 감사만 보존. 미확인 로컬 사용자는 서버 프로필 없음 |
| 기기 설치 ID·FCM 토큰·OS/앱 버전·준비 상태 | 배송·진단; 본인과 최소 권한 서버만. 토큰은 암호화·로그 마스킹. 철회 즉시 라우팅 제외, 90일 미접속 기기는 비활성화 |
| 알람 정의·그룹 멤버십 | 일정·접근 제어; 개인은 본인, 그룹은 현재 멤버만. 이름에 민감 내용을 넣지 않도록 안내. 위치·주소·연락처 수집 없음 |
| 회차·본인 응답·원격 effect | 기본 30일·일일 만료, 본인 행동/그룹 적용 분리·공유 OFF면 본인만. 반복 응답 시각은 수면 패턴 추론 가능성이 있어 장기 분석/점수/광고/위치와 결합하지 않음. 배송은 최소 대상/동의 증거만 |
| 진단·보안 로그 | 운영 로그 14일, 식별자를 축소한 보안 감사 90일 설계. 선택적 분석/진단 업로드는 동의 후; 기본 SDK 자동 수집을 포함해 검토 |
| 백업 | 암호화·접근 통제, 최대 30일 후 만료. 삭제 원장은 복원 시 재적용하며 백업의 잔존 범위·기간을 정책에 공개 |

운영 API/DB·기본 백업은 OCI 춘천 홈 리전에 둔다. Firebase Auth/FCM, 향후 APNs·결정된 외부 관측은 별도 처리자/위치이며 국내 VM만으로 국내 처리 완료를 주장하지 않는다. MVP 개발 중 SaaS 전송 없음, 베타 업타임에는 공개 HTTPS 상태만, 향후 대시보드는 PII 없는 시스템 부하/집계 코드만 전송. 보안 감사는 암호화 국내 저장, APNs 키/토큰도 배송 비밀의 삭제/접근 계약 적용.

비로그인 데이터는 서버에 보내지 않는다. 로그인 이전 업로드는 동의받은 알람만 처리한다. 로컬 기록과 서버 기록의 범위를 화면에 구분한다. 앱 내부 계정 삭제와 로그인 가능한 웹 삭제 경로를 모두 제공하고, 앱이 없어도 신청 가능하도록 재인증·계정 복구/지원 경로를 둔다. 이는 [Play 계정 삭제 요구](https://support.google.com/googleplay/android-developer/answer/13327111?hl=en)에 따른다.

탈퇴 수락 즉시 세션·기기·멤버십 접근 철회, 온라인 로컬 예약 정리, 주 저장소·인증 계정은 7일 이내 삭제 목표. 법정 보관이 필요한 항목만 근거·기간을 따로 고지한다. 그룹 소유 알람의 공동 데이터는 유지하되 삭제 사용자의 작성자/응답/별칭은 제거한다. Owner의 소유 그룹은 삭제 요청에서 고른 승계자, 고르지 않았거나 그 사람이 더는 대상이 아니면 3.1 자동 승계 규칙으로 이전하고, 대상이 없으면 그룹 보관·미래 알람 취소; 계정 삭제를 승계자 부재 때문에 막지 않는다(개정 6). 오프라인 단말의 기존 예약을 즉시 원격 제거할 수는 없으며 삭제 완료 화면에 서버 삭제와 단말 정리를 분리한다.

운영 주체는 **사용자 본인·개인 개발자**다. 처리방침에 운영자 실명/표시 주체와 문의 이메일을 기재하고 앱/웹/스토어에서 연결한다. 구체 이름·이메일은 발행 전 입력 작업이며 이 문서에 임의로 만들지 않는다. 국가는 Play/FCM 제공 지역 전체, 계정/그룹 연령은 공통 16+ 자기 확인; 로컬 사용은 제한 없음. 13~15세는 로컬만, 16~17세도 부모/가족 관리 계정 없이 공통 계정 계약 적용. 미성년 가족 계정/보호자 승인 흐름은 향후 범위. 생년월일 수집이나 Google 프로필로 연령 추론하지 않는다.

Play 대상 연령은 13+로 선택하고 아동 대상이 아닌 앱/Families 비적용으로 신고한다. 무연령 로컬 사용은 아동 마케팅·아동 데이터 수집을 뜻하지 않는다. 국가별 아동 정의/Console 실제 audience와 신고 내용 일치 여부를 출시 체크리스트에서 확인하고 변경 필요 시 배포 설정을 갱신한다. 자기 확인은 실연령 증명이 아님을 보안 한계로 기록한다. [Play 대상 연령 설정](https://support.google.com/googleplay/android-developer/answer/9867159?hl=en)

**법률 자문은 필수 작업으로 두지 않고 출시 전 개인정보 체크리스트로 전환한다.** (1) 운영자/문의 이메일·처리 목적/최소 항목·보유/삭제 기간, (2) 처리자 Google Firebase·Oracle OCI와 도입된 외부 서비스, 실제 이전 국가/항목/목적/방식/보유·관련 처리 근거·계약/동의 요건, (3) GDPR/한국 PIPA/CCPA 적용 범위와 열람·정정·삭제·이전/동의 철회 대응·지역별 처리 기한, (4) 앱/웹 재인증 후 계정 삭제·JSON export·요청 상태/문의 경로, (5) Google OAuth 필요 scope만·SDK 자동 전송/수면 추론 데이터 최소화, (6) Play Data safety와 실제 수집 일치·접근 통제/사고 대응을 점검한다. 판매/광고 추적/프로파일링 없음. 법 적용 의무가 공개 문구만으로 충족된다고 간주하지 않는다. [Play 사용자 데이터](https://support.google.com/googleplay/android-developer/answer/10144311?hl=en), [GDPR 공식 원문](https://eur-lex.europa.eu/legal-content/EN/TXT/?uri=CELEX%3A32016R0679), [PIPA 공식 원문](https://www.law.go.kr/법령/개인정보보호법), [CCPA 권리 안내](https://oag.ca.gov/privacy/ccpa)

### 5.4 확정 비용 가정

| 항목 | 예산 가정 | 주의/확인 작업 |
|---|---|---|
| Google Play 개인 계정 | **US$25 1회** | 신원/연락처·기기 확인, 비공개 테스트·프로덕션 승인 별도 |
| 도메인 | **약 US$15/년** | 견적/갱신 가격·세금 확인, 고정 가격 보장 아님 |
| OCI·Firebase Auth(Google)·FCM | 무료 한도 내 운영 | 공용 A1 무료 시간·Object Storage/WAL/요청·인증 정책 실제 계량기 점검; 항상 무료라는 약속 아님 |
| 월 운영비 경보 | **US$10** 예측/실제 초과 알림 | 관측/백업/CI 초과/유료 분리 포함. 경보는 하드 중단/미결 예산 승인 항목 아님 |
| 향후 Apple | **US$99/년** | iOS P1 개발자 프로그램, macOS CI/클라우드 Mac·iPhone 확보 비용 별도 |
| 향후 Desktop 코드 서명 | 공급자 견적에 따라 | Windows 서명·macOS 서명/공증·CI 비용, Apple 계정 중복 계산 방지 |

근거: [Play 등록 요금](https://support.google.com/googleplay/android-developer/answer/6112435?hl=en), [Firebase 가격/무료 기능](https://firebase.google.com/pricing), [Apple 개발자 연회비](https://developer.apple.com/programs/whats-included/). 운영비 OQ는 해결, 실제 과금 감시/선택 기능 견적은 후속 작업이다.

## 6. 시스템 아키텍처

### 6.1 대안과 선정

| 영역 / 대안 | 장점 | 부담 / 판단 |
|---|---|---|
| 클라이언트 B안: Flutter+네이티브 엔진 | UI 공유·기존 경험, 엔진은 네이티브로 안정화 가능 | Dart↔Kotlin/Swift 경계와 서버 도메인 구현이 나뉨. 재설계 가능하나 공통 로직 1벌 목표에 미선정 |
| 클라이언트 이전 안: Kotlin Android+React | Android 생명주기 제어·MVP 단순 | iOS/Desktop·서버의 계획/reducer가 중복되기 쉬움. 개정 1안에서 변경 |
| **KMP+Compose Multiplatform(선정)** | Kotlin 도메인·테스트를 서버/Android/iOS/Desktop에서 재사용, 네이티브 엔진 유지 | Kotlin/Native·Swift 브리지·UX 검증 필요. shared는 UI 비의존, iOS는 SwiftUI 대체 가능 |
| 로컬 DB: Room KMP | Android 생태계·DAO·KMP 지원 | 유효한 대안이나 SQL 기반 원장·CAS·명시적 migration을 우선하여 미선정 |
| **로컬 DB: SQLDelight(선정)** | 공통 SQLite schema·타입 안전 쿼리·트랜잭션, Android/Native/JVM 드라이버 | 플랫폼별 파일 보호·스레드 경계를 검증. 서버 PostgreSQL 저장소로 대용하지 않음 |
| 서버 이전 안: TS/Fastify | REST·웹 생태계 | Kotlin 도메인과 계획/reducer 복제 부담. 미선정 |
| **서버 Kotlin/Ktor JVM(선정)** | shared 도메인 재사용·직렬화 계약 공유 | API+전달 코루틴을 단일 JVM으로 운영하여 공용 VM RSS 절감; JDBC/전송 dispatcher·동시성 제한 |
| 서버 DB: jOOQ | 정교한 SQL·스키마 기반 생성 | 생성 파이프라인 추가 부담. 현 규모에서는 미선정 |
| **Exposed SQL DSL+Flyway(선정)** | Kotlin 트랜잭션·SQL escape hatch, 작은 팀 운영 | CAS 명시, SKIP LOCKED는 필요 시 파라미터 SQL. HikariCP+제한 dispatcher로 JDBC 격리 |
| 인프라 이전 안: GCP 관리형 서비스 | 관리형 확장·백업·장애 운영 | 상주 API/DB 비용·제공자 종속 경로. 대안으로만 기록, 운영 의존 없음 |
| **기존 OCI A1 공용 VM(선정)** | 춘천 oracle-test3의 2 OCPU/12GB 재사용·일반 컨테이너 이식성 | 다른 서비스와 자원·운영 작업 공유를 사용자 승인. 컨테이너 상한·여유분·분리 게이트·SPOF 대응 필수 |
| 자체 Proxmox 운영 | 이미 보유·amd64 개발 편리 | 가정 회선·전원·공개 서비스 운영 부담. 개발·스테이징에 사용, 운영에는 미선정 |
| **React+TypeScript 관리 웹(유지)** | 브라우저 접근·관리 UX | 계획 계산 없음. 보조 울림(개정 7)은 서버가 준 회차 목록(UTC)만 사용, shared를 JS로 복제하지 않고 서버 projection 사용 |

최종 스택: KMP shared+Compose Multiplatform, SQLDelight·Ktor client, Android Kotlin 엔진·향후 Swift AlarmKit/Compose Desktop, React 웹. 서버 Ktor JVM·Exposed/HikariCP/Flyway·PostgreSQL·Firebase Admin Java SDK. 춘천 oracle-test3 공용 ARM64 VM의 앱별 Compose(Caddy/Ktor API+워커/DB), SOPS+age·Object Storage PITR. 관측은 개발 로컬→베타 전 무료 업타임→출시 전 대시보드 결정. 개발/스테이징 Proxmox amd64, SDK/이미지는 안정 버전/digest 고정.

**공통 로직 1벌:** `shared`의 UI 비의존 domain은 정의·IANA/DST 계획·회차 ID·멤버 reducer·revision/멱등/epoch 검증을 소유한다. sync/client/storage는 Ktor client·직렬화·SQLDelight 원장/outbox를 소유하되 서버는 domain/프로토콜만 의존하고 로컬 DB·UI·단말 인증 SDK를 로드하지 않는다. 플랫폼 시간/보호 저장/네트워크/스케줄러는 주입 인터페이스 또는 expect/actual 어댑터로 분리한다. Android/Swift에서 계획 로직을 복제하지 않는다. tzdb 공급자 차이는 규칙 버전·fixture·서버 확정 UTC로 진단한다. 같은 fixture를 서버 JVM·Android·iOS·Desktop에서 실행해 결과를 비교한다. [KMP 코드 공유](https://kotlinlang.org/docs/multiplatform/multiplatform-share-on-platforms.html), [SQLDelight 다중 플랫폼](https://sqldelight.github.io/sqldelight/2.1.0/multiplatform_sqlite/), [Room KMP 대안](https://developer.android.com/kotlin/multiplatform/room)

### 6.2 컴포넌트와 책임

| 컴포넌트 | 책임 / 장애 경계 |
|---|---|
| shared 도메인 | 정의·계획·ID·reducer·동기화 검증. Compose UI/Android Receiver/Swift 브리지/서버가 같은 계약 호출; 플랫폼 UI와 서버 인가는 별도 |
| SQLDelight 로컬 원장 | 정의·epoch·회차 상태·예약 ledger·cursor·오프라인 outbox를 common schema로 저장. DB 커밋 후 OS 예약; Android Direct Boot 최소 저장소는 별도 어댑터 |
| 플랫폼 Alarm Engine | Android: 6.3 네이티브 계약. iOS: Swift AlarmKit 래퍼가 shared 계획/상태 호출. Desktop: 실행 중 로컬 예약·최선 노력. UI는 별도 예약하지 않음 |
| shared Sync Engine | Ktor client HTTPS/SSE, 플랫폼 푸시 어댑터(FCM·향후 APNs), ACK·revision/epoch·큐. WorkManager는 Android 복구 어댑터이며 정시 울림 담당 아님 |
| Ktor API 모듈 | Account/Device·Group/Invite·Alarm/Participation·Occurrence/Action·Sync/Audit, shared domain 재사용. 인가는 서버 전용; 모듈형 단일 서비스 |
| DB·transactional outbox | 정의/행동/이벤트를 같은 트랜잭션으로 확정. 계정별 eventSeq, 기기 ACK, 삭제 원장, 멱등 키 저장 |
| 전달 워커 / DB 작업 큐 | API와 같은 Ktor JVM의 supervised 백그라운드 코루틴. outbox INSERT 트랜잭션의 PostgreSQL NOTIFY를 주 신호로 사용, LISTEN 전용 연결 1개. FOR UPDATE SKIP LOCKED로 due 행 짧게 claim·lease commit 후 전송, 네트워크 I/O 중 DB 잠금 금지. 실패 backoff/lease 복구·eventId 멱등·Firebase Admin Java SDK→FCM(이후 APNs) |
| Web 보조 울림(개정 7) | 전용 Worker 타이머 + 주기 확인, Web Locks로 브라우저당 울리는 탭 1개(리더가 전용 Worker에서 주기적으로 생존 시각을 기록하고 끊기면 다른 탭이 이어받음, 빼앗을 때 올린 리더 epoch로 깨어난 이전 리더는 울리지 못함), BroadcastChannel로 탭 간 상태·로그아웃·계정 전환 공유, 회차 원장(IndexedDB, 키 회차+스누즈 차수, 상태 울림 중·해제·스누즈·멈춤·놓침)으로 같은 차수 한 번·울리던 차수는 10분 안에서 이어 울림·스누즈는 다음 차수. 차수를 시작하기 직전에 서버 상태(휴대폰·그룹 해제/스누즈)와 맞춘다(해제 > 더 늦게 받은 서버 스누즈 > 로컬 스누즈). SSE 이벤트 → 회차 목록 다시 받기. 서버 정시 책임 없음 |
| 실시간 SSE | 활성 클라이언트만 연결. PostgreSQL LISTEN/NOTIFY는 힌트, durable event log+cursor가 권위. 알림 유실 시 재조회; iOS 백그라운드 연결은 유지하지 않음 |
| Caddy / 운영 | TLS·웹 정적 파일·API reverse proxy, 익명화 경량 관측·삭제 작업·PITR·런북. 로컬 울림을 서버 기능 플래그로 중지하지 않음 |

Ktor API+워커 단일 컨테이너에 restart policy·healthcheck·graceful shutdown을 둔다. 코루틴 실패는 supervisor/재시작·경보로 격리, JDBC 풀 초기 최대16개(LISTEN 별도1)·blocking dispatcher 및 전송 병렬4 제한. NOTIFY는 commit 후 깨우는 힌트이며 payload에 개인정보를 싣지 않는다. 시작/재연결 시 due 작업 대사, 유실에 대비 **10~30초 백업 폴링**, bounded batch50; 빠른 제어는 NOTIFY 경로에서 즉시 처리한다. Caddy SSE buffering OFF·heartbeat/cursor 재연결, foreground 단절 시15초 REST 복구. 향후 지속 큐 지연>1초·GC/API 지연 동반 또는 독립 배포/확장 필요가 부하 시험에서 확인될 때만 워커 프로세스를 분리한다. [SKIP LOCKED](https://www.postgresql.org/docs/current/sql-select.html), [NOTIFY](https://www.postgresql.org/docs/current/sql-notify.html), [Exposed 트랜잭션](https://www.jetbrains.com/help/exposed/transactions.html)

작업 큐는 pending/leased/retry/sent/dead 상태·leaseUntil·leaseOwner·attempt·nextAttemptAt을 저장한다. 완료 갱신은 leaseOwner 조건부로 수행하고 재시도 직전 세션/멤버십/TTL 재인가한다. crash 후 중복 전송은 가능하나 기기 reducer는 한 번 적용한다. 영구 실패·만료 명령은 dead로 마감·관측하고 최신 State/snapshot으로 복구하며, 전송 성공은 적용 ACK가 아니다.

### 6.3 Android 네이티브 알람 엔진·공통 시간 계약

1. **정의 → 계획 → 예약:** shared가 AlarmDefinition의 시간대·요일·시작/종료일·scheduleVersion에서 회차를 계산한다. UUIDv5의 고정 namespace·정규화된 `alarmId + scheduleVersion + plannedAt(UTC)`를 사용해 서버/Android/iOS/Desktop의 ID를 같게 만든다. IANA 규칙 해석·DST 선택·정규화는 common domain 1벌, 플랫폼은 계획을 OS에 전달한다. 시간 규칙 변경은 scheduleVersion 갱신, 웹은 계산하지 않는다.
2. **반복:** 반복 정확 API에 의존하지 않고 일회성 예약을 이어 붙인다. 활성 알람별 다음 2회차와 현재 스누즈를 미리 예약하고 Receiver가 시작할 때 다음 회차를 보충한다. 로컬 정의에서 계속 계산하므로 오프라인 기간으로 예약이 만료되지 않는다. 예약 상한·OEM 제약은 부하 시험한다.
3. **예약 API:** 사용자에게 보이는 기상 알람은 `setAlarmClock()` 우선. 별도 내부 시간 작업에만 필요성을 검토해 `setExactAndAllowWhileIdle()` 사용. 정확 권한 부족 시 `setAndAllowWhileIdle()` 등 부정확 대안을 표시하며 5초 정시 KPI 대상과 분리한다. PendingIntent는 회차 식별자별 유일·immutable, 시작 시 DB의 활성/취소/해제 여부 재검사한다.
4. **울림:** Receiver가 로컬/DE 계획을 읽어 같은 AlarmRingingService FGS를 시작한다. 소리 모드는 실제 로컬 오디오+진동, 진동 전용은 오디오 없이 반복 waveform·같은 알림/FSI·10분 종료. API34+ systemExempted 기본/실제 재생 때 mediaPlayback 조합, 부적격·시작/포커스 실패는 기록/제한 안내. 해제·스누즈·timeout은 소리/진동·wake lock을 함께 정리, 무음 미디어 루프 없음.
5. **화면:** 전용 AlarmActivity에 독립 taskAffinity·excludeFromRecents·showWhenLocked/turnScreenOn, 종료 시 finishAndRemoveTask. 백그라운드 Activity 강제 실행은 하지 않고 full-screen 알림을 사용한다. 앱이 활성 상태면 내부 네비게이션 이벤트로 울림 UI에 전환하여 heads-up 강등에도 화면을 놓치지 않는다.
6. **자가치유:** 앱 시작/foreground·푸시 적용·연결 회복·권한 재허용·MY_PACKAGE_REPLACED·시간 변경·BOOT 이벤트마다 원장 대사. WorkManager 고유 작업과 15분 이상 주기 점검은 중복을 막아 실행하되 OS 지연을 허용한다. ledger에는 desired/applied 상태를 기록하고, 현재 권한 검사 및 동일 PendingIntent 재등록으로 복구한다. OS 예약 전체 목록 조회에 의존하지 않는다.
7. **재부팅/Direct Boot:** LOCKED_BOOT_COMPLETED에서 DE의 최소 시각/회차ID/모드/명시 취소 표식으로 재예약. CE 잠금 또는 offline에서는 토큰 만료/원격 탈퇴를 판정하지 않고 DE에 남은 예약을 정시에 울린다. 명시 로컬 해제/로그아웃 등 이미 DE에 반영된 취소는 유지. 부팅 Receiver는 예약만, 실제 alarm 트리거에서 울림 FGS 시작. USER_UNLOCKED·재연결 후 세션/멤버십 확인→공유 sync/제거, CE 미접근 때 group 제어는 보류·본인 행동 DE journal 병합. [Direct Boot](https://developer.android.com/privacy-and-security/direct-boot), [boot FGS 제한](https://developer.android.com/about/versions/15/changes/foreground-service-types)
8. **시간대/DST:** 개인·그룹 모두 기본은 생성 시 선택한 **고정 IANA 시간대**. 여행 중 기기 시간대가 바뀌어도 같은 UTC 순간에 울리고 현지 표시만 바뀐다. 벽시계 02:30이 DST로 없으면 같은 날짜에서 간격만큼 뒤로 이동(예: 03:30), 두 번 있으면 먼저 오는 instant 한 번만 선택. 사용자에게 다음 울림 미리보기를 제공한다. 서버와 단말 tzdb 불일치 시 가까운 확정 회차의 UTC를 우선하고 향후 계획 차이를 진단한다.
9. **시각 수정/지연 복구:** 자동 시각·수동 변경 후 미래 회차만 재계산. 시계가 뒤로 가도 이미 해제/시작한 ID는 다시 울리지 않는다. 예약 순간을 건너뛰었거나 재부팅 뒤 지연된 회차는 최초 시각+10분 이내면 한 번 ‘지연 울림’, 이후에는 누락/미확인 기록 후 다음 회차 예약. 스누즈 카운트다운은 같은 부팅 중 monotonic clock을 쓰고 재부팅 시 UTC fallback을 사용한다.
10. **강제종료:** 시스템 강제종료 상태에서는 푸시·작업으로 우회 복구하지 않는다. 사용자가 다시 실행한 뒤 대사·제한 설명. 최근 앱 목록에서 스와이프, OS 프로세스 회수, 시스템 강제종료를 각각 시험한다. Android 15의 stopped-state PendingIntent 취소를 고려한다. [공식 동작 변경](https://developer.android.com/about/versions/15/behavior-changes-all)

스케줄 변경은 `effectiveAt=서버 수락 시각` 이후 아직 시작되지 않은 회차에 적용하고, 시작/스누즈 회차는 기존 scheduleVersion을 고정한다. 개인 오프라인 편집은 로컬 effectiveAt으로 같은 규칙을 적용하고 서버 수락 시 충돌을 대사한다. 당일 새 시각이 현재보다 미래이면 그날 새 회차를 만들며 `lastTriggeredDate` 같은 알람 단위 전역 중복 플래그는 사용하지 않는다. 삭제도 기존 진행 회차를 닫지 않되 미래 회차는 tombstone으로 취소한다.

### 6.4 동기화·충돌·오프라인 계약

| 항목 | 규칙 |
|---|---|
| 권위 | 공유 정의·멤버십·전역 멤버 상태는 서버 권위. 로컬 예약과 즉시 해제는 단말 권위. 개인 오프라인 정의는 임시 적용하고 서버 확정/충돌을 구분 |
| State 채널 | ALARM_UPSERT/DELETE·PARTICIPATION_CHANGED·MEMBER_STATE_CHANGED·CONSENT_CHANGED·REMOTE_EFFECT_REVOKED·SHARING_CHANGED·DEVICE/SESSION_REVOKED. 상태별 revision/epoch·tombstone/effectiveAt. 원격 effect는 현재 수신 동의 검사 뒤 적용 |
| Command 채널 | STOP_OCCURRENCE / SNOOZE_OCCURRENCE. 해당 화면/서비스의 빠른 반응을 위한 힌트. eventId·occurrenceId·targetUserId·sessionEpoch·membershipEpoch·memberStateRevision·expiresAt 필수. State 없이 미래 정의를 생성하지 않음 |
| 순서·중복 | alarmRevision, participationRevision, memberStateRevision을 별개 비교. 낮은 revision 폐기, 같은 revision/eventId 멱등, 알람 삭제 high-watermark 보존. 명령을 먼저 받으면 해당 상태 revision/최소 표식을 기록하여 오래된 state가 울림을 부활시키지 않도록 함 |
| 충돌 | 정의 수정은 baseRevision 조건부 쓰기. 409일 때 최신/내 변경 비교 후 재적용(양쪽이 바꾼 필드 기본 최신, 기본 조합이 무효면 사용자가 고름); 전체 merge-set·클라이언트 timestamp LWW 금지. 그룹 오프라인 초안은 승인 전 배포하지 않음 |
| 행동 reducer | 동일 사용자·회차에서 DISMISSED는 terminal로 스누즈보다 우선. 서로 다른 기기의 동시 스누즈는 같은 base member revision에 첫 서버 수락 1건만 횟수 증가, 나머지는 409 후 확정 상태로 대사. 자동 종료는 미응답이며 사용자 해제로 취급하지 않음 |
| 동의 기반 fan-out | GROUP 요청의 발신자는 현재 멤버/회차 참여·해당 행동 수신 동의 ON·서버 확정 GROUP 설정 필요. 대상은 같은 회차에 opt-in한 현재 멤버 중 그 행동 허용자만 서버에서 결정, 임의 targetUserIds 금지. 대상별 consentEpoch·정책/진행 상태 검사 후 독립 effect/outbox 생성; 한 대상 실패가 발신자 로컬 행동을 막지 않음 |
| 수신자별 행동 | 원격 스누즈는 서버에서30초 이내 현재 RINGING 실행 증거가 있는 대상만, 단말에서도 ringingCycleId·현재 RINGING 재검사. SNOOZED 연쇄/미래 회차 금지. 대상 간격·총3/원격2 조건부 카운트, 발신자→대상→회차60초 cooldown. 적용 ACK는 새 USER 행동/재-fan-out 아님 |
| 동의 revision / 철회 | 수신 동의는 행동별 consentEpoch. OFF→ON 재동의도 epoch 증가, false 철회는 stale baseRevision 때문에 지연하지 않고 본인 인증+멱등 키로 fail-safe 수락. 로컬 pending revoke는 오래된 true state보다 우선, 서버 commit은 대기 effect 취소/소켓 상태 갱신·워커 재인가. 다른 오프라인 기기는 수신 전 철회를 알 수 없음 |
| effect와 상태 분리 | 자기 행동 상태와 그룹 RemoteEffect를 분리. pending effect로 canonical 자기 상태를 해제 덮어쓰기 금지. 단말은 현재 허용/epoch·유효 회차를 검증해 적용 원장에 기록, effective 상태만 변경. 철회된 미적용 effect는 command/state/snapshot 모두 차단; 이미 적용된 결과는 재울림으로 자동 복원하지 않음 |
| 오프라인 행동 | 본인 stop/snooze·outbox는 DB 원자 기록 후 즉시 실행. GROUP은 서버 도달 후 **action 발생+120초 이내/회차 유효/최신 발신·수신 동의** 때만 최초 fan-out, 지연 만료 요청은 본인 기록만. 멱등 재전송은 기존 대상 집합을 재확장하지 않음. 수신자가 offline이면 TTL 내 전달만 가능, 지난 스누즈/만료 회차로 새 울림 금지 |
| 큐·삭제 | API 429/5xx/timeout은 지수 backoff+jitter, 동일 멱등 키 사용. 401은 재인증, 403/404/410은 terminal로 큐 종료·권한 대사; 삭제된 알람에 부분 쓰기로 부활시키지 않음 |
| 복구 | account eventSeq cursor 증분 동기화. event log/tombstone 보존 30일을 넘긴 cursor는 410 FULL_SYNC_REQUIRED; 스냅샷+기준 cursor를 일관되게 받고 계정 예약 전체 대사. 로컬 해제 원장은 업로드 전 스냅샷으로 덮어쓰지 않음 |
| 세션 | 로그인 때 accountId+설치 ID+sessionEpoch 저장, background 수신도 같은 저장소 사용. 로그아웃은 로컬 epoch 즉시 변경→예약/Direct Boot 표식/토큰 제거→서버 revoke 재시도. 서버 revoke는 끝나지 않은 철회(동의·기기 수신 끄기·응답 공개 끄기)를 모두 보낸 뒤에 보내고, 재로그인 뒤에도 대기 철회가 스냅숏보다 우선한다(개정 6). deviceId 실패 시 추정/새 ID 생성 대신 메시지 보류 |
| 반향·확인 | originDeviceId는 관측용, 자기가 만든 상태도 ACK·revision을 대사. eventId로 중복 송신 방지. API 수락/전송/기기 적용을 구분하고 ACK에는 해당 적용 revision 포함 |
| KMP / 플랫폼 | reducer·revision/멱등/epoch·큐 정책은 shared 1벌. Android의 Direct Boot/WorkManager, iOS의 AppIntent/APNs 처리 기회, Desktop 실행/절전 이벤트는 어댑터. iOS silent push 미수신을 동기화 성공으로 계산하지 않음 |

수신 스냅샷에서 삭제된 정의가 빠져도 이미 시작된 회차의 최소 계획·해제 원장은 만료까지 유지한다. 반면 본인 로컬 opt-out/로그아웃 또는 통신 가능한 잠금 해제 상태에서 검증된 기기/세션 철회는 해당 범위의 현재 울림도 취소하며 사용자 해제 응답으로 위장하지 않는다. 멤버 행동은 회차 시작 당시 참여 증거와 현재 접근권을 함께 검증하여 정의 삭제 후에도 적법한 진행 회차는 본인이 해제할 수 있다.

워커는 claim 뒤 전송 직전에도 현재 동의 epoch/멤버십을 확인한다. 수신은 로컬 동의/철회 원장을 다시 검사하므로 이미 FCM에 넘긴 명령의 회수가 불가능해도 해당 기기에서 stale 적용을 차단한다. snapshot은 본인 상태와 현재 허용된 RemoteEffect만 전달하며 철회된 effect를 ‘최신 멤버 상태’로 우회 적용하지 않는다. 그룹 공개 OFF는 fan-out 허용 여부와 무관하고 적용 ACK/개별 수신 상태를 발신자에게 공개하지 않는다. 발신자는 집계 수락/대기만 확인, 비공개 수신자의 행동/기상 여부를 단정하는 추가 정보 제공 금지.

FCM 우선순위: ALARM_UPSERT/DELETE 등 일반 State는 **NORMAL**. 현재 울리는 Android 회차의 STOP/SNOOZE는 **HIGH**: 표시 중인 울림 알림/화면을 ‘해제됨’ 또는 스누즈 카운트다운으로 즉시 바꾸고 실제 소리/진동을 중지하므로 사용자에게 보이는 긴급 변경이라는 설계 근거다. 처리 중 추가 네트워크 조회를 기다리지 않는다. 미래 예약/현황/조용한 대기 기기에 HIGH를 남용하지 않는다. 서버의 최근 실행 보고로 현재 울림 대상에 HIGH를 보내되 수신 시 이미 종료됐다면 stale로 폐기하고 가짜 알림을 만들지 않는다. 이는 [FCM 사용자 가시성 정책](https://firebase.google.com/docs/cloud-messaging/android-message-priority)에 따른 설계 판단이며 정책 승인/3초 보장 자체는 아니다. 실제/원래 priority·가시 변경 여부·강등/미도달을 계측한다. 네트워크 연결+현재 울림 Android만 원격 KPI 코호트이고 Doze 미래 일정·DE 제약·offline은 각각 별도 보고한다.

FCM 자립형 본문은 **수신자 본인**의 정의·참여/기기 binding·ownState·현재 유효 RemoteEffect만 포함한다. 타 멤버 응답/현황/목록은 보내지 않고 앱 진입·SSE·REST cursor 증분 조회로 분리한다. 공개 ON 현황도 FCM에 넣지 않는다. UTF-8로 FCM data 키/값을 최종 직렬화해 **3,500바이트 이하**를 검사(4,096바이트 한도 대비 여유), 제목80자 최대 멀티바이트/escaping도 시험한다. [FCM 크기 제한](https://firebase.google.com/docs/cloud-messaging/customize-messages/set-message-type)

20명 그룹의 최악 크기 **예산 예시**: 봉투500+정의700+본인 참여500+ownState200+binding100+단일 effect500+data escaping/여유300=**2,800B/기기 메시지**. 이는 상한 배분 예시이며 실제 직렬화 계측을 대체하지 않는다. 정의에 타인20명×200B=4,000B를 붙이는 구조는 금지. 20명×최대5기기는 최대100개 **별도 메시지**(각≤3,500B)이고 하나의 20명 배열이 아니다. effect는 회차별 별도 메시지·정의와 무제한 합치지 않으며 APNs 추가 시 봉투도 검증한다.

실측 크기>3,500B이면 **SYNC_FETCH_HINT**(eventId/aggregateId/revision/cursor, NORMAL)로 강등하고 인증 REST 증분 fetch를 예약한다. fetch 실패/지연 중 기존 안전 예약 유지·동기화 대기 표시, 자립형 보장은 해당 메시지에 적용하지 않는다. 현재 울림 제어는 최소 compact command(목표≤1,500B)로 먼저 전송; 그래도 상한 초과면 fetch 힌트로 강등하며 원격 KPI 실패/지연으로 기록한다. overflow를 이유로 멤버 현황을 숨겨 싣거나 임의 잘린 정의를 적용하지 않는다.

### 6.5 Web·iOS·Desktop의 역할과 한계

| 플랫폼 | 엔진 / 계약 / 한계 |
|---|---|
| Web(MVP) | React 관리 + 보조 울림(개정 7). 서버 회차 목록(`GET /ring-plan`)·SSE로 갱신, 탭이 열려 있고 브라우저가 탭을 잠재우지 않은 동안만 울림. 해제·스누즈는 이 브라우저(기본) 또는 내 기기 SELF(온라인 전용), GROUP 행동·실행 ACK 없음(웹 그룹 제어는 P2). 알려진 한계: 백그라운드 타이머 지연(1분을 넘을 수 있음, 수치는 M6 측정 뒤 확정), 탭 잠재우기·종료·절전 미울림, 페이지를 새로 열 때마다 소리 허용에 사용자 동작 필요, 모바일 브라우저 미지원 |
| iOS(P1, 26+) | Swift AlarmKit 래퍼가 shared 계획·회차 ID를 예약하고 시스템 action/AppIntent를 shared reducer·SQLDelight outbox로 전달. AlarmKit 권한/NSAlarmKitUsageDescription 필수, 시스템 울림 UI는 정해진 틀의 제목/버튼만 구성. 화면은 SwiftUI, 로직은 shared(개정 6). iOS 26 미만의 일반 알림을 정확 알람으로 제공하지 않음. |
| Desktop(P2) | Windows/Linux/macOS 확정, Windows·Linux 먼저(M10, iOS M9보다 먼저 착수). Compose Desktop+shared 공유 UI·OS별 재생/스케줄 어댑터, macOS 화면 방식(SwiftUI 또는 Compose Desktop)은 M10 착수 시 결정, 실행·깨어 있음 기준 최선 노력. 종료/절전 시 미울림, 복귀 지연 규칙·정시 SLI 제외. 최소 OS/CPU·자동 실행 범위만 후속 결정. |

iOS 전파는 서버 Firebase Admin Java SDK→FCM→APNs이며 APNs 인증키·bundle ID·환경을 분리한다. 백그라운드/silent push는 전달·실행 기회가 보장되지 않으므로 원격 해제 신뢰도가 낮다. 로컬 시스템 해제는 즉시 처리하되 서버 업로드·타 기기 전파는 지연될 수 있고 UI에 ACK 미확인을 표시한다. Android HIGH 우선순위 개념을 iOS에 그대로 적용하지 않는다. 시스템 action 뒤 shared 실행/원장 접근이 제한되면 최소 보호 journal 후 다음 허용 실행 때 대사한다. [AlarmKit 시스템 UI·권한](https://developer.apple.com/videos/play/wwdc2025/230/), [Apple 백그라운드 push](https://developer.apple.com/documentation/usernotifications/pushing-background-updates-to-your-app)

iOS는 시스템 반복 스케줄과 shared의 고정 IANA/회차 의미가 같은지 PoC로 확인한다. 다르면 shared의 UTC fixed 계획을 미리 등록하고 갱신하는 방식을 검증하되, Android처럼 Receiver가 매번 다음 알람을 보충할 수 있다고 가정하지 않는다. 예약 수 제한·보충 기회·오프라인 지원 기간·스누즈 횟수·10분 자동 종료 제어가 P1 출시 게이트다. 미검증이면 기능/지원 범위를 줄이고 명시하며 서버 푸시로 정시 울림을 대체하지 않는다.

**iOS 착수 전제:** 사용자에게 Mac·iPhone이 없다. 빌드/서명은 GitHub Actions macOS 러너 또는 클라우드 Mac, 인증서/프로비저닝·Apple 개발자 계정/러너 비용은 별도 예산으로 마련한다. AlarmKit 실기기 검증용 iPhone(iOS 26+) 최소 1대 확보 또는 실제 iPhone을 가진 TestFlight 베타 참여자를 확보하고 측정 시나리오·결과 수집을 합의해야 한다. 시뮬레이터/CI만으로 알람 신뢰성을 승인하지 않는다. M9 착수의 첫 **1~2주 AlarmKit 스파이크**에서 무음/집중 모드, 잠금화면, 강제종료·재부팅, 시간대/DST, 스누즈·해제, 원격 해제 push 성공률/지연·미수신, 예약 수 한도, UI 커스터마이즈 범위를 확인하고 증거·지원 계약을 확정한다.

Desktop 패키징: Windows MSI/EXE, Linux DEB/AppImage, macOS DMG. 해당 OS CI에서 빌드하고 macOS는 CI macOS 러너를 사용한다. Compose 기본 패키징에 없는 AppImage는 별도 포장·실행/업데이트 검증 경로로 마련한다. Windows 코드 서명 인증서/서명 서비스, macOS Developer ID 서명·공증/Apple 계정 및 러너, Linux 배포 서명·검증 관리 비용을 P2 예산에 포함하고 구체 금액은 도입 시 확인한다. [Compose 배포/서명 공식 안내](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html)

### 6.6 OCI 배치·용량·비용

운영 VM은 기존 **`oracle-test3`**, 홈 리전 **춘천 `ap-chuncheon-1` AD-1**, `VM.Standard.A1.Flex` **2 OCPU/12GB**, aarch64, **Ubuntu 24.04 LTS·Docker 29**, **디스크 96GB 중 약 25GB 사용**, **Tailscale 경유 SSH**로 확정했다. 이 수치는 2026-10-12 사용자 제공 현황이며 이번 문서 개정에서 서버에 접속해 재측정하지 않았다. 다른 기존 서비스와 공용(3552/6052/6055 등 사용 중·현재 메모리 약 1GB)이고 사용자도 공용 사용을 허용했다. 신규 인스턴스/별도 150GB 볼륨을 기본 전제로 하지 않는다.

PAYG 계정 여부 확인과 미전환 시 전환은 **출시 전 후속 작업 체크리스트**이며 사용자 미결 의사결정이 아니다. 회수 면제/무료 혜택 확대는 보장하지 않는다. 비용 계획은 계속 2 OCPU/12GB·월 1,500 OCPU시간/9,000 GB시간 기준이고, 31일 연속 1,488/8,928시간에 같은 계정 추가 A1/교체 사용도 합산한다. 배포 전 현재 디스크·포트·RAM/CPU를 재측정하고 출시 전 PAYG 상태·무료 적용/과금 계량기를 증빙한다.

개정 2의 한도 근거: [OCI 공식 무료 자원](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm), [InfoQ 한도 변경 보도](https://www.infoq.com/news/2026/07/oracle-cloud-free-tier-limits/), [Oracle 커뮤니티 공지](https://community.oracle.com/customerconnect/discussion/970310/oci-always-free-updated-ampere-a1-compute-allocation). 커뮤니티 본문은 개정 2 조회에서 접근하지 못했다. [Oracle 가격표](https://www.oracle.com/cloud/price-list/)와 무료 문서의 PAYG 표기 차이는 출시 전 계정/지원 확인 작업으로 처리한다. **4 OCPU/24GB 무료 운영을 전제로 하지 않는다.**

아래는 **공용 전제의 12GB/2 OCPU 예산**이다. 신규 컨테이너 RAM은 mem_limit 후보, CPU는 cpus 후보이며 RAM은 RSS/native를 포함한다. 기존 서비스 약 1GB만 빼고 나머지를 앱에 모두 할당하지 않는다.

| 용도 | RAM 예산 | CPU 상한/예약 | 운영 설정 / 근거 |
|---|---|---|---|
| PostgreSQL | 3.0GB | 0.60 | shared_buffers 초기 0.5GB, work_mem 4MB·쿼리/풀 제한 |
| Ktor API+전달 워커 단일 JVM | 2.0GB | 0.55 | 힙 약1.25GB+native/스레드0.75GB, HTTP/SSE·전송 코루틴 공동 상한 |
| Caddy | 0.15GB | 0.10 | 앱 TLS/웹/SSE, 기존 80/443 충돌 사전 확인 |
| 경량 관측 여유 | 0.10GB | 0.05 | 개발은 로컬 집계만; 외부 agent 필요 시 출시 전 재측정/배치 결정 |
| pgBackRest 작업 버스트 | 0.50GB | 0.10 | 저병렬 압축/업로드·기존 서비스 피크 회피 |
| 기존 서비스 보호·증가 여유 | 3.0GB | 0.40 예약 | 현재 약 1GB+증가 여유 2GB. 서비스별 상한 합계를 부하 실측 후 배포 시 합의·설정 |
| OS·Docker | 1.0GB | 0.20 예약 | 컨테이너 아님, swap을 정상 여유로 계산하지 않음 |
| 여유·동적 캐시·일시 버스트 | 2.25GB | 위 예약 안에서 사용 | 기존/앱 예산과 중복 계상 금지 |
| 합계 | **12.0GB** | **2.00 OCPU** | 신규 컨테이너 CPU 합계 1.40, 기존+OS 예약 0.60; 실측 미충족 시 분리 |

**모든 컨테이너에 mem_limit/cpus 상한**을 두며 재시작 때도 유지한다. 기존 서비스의 현재 피크가 예약보다 크면 임의로 강제 축소하지 않고 신규 앱 배포를 보류·전용 VM으로 분리한다. GPU/빌드 작업은 운영 VM에서 하지 않는다. 배포는 프로젝트별 Compose 이름·볼륨·네트워크를 격리하고 기존 포트 3552/6052/6055 등을 앱에서 사용/변경하지 않는다. 신규 앱은 Caddy 80/443만 공개, DB/Ktor/exporter는 비공개; VM 전체 기존 서비스의 공개 포트 정책을 이번 앱 배포가 임의로 바꾸지 않는다.

디스크는 기존 96GB(사용 약 25GB·잔여 약 71GB)를 공유한다. 앱 초기 상한 후보는 DB 15GB·WAL/spool/backup 임시 5GB·앱 이미지/로그 5GB로 총 25GB, 외부 Object Storage에 장기 백업 저장. 기존 데이터 증가와 여유 공간을 별도 확보하고 사용률 70% 경고/80% 배포 보류·증설/분리, WAL 적체 경보·이미지/로그 rotation 적용. 기존 서비스 볼륨/이미지에 prune·restore를 일괄 적용하지 않는다.

**전용 VM 분리 트리거:** (a) MemAvailable 2GB 미만이 15분 지속 또는 memory PSI some avg60≥1%가 15분 지속, (b) host/cgroup OOM 또는 지속 swap-in/out, (c) CPU≥70%가 15분 지속하며 API/전파/기존 서비스 지연 악화, (d) 기존 서비스의 보호 예산 초과, (e) 베타 활성 사용자 500 DAU 도달 시 분리 재평가·1,000 DAU 수용 전 공용 동시부하 재검증. 출시 게이트에서 독립 복구/패치가 불가능하거나 자원/SLI·기존 서비스 영향 시험 실패이면 전용 VM 분리가 필수다. 공용 허용은 무조건 공용 출시 승인이 아니다.

관측 시점은 확정: **MVP 개발(M0~M5)은 외부 SaaS 미사용**, 제한된 로컬 로그·호스트/컨테이너 메모리/CPU·JVM/DB/큐/WAL 집계로 점검한다. **M7 베타 시작 전** 무료 외부 HTTPS 업타임 체크를 도입하여 VM 장애를 독립 탐지한다. **M7 출시 전** 지표 대시보드를 Grafana Cloud 무료 등 PII 없는 SaaS 또는 Proxmox 경량 대안 중 결정하고 경보·보존·운영 계정·추가 agent 예산을 검증한다. 공용 VM에 full Prometheus/Grafana/Loki 상주 금지, exporter 포트 비공개. 로그 14일·보안 감사 90일 유지, 대시보드 도입 전 월 SLO용 집계도 국내에 보존한다. [관측 후보 무료 플랜](https://grafana.com/pricing/), [경량 수집기 후보](https://grafana.com/docs/alloy/latest/)

비용 가정은 ‘무료 한도 내 compute/볼륨 + Object Storage·WAL·요청·초과 백업·도메인 등 소액 유료 가능’이다. 30일 보유 백업이 무료 저장 범위에 들어간다고 보장하지 않는다. 낮은 트래픽에도 archive_timeout으로 WAL 양·요청이 늘 수 있어 압축 후 실사용으로 견적한다. PAYG 상향·외부 관측 유료 전환·복구용 중복 VM·egress는 추가 비용; 무료 정책 변경 때 자동으로 사용량을 줄여 데이터/알람 신뢰성을 훼손하지 않는다.

### 6.7 백업·복구·이전·확장

**공용 VM SPOF 수용:** Ktor API+워커·DB·Caddy뿐 아니라 기존 서비스도 호스트·디스크·패치/재부팅 장애를 공유한다. 적용된 Android 예약은 유지되나 공유 변경·초대·로그인·원격 전파는 저하된다. iOS도 등록된 계획만 유지한다. 자동 보안 패치의 서비스 재시작·Docker 업데이트·재부팅은 기존 서비스 영향 목록/점검 창/백업/롤백 확인 후 수행한다. 앱 배포는 해당 Compose 프로젝트만 다루고 호스트 재부팅·전체 볼륨 rollback을 앱의 일상 복구로 쓰지 않는다. 독립 복구가 필요하면 6.6 전용 VM 분리 게이트 적용; HA/RTO 보장 없음.

| 항목 | 요구 계약 |
|---|---|
| PITR | pgBackRest 선정(WAL-G 대안): 주간 full·일간 differential·지속 WAL archive→OCI Object Storage S3 호환 endpoint, repository 암호화. 최근 21일 PITR 목표, 연결된 백업/WAL도 최대 30일 내 만료. archive_timeout 초기 60초, archive 지연 2분 경고·5분 초과 RPO 위반 경보 |
| 블록 백업 | 현재 공용 96GB 볼륨 주간 백업·최대 4개 후보·최대 30일 보유. 기존 서비스 데이터도 포함되므로 접근/보존 책임 확인. 앱만 복구할 때 전체 볼륨을 덮어쓰지 않고 격리된 볼륨/VM에 복원해 선별 검증; PITR 대용 아님 |
| 외부 철회 원장 | 삭제·세션·그룹 행동 동의 철회 epoch 최소 journal을 외부 Object Storage에 암호화 90일. 철회 즉시 로컬/서버 차단 후 외부 확정 상태 추적. 복원은 최신 취소 재적용·불명확 GROUP effect fail-closed/재동의 전 금지, 이전 허용/명령 부활 금지 |
| 복구 런북 | 외부 경보 확인→Ktor API+워커 중지·영향 공지→VM 또는 대체 x86 VM 확보→SOPS 복호화/이미지 digest 재현→백업/WAL PITR→삭제/철회·계정 epoch 재적용·필요 시 모든 서버 세션 재인증→만료 큐 폐기/유효 큐 대사→HTTPS/SSE/FCM·기기 sync smoke→개방. RPO 5분/RTO 4시간 실측 기록 |
| 리허설 | 분기별 격리 환경 복원, 출시 전 최소 1회 VM 완전 소실+새 VM 복구. pgBackRest 암호화 키·SOPS 복호화 키는 VM 밖 보관, 백업 check/복원 가능 시점 정기 확인 |
| 이식성 | API/워커·Caddy·PostgreSQL·백업 도구의 arm64/amd64 이미지 manifest·digest 검증. IaC(예: OpenTofu)·Compose·비밀 bootstrap·DNS·DB restore 런북을 버전 관리. CPU 변경 DB 이전은 검증된 dump/restore 또는 호환 확인 후 backup restore; raw volume 복사만으로 동등성을 가정하지 않음 |
| 확장 순서 | 공용 보호 게이트 실패 시 앱 전용 VM 분리 우선 → PAYG 유료 사양 상향 → OCI 관리형 PostgreSQL 등 DB 분리 → API 다중화. 다른 클라우드 x86도 multi-arch/IaC/런북으로 이전, 기존 서비스는 원래 VM에서 유지 |

Object Storage와 볼륨 백업은 VM과 장애 경계가 다르나 동일 리전/tenancy 장애까지 해결하지 않는다. 교차 리전/계정 복제는 비용·개인정보 검토 후 별도 결정. OCI가 A1을 확보하지 못할 경우 대체 VM을 유료로 쓸 수 있도록 런북·이미지를 유지한다. [pgBackRest PITR/S3 저장](https://pgbackrest.org/user-guide.html), [OCI S3 호환 API](https://docs.oracle.com/en-us/iaas/Content/Object/Tasks/s3compatibleapi.htm)

## 7. 데이터 모델·API·이벤트

### 7.1 엔티티와 불변조건

시간은 UTC RFC3339, 시각 반복은 localTime+IANA zoneId, 날짜는 해당 알람 시간대의 ISO 날짜를 사용한다. IDs는 UUID, revision/eventSeq는 64비트 정수이나 JSON에서는 십진 문자열로 전송하여 JS 정밀도 손실을 막는다. 아래 필드는 핵심 스키마이며 인증 비밀은 별도 저장한다.

| 엔티티 | 주요 필드 | 제약 |
|---|---|---|
| User | id, authSubject, displayName, uiLanguage, formatLocale, displayZoneId, age16ConfirmedAt, agePolicyVersion, termsVersion, privacyVersion, accountEpoch, deletionStatus, createdAt | 16+ 확인 없는 서비스 계정/그룹 사용 금지. DOB/실연령 미보관, 언어/형식/시간대 독립; local-only User 생성 없음. displayName은 모든 그룹 공통(그룹별 이름 없음) |
| Device / DeviceSession | id, userId, installationId, platform, alarmEnabled, capabilities, engineVersion, planAlgorithmVersion, tzdbVersion, sessionEpoch, pushTokenCipher, pushEnvironment, lastSeenAt, revokedAt | userId 불변; 플랫폼 ANDROID/IOS/DESKTOP/WEB·Web alarmEnabled=false(웹 보조 울림은 alarmEnabled와 별개인 브라우저 로컬 설정, 개정 7). 활성 알람 기기≤5(계정 잠금 직렬화), 설치 멱등·자동 축출 없음. 공개키 불필요; iOS26+/AlarmKit·Desktop bestEffort |
| Group | id, name, color, ownerId, revision, archivedAt | 이름 1~60자, color 0~5 정수(서버 저장, 모든 클라이언트 같은 색), active Owner 정확히 1명; Owner 변경(직접 넘기기·자동 승계·삭제 시 지정)은 원자적 |
| Membership | groupId, userId, role, membershipEpoch, shareResponse=false, shareRevision, joinedAt, removedAt | UNIQUE; 응답 공개는 그룹별 멤버 본인만 수정, 재가입 false·새 epoch. 조회 시 현재 shareResponse 적용. 자동 승계 순서는 role(Admin→Member)·joinedAt, 제외 판정은 계정 삭제 진행·사용자 기기/세션 lastSeenAt 최댓값 30일(3.1). 그룹별 표시 이름 필드 없음 |
| Invite | id, groupId, codeHmac, expiresAt, maxUses, usedCount, revokedAt, creatorId | 서버 생성·해시만 저장; 유효 기간 24시간 기본, 최대 7일; 사용 횟수 트랜잭션으로 제한 |
| AlarmDefinition | id, scope, ownerUserId/groupId, title, enabled, localTime, weekdays, zoneId, startDate/endDate, revision, scheduleVersion, effectiveAt, updatedAt, updatedBy, deletedAt | scope에 맞는 소유 필드 정확히 하나; 제목 1~80자; 반복은 요일 비트셋 또는 일회성 날짜; null 의미 API 명시. updatedBy는 409 비교 화면의 수정자 표시 이름으로만 내보냄(개정 6) |
| Participation | alarmId, userId, optedIn, revision, membershipEpoch, snoozeMinutes, dismissScope=SELF_DEVICES, snoozeScope=SELF_DEVICES, allowRemoteDismiss=false, allowRemoteSnooze=false, dismissConsentEpoch, snoozeConsentEpoch, consentChangedAt | 본인만 수정, 행동별 동의/범위 분리. GROUP에는 발신자 해당 허용 ON 필요; OFF 시 scope SELF로 원자 축소, 재동의 새 epoch·개인 알람 SELF만 |
| DeviceAlarmBinding | deviceId, alarmId, enabled, revision | 자기 기기만 수정, 해당 알람 접근권+사용자 참여 필요 |
| Occurrence | id, alarmId, scheduleVersion, plannedAt, localDate, expiresAt, status | 결정적 ID·계획 불변, 서버 미생성이라도 검증된 정의에서 계산해 upsert; 취소된 회차 재생성 금지 |
| MemberOccurrenceState | occurrenceId, userId, ownState, ownSnoozeUntil, ownSnoozeCount, revision, actionAt, receivedAt | 자기 USER 행동 기록, 원격 적용과 분리·타인 직접 쓰기 금지. 전체 스누즈 상한은 MemberActionGate에서 own+group 합계 관리 |
| RemoteEffect | id, originActionId, actorId(serverOnly), targetUserId, occurrenceId, type, targetConsentEpoch, targetActionRevision, snoozeUntil, snoozeCount, expiresAt, effectRevision, status=PENDING/APPLIED/PARTIAL/REVOKED/EXPIRED | UNIQUE(originActionId,targetUserId,type), 현재 동의 검증·대상별 조건부 스누즈 카운트 소비. 공개 OFF actor 식별정보 수신 payload 제외; 현재 유효 effect만 snapshot |
| MemberActionGate | occurrenceId, userId, actionRevision, snoozeCount, remoteSnoozeCount, lastRemoteActorAt | UNIQUE 회차/사용자. 본인은 snooze_count<3, 원격은 추가 remote_snooze_count<2·RINGING 증거·발신자60초 cooldown 조건부 원자 UPDATE+actionId 멱등 트랜잭션. used/reserved 없음; 같은 effect의 여러 기기 소비1회 |
| EffectApplication | effectId, deviceId, consentEpoch, appliedAt, result | 기기별 멱등 적용·철회 전 적용 이력과 미적용 구분. 실제 적용 후 ACK 유실도 로컬 ledger로 중복 방지 |
| DeviceExecution | deviceId, occurrenceId, status, scheduledAt, startedAt, stoppedAt, reason, appliedRevision, executionSeq, ringingCycleId, reportedAt(server) | UNIQUE 기기/회차; 현재 울림 보고는 활성 FGS가30초 이내 heartbeat. 역순 seq 폐기. 원격 스누즈는 신선한 RINGING 증거와 ringingCycleId를 요구, 수신 시 실제 현재 울림 재검사. 현황 공개는 shareResponse 준수 |
| ActionReceipt / SyncEvent | actionId, actorId, idempotencyKey, requestHash / eventId, userId, eventSeq, aggregateRevision, payload, createdAt | 키별 같은 요청 결과 재사용; 다른 요청 hash면 409; 사용자별 이벤트 순서 트랜잭션 직렬화 |
| DeliveryOutbox / ACK | eventId, deviceId, effectId?, targetConsentEpoch?, priority, status, leaseOwner, leaseUntil, attempt, nextAttemptAt, sentAt, appliedAt, errorCode | outbox INSERT+NOTIFY 같은 transaction·주기 폴링 복구; 전송 전 현재 동의/회차 검사. NORMAL state/HIGH 현재 울림 제어, sent≠applied |
| AlarmPlanProjection | alarmId, scheduleVersion, planAlgorithmVersion, displayZoneId, formatLocale, hourCycle, occurrences{id,plannedAt,localDate,localLabel}, generatedAt | UI 언어와 표시 형식 독립. Web은 서버 계산/형식화만 표시·숫자 날짜 모호성/UTC 일치 검증 |
| 로컬 전용 원장 | localOwnerId, importId, sessionEpoch, alarmRevision, memberRevision, desired/applied schedule, pendingAction, directBootJournal | 로그인 전 ID 유지, 계정별 namespace, 타 계정 데이터 혼합 금지 |

관계: Group→Membership·AlarmDefinition, AlarmDefinition→Participation·Occurrence, Occurrence→사용자별 State→기기별 Execution. ‘알람 정의’에 오늘의 해제·스누즈·lastTriggeredDate를 저장하지 않는다. 회차 상태는 예정→스누즈/해제/기한 종료이고, 울림 여부는 기기별 Execution으로 분리한다.

effective 상태는 shared reducer가 ownState와 현 기기에 적법하게 적용된 effect 원장으로 계산한다. 원격 적용은 본인 응답을 위조하지 않고 GROUP_APPLIED로 기록한다. MemberActionGate는 서버 접수 트랜잭션에서 카운트 증가+멱등 receipt+effect/outbox를 함께 commit한다. 미적용 철회/만료도 소비한 카운트는 환급하지 않는다(예약/확정 2단계 제거, 지연 명령의 재소비 방지). 원격 소비는 최대2이므로 본인이 아직 직접 쓰지 않은 1회를 타인이 소모할 수 없다. 카운트는 접수 횟수이고 실제 적용 횟수와 구분한다. 오프라인 본인 행동은 로컬 카운트/원장 우선, 재접속 시 원격 충돌을 합쳐 신규 허용을 차단하며 과거 본인 실행을 롤백하지 않는다. 동시 오프라인 기기의 선실행 총합은 서버가 사전에 막을 수 없으므로 제한을 공개한다.

### 7.2 API 계약

인증된 Ktor `/v1` HTTPS API만 공유 데이터를 변경한다. 네이티브 앱은 Ktor client+Firebase ID token 검증+기기 세션, 웹은 토큰 교환 후 HttpOnly/Secure/SameSite 세션과 CSRF 보호를 사용한다. 서버 Firebase Admin Java SDK가 토큰을 검증한다. shared Kotlin serialization DTO/OpenAPI 계약을 사용하고 웹 타입은 계약에 맞춰 검증하고 자동 생성은 P1로 두되 계산/reducer를 복제하지 않는다. userId/role은 서버에서 결정. 쓰기 Idempotency-Key·변경 baseRevision 필수, 페이지 기본 50·최대 100개.

| API | 주요 입력 → 결과 / 인가 |
|---|---|
| POST /account/enroll; PATCH /account/preferences | Google ID token·age16Confirmed=true·정책 버전 → 서비스 User; false/미제공이면 403 AGE_REQUIRED. locale/displayZoneId 본인 수정. ID token만으로 enroll/그룹 권한 부여 금지 |
| POST /devices; PATCH /devices/{id}; DELETE /devices/{id} | 본인 설치ID·플랫폼/capability·토큰·수신 선택 → server device/session. userId 불변·동일 설치 멱등, 계정별 직렬화로 활성 알람 기기 5대 초과 422 DEVICE_LIMIT_EXCEEDED. 자동 축출 없이 명시 철회 화면, Web alarmEnabled=false |
| POST /imports | importId·localAlarmId·정의 → 서버 id/revision 매핑; (user,importId,localAlarmId) 멱등, 원본 로컬 예약 유지 |
| POST /groups; PATCH /groups/{id} | 이름·color(0~5)/baseRevision → group; Owner/Admin의 허용 필드만 |
| POST /groups/{id}/invites; POST /invites/accept; DELETE /invites/{id} | 만료/상한 또는 초대코드 → 초대/멤버십; 생성·회수 Owner/Admin, 수락은 로그인 세션+rate limit(재인증 없음, 개정 6). 링크는 `https://larmu.app/invite#<token>`이며 토큰은 fragment에만 두고 preview/accept 본문으로 보낸다 |
| PATCH /groups/{id}/members/{uid}; DELETE /groups/{id}/members/me; GET /groups/{id}/succession-preview | role 또는 탈퇴 → 새 membershipEpoch. role=OWNER는 Owner만, 고른 현재 멤버에게 즉시 이전(이전 Owner는 Admin, 수락 단계 없음). Owner 탈퇴는 successorUserId(선택, 무효면 422 SUCCESSOR_NOT_AVAILABLE) 또는 3.1 자동 승계, archive=true면 보관 후 탈퇴. 새 Owner에게 알림 신호; Admin은 Owner 변경 불가. 자동 승계 대상은 Owner 전용 미리보기로만((Owner, 그룹)별 24시간 유지·멤버 구성 변화 때만 재계산·사용자당 시간 20회, GroupDto·열람·내보내기에 없음) |
| POST /alarms; PATCH /alarms/{id}; DELETE /alarms/{id} | 정의·baseRevision → revision/scheduleVersion/effectiveAt; 개인 본인, 그룹 Owner/Admin |
| GET /alarms/{id}/plan; GET /today | displayZoneId/formatLocale/hourCycle·기간≤31일 → 동일 UTC/ID·각 로캘 표시 projection; Web 계산 금지 |
| PUT /groups/{id}/members/me/sharing | shareResponse/baseShareRevision → 본인 공개 설정·revision, OFF 즉시 이후 조회/스트림 필터·다른 멤버 변경 금지 |
| PUT /alarms/{id}/participation; PUT /devices/{id}/alarm-bindings/{alarmId}; GET /alarms/{id}/devices | 본인 opt-in/간격/행동별 scope·allow/baseRevision → epoch/설정, 신규 허용은 최신 CAS·명시 동의(CAS는 participation revision 단위로 보수 유지: 다른 기기의 binding·간격 변경도 충돌로 봄, 개정 6); 타인 지정 금지. opt-out은 원격 수신 동의 철회를 함께 수행. Web 세션의 동의 켜기·범위 넓히기는 403 WEB_GRANT_NOT_SUPPORTED. 본인 기기별 적용 상태(UNKNOWN 포함) 조회 |
| POST /alarms/{id}/consents/revoke | 본인 type=DISMISS/SNOOZE/BOTH·멱등 키 → 현재 허용 false/epoch 증가·scope SELF·대기 effect 취소. stale baseRevision로 철회 거절 금지. 웹은 범위·수신 동의를 이 철회로만 바꾸고 켜기는 Android 앱에서만(개정 6, 서버도 Web 세션의 켜기를 거부) |
| GET /ring-plan | from(기본 now−60분)·to(기본 now+48시간, 최대 7일)·displayZoneId/formatLocale/hourCycle → userId(다른 계정 응답은 웹이 버림)·본인 개인 알람 + opt-in한 그룹 알람의 회차(서버 계산, 상태 ownState·snoozeUntil·유효 그룹 effect `remoteStopped{type DISMISS/SNOOZE, until?}`(철회돼도 해제·멈춤은 되돌리지 않고 받은 스누즈 until은 유지), lateRingUntil·expiresAt 포함, serverNow·cursor, 타 멤버 정보 없음). 웹 보조 울림용(S1-c, 개정 7) |
| POST /occurrences/{id}/actions | 등록·활성 Android 기기 세션, 그리고 Web 세션의 SELF만(개정 7, 온라인·CSRF, 시작~만료 사이 회차만·baseMemberRevision 필수·탭 간 같은 actionId), actionId·type·requestedScope·baseMemberRevision·clientActionAt → 본인 상태/대상 effect 접수. Web 세션의 GROUP은 403 WEB_ACTION_NOT_SUPPORTED; targetUserIds 금지. 원격 스누즈 대상별 RINGING/주기·총3/원격2/60초 검사 |
| GET /groups/{id}/occurrences; GET /history/me | 날짜·cursor → 현재 멤버에게 허용된 현황 / 본인 기록; 공유 OFF 멤버의 행은 내려주지 않고 비공개 인원 수(hiddenCount)만(개정 6) |
| GET /sync?cursor=…; GET /sync/snapshot; GET /events | 증분 state/command·cursor / 일관된 snapshot / SSE; 세션·현재 인가마다 필터링 |
| POST /sync/acks | eventId·appliedRevision·실행 seq/status/ringingCycleId → ACK/현재 울림 보고; 등록된 본인 활성 Android 기기만·Web403 WEB_ACTION_NOT_SUPPORTED(개정 7에도 유지: 웹 보조 울림은 실행·적용 ACK를 보내지 않음). 서버 수신시각·수신자별 적용 증거 |
| POST /sessions/revoke; POST /account/deletion; GET /account/deletion | 세션 철회 / 최근 재인증·소유 그룹별 승계자(선택) → 즉시 revoke·소유 그룹 승계 또는 보관·202 jobId / 처리 상태. 고른 승계자가 그 사이 대상이 아니게 되면 자동 승계로 대체하고 삭제를 막지 않음 |
| GET /account/data; POST /account/export; GET /account/export/{jobId}; PATCH /account/profile | 열람/JSON portability job·본인 정정 → 재인증·본인 범위/기한·다운로드 수명 15분. 다운로드도 최근 재인증 창(10분) 안이어야 하므로 10~15분 사이 다시 받기는 재인증을 거친다(개정 6). 실패 job은 422 EXPORT_FAILED, 상태는 재인증 없는 상태 전용 경로로 본다. 타인 개인 기록·토큰·권한 비밀 제외. profile의 displayName은 모든 그룹에 쓰는 이름 |

action API는 계획/회차·본인 참여·시작/만료를 검증한다. SELF는 기존 규칙, GROUP는 서버 확정 actor scope/동의와 모든 대상 현재 참여/동의 epoch를 검사해 대상별 effect만 생성한다. arbitrary target·미동의자/미래 회차 요청은 거부. 대상별 거부/횟수 소진은 skip, 자기 해제는 타인 실패와 무관. 원격 스누즈는 대상의 최신30초 RINGING 보고/주기·단말 현재 울림, 총3/원격2·동일 발신자60초 cooldown을 검증; SNOOZED/미확인 대상은 skip. 웹은 관리 쓰기와 SELF action에 CSRF를 유지하고, GROUP action·실행 ACK는 서버 플랫폼 인가로 차단한다(개정 7). 오프라인 자기 행동은 30일 안 기록 접수 가능하나 지연 GROUP은 120초 초과/회차 만료 시 타인 fan-out 없음. clientActionAt은 시각 증명이 아니며 서버 범위 검사·rate limit로 남용 방지.

오류: 400 형식, 401 세션, 403 인가, 404 비노출/없음, 409 revision/멱등 충돌, 410 삭제·cursor 만료, 422 정책, 429 상한, 503 일시 장애. 응답은 code/messageKey/requestId/currentRevision(권한 있는 경우)이며 내부 스택·비밀을 포함하지 않는다. 알람 409는 비교 화면용 최신 정의(수정 시각·수정자 표시 이름), participation 409는 최신 participation을 선택 필드로 함께 준다(개정 6). 이미 삭제된 alarm에 대한 지연 행동은 기록 가능 여부를 검증하되 정의 upsert 금지. 멱등 receipt는 30일 보존, 만료된 제어 요청은 실행하지 않는다.

### 7.3 메시지 스키마

전송 계약이며 구현 코드는 아니다. FCM data는 문자열 값·payload는 JSON 문자열; API/SSE는 같은 도메인 DTO에 수신 경로별 projection을 적용한다. **keyId/signature 및 기기 공개키 없음**.

| 봉투 필드 | 타입 / 의미 |
|---|---|
| schemaVersion / eventId / channel / type | integer / UUID / STATE 또는 COMMAND / 이벤트 종류 |
| planAlgorithmVersion / engineCapabilities | 계획 규칙/지원 기능; 미지원은 UNSUPPORTED ACK·복구 |
| targetUserId / targetDeviceId / sessionEpoch | UUID / UUID / decimal-string; 대상 설치/세션 불일치 거부 |
| groupId / membershipEpoch | UUID 또는 null / decimal-string 또는 null; 탈퇴/재가입 격리 |
| aggregateId / aggregateRevision / eventSeq | UUID / decimal-string / decimal-string; revision/cursor 대사 |
| effectId / originActionId / source / targetConsentEpoch | SELF 또는 GROUP_REMOTE, 원본 행동/대상별 행동 동의 epoch; 현재 동의 불일치 미적용 |
| issuedAt / effectiveAt / expiresAt / payload | UTC 시각 및 아래 타입별 본문; 제어 TTL/회차 만료 검사 |

타입별 본문·전송 경로:

| 타입 | 본문 / 적용 / 우선순위 |
|---|---|
| ALARM_UPSERT | 본인 정의/계획 버전·participation(참여/revision/간격/행동별 scope·allow·consentEpoch)·binding·ownState·최소 유효 effect; NORMAL |
| ALARM_DELETE | alarmId/revision/deletedAt/effectiveAt·미래 예약 tombstone, 진행 회차 유지; NORMAL |
| MEMBER_STATE_CHANGED | 수신자 본인 회차/ownState/스누즈 카운트/revision만 FCM NORMAL. 타 멤버 현황은 공유 인가된 REST/SSE만 |
| STOP_OCCURRENCE | 회차/target/revision/source/effectId/consentEpoch/TTL·현재 울림 HIGH, 그 외 복구 NORMAL. 표시 중 알림/화면 변경→실제 정지·본인 응답 위조/재-fan-out 없음 |
| SNOOZE_OCCURRENCE | 대상 snoozeUntil/snoozeCount/remoteSnoozeCount/actionRevision/ringingCycleId·현재 울림 HIGH. GROUP_REMOTE는 RINGING/동의/주기 검사 후 재예약; SNOOZED 연쇄 금지 |
| CONSENT_CHANGED / REMOTE_EFFECT_REVOKED / SHARING_CHANGED | 본인 허용/epoch 또는 revoked effectId, pending revoke 우선·현황 캐시 제거; NORMAL, 타 멤버 현황 필드 제외 |
| SESSION_REVOKED / PARTICIPATION_CHANGED | 대상 epoch/참여 전체 본인 state; NORMAL. 잠금 해제 전/통신 불가 시 추측 제거 금지·명시 검증 후 예약 제거 |
| SYNC_FETCH_HINT | aggregateId/revision/cursor/reason=PAYLOAD_TOO_LARGE, 정의/타인 상태 없음; NORMAL·인증 REST fetch·기존 예약 유지 |

제어 TTL≤120초·회차 만료 이내, 스누즈는 추가 snoozeUntil 이내. 원격 스누즈 effect는 현재 울림 주기에서만 적용하며, snapshot/state 복구도 같은 동의/현재 울림 guard를 우회하지 않는다. 과거에 해당 기기가 이미 적용한 스누즈는 로컬 ledger로 복구한다. 다른 기기의 본인 직접 스누즈는 SELF 상태 복구 계약을 유지한다. 일반 정의 TTL≤24시간·revision/scheduleVersion 비교 후 대사, event log30일 뒤 full snapshot. 그룹 effect 별도 메시지·3,500B 검사/초과 hint는6.4 동일. ACK=RECEIVED/APPLIED/UNSUPPORTED/STALE/FAILED, 실제 정지는 실측으로 확인한다.

POST /sync/acks는 등록 Android 세션의 실행 seq/ringingCycleId/status를 함께 받으며 reportedAt은 서버 시각. 시작/상태 변경 즉시, 울리는 동안20초 간격으로 보고하되 통신 실패 때 울림을 막지 않는다. 30초 신선도는 원격 스누즈의 보수적 접수 조건이며 private 실행 보고는 본인/서버만 조회한다. 클라이언트 허위 보고만으로 타인 동의/횟수 인가를 우회할 수 없다.

TLS+FCM 발신 인증+서버 인가+대상/revision/epoch 검증을 MVP 신뢰 경계로 둔다. E2E 암호화는 없고 서버도 정의를 읽는다는 점을 처리방침에 명시한다. 타 푸시 경로/중계 사업자 추가 등 신뢰 경계 변경 또는 위협 분석에서 별도 무결성이 필요할 때만 메시지 서명/키 운영을 재검토(P2). 계정 제한 중에도 재인증한 본인 권리 열람/삭제 제공. 계획/reducer 공통 JSON fixture는 서버/Android/향후 iOS/Desktop 동일 결과, 웹은 projection 렌더링만 검증한다.

## 8. 보안 모델

| 경계 / 위협 | 통제 |
|---|---|
| 인증·기기 위장·연령 | Google 단독 MVP·Firebase token+서비스 User 16+ 확인/정책 버전·기기 세션 검사. Firebase 인증만으로 그룹 사용 불가. 최근 재인증 유지, 자기 확인은 실연령 증명 아님·확인된 정책 위반 계정 정지/삭제 문의 흐름 |
| 인가 / IDOR | 매 요청·이벤트 구독에 현재 user/device/group membership 검사. 사용자 제공 ownerId/role 무시. 필드 allowlist·불변 소유권·서버만 멤버십 변경. SQL 파라미터화·제약 및 통합 테스트 |
| 기기 신뢰 | FCM 토큰은 전달 주소이며 인증 수단 아님. Firebase 재인증+서버 발급 기기 세션으로 소유권 검증, 계정 전환 새 sessionEpoch. 공개키/메시지 키 바인딩 없음·타 계정 outbox 전송 금지 |
| 초대 열거·재사용 | 128비트 무작위 링크 토큰, 서버 HMAC 저장·만료·회수·제한 사용. 토큰은 URL fragment(`https://larmu.app/invite#<token>`)에만 두어 요청 경로·프록시/CDN 접근 로그에 남지 않게 하고(App Links는 경로 `/invite`만 매칭), 코드/URL 토큰 로깅 금지, 인증 사용자·IP별 실패 제한. 단순 6자리 숫자코드 미사용. 초대로 Admin 권한 자동 부여 금지 |
| 푸시 재전송·조작 | HTTPS TLS·FCM 프로젝트 발신 인증/서버 자격 보호·서버 인가·대상 세션/멤버십/동의 epoch·revision·회차/TTL 검증. 메시지 자체 서명/키 회전은 MVP 제거: 이 신뢰 경계에서 중복·stale 제어에 충분, 클라이언트 상주 비밀/추가 키 운영을 줄임. 서버 침해 방어/E2E 보장은 아님 |
| 로그아웃 누수 | 로컬 세션 폐기와 예약/Direct Boot 정리가 우선. 서버 revoke 실패는 비밀 없는 pending revoke로 재시도; 이전 푸시여도 epoch 불일치 시 거부 |
| 오프라인 철회 한계 | 서버에서 탈퇴·기기 철회 시 라우팅·조회 즉시 차단. 단말이 영구 오프라인이면 기존 일정 제거는 보장 불가; 연결 시 권한 snapshot으로 제거. 보안을 위해 무조건 만료시키면 오프라인 울림을 잃으므로 로컬 예약에는 짧은 인증 lease를 적용하지 않음 |
| Web / 공급망 | HttpOnly 세션·CSRF·CSP(`worker-src 'self'`)·출력 escape·정확 CORS allowlist, 초대 화면 Referrer 제한. 웹 보조 울림(개정 7): 알림 권한은 사용자 동작으로만 요청, 서비스워커 Push 없음, 로그아웃·세션 만료·계정 전환 때 모든 탭에 알려 브라우저의 회차 캐시·원장 삭제·울림 중지, 알림 본문은 알람 이름만. lockfile·SBOM·취약점 점검·서명된 AAB·Play App Signing |
| 운영 접근 | oracle-test3는 Tailscale 경유 SSH·키 전용·접근 ACL 최소화. 배포 계정 생성/docker 권한은 배포 단계 작업, Docker 권한의 호스트 관리 범위·기존 서비스 영향까지 기록하고 최소 인원에게만 부여. SOPS+age 파일·비밀 분리/회전·감사 유지 |
| VM·네트워크 | Ubuntu 24.04 LTS 보안 패치 자동 적용 정책과 실제 서비스 재시작/재부팅 창을 공용 계획에 맞춰 관리. 신규 앱 OCI NSG/호스트 방화벽은 80/443만 공개, SSH는 Tailscale 경로만. 기존 3552/6052/6055 등 서비스 정책을 임의 변경하지 않음 |
| 컨테이너·DB | 앱 Caddy만 공개, Ktor/DB/exporter는 사설 네트워크·DB host port 비공개. 모든 컨테이너 mem_limit/cpus·프로젝트별 볼륨/네트워크 격리. non-root·최소권한·Docker socket 미노출·multi-arch SBOM 유지 |
| 백업·관측 | backup bucket 비공개·최소 자격·repository 암호화·삭제 권한 분리, 복호화 키 VM 밖 보관. 개발 SaaS 없음; 베타 업타임은 공개 상태만, 출시 전 대시보드 결정 후 exporter outbound TLS·scoped key/PII 필터 검증. 로그/철회 원장 보존 유지 |
| 서비스 악용 | 계정/기기/그룹 rate limit·fan-out 상한·변경 감사/탈퇴·랭킹 없음. App Check/Play Integrity 강제 적용 P2, 현재 서버 인가 필수·정상 로컬 알람 차단 금지 |
| 그룹 원격 제어 | 등록 Android 발신·현재 참여/행동별 동의/scope/epoch·회차 검사. 원격 스누즈 RINGING only·총3/원격2·60초 cooldown·단말 재검사; 서버만 effect 생성. Web은 SELF action만·GROUP 403(개정 7)·타인 state/동의 직접 쓰기 금지, ACK 재전파 없음 |
| 공개·철회 경계 | shareResponse 기본 false·철회 뒤 API/SSE/기기 캐시의 과거 현황도 제거. effect ACK는 수신자/서버만, 비공개 개별 시각/상태는 발신자에게 미노출. OFF 철회 fail-safe·역순 grant 폐기 |

수면 추론·국외 이전·권리 대응은 5.3 출시 체크리스트로 확인한다. 로컬-only는 Auth/Analytics/등록/연령 정보 서버 전송 없음. 그룹 동의는 미래 회차/임의 ring/관리자 강제 권한으로 확대되지 않는다.

클라이언트가 서버 DB를 직접 수정하지 않으므로 Firestore Rules를 새로운 인가 계층으로 사용하지 않는다. 인가 우회·타인 device 토큰 덮어쓰기·삭제 후 쓰기·전 계정 푸시 적용·민감 로그 노출은 P0 보안 회귀 시험이다.

## 9. 테스트·검증 전략

### 9.1 알람 신뢰성 매트릭스

| 조건 | 검증 시나리오 | 합격 / 제한 처리 |
|---|---|---|
| 정상 / 화면 상태 | 앱 foreground/background, 화면 OFF·잠금·다른 앱, 동일 시각 여러 알람 | 정시 울림·개별 회차 한 번·foreground 화면 전환·종료 정리 |
| Doze/App Standby | 잠금/Doze 현재 울림+연결 HIGH STOP/SNOOZE, 미래 예약 NORMAL·강등·미도달·offline | 현재 울림 p95≤3초 실측/실패 포함·사용자 가시 변경 검증; 미래 반영/오프라인은 별도 지표, 로컬 울림 유지 |
| 재부팅 | 예정 전/울림/스누즈 중 재부팅·첫 잠금 해제 전, offline·서버 세션 만료/탈퇴 발생 | DE 잔여 예약 정시 울림·추측 삭제0; USER_UNLOCKED/재연결 후 인증 검사→제거/대사, 로컬 명시 취소 유지 |
| 프로세스 종료 | OS kill·메모리 압박·최근 앱 스와이프·서비스 재생성 | DB 기반 복구·중복 sound loop 없음·현재 진행 상태 유지 |
| 시스템 강제종료 | Settings force stop·Android 15+ PendingIntent 취소 | 울림 불가가 예상 결과. 다시 실행 시 대사·제한 설명; 정상 성공으로 계산하지 않음 |
| 권한 | 정확 알람 거부/회수, 알림/채널 차단, FSI 거부, DND·음량 0 | 충돌/크래시 없음, 제한 진단·명시 fallback, 정책 우회 없음 |
| 제조사 배터리 | Pixel, Samsung, Xiaomi, OPPO/OnePlus 초기 지원 후보의 절전·자동시작·앱 제한 | 출시 지원 후보별 실기기 검증; 미통과 모델/설정은 공개 제한·지원 범위 재판정 |
| 시간 | Seoul↔LA 변경, DST 시작/종료, 수동 시각 전진/후진, 자정·요일·윤일 | 같은 정의의 같은 occurrenceId, 중복/7일 건너뜀 없음; tzdb 불일치 진단 |
| 앱 변경 | DB migration·앱 업데이트·재설치·backup restore | update는 예약 복구. 재설치/restore는 새 기기 확인 전 계정 예약 미활성; 로컬 원본 복구 가능 여부 안내 |
| 동기화 | 역순·중복·푸시 유실·대상/epoch 조작·삭제 후 update·두 기기 동시 행동 | stale 부활/미동의 영향0, terminal 우선·메시지 자체 서명 없는 경계 인가 회귀 |
| 계정·초대 | offline logout·계정 A→B·재가입·토큰 회전·타인 ID·탈퇴 후 task | 이전 데이터 예약/접근 0(단말 적용 후), 멤버십 epoch 격리·타인 쓰기 거부 |
| 장애 | API/DB/FCM 장애·큐 중복·DB restore·낮은 저장공간·Direct Boot 쓰기 실패 | 로컬 안전 예약 유지, 성공 오표시 없음, 복원 삭제 원장 재적용 |
| KMP 동일성 | 같은 JSON fixture를 server JVM/Android/iOS Native/Desktop JVM에서 실행: DST·UUID 정규화·당일 수정·reducer·revision/멱등/epoch | byte/값 동일, OS tzdb 차이 fixture·확정 UTC fallback 검증. 웹은 projection 렌더링만 검증 |
| iOS P1 | macOS CI/클라우드 Mac 빌드·서명 경로와 iOS 26+ iPhone 1대 또는 TestFlight 실기기 검증자 확보. 1~2주 스파이크: 무음/집중·잠금·강제종료/재부팅·IANA/DST·스누즈/해제·원격 push 성공률·예약 상한·UI 범위 | 실기기 증거 없으면 게이트 미통과. 로컬 울림/원격 ACK 분리·제약 공개, 시뮬레이터로 대체 금지 |
| Desktop P2 | 확정 Windows/Linux/macOS의 MSI/EXE·DEB/AppImage·DMG 설치/제거·서명/공증·실행/종료/절전 복귀·키 저장, macOS CI 빌드 | 실제 패키지 smoke·접근성·최선 노력 안내, 최소 OS/CPU는 P2 확정 |
| ARM64 운영 / amd64 개발 | Proxmox와 A1에서 JDK/JDBC/SQLite·SQL·컨테이너/메모리/GC 비교 | multi-arch 이미지/fixture 동일·단일 JVM HTTP+전송 부하 예산 충족 |
| DB 큐·공용 용량 | 단일 JVM API+워커 동시부하·NOTIFY 유실/재연결·10~30초 폴링·claim 후 crash·기존 서비스/WAL 피크 | 작업 유실/중복 적용/OOM0·즉시 경로 queue 지연 측정, 전체 JVM 재시작 대사·기존 서비스 보호 |
| OCI 복구 / 보안 | 공용 VM 소실→대체 복구, 앱 PITR/별도 볼륨 선별 복원·철회/키, 패치/재부팅 결합·Tailscale SSH·포트 충돌 | RPO≤5분/RTO≤4시간 실측, 신규 앱은 80/443만·DB 비공개·기존 서비스 미훼손. 베타 전 외부 Uptime 탐지 확인 |
| 행동별 동의 조합 | DISMISS/SNOOZE 각각 actor/recipient 허용 ON/OFF × SELF/GROUP × share ON/OFF × online/offline·동시 행동 | 동의한 유형만 전파·공개와 독립·불허자 불변·수신자 간격/횟수·terminal·재-fan-out/응답 위조 0 |
| 철회 레이스·복구 | 수락 전후·워커 claim/전송 전후·수신 전후 철회, stale grant·재동의·offline·snapshot/PITR | 최신 철회 뒤 미적용 effect 실행/과거 부활 0. 오프라인 철회 미도달·이미 적용 결과 비자동 복원 한계 표시 |
| 글로벌·로캘 | Seoul/LA/London/Kolkata/Kathmandu·날짜 경계/DST·12/24·ko/en·RTL 의사 로캘·장거리 RTT/FCM 미제공 | 같은 계획/ID·정확 현지 형식·start/end/bidi·지원 국가 Console 증빙·로컬 유지 |
| 연령·개인정보 | 무연령 로컬, 15/16세 확인 경계·서버 우회·Firebase UID만 있는 사용자, 공개 OFF/철회·export/삭제 | 계정 server gate·DOB 미저장·로컬 보존·앱/웹 권리 경로·SDK/로그 최소 수집 확인 |
| 진동 FGS | API29~최신·systemExempted 적격/권한 회수·소리/진동 전환·잠금/Doze/DE·OEM | 같은 FGS 반복 진동/FSI·10분 timeout/종료 정리·실제 소리만 mediaPlayback, 무음 루프0·M0 실패 경로 진단 |
| payload/웹/기기 상한 | 20명×5기기·최대 멀티바이트/escaping·3,500B 경계·힌트 fetch 실패·Web GROUP action/ACK·동시6번째 등록 | 타인 현황 FCM0·기존 예약 유지·compact 제어/overflow KPI 실패 기록·Web GROUP/ACK 403·422 DEVICE_LIMIT_EXCEEDED/자동 축출0 |
| 웹 보조 울림(개정 7) | Chrome/Edge/Firefox/Safari × 포그라운드/백그라운드 5분+/최소화/탭 잠재우기/절전 복귀/탭 여러 개/권한 거부/소리 미허용, 휴대폰 동시 울림·휴대폰 SELF·그룹 명령 정지, 웹 SELF 해제의 휴대폰 정지 | 지연 측정·놓친 알람 표시·중복 0·오표시 0·권한 거부 안내. 정시 판정 없음, 자동화는 Chromium 헤드리스, 나머지는 사용자 PC 수동 |
| 원격 스누즈 남용 | RINGING/SNOOZED·동의ON/OFF·원격0/1/2+본인0/1/2/3·actor 변경/60초·동시·오프라인/지연·ACK 유실/철회 | 원격2/총3 상한·본인 미소비1회 보호·연쇄0·중복 소비0·미확인skip·불허 미적용, 오프라인선실행 제한 공개 |

API 29/31/32/33/34/35 및 출시 당시 최신 안정 OS를 검증한다. 전체 조합은 핵심 pairwise로 줄이되, 잠금+Doze+오프라인과 재부팅+미잠금해제 조합은 필수다. 에뮬레이터·Redroid는 상태/UI·프로토콜 회귀에 쓰고 실제 OEM 전력·음향·FSI 검증을 대신하지 않는다.

### 9.2 검증 수준·출시 게이트

| 단계 | 증거 / 추적 대상 |
|---|---|
| 도메인 단위 | DST/회차 ID·수정 effectiveAt·해제 terminal·중복/역순 reducer·스누즈 상한. FR-001/007/010/011/017, NFR-004 |
| 공통 fixture | JVM/Android/향후 iOS·Desktop에서 shared domain·프로토콜 동일 입력/출력, Swift bridge·직렬화 경계. 네이티브 예약 동작과 분리, NFR-012 |
| DB/API 통합 | Ktor+Exposed/Flyway·outbox lease·CAS·멱등·로그아웃/삭제·모든 역할 인가·projection·payload 크기. FR-003~008/015/016/028/029, NFR-007/008 |
| Android 계측 | SQLDelight→AlarmManager→Receiver→서비스→Activity→shared action→다음 회차; Direct Boot/WorkManager·원장 복구. FR-002/009/014, NFR-001~003 |
| 다중 실기기 E2E | 3명×2기기+웹: 동의/불허·공개/비공개·SELF/GROUP·행동별 스누즈/해제·철회/재가입·유실 복구, FR-010/011/012/025. 실제 원격 적용과 서버 접수 분리 |
| UX·접근성 | ko/en·로캘/DST·RTL 의사 로캘·TalkBack/200%·동의 위험/철회·16+ 게이트 이해, 5명 이상 관찰. FR-017/018/026 |
| 장시간·운영 | Android 최소 2주·≥10,000회 정상 울림, OEM별 ≥1,000회 권장. 공용 A1 동시부하·PSI/OOM/디스크·WAL·베타 전 업타임·과금·분기 복원 검증 |
| 출시 판정 | P0·KPI·동의 철회·16+ gate·글로벌/권리 checklist·Play 비공개 12명/14일·신원 확인 통과. 현재 울림 HIGH/가시성·진동 FGS·NOTIFY 유실/복구·payload/hint·스누즈 남용/웹 GROUP 403/5대422·웹 보조 울림 오표시/중복 0 검증. 공용 자원/분리·PAYG·베타 업타임·출시 대시보드 결정 검증. iOS/Desktop 별도 게이트 |

각 시험 기록에는 FR/NFR ID, 빌드·기기·OS·권한·예정/관측 시각·결과·증거 링크를 남긴다. 99.9% 목표는 단순 점추정 외에 신뢰구간을 검토하며 표본이 부족하면 베타를 연장한다. 예약 ACK·push send 성공·함수 종료를 실제 울림/실제 정지의 증거로 쓰지 않는다.

## 10. 1인 개발 릴리스 계획과 범위 밖

**운영자/개발자는 사용자 본인 1명, 풀타임 출시 추정 약 7~8개월**이다. 파트타임은 1.5~2배, 실제 기기 신뢰성 시험·14일 연속 비공개 테스트는 개발 속도로 단축하기 어렵다. 아래 M7은 비공개 테스트 최소 14일과 등록/승인 약 3주를 별도로 잡은 보수적 계획이다. M0~M7 약 27~28주+버퍼 20%(약 5~6주, 계획상 약 5주)=약 32~34주. 개정 7의 웹 보조 울림(S1-c 3~5일·웹 9~13일·디자인·M6 웹 매트릭스)으로 약 3주가 늘었고 버퍼에서 쓴다(총 추정은 그대로, 남은 버퍼 약 2~3주). 심사/피드백/테스터 이탈은 추가 지연 가능하며 달력 약속이 아니다.

| 단계 | 풀타임 추정 | 범위 / 완료 조건 |
|---|---|---|
| M0 기반/VM/CI | 2주 | KMP/multi-arch CI·공용 VM/포트/Tailscale·단일 JVM 보호 예산·비밀/런북·Play 개인계정 준비·SaaS 없음. systemExempted 진동/실제 소리 타입 조합·권한 회수/fallback·DE 재예약 경로의 실패 계약을 redroid spike로 확정(2026-10-15 완료; 실기기/에뮬레이터 증거는 M2로 이동) |
| M1 shared 도메인+fixture | 3주 | 정의/IANA/DST/회차 ID·멤버 reducer·effect/동의/epoch·멱등·프로토콜·SQLDelight 원장. JVM/Android fixture 동일 결과·서버 권위 경계 |
| M2 Android 알람 엔진 | 4주 | AlarmManager/FGS/Activity/Direct Boot/WorkManager·로컬 울림/해제/스누즈·복구·API29+ 실기기. native 계획/동의 적용 경계 통과. M0에서 이동: Direct Boot·PIN 잠금화면/FSI·API29~35 에뮬레이터 행동, 실제 소리/진동 출력·OEM 절전 실기기 증거 |
| M3 서버 API/동기화/전달/백업 | 4주 | 단일 Ktor JVM API+코루틴 워커·NOTIFY+SKIP LOCKED/lease·Google16+·인가/동의·원자 snooze 카운트/멱등·SSE/FCM NORMAL/HIGH·recipient payload/hint·PITR/권리 API·공용 예산 |
| M4 Android UI | 4주 | 온보딩/연령·알람/그룹/현황·행동별 동의/범위·기록/권리·ko/en/로캘/RTL 대비·접근성, 개인정보/약관 원고. 화면·상태는 Android·Desktop 공용 Compose 모듈에 둔다 |
| M5 웹 관리 + 보조 울림 | 4~5주(개정 7, 이전 2~3주) | React 일정/참여/그룹/계정·데이터관리/현황·Google16+·서버 projection·CSRF·권리/문의 + 보조 울림(알림·소리·울림 화면·다중 탭·놓친 알람·모바일 숨김), SELF 해제·스누즈, 서버 GROUP·ACK 403. 범위·수신 동의는 읽기 전용·철회만. 서버 S1-c(`/ring-plan`·웹 SELF)는 S1-b와 같은 창 |
| M6 통합·신뢰성 매트릭스 | 3주 | Android OEM 장시간·진동 FGS/HIGH 현재 울림 KPI·NOTIFY crash/hint 경계·스누즈 남용/웹 GROUP·ACK 403/5대422·웹 보조 울림 매트릭스(9.1, 개정 7)·global locale/DST·동의 조합/철회·3명×2기기+웹·SDK/권리/국외 이전 checklist·공용 동시부하/분리 판단·복원 훈련. 실기기 시험 축소 금지 |
| M7 비공개 테스트+스토어 등록 | 최소 14일+약 3주 | 베타 시작 전 무료 외부 HTTPS 업타임/경보 도입. 신규 개인 계정 12명 이상 연속 14일 opt-in·실사용 피드백·프로덕션 접근 신청/승인·신원/기기 확인. 출시 전 PAYG/과금·대시보드/경량 대안·권리/처리자/Data safety·대상 13+/Families 비적용·가능한 지원 국가 전체·Play 권한 선언 확인 |
| 버퍼 | 20%, 약 5~6주 | 심사/기기 결함/테스터 유지/개인 개발 지연, 총 출시 약 7~8개월 |
| M8 출시 후 안정화 | 출시 후 2주 | 5%→20%→100% 각 최소 48시간 관찰, 울림/동의/누수/크래시 악화 시 배포 중단·수정. 추가 언어/P1은 안정화 뒤 |
| M10 Desktop P2(먼저) | 출시 후 별도, M9보다 먼저 | Windows·Linux 먼저, 이어 macOS(화면 방식 SwiftUI 또는 Compose Desktop은 착수 시 결정)·각 OS CI MSI/EXE/DEB/AppImage/DMG·macOS 러너·서명/공증·절전 복귀·지원 최소 OS/CPU/자동 실행 확정, 정시 SLI 제외. M4 공유 UI 모듈 재사용 |
| M9 iOS P1(다음) | 첫 스파이크 1~2주, 이후 별도 | M10 동안 iOS 준비(iPhone·Apple 개발자 계정·TestFlight 테스터) 병행. Mac/iPhone 부재·macOS Actions/클라우드 Mac·서명/계정 예산과 iPhone(iOS26+) 1대 또는 TestFlight 실기기 검증자 확보 후 착수. 6.5 전체 항목·AlarmKit/shared·SwiftUI 화면·원격 동의/철회·APNs·App Store 검증 |

개인 Play 계정 요건은 신규 개인 계정(2023-11-13 이후 생성)의 최소 12명 연속 14일 opt-in 비공개 테스트를 전제로 한다. 미리 16+ Google/Android 실사용 테스터를 여유 있게 모집한다. 이탈 후 재가입은 연속 기간을 다시 계산하며, 기간 충족만으로 출시가 자동 승인되는 것은 아니다. 테스트/개선 내용으로 프로덕션 접근 신청, 운영자 신원·연락처 및 Console 요구 Android 기기 확인을 완료한다. [공식 비공개 테스트 요건](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en), [개인 계정 신원·등록·기기 확인](https://support.google.com/googleplay/android-developer/answer/6112435?hl=en)

**1인 범위 절제:** Android+웹(관리·탭 열림 동안 보조 울림, 개정 7) P0·Google 단독·API29+·ko/en·주간 반복·작은 그룹 상한만 먼저 완성한다. 글로벌 출시는 언어/고객지원 인력 확대 약속이 아니며 문의는 ko/en으로 처리한다. 타인 강제 ring·비동의 제어·수면 분석·결제/광고·공개 그룹·대체 로그인·추가 언어·iOS/Desktop를 MVP에 끼워 넣지 않는다. 동의 기반 GROUP 전파는 확정 P0라서 시간 부족을 이유로 불안전한 일괄 동작으로 단순화하지 않는다. 기능 추가보다 수용 기준/신뢰성/권리/스토어 gate를 우선한다.

배포 체크리스트: 공용 포트/볼륨/보호 예산·모든 mem_limit/cpus·Tailscale SSH/배포 계정 docker 권한·backup/restore. 출시 전 PAYG 상태/과금/월 US$10 경보, 베타 업타임/대시보드 선택·PII 필터·공용 유지/전용 분리 근거, 운영자/문의 이메일·국외 이전/처리자·GDPR/PIPA/CCPA 권리 경로·Data safety·Google/연령 gate·동의/철회·지원 국가·개인 계정 테스트/신원 증빙을 기록한다. 개인정보 법률 자문을 필수 승인 단계로 두지 않는다.

이전/현재 API·shared 프로토콜·계획 schema를 최소 90일 호환, Flyway/SQLDelight migration 별도 gate. digest/healthcheck/이전 이미지 복귀·앱 프로젝트만 운영·Caddy 인증서/소유권 보존, 파괴적 VM/전체 볼륨 rollback 금지. 앱 배포 중단은 설치 앱 회수가 아니므로 결함은 수정 릴리스/사용자 안내가 필요하다. 복구/지원 runbook·오프라인 키·계정 복구 경로를 문서화해 1인 부재 위험을 낮춘다.

**개정5 MVP 단순화 목록:** 웹 **그룹** 제어(GROUP 행동)는 P2이고 본인 SELF 해제·스누즈와 보조 울림은 MVP(개정 7); 메시지 서명/키 회전은 신뢰 경계 변경 시 P2 재검토; App Check/Play Integrity 강제 적용은 P2(현재 서버 인가 유지); OpenAPI 자동 SDK 생성 파이프라인은 P1(현재 DTO/문서 계약·웹 타입 수동 검증 유지). API/워커는 단일 프로세스, snooze는 조건부 원자 UPDATE+멱등으로 단순화했다. PITR·세션/동의 인가·Direct Boot·공통 fixture·현황 증분/SSE·권리 API는 P0 유지.

MVP 뒤 로드맵(개정 6): Desktop(P2 M10, Windows·Linux 먼저) → iOS(P1 M9, SwiftUI 화면), 그 사이 iOS 준비(iPhone·Apple 개발자 계정·TestFlight) 병행, 추가 언어. P1/P2 표기와 M 번호는 유지하고 착수 순서만 바꿨다. 제품 범위 밖: 미성년 가족/보호자 관리 계정, iOS26 미만 정확 알람 대체·Wear OS·웹 정시 보장·웹 푸시·PC 정시 보장·임의 원격 ring/비동의 stop·외부 캘린더·위치/수면 센서·광고/공개 그룹/랭킹. 그룹 해제/스누즈는 범위 밖이 아니라 3.1의 개별 동의 계약 안에서 지원한다. 미완성 P1/P2 메뉴 비노출.

## 11. 리스크·대응·Open Questions

| 리스크 | 영향 | 대응 / 잔여 한계 |
|---|---|---|
| OS/OEM 권한·전력 정책 | 로컬 울림 누락·UI 미노출 | setAlarmClock·진단·시험·실기기 지원 목록; 강제종료·전원 꺼짐은 해결 불가 |
| FCM 지연/강등/순서 역전 | 원격 현재 정지 KPI 미달·오래된 예약 | 일반 state NORMAL·현재 울림 사용자 가시 변경 HIGH·강등/미도달 계측·eligible 실패 포함. 미래/Doze 대기 별도 지표·3초 보장 아님 |
| 공유 정의가 울림 직전 변경 | 일부 기기는 이전 시간에 울림 | 기기 적용 현황·변경 경고·effectiveAt·회차 고정. 모든 기기의 예약을 원자적으로 바꾸는 보장은 제공하지 않음 |
| 집단 수면 통제·현황 오해 | 연쇄 원격 스누즈·늦잠·비공개 추론 | 동의/SELF 기본·현재울림 한정/원격2·본인1회 보호/60초·가드/철회. 이미 적용 결과 자동 재울림 없음·미적용 카운트 소비 표시 |
| 세션·탈퇴 처리 누수 | 이전 계정 알람·정보 노출 | epoch·local-first revoke·outbox 재인가·복원 삭제 원장; 영구 오프라인 단말 예약은 남을 수 있음 |
| tzdb/시계 차이 | 회차 ID 분기·DST 오류 | 고정 IANA·UTC 근접 계획·공통 fixture·scheduleVersion 갱신·clock skew 관측 |
| 비용·동시 재접속 | 글로벌 RTT·DB/SSE/전파 지연·무료 범위 초과 | 작은 그룹/기기 상한·풀/jitter·지역/경로별 지연 공개·월 US$10 경보·소액 실제 과금 점검, 실측 용량/전용 분리 gate |
| 단일 VM SPOF·A1 확보 실패 | API/DB/전파 중단·4시간 복구 초과 | 적용된 로컬 알람 유지, PITR/외부 철회 원장·분기 훈련·대체 클라우드 x86 런북. 유료 VM 확보·DNS 전환도 RTO에 포함 |
| 무료 한도 재축소·PAYG 정책 불명확 | VM 정지·예상 과금·여유 용량 부족 | 2 OCPU/12GB·1,500/9,000시간만 계획, PAYG 4/24 무료 적용 단정 금지. 무료 정책/유휴 회수 적용과 실제 계량기 정기 확인, 한도 초과는 유료 상향 또는 multi-arch/IaC로 이전 |
| JVM·관측·백업의 자원 경쟁 | OOM/GC·API+전송 동시 중단·WAL 적체 | 단일 Ktor2GB/0.55CPU·전송4/dispatcher 제한·NOTIFY/완화폴링·공용 보호3GB/여유2.25GB·실측 분리 게이트 |
| 공용 VM 기존 서비스·패치/재부팅 결합 | 앱 또는 기존 서비스 장애·독립 복구 불가·포트/디스크 충돌 | 현재 공용 사용은 승인, 3GB 기존 서비스 보호·전 컨테이너 상한·앱별 격리·점검 창. PSI/OOM/지연/활성 사용자 트리거·출시 게이트에 따라 전용 VM 분리 |
| Mac/iPhone 부재·CI/검증자 의존 | iOS 착수 지연·실기기 울림 미검증·서명/CI 비용 | macOS Actions/클라우드 Mac과 iPhone 1대 또는 TestFlight 실기기 모집이 착수 전제. 1~2주 스파이크 증거 없이는 iOS 신뢰성 승인 금지 |
| KMP 공통화 경계·tzdb 차이 | 플랫폼 상태/계획 불일치 | UI 비의존 shared·순수 도메인 1벌·공통 fixture·확정 UTC, 버전 불일치 미적용/복구 |
| iOS AlarmKit 실행·UI·APNs 제한 | 스누즈/자동 종료 계약 미충족·원격 해제 미도달 | Swift native 래퍼·시스템 UI 수용·지원 범위 PoC·ACK 미확인 안내, P1 gate 불합격이면 출시 유보 |
| Desktop 절전·외부 SaaS 의존 | PC 미울림·관측 유실/추가 비용·국외 전송 | 정시 SLI 제외·휴대폰 병행 안내, 외부 Uptime 독립 점검·SaaS 필터/한도 검토·Proxmox 관측 대안 |
| 규정/스토어 심사 변경 | 출시 지연 | 제출 전 공식 정책·실제 manifest·SDK 수집 재대조, USE_EXACT_ALARM 대체 경로·systemExempted 진동/실제 미디어 타입 선언·M0 실패 경로 검증·일정 여유 확보 |
| 1인 버스 팩터 | 개발자 부재 시 장애/삭제/지원 지연·키 접근 상실 | runbook·계정 복구·VM 밖 키/backup·정기 복원·자동 경보·권리 요청 상태/기한 관리. 부재 기간 신규 기능/배포 중지, 회복 절차 재현 가능 유지 |
| 범위 과다·글로벌 운영 | UI/서버/정책/동의 구현과 다국가 문의가 일정 초과 | Google/API29/ko-en/P0로 절제·추가 언어/플랫폼 후순위·20% 버퍼·7~8개월 추정. 신뢰성·14일 테스트/권리 gate 축소 금지 |
| 연령 자기 확인·지역 정책 차이 | 허위 연령·13+ 신고와 실제 사용/현지 요구 불일치 | OAuth 전 확인+서버 16+ gate·DOB 미수집·로컬 무연령, 출시 checklist와 정책 위반 계정 문의/삭제. 가족 미성년 계정 미제공·신고 내용 검증 |
| 공개 OFF와 그룹 제어 | 제어 효과 자체가 다른 멤버 행동을 간접 드러냄·철회/유실 레이스 | 응답 공개와 제어 동의 독립·serverOnly actor/최소 payload·미적용 effect epoch guard. 소규모 그룹의 간접 추론을 완전히 막는다고 보장하지 않음 |
| 그룹 소유권 자동 승계(개정 6) | 원치 않는 사람이 소유자가 됨·오래 안 쓰는 사람에게 넘어가 그룹 관리 공백 | Admin→Member 가입 순·삭제 진행/30일 미접속 제외·새 Owner 알림과 즉시 다시 넘기기·보관 선택. 30일은 제안값, 베타 데이터로 조정. 접속 시각은 다른 멤버에게 노출하지 않고 서버가 대상만 계산 |
| 웹 보조 울림 과신(개정 7) | 사용자가 탭만 믿고 잠듦 → 늦잠 | 첫 켜기·배너·울림 화면에 ‘보조 알람, 탭·브라우저·PC가 깨어 있을 때만’ 고정, 탭이 백그라운드로 가면 1회 안내, 놓친 알람 즉시 표시, 기본 꺼짐. 잔여: 탭 잠재우기를 웹이 미리 알 방법 없음 |
| 비공개 테스트 모집/심사 | 12명 연속 유지 실패·프로덕션 승인 지연 | 16+ 실제 테스터 사전 모집·여유 인원·opt-in 연속 기간/피드백 증빙·M7/버퍼 유지, 자동 출시 약속 없음 |

다음 표는 해결한 사용자 결정과 남은 기술/실행 항목을 구분한다. 필수 checklist 입력값/증빙은 제품 정책 재논의가 아니다.

| OQ | 상태 / 결정·남은 작업 | 시점 |
|---|---|---|
| OQ-01 해결 | Play/FCM 제공 가능한 전체 국가·로컬 무연령/계정16+·개인 개발자 운영 확정. 실명/문의 이메일 발행 입력·개인 계정 증빙은 후속 작업 | 2026-10-12 결정, M7 발행 전 |
| OQ-02 해결 | 1인 풀타임 7~8개월·파트타임1.5~2배, 비용5.4/월 US$10 경보 확정. 실제 초과/CI/향후 서명 견적은 운영 작업 | M0~M7 계량·향후 M9/M10 |
| OQ-03 해결 | 행동별 동의/범위 확정·원격 스누즈 RINGING only/원격2/총3·본인1회 보호·60초 cooldown·본인 응답과effect 분리. 공개OFF 기본·웹제어 MVP제외 | M1/M3/M6 회귀 |
| OQ-04 해결 | MVP Google 로그인만. 대체 로그인은 출시 후 후보·미노출 | M3~M5 |
| OQ-05 해결 | Android 10(API29)+. OEM/최신 안정 OS 실기기 지원 결과는9절 release gate | M2/M6 |
| OQ-06 checklist 전환 | 법률 자문 의무 대신 5.3의 처리자 Firebase/OCI·국외 이전/보유·GDPR/PIPA/CCPA 권리·Data safety·앱/웹 삭제/이전 확인 | M6/M7 출시 전 |
| OQ-07 해결 | 홈 리전 춘천·oracle-test3 AD-1 A1 2/12·공용 사용 확정, 대체 복구 용량은 런북 작업 | M0/M6 |
| OQ-08 실행 항목 | PAYG 상태/필요 전환·무료/과금/회수 정책 증빙, 사용자 미결 아님·2/12 계획 유지 | M7 출시 전·정책 변경 시 |
| OQ-09 남음 | 개발 SaaS 없음·베타 전 무료 업타임 확정. 출시 전 지표 대시보드(Grafana Cloud 무료 등)/경량 대안·계정·PII 필터·보존만 선택 | M7 베타/출시 게이트 |
| OQ-10 남음 | Mac/iPhone 없음·CI/실기기 확보 전제 확정. iOS 화면은 SwiftUI로 확정(개정 6), 준비(iPhone·Apple 개발자 계정·TestFlight)는 M10 동안 병행. AlarmKit IANA/보충/예약수/오프라인·스누즈/종료/UI·push/동의 철회 계약은 1~2주 스파이크로 확인 | M9 착수 전제/첫 스파이크 |
| OQ-11 세부 남음 | Windows/Linux/macOS·패키지·macOS CI 확정, Windows·Linux 먼저·M9보다 먼저(개정 6). macOS 화면 방식(SwiftUI 또는 Compose Desktop)·최소 OS/CPU·자동 실행·서명/공증 공급자·예산/계정은 후속 선택 | M10 착수 전 |
| OQ-13 해결 | 웹 보조 울림 W-D1~W-D10(2026-10-22, 모두 권장안): 그룹 명령이면 웹도 멈춤·웹 SELF 허용·GROUP 불허·기본 범위 ‘이 브라우저만’·동시 울림·브라우저 로컬 기본 꺼짐·5대/G1 제외·FR-030 P0(보조)·모바일 숨김·일정 +3주와 S1-c를 S1-b 창에 | M5/S1-c, M6 웹 매트릭스 |
| OQ-12 해결 | M4 화면 대비 API 공백 결정 D1~D9(2026-10-22): 소유권 자동 승계(3.1)·그룹 색 서버 저장·그룹별 표시 이름 없음·비공개 행 미전송·409 수정자 표시·participation CAS 보수 유지·초대 수락 재인증 없음·내보내기 10~15분 재인증·웹 동의 읽기 전용/철회만. 장기 미접속 30일은 제안값으로 베타에서 재검토 | M4/M5·서버 S1, M7 재검토 |

전용 VM 분리·ARM64 용량·backup/복구 실측·테스터 유지·처리방침 연락처/권리 기한 입력은 확인 작업이다. 사용자에게 남은 정책/기술 선택은 OQ-09~11만 보고한다. 글로벌 배포/16+·동의·1인 일정·비용 가정을 OQ로 되돌리지 않는다.

## 12. 부록: 기존 구현에서 계승·폐기한 것

근거는 사용자가 제공한 Deep context 분석 요약이다. 과거 정적 검토 메모는 실패 유형을 보조하는 참고이며 이번 문서 작성에서 기존 저장소의 현재 구현을 다시 실행·검증한 것은 아니다. 이번 결과는 새 설계 문서이고 기존 코드를 복사하지 않는다.

| 기존 아이디어/문제 | 새 설계 |
|---|---|
| 전체 알람 명세가 담긴 FCM | 계승: 수신자 본인 정의/참여/유효 효과만 자립형. 다른 멤버 현황은 REST/SSE·초과 fetch 힌트. 메시지 서명 폐기·일반 NORMAL/현재 울림 제어 HIGH 분리 |
| 전용 울림 Activity | 계승: task 분리·잠금화면·정리, foreground 내부 화면 전환과 권한 fallback 추가 |
| State/Command 분리·revision guard | 계승: aggregate별 revision·회차 ID·TTL·terminal state·durable cursor 계약으로 구체화 |
| 원자적 부분 패치 | 계승: 멤버별 action reducer/CAS, stale 전체 merge-set 폐기 |
| 정확 예약·재부팅·진동 | 계승: setAlarmClock 우선, Direct Boot·WorkManager 대사·단일 엔진·기기 관측 추가 |
| 초대 해시·서버 멤버십 | 계승: 고엔트로피 토큰·HMAC·회수/사용 제한·설치 신뢰 추가 |
| 그룹이 한 알람 상태를 공유 | 폐기: 정의/회차/본인 상태/기기 실행·RemoteEffect 분리. 기본 SELF·동의한 대상만 GROUP, 한 멤버의 스누즈로 모두의 정의를 바꾸지 않음 |
| 타인 토큰 변경·로그아웃 누수 | 폐기: 불변 기기 소유권·세션 epoch·철회/삭제 작업·background 동일 원장 |
| isolate deviceId 누락·에코 루프 | 폐기: shared 원장/reducer·고정 설치 ID·eventId·플랫폼 수신 어댑터, background identity 추정 금지 |
| lastTriggeredDate·오프셋 기반 계산 | 폐기: 회차별 실행·IANA/DST 계약·당일 수정 수용 기준 |
| 로그인 후 로컬 알람 유실 | 폐기: importId 멱등 이전·원본 유지·ACK 후 소유 전환 |
| Flutter+네이티브/알림 예약 이중화 | 폐기: KMP shared 도메인+Compose UI, OS별 단일 네이티브 예약 어댑터. Android 계약 계승·iOS Swift AlarmKit·Desktop 최선 노력·웹은 탭이 열려 있을 때만 보조 울림(개정 7) |
| 거대 provider·History stub·콜드스타트 지연 | 폐기: 모듈형 도메인·실제 기록·상주 API/워커·미완성 UI 비노출 |
| 개정 1 Android 전용+TS 서버 | 변경: shared 계획/회차/reducer·프로토콜 1벌, Ktor JVM 재사용·SQLDelight·Exposed/Flyway. React는 서버 projection 표시만 |
| 개정 1 관리형 GCP 운영/작업·비밀·관측 | 변경: OCI A1 2/12 단일 VM·Compose·DB lease 큐·SOPS·외부 경량 관측·Object Storage PITR. 직접 운영/SPOF·PAYG 한도 불확실성 공개 |
| 개정 1 iOS/네이티브 PC 제외 | 변경: MVP 제외, 출시 후 iOS 26+ P1·Compose Desktop P2, 시스템 UI/APNs/절전 제한·별도 게이트 |
| 개정 2 VM 신규 선택·외부 SaaS 기본 도입 | 변경: 춘천 기존 oracle-test3 공용·기존 서비스 보호 예산/컨테이너 상한·분리 게이트. 개발 SaaS 없음, 베타 전 업타임·출시 전 대시보드 결정 |
| 개정 2 iOS/PC 착수 조건 미정 | 구체화: Mac/iPhone 부재·macOS CI/실기기 확보·AlarmKit 1~2주 스파이크, Windows/Linux/macOS·각 패키지·서명/공증 비용 |
| 개정4 복잡한 제어/운영 계약 | 변경: 단일 Ktor/NOTIFY·조건부 카운트/멱등·서명 제거·웹 제어 P2, 본인 payload/fetch 경계·현재 울림 HIGH/systemExempted 진동·Direct Boot 절대 규칙 |
| 개정 6 웹 관리 전용·울림 없음 | 변경(개정 7): 탭이 열려 있을 때만 울리는 보조 알람·웹 SELF 해제/스누즈, 웹 그룹 제어·웹 푸시·웹 정시 보장은 계속 범위 밖 |
| 개정 5 동의받은 소유권 이전·iOS Compose UI·iOS 먼저 | 변경(개정 6): 자동 승계+즉시 넘기기(수락 단계 없음), iOS 화면 SwiftUI, 출시 후 Desktop(M10)을 iOS(M9)보다 먼저 |
| 개정 3 SELF 전파만·운영 정책 일부 미정 | 변경: 행동별 SELF/GROUP와 개별 수신 동의/철회·RemoteEffect, 공개 OFF 독립 유지. 글로벌 Play/FCM·16+ 계정/무연령 로컬·개인 개발자·1인 일정/비용·권리 checklist 확정 |

이 문서의 P0 요구사항과 테스트 게이트를 구현·QA·출시 판단의 공통 기준으로 사용한다.
