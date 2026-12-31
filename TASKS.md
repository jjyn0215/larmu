# 할 일

결정 대기, 진행 중, 사용자 할 일, 나중에 할 일을 한곳에 모은다. 결정이 나거나 작업이 끝나면 오케스트레이터가 바로 고친다.
끝난 항목은 지우고, 결정 내용은 해당 문서(PRD, 계획서, `docs/adr`의 ADR, 작업 기록)에 남긴다. 마지막 갱신: 2026-12-21.

## 결정 대기



### 그 밖
- Android 앱 B2 적용: 웹 v4 완료 뒤 비교해서 결정(권장: 색·글자색 단계·포커스만).
- 순서(2026-12-21 결정): 웹 V8·데스크톱 넓은 배치 → `larmu.app/pair` 웹 페이지 → 다국어 zh-Hans·zh-Hant·es·de·fr(V8 문구가 자리 잡은 뒤).
  CHANGELOG 자동화는 하지 않음(main이 필터 사본이라 GitHub 릴리스 PR과 맞지 않음, 배포 때 에이전트가 정리).
- 데스크톱 작은 수정(트레이 메뉴 언어, RSS 약 615MB 측정; 제목 표시줄은 직접 그리기로 결정, 넓은 배치 W1에서) — 기본은 웹 v4 뒤 데스크톱 넓은 배치와 함께.

## 진행 중
- **결정(2026-12-28 사용자)**: (1) Android 예약 한도 500은 가까운 회차 우선 + 여유분(가장 이른 회차부터 상한까지만 OS에 걸고 스누즈·늦은 울림 자리를 남김), R2 2부에서 PRD 6.3.2 부하 시험과 함께. (2) Go 알람·계정 시간대 EST·HST·MST·ROC는 Kotlin 삭제(S10) 전까지 Go도 거부(G4, README 17). (3) 시각·날짜 비표준 표기는 Go 동작(400) 수용(README 18).
- **멈춤:** 커밋 전 훅 리뷰(`precommit` 브랜치, CI 초록, 미병합). 데스크톱 넓은 배치 W0은 ADR 0032로 취소.
- **스택 변경: 확정(2026-12-21 사용자 결정, ADR 0031·0032, PRD 개정 17).** Android 새로 작성(`android/`), iOS·macOS SwiftUI, 서버 Go(`server-go/`, 스키마·`/api/v1` 유지), 알람 로직은 구현마다 따로 두고 `shared/fixtures` 러너로 판정, 리눅스·윈도우는 Electron + 웹 v4(PoC 먼저, Android·Go 뒤).
  계획 결정(native D1~D12, server S1~S10)은 모두 권장안. 문서: `docs/native-migration-plan.md`, `docs/server-go-plan.md`, `docs/desktop-platform-review.md`(브랜치 `native-plan`). fixture SPEC 병합(`4af96739`, 미정 목록은 SPEC.md 8절). Android R0·R1 병합(R1: `core:logic` 새 구현 + fixture 러너, SPEC 모호 항목 확정). **Go G1 병합(`fa5bfdcc`, 4차 리뷰 승인). 다음: Android R2, SPEC 입력 한도 규칙 병합(`9f0a11d9`, 2026-12-21 사용자 결정). Go G2 병합(`5b4ded4f`). Android R2 1부 병합(`8811028d`, 8차 리뷰 승인, ADR 0035, PRD 개정 18). Go G3 병합(`a2bbeac9`, 가입·세션·기기·프로필, Firebase 검증기 ADR 0036, 비교 시험 틀). Go G4 병합(`16ebe3fd`, 알람·그룹·계획·라벨·행동·기록·웹 계약 골든 49개, 4단계 모두 리뷰 승인). Android R2 2부 병합(`1c991986`, merge-check CI 초록(android 잡 1회 재실행), 2026-12-30: 예약 한도 ADR 0037, 울림 ADR 0038, 복구 ADR 0040, DE 사본 ADR 0041, 울림 준비 화면, 울림 알림은 늘 일반 이름; 모든 부분 리뷰 승인, 2-2a·②는 사용자 종료 조건으로 마감). R2 남은 것: 실기기 확인(잠금 중 울림, 제조사 설정, 전원 버튼 재잠금, 실제 소리), 제한 울림 채널 3개 중요도 판정, 쌍 예약 예산은 하나 더 세는 그대로(오케스트레이터 판단). 진행 중: Android R3(계정·동기화, 브랜치 `android-r3`, 단계 R3-1 인증·기기 등록 → R3-2 동기화 읽기 → R3-3 SSE·FCM → R3-4 쓰기·outbox → R3-5 기기 목록·철회 → 실기기 B; 결정 2026-12-30: Credential Manager + Identity Toolkit REST(Auth SDK 없음), 세션 CE 저장(Keystore 없음), Firebase는 letsalarm-dev에 app.larmu.next.debug 등록(사용자), 실기기는 LXC 시험 Go 서버에 Tailscale로(사용자), 가져오기는 옛 앱과 같게, CI 계약 잡 `android contract (go)`; 폰 이전은 앱 데이터 전체를 백업·기기 이전에서 뺌(2026-12-31 사용자 결정, 로그인 없이 쓰던 로컬 알람은 새 폰으로 따라가지 않음); R3-1 ADR 0043, 리뷰 2회 반려(1차 4건 `cc4123ba`·`f4a378b7`로 고침, 2차: 겹친 401의 갱신 슬롯 밀림, 계약 시험이 UNREADABLE 401을 갱신으로 통과 → `a3c1c4c5`·`a7d15d50`, 3차: 취소가 실패로 기록, 옛 토큰 정리가 현재 실패 기록을 지움 → 2026-12-31 사용자 결정 "좁게 고치고 종료 조건" → `9f151278`·`82788dc8` 승인, master 병합 `d186940c`); 진행 중: R3-2 동기화 읽기(ADR 0044, 두 단계: 1단계 계정 원장·스냅샷·증분·RECEIVED ACK `ecafd065`·`cb96c28b` CI #190, 1차 반려 4건(DB 버전 미상향, 동기화 중 세션 변경, 원격 스누즈 수렴, 엄격 검사 누락) → `2ddb49bb`·`40d35468`·`ea37f33d` CI #192, 2차 반려(원격 스누즈 수렴 2회째: 만료된 SNOOZE_OCCURRENCE가 증분에서 빠짐, 401 재시도 반복) → Hard problems(850ca4c0): 원격 스누즈 수는 증분이 보장하지 않는 하한(서버 변경 없음, ADR 0044 결정 5), 갱신 뒤 401이면 세션 끝냄·동기화 계기는 앞으로 옴·새 로그인만 → `0db465d0`·`dc99769b`·`3ae26cea` CI #193·#194, 3차 반려(ADR 0044 사실 오류: ring-plan이 회차별 자기 상태를 줌) → 2026-12-31 사용자 결정 "문서만 고치고 병합" → `dcd9ef73`, master 병합 `05a49f8f`); 진행 중: R3-2 2단계(계정 알람을 알람 코어에, 원격 스누즈 수는 하한만, 정확한 값은 ring-plan; 계약 시험 로그인 한도 여유 1번(30 중 29) → 2단계 엔진 연결·APPLIED·오늘 화면)), 웹 V8 마무리(브랜치 `web-v8`: 웹만 배포 경로 `deploy/release/*-web.sh`(caddy·backup만) + v4 기본값·`?ui=v3` 2주·소리 클릭 해제·랜딩 3D 지연·줄바꿈 수정, 리뷰 승인, master 병합 `f6bc3103`, merge-check 초록; **운영 배포 완료 2026-12-31 17:07 KST, release `20261231T080512Z`**(롤백: `~/letsalarm/releases/20261231T080512Z/deploy/release/rollback-web.sh 20261230T103051Z`), 사용자 확인 대기(아래 사용자 할 일); V9(옛 화면·`?ui=v3` 삭제)는 2027-01-14 전후 문제 없으면; 남은 이슈: prepare가 services만 비교, 클릭 해제의 드문 경우, tokens.spec 허용 범위 넓음). Go G5 병합(`a068c69b`, REST 동기화·SSE·LISTEN·전달 워커·FCM 송신기는 Firebase Admin Go SDK(2026-12-29 사용자 결정, ADR 0039, 실행 파일 14→40MB), 모든 단계 리뷰 승인, merge-check CI 초록). 다음: Go G6 병합(`edd0b482`, QR 로그인·권리·Firebase 계정 삭제(SDK)·정기 작업·운영 명령·parity 샤드, 모든 단계 리뷰 승인, merge-check CI 초록). Go G7 병합(`29399599`, 2026-12-30: 롤백 게이트·런북, Kotlin 시험 범위표·비교 시나리오, 실서버 스모크 e2e, 부하·메모리 측정(1배 Kotlin 223 MiB / Go 37 MiB, 5배 병목은 Go에서 PG CPU), checkout 제한 10분; 모든 단계 리뷰 승인). S9 mem_limit은 G8 리허설까지 512m·GOMEMLIMIT 400MiB 유지(오케스트레이터 판단, 리허설에서 운영 데이터 RSS로 재결정, 낮은 한도를 재 볼 땐 memswap_limit 같이). merge-check CI 초록. 다음: Go G8 — 사용자 결정(2026-12-30): 운영 데이터 리허설 진행 승인(oracle-test3 우리 postgres 안 별도 DB `alarm_rehearsal`에 최신 백업 복원, Go 일회성 컨테이너(푸시·워커 끔)로 읽기 비교, 시간대 이름·SNOOZED 대조, 메모리, Firebase 자격 type 확인, 끝나면 DB 삭제; 운영 서버·DB 변경 없음, 전환은 결과 보고 뒤 따로 승인), tzdb는 Go 내장본(ZONEINFO=Go zoneinfo.zip, 1.27.5=2026c), PITR은 전환 뒤로(관찰 기간 끝나고 따로 도입, 런북 4번에 운영 미도입 명시). G8 1부 A(tzdb ADR 0042, 리허설 스크립트 `deploy/rehearsal/`, 런북) `32ff2f5b`·`88c81c11` 승인(Ctrl-C 정리 수정 `b9ae2a5a` CI #163 포함), VM 리허설 완료(2026-12-30 17:43 KST: 읽기 10종 같음, 시간대 unknown·write-refused 0, 끝 없는 SNOOZED 0, 메모리 Go 15 MiB / 운영 Kotlin 207 MiB, 정기 작업 정상, 자격 type=service_account, 정리·운영 불변 확인; 활성 사용자 1명이라 그룹은 운영 데이터로 비교 못 함 — 받아들임). 사용자 결정(2026-12-30): 전환 승인(준비 리뷰 뒤 진행, 05~10시 KST 피함), mem_limit 512m·GOMEMLIMIT 400MiB. **Go 서버 운영 전환 완료(2026-12-30 10:32 UTC = 19:32 KST, release `20261230T103051Z`, 중단 약 4초, 롤백 없음, ERROR 0, 메모리 약 10 MiB, tzdb 2026c, Firebase·FCM 준비).** G8 병합(`54e1a62c`, merge-check CI 초록). 다음: G9 관찰 기간(S8, 4주 → 2027-01-27경) 뒤 Kotlin 정리. 관찰 기간 동안 이전 release `20261221T042002Z` 폴더와 Kotlin 이미지 `letsalarm-server:20261221T005608Z` 삭제 금지. 전환 뒤 웹만 배포할 때 `prepare-web.sh` 재검토. PITR은 관찰 기간 뒤 도입. Android R3는 바로 시작(2026-12-30 사용자 결정, 2주 안정 대기 없앰; 새 앱의 운영 서버 배포는 Go 전환 실기기 확인 뒤, 계획서 5.1 4). 남은 것: 전환 뒤 웹만 배포할 때 `prepare-web.sh` 재검토(지금은 Kotlin release의 server/ 전제). 사용자 할 일(전환 뒤): Android 로그인·동기화·FCM 원격 해제, QR, 웹 로그인·알람 저장 실기기 확인.. G8 전 할 일: 운영 compose.oracle.yaml에는 아직 PITR(pgbackrest)이 없어 PITR 런북 4번의 `<pitr image>`가 운영과 맞지 않음(파일 머리 주석의 도입 체크리스트대로 PITR을 들일지 G8 전에 정리), deploy/README 복구 런북 Go 순서는 G7 1단계에서 반영, 정기 작업 연결 시험 초록 확인(계획서 §4.2 6). 남은 이슈: `.github/ci/release-build.sh:18` 등 `pipefail`+`| grep -q` 꼴이 남아 있음(G5 smoke만 고침). G4 남은 것: `SystemV/*` 13개 처리(G8 리허설 대조 뒤), EST 등 거부는 S10에서 해제, 골든 16개(G5·G6), `requireManager` 잠금·`endMembership` journaled(S10/계정 삭제 이식 때).**
- **배포 뒤 랜딩 휴대폰 그림:** 언어별(ko·en·ja)·테마별 스크린샷으로 교체, 다크=밤·라이트=아침 하늘(2026-12-21 사용자). 시계는 제목과 함께 바로 나오게 앞당김(결정). 단 사용자가 하늘 그라데이션 자체가 어색하다고 해서 4단계 실제 캡처(`~/device-runs/sky-stages`)를 보고 하늘을 먼저 판단한 뒤 착수.
- **다음 순서:** 커밋 전 가벼운 검사(문구·토큰·lint-b2·gitleaks), 미리보기 서버 고정(systemd user).

## 승인 대기 (준비 완료)
- **웹 v4 V8:** V0~V7 master 병합 완료(플래그 꺼짐). V8 결정 완료(2026-12-21, docs/web-v4-plan.md 8절). 남은 문구 2건 반영 뒤 실기기 확인(Chrome·Firefox, 휴대폰 브라우저, 화면 낭독기)과 배포 승인.

## 사용자 할 일
- 웹 V8 배포 뒤 확인(2026-12-31 배포, larmu.app): 1) 데스크톱 Chrome·Firefox(가능하면 Safari)에서 로그인 뒤 사이드바 v4 화면, Google·QR 로그인, 일정 만들기·저장·삭제·실행 취소, 주간, 그룹 탭·초대 링크 만들기·회수·역할, 기기 화면 울림 3단계·다른 기기 로그아웃, 계정 언어·테마 2) 울리는 브라우저를 새로 고친 뒤 첫 클릭이 맞게 먹고 소리 띠가 사라지는지 3) 휴대폰 브라우저 관리 화면, 울림 설정 안 보임 4) 화면 낭독기(NVDA나 Orca, TalkBack) 5) `?ui=v3` 옛 화면·기억, `?ui=v4` 복귀 6) 랜딩 Google 버튼 바로 뜸, 3D 최대 3초 늦게. 문제면 `?ui=v3` 또는 롤백.
- **Go 서버 전환 뒤 실기기 확인(2026-12-30 전환, 이상하면 바로 롤백):** (1) Android 0.2.4 로그인 유지·알람 목록·동기화, 웹에서 회차 끄기 → 폰 원격 해제(FCM) (2) 웹 larmu.app Google 로그인, 알람 만들기·저장·지우기, 기기 목록 (3) 웹 QR 로그인(폰 승인), 데스크톱 0.1.x PC QR (4) 다음 알람 하나가 실제로 울리는지.
- GitGuardian 경고 1건(`web/src/dev/mockApi.ts` 샘플 토큰)을 Test credential로 닫기.
- 실기기 확인(0.2.4 APK `~/larmu-apks/larmu-0.2.4-8-21061c8.apk`, 운영 기록 (18)): 웹 로그인 화면의 QR을 휴대폰으로 승인, 그룹 삭제(혼자인 소유자), 생체 권한 뺀 빌드에서 Google 로그인, 로그인 전 네트워크 실측(`docs/play/data-safety.md` 7.3).
  랜딩의 Google 버튼으로 로그인·가입(실제 Chrome, 로그아웃 상태).
- 리눅스 실기: 시스템 업데이트(`apt upgrade`·`dnf upgrade`)로 0.1.2 받기, 앱의 “새 버전이 있어요” 알림.
- Play: 0.2.4 AAB(versionCode 8) `~/larmu-apks/larmu-0.2.4-8-21061c8.aab` 업로드, 그래픽, FGS·전체 화면 알림 시연 영상, 데모 계정, 테스터 12명 14일, 기존 릴리스 키를 Play 앱 서명 키로 올리기(2026-12-10 결정, Google 생성 키 쓰지 않음, 업로드 키 분리는 선택).
- Firebase 데이터 처리 약관 수락 확인.
- 데스크톱 Google OAuth 클라이언트 생성 → `desktopApp/local.properties`.

## 알려진 문제와 나중에 할 일
- parity `events-hints`에서 Kotlin 쪽만 DEVICES 힌트가 늦게 도착해 한 번 실패(G8 CI #162, 재실행 통과). 새로 나온 간헐 실패. 새 Android `RingingFlowTest.kt:409`도 같은 실행에서 한 번 실패(위 `:250`과 같은 계열).
- 웹 e2e `landing.spec.ts:536`(Google 버튼 대기 5초)이 바쁜 러너에서 자주 실패(G7 #160 두 번 연속). 랜딩이 dev mock 버튼을 유휴 콜백 뒤(최대 2.5초) 동적으로 불러오는 것이 원인으로 보임(미확인). 웹 작업 때 기한 또는 로드 순서를 고친다.
- 새 Android `RingingFlowTest.aButtonOfAnEarlierCycleLeavesTheRingThatFollowed`가 CI에서 한 번 흔들림(merge-check run 52567807723, `:250` 버튼 취소 단언, 재실행 통과, 로컬 4회 통과). 다시 나오면 `until` 대기를 고친다.
- CI 서버 이미지(`deploy/server.Dockerfile`)는 Gradle 캐시 없이 매번 의존성을 받아 Maven Central 속도 제한에 걸린다(2026-12-21 amd64 두 번 플러그인 못 받음, 5분 뒤 재실행 통과). 할 일: 이미지 빌드에 의존성 캐시(buildx cache mount 또는 미리 받은 의존성).
- 옛 Android 0.2.x(동결) 결함 2건, 고치지 않음(옛 Kotlin 러너 매니페스트에서 제외): 철회 뒤 다시 온 effect를 적용 안 됨으로 덮음(`memberReducer/revokedRedelivery`), 멤버십 없고 epoch 생략된 그룹 메시지를 받아들임(`protocol/leftGroup`, 서버가 멤버에게만 보내 위험 낮음).
- 흔들리는 테스트: `BackGestureUiTest[desktop]`, e2e `responsive.spec.ts` 640px 계정 화면, `frame.spec.ts` 1024px, 랜딩 Google 버튼(`landing.spec.ts`). `DesktopBasicsTest`는 첫 요청의 EDT 여부를 따로 확인하지 못함.
- 법률 미결: EU 대리인 없음(위험 수용), Cloudflare 분석 EEA 제외(결정 9), 수탁자 약관 확인(결정 10).
- 운영 로그는 크기 기준(10MB×3)으로 둔다(결정됨). 14일로 바꾸려면 수집 방식 변경 필요.
- `web/e2e/v3.spec.ts` 173행 대비 계산이 글자색 알파를 무시함(기존 문제).
- `deploy/linux-repo/check-clients.sh`가 0.1.0→0.1.1 버전에 고정돼 있다(0.1.1→0.1.2로 돌지 않음, 2026-12-21). 다음 데스크톱 릴리스 전에 버전을 인자로 받게 고친다.
- 랜딩: 한글 글꼴이 없는 환경에서 웹 글꼴이 올 때 히어로 이동(CI는 Noto Sans KR로 재지 않음), 390 폭에서 Google 버튼 칸과 휴대폰 그림 겹침, 1024 폭 첫 0.1초 0.027 이동(기존 문제, docs/worklog.md 0.2.4 절).
