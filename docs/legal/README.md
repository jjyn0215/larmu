# 약관과 개인정보처리방침(docs/legal)

출시용 정식본(사용자 결정 2026-12-03). **법률 자문을 거친 문서가 아니다.** 에이전트가 법령 원문, 공식 문서, 실제 코드와 운영 기록을 대조해 쓴 초안이고, PRD 5.3대로 법률 자문은 필수 작업이 아니라 출시 전 체크리스트다. 게시 전 사용자가 아래 결정 목록을 확인하고, 필요하면 전문가 검토를 받는다.

## 파일

| 파일 | 게시 주소 | 비고 |
|---|---|---|
| `privacy-ko.md` | `/privacy/` | 원본. 각주에 조항별 근거(법령, PRD, 코드) |
| `privacy-en.md` | `/en/privacy/` | 동등 번역. ko 외 모든 언어 사이트가 이 페이지로 연결 |
| `terms-ko.md` | `/terms/` | 원본. 각주에 근거 |
| `terms-en.md` | `/en/terms/` | 동등 번역 |
| `effective.json` | (네 파일의 `{EFFECTIVE_DATE}`) | 시행일 한 값(`YYYY-MM-DD`). 0.2.3 배포일 `2026-12-04`(2026-12-04 사용자 승인) |

- **이 파일들이 게시본이다.** `web/scripts/legal.mjs`가 빌드 때 그대로 HTML로 그린다(엄격한 Markdown 부분집합, 모르는 문법은 빌드 실패). HTML 주석과 각주(`[^id]`, `[^id]: …`)는 게시하지 않는다.
- 문구 원본 규칙의 예외: UI 문구는 `ui-contract/i18n/strings.json`이 원본이지만, 약관과 방침 본문은 이 폴더가 원본이다(표와 각주가 있는 긴 법률 문서, 검토본과 게시본을 하나로, 앱 리소스와 번역 파일에 싣지 않음). 이전 초안의 `web.site.privacy.*`, `web.site.terms.*` 키 62개(ko/en 31, ja 31)는 지웠다.
- 다른 언어로 번역하지 않는다(사용자 결정 2026-12-02). ja 등은 en 페이지로 연결한다(`web/src/i18n/languages.ts` `policyBase`).
- 자리표시자: `{OPERATOR_EMAIL}`은 `web/src/operator.json`, `{EFFECTIVE_DATE}`는 `effective.json`에서 채운다(ko는 `2026년 12월 10일`, en은 `December 10, 2026` 꼴). 값이 없는 자리표시자는 개발 빌드에 그대로 보이고 **배포 빌드(`pnpm -C web build:release`, `LARMU_RELEASE=1`)는 실패한다**(deploy/README “빌드와 배포”). 새 결정값은 ko와 en 파일에 직접 쓴다.
- 문법 검사(`legal.mjs`): 링크는 `https://`, `mailto:`, `/경로`(`//호스트` 금지), `#절`만. https 링크에는 `rel="noopener noreferrer"`. 링크 주소는 따로 떼어 둔 뒤 굵게를 처리해 속성 안에 표시가 들어가지 않는다. 닫히지 않은 `<!--`나 짝 없는 `-->`는 빌드 실패(뒤 내용이 통째로 숨는 것을 막음).
- 검사(`web/src/site/legal.test.ts`, `site.test.ts`): ko와 en의 절 id, 표 모양, 목록 길이, 자리표시자, 링크가 같다. 가운데 점 없음. 각주 정의와 사용이 맞다. 약관의 무료 한도 표가 서버 `Entitlements.kt` `PlanTable.FREE`와 웹 `FREE_PLAN`과 같다.
- 고칠 때: ko를 먼저 고치고 en을 같은 구조로 고친다. 의미가 바뀌면 `effective.json`의 시행일과 `## 15`/`부칙`의 이전 버전 줄, 앱과 웹의 정책 버전(`PolicyVersions`, `web/src/session/policy.ts`)을 함께 본다.
- 방침 4절의 보유 기간은 서버 `Housekeeping.kt`가 실제로 지우는 기간이다(테스트 `RetentionTest`). 한쪽을 바꾸면 다른 쪽도 바꾼다.
- 앱 링크: 공용 UI `LarmuLinks`(ko는 `/privacy/`, `/terms/`, 그 밖은 `/en/…`, 문의는 `mailto:`)를 플랫폼 `LinkPort`(Android 브라우저와 메일 앱, 데스크톱 `xdg-open` 뒤 AWT)로 연다. 공통 검사(`LarmuLinks.check`)가 https와 mailto만 통과시키고 스킴을 소문자로 바꾼다. 누른 뒤 화면을 떠나도 열기는 끝까지 하고(데스크톱 `xdg-open` 실패 뒤 AWT 포함), 못 열었다는 스낵바는 화면이 남아 있을 때만 뜬다. 설정의 문의, 이용약관, 개인정보 처리방침 행과 계정으로 시작 버튼 아래(시작, 설정, 함께, 초대, PC 로그인 화면)에 있다. 문의 주소는 `operator.json`과 같아야 한다(desktopTest).

## 사용자 결정 목록

2026-12-03 사용자 결정으로 1~6, 8, 11을 정했다. 7, 9, 10은 사용자 콘솔이나 계약 확인으로 남는다.

1. **개인정보 보호책임자**: 김준형(en `Junhyung Kim`, 서양식 이름 순), 직책 운영자(개인 개발자), 연락처는 공개한 운영자 이메일. 방침 13절에 썼다. (결정)
2. **시행일**: 0.2.3을 배포하는 날, **2026-12-04**(2026-12-04 사용자 승인). `effective.json` 한 곳에 썼다(네 파일의 `{EFFECTIVE_DATE}`가 함께 채워진다). 정책 버전 `PolicyVersions`, `web/src/session/policy.ts`도 같은 날짜 `2026-12-04`로, 이제부터 만드는 계정이 이 값을 남긴다. 기존 계정에 다시 동의를 받지 않는다(기존 계정의 기록 `draft-2026-10`은 그대로, 서버는 버전을 비교하지 않는다). 2026-12-02 초안보다 이용자 권리를 줄이지 않으므로 7일 전 게시 기준이다. (결정)
3. **이용 연령 만 16세**: PRD 개정 4(계정과 그룹 16+). Play 대상 연령 신고(13+)와 다르다(만 16세 미만은 로그인 없는 로컬 알람만). (결정, 제안대로)
4. **준거법과 관할**: 대한민국 법, 「민사소송법」상 관할 법원(운영자 주소지 전속관할은 약관규제법 제14조 위험). 해외 소비자의 강행규정 보호는 유지. (결정, 제안대로)
5. **문의 메일 보관 1년**: 법정 기간이 아니라 제안값. (결정, 제안대로)
6. **백업 최대 30일**: 지금 일일 덤프는 약 8일(7일 지난 덤프를 다음 실행 때 지움), PRD 6.7 PITR 계획(21일, 최대 30일)까지 덮는 상한. OCI 블록 볼륨 백업을 따로 켰다면 그 보관 기간도 30일 안인지 확인한다. (결정, 제안대로)
7. **Oracle 계약 법인명**: “Oracle(Oracle Cloud Infrastructure)”로만 썼다. OCI 계정의 계약 주체(예: Oracle Corporation, 한국오라클)를 확인해 넣을지 정한다. (남음)
8. **EU 대리인(GDPR 제27조)**: 지정하지 않고 출시하며 그 위험을 받아들인다. 유럽경제지역과 영국을 출시 국가에서 빼지 않는다. 방침 8절에 처리자(운영자, 대한민국)와 대리인을 두지 않았다는 사실, 직접 연락할 주소를 적었다(GDPR 제13조제1항(a)). (결정, 위험 수용)
9. **Cloudflare 웹 분석의 EEA, 영국, 스위스 제외**: 쿠키 없는 통계지만 EU ePrivacy(단말 정보 접근)를 엄격히 보면 동의가 필요하다는 해석이 있다. 방침 7절은 방문 통계를 계약 이행 이전과 나눠, 운영자가 받는 것은 개인을 알아볼 수 없는 합계라는 판단과 정당한 이익을 근거로 적었다. Cloudflare 설정의 EEA 방문자 제외를 켜면 쟁점이 줄어든다(권장, 사용자 콘솔 작업). (남음)
10. **수탁자 약관 확인**: 방침 6절은 각 회사의 데이터 처리 약관이 위탁 문서를 갈음한다고 썼다. Firebase 콘솔(프로젝트 설정, 개인정보 보호)의 데이터 처리 약관 수락 여부를 확인한다. Cloudflare와 Oracle은 가입 약관에 DPA가 포함된다. (남음)
11. **문의 메일함**: 개인 Gmail을 그대로 쓴다. DPA가 없어 위탁이 아니라, 이용자가 직접 보낸 메일을 Google 약관에 따라 보관하는 것으로 방침 7절 “문의 메일”에 따로 적었다. (결정, 제안대로)

### 2026-12-03 리뷰 반영(Gemini 반려 뒤)

- 약관 제3조4항: 동의 의제는 불리한 변경을 개별로 알리면서 의제 사실을 함께 알린 경우만(약관규제법 제12조). 일반 변경에는 의제 문구가 없다.
- 약관 제11조4항: 콘텐츠를 지우거나 숨기면 지체 없이 이유를 알리고, 7일 안의 이의 제기와 검토, 되돌리기.
- 약관 제14조2항: 운영상 또는 기술상 상당한 이유가 있을 때만, 미리 알리고 불리하면 제3조3항대로.
- 약관 제17조3항: 이용자의 배상 책임에 고의 또는 과실 요건.
- 방침 7절: 계약 이행 이전(Firebase, FCM, Cloudflare 접속 전달)과 방문 통계, 문의 메일을 나눴다.
- 방침 10절: 전체 화면 알림은 선택 권한(끄면 알림으로 울림).
- 방침 2, 4, 9절: 울림 상태 보고(울리는 동안 20초마다, Android 앱과 PC 앱), 기기별 맞춤 확인, 알림 전달 확인, 알람 가져오기 기록, 끝난 내보내기와 삭제 요청, 내보낸 철회 원장 파일, 웹 저장소(`larmu.ownerSeen.*`, `larmu.ring.hiddenHint`, `firebase-heartbeat-database`)를 실제와 맞췄다. 서버는 이 기간대로 지우게 고쳤다(아래 사실 근거).

## 법정 기재사항 대조

「개인정보 보호법」 제30조제1항과 시행령 제31조제1항, 제28조의8제2항(국외 이전), 「정보통신망법」 제22조의2(접근권한), GDPR 제13조, CCPA 고지 항목을 방침의 절에 대조했다.

| 기재사항 | 방침의 절 |
|---|---|
| 처리 목적(제30조①1) | 1 |
| 처리 항목(시행령 제31조①1) | 2 |
| 처리 및 보유 기간(①2) | 4 |
| 파기 절차와 방법, 법령상 보존 항목(①3의2) | 4 |
| 제3자 제공(①3) | 5(없음) |
| 민감정보 공개 가능성(①3의3) | 2(처리하지 않음) |
| 위탁(①4) | 6 |
| 가명정보(①4의2) | 3(처리하지 않음) |
| 정보주체와 법정대리인의 권리, 행사 방법(①5) | 8, 12 |
| 보호책임자 성명과 연락처(①6) | 13 |
| 자동 수집 장치의 설치, 운영, 거부(①7) | 9 |
| 안전성 확보 조치(시행령 ①3) | 11 |
| 자동화된 결정(시행령, 제37조의2) | 3(하지 않음) |
| 국외 이전: 항목, 국가와 시기와 방법, 이전받는 자와 연락처, 목적과 보유 기간, 거부 방법과 효과(제28조의8②) | 7 |
| 휴대폰 접근권한(정보통신망법 제22조의2) | 10 |
| 권익침해 구제 방법 | 14 |
| 변경 고지와 시행일 | 15 |
| GDPR 제13조(처리자, 근거, 정당한 이익, 수령인, 이전 보호조치, 보유, 권리, 민원, 자동화 결정) | 1~8, 13 |
| CCPA(범주, 출처, 목적, 판매와 공유 없음, 권리, 차별 금지) | 2, 1, 8 |

## 사실 근거(2026-12-03 확인)

- 처리 항목: 서버 Flyway V1~V12 스키마, `Accounts.kt`, `Rights.kt` `purgeUser`, Android `DeviceIdentity`(SSAID 다이제스트), 웹 저장소(`prefs.ts`, `roundStore.ts`, `signInReturn.ts`), 세션 쿠키(`Routes.kt` `__Host-la_session` 7일, HttpOnly, SameSite=Strict).
- 보유 기간: `Housekeeping.kt`(회차 30일, 감사 90일, 영수증 30일, 대기열 7일, 미접속 기기 90일, 철회 토큰 1일, 웹 기기는 마지막 세션이 끝나고(로그아웃, 제거, 교체, 7일 만료, 모든 기기 로그아웃) 30일, 철회 원장 행과 서버 밖 JSONL 파일 90일, 전달 확인 `delivery_acks`와 가져오기 기록 `imports`와 끝난 내보내기 `export_jobs` 30일, 끝난 삭제 작업 `deletion_jobs` 90일), `device_alarm_acks`(알람과 기기마다 1행, 기기와 함께 지움), `Rights.kt`(내보내기 15분, 삭제는 다른 기기 로그아웃 알림 뒤 최대 10분 안에 처리), V9(QR 24시간), `deploy/backup/backup-once.sh`(일일 덤프 7일). 테스트: `server/src/test/.../RetentionTest.kt`. 마이그레이션 없음.
- 운영 로그: 서버는 예외의 종류, SQL 상태, 코드 위치(스택 프레임), requestId만 남기고 메시지는 남기지 않는다(`Http.kt` `redacted`, `Application.kt`). Exposed가 실패한 SQL을 값과 함께 남기는 로그는 끈다(`logback.xml`). Caddy 접근 로그 없음.
- 울림 보고: Android 앱은 울리기 시작과 정지, 울리는 동안 20초마다 상태(`ExecutionReporting.HEARTBEAT`)와 알람 적용 확인을 보낸다. PC 앱(m10-desktop)도 같은 보고를 한다. 웹은 보내지 않는다.
- Firebase: firebase.google.com/support/privacy(인증은 미국에서만 처리, 삭제 뒤 180일 안에 백업까지 제거, 로그인 IP 몇 주, FCM은 Firebase 설치 ID와 전 세계 인프라). FCM 메시지에는 동기화 이벤트 본문(알람 이름과 시각 등)이 4KB 예산 안에서 실린다(`Worker.kt` `PayloadBudget`).
- Cloudflare: cloudflare.com/privacypolicy(Cloudflare, Inc., 101 Townsend St., privacyquestions@cloudflare.com, 주로 미국과 EEA 저장, DPF), Web Analytics FAQ와 “Data origin and collection”(쿠키 없음, IP 미저장, 프록시된 사이트는 같은 도메인 `/cdn-cgi/rum`으로 보고).
- 웹 분석 적용 범위: 공개 페이지만(`deploy/Caddyfile` `site_headers`). 앱 화면은 초대와 PC 로그인 토큰이 주소의 `#` 뒤에 있어 제외했다(deploy/README).

## 반영된 보완

### A. `larmu.fedcm` (9절 표, 2026-12-09 반영)

로그인 화면의 “Google로 계속하기”가 브라우저의 Google 계정 선택 창(FedCM)을 먼저 연다(웹 빌드에 `VITE_GOOGLE_CLIENT_ID`가 있으면 기본으로 켜짐, 브랜치 `web-fedcm`). 선택 창으로 로그인하지 못하면 이 브라우저는 7일 동안 선택 창을 쓰지 않는다. 그 표시가 localStorage `larmu.fedcm`(`off:<시각>`, 시각 하나, 계정과 무관)이다.

- 2026-12-09 `fedcm-dismiss`(운영 실측 뒤 판정 개정, deploy/README “로그인 방식 2”): 값 형식이 `off2:<시각>`(7일 쉼) 또는 `miss2:<시각>`(창이 안 뜬 것으로 보이는 실패 1회, 24시간 동안 연속 판정에만 씀)으로 바뀌었다. 여전히 시각 하나이고 계정과 무관하며, 7일 쉼은 이제 확실한 고장일 때만 남는다. 그래서 9절 표의 문장(“시각 하나”, “계정 선택 창으로 로그인하지 못한 브라우저에서 7일 동안…”, “7일이 지나면 쓰지 않음”)은 그대로 맞다고 보고 고치지 않았다(판단). 옛 `off:` 값은 읽지 않는다.
- 같은 브랜치에서 sessionStorage `larmu:fedcmSkip`(값 `1`, 이 탭에서 선택 창이 로그인하지 못했으니 다음 누름은 Google 로그인 페이지로)이 생겼다. 이 탭에서 로그인하면(세션 성립) 지우고, 탭을 닫으면 브라우저가 지운다. 아래 A2로 반영했다.

### A2. `larmu:fedcmSkip` (9절 세션 저장소 행, 2026-12-09 반영)

- 결정: A와 같은 종류(실제 저장 항목을 빠짐없이 적는 보완)라 A의 사용자 결정(2026-12-09, 공지 없이 반영)을 따라 **사소한 보완**으로 넣었다(오케스트레이터 지시 2026-12-09). 시행일(`effective.json`), `## 15`의 이전 버전 줄, 정책 버전은 그대로다.
- 9절 세션 저장소(sessionStorage) 행의 세 칸 끝에 ko와 en을 같은 뜻으로 덧붙였다.
  - ko: 이름 또는 내용 “, 이 탭에서 Google 계정 선택 창으로 로그인하지 못한 표시(`larmu:fedcmSkip`, 값 하나)”, 목적 “, 이 탭의 다음 로그인을 Google 로그인 페이지로 바로 보내기”, 보관 기간 “, 선택 창 표시는 이 탭에서 로그인하거나 탭을 닫으면 삭제”.
  - en: “, a mark that the browser's Google account chooser did not sign you in on this tab (`larmu:fedcmSkip`, one value)”, “, sending this tab's next sign-in straight to Google's sign-in page”, “; the chooser mark is deleted when you sign in on this tab or close it”.
- 이 항목을 쓰는 코드는 브랜치 `fedcm-dismiss`에 있어, 배포하면 방침과 기능이 함께 나간다.

- 사용자 결정(2026-12-09): 실제 저장 항목을 빠짐없이 적는 **사소한 보완**으로 바로 반영한다. 공지 기간을 두지 않고 시행일(`effective.json` `2026-12-04`), `## 15`의 이전 버전 줄, 정책 버전(`PolicyVersions`, `web/src/session/policy.ts`)은 그대로다. 방침에는 최종 수정일 표기가 따로 없어 더하지 않았다. 이 항목을 쓰는 코드는 같은 브랜치에 있어, 배포하면 방침과 기능이 함께 나간다.
- 9절 localStorage 행의 “이름 또는 내용”, “목적”, “보관 기간” 끝에 ko와 en을 같은 뜻으로 덧붙였다(`privacy-ko.md`, `privacy-en.md`).
- 2절과 7절은 고치지 않았다. 선택 창은 버튼을 누를 때만 Google(accounts.google.com)에 접속해 지금 쓰는 “로그인 때의 IP 주소와 브라우저 정보”(2절 Firebase 인증 행, 7절 이전 항목) 범위 안이다. 2절과 6절, 7절의 “Google Firebase 인증”을 “Google 로그인(Firebase 인증)”으로 넓혀 쓰는 것은 다음 개정 때 함께 본다(아래 B와 같이).

## 대기 중 개정(초안, 게시 전)

브랜치 `web-fedcm`(2026-12-09, 배포 전)에서 생긴 차이다. 방침 파일(`privacy-*.md`)은 이 항목으로 아직 고치지 않았다. 사용자가 개정 여부를 정하면 아래 문장을 ko, en 파일에 넣고, 의미가 바뀌므로 위 “고칠 때” 절차(시행일, `## 15`의 이전 버전 줄, 정책 버전)를 따른다.

### B. 랜딩의 Google 버튼을 켤 때 (`VITE_LANDING_GIS=1`, 기본 꺼짐)

랜딩 위젯을 켜면 공개 첫 페이지를 **열기만 해도** Google(accounts.google.com)에 요청이 간다. GIS 스크립트, 버튼 프레임, 브라우저의 FedCM 계정 조회가 그렇다. 이때 IP 주소, 브라우저 정보, Referer(출처만, `strict-origin`), 이 브라우저의 Google 로그인 상태(Google 쿠키)가 간다. 지금 방침은 Google에 가는 정보를 “로그인 때”로만 적으므로 아래 개정 없이는 켜지 않는다. 꺼져 있으면 첫 페이지는 Google에 아무 요청도 하지 않는다(Caddy e2e, landing e2e로 확인).

- 2절 “다른 사람이 함께 처리하는 정보” 표에 행을 더한다(Firebase 인증 행 다음).
  - ko: `| Google 로그인 버튼(Google Identity Services, 공개 첫 페이지) | 첫 페이지를 열 때의 IP 주소와 브라우저 정보, 첫 페이지의 출처(https://larmu.app, 경로 없음), 이 브라우저의 Google 로그인 여부(Google 쿠키) | Google에 로그인한 방문자에게 이름과 사진이 든 “OO(으)로 계속” 버튼을 보여 주기. 누르면 위 Firebase 인증 행대로 로그인 |`
  - en: `| Google sign-in button (Google Identity Services, the public home page) | When you open the home page: IP address and browser details, the page's origin (https://larmu.app, no path), whether this browser is signed in to Google (Google's cookies) | Showing visitors signed in to Google a “Continue as …” button with their name and photo. Pressing it signs you in as in the Firebase Authentication row above |`
- 한눈에 보기 넷째 줄에 덧붙인다.
  - ko: `공개 첫 페이지의 Google 로그인 버튼은 페이지를 열 때 Google에 접속합니다.`
  - en: `The Google sign-in button on the public home page connects to Google when the page opens.`
- 7절에는 “방문 통계”처럼 소절을 따로 둔다. 로그인 전 방문자에게도 일어나므로 계약 이행 근거가 아니기 때문이다.
  - ko 제목 `### 첫 페이지의 Google 로그인 버튼`, 본문: `공개 첫 페이지(larmu.app)는 Google에 로그인한 방문자에게 Google의 로그인 버튼을 보여 주려고, 페이지를 열 때 Google LLC(미국)의 버튼을 불러옵니다. 이 처리는 서비스 제공에 꼭 필요한 처리가 아니라 운영자의 정당한 이익(가입과 로그인을 쉽게 하기)을 근거로 합니다. 이때 Google은 IP 주소, 브라우저 정보, 페이지의 출처(경로 없음), Google 쿠키로 아는 로그인 여부를 받고, Google의 개인정보처리방침에 따라 처리합니다. 운영자는 이 정보를 받지 않습니다. 버튼을 누르기 전에는 로그인하지 않고 계정 정보도 넘어오지 않습니다. 첫 페이지를 거치지 않고 로그인 페이지(/login)로 들어오거나 브라우저에서 서드파티 쿠키와 서드파티 로그인을 막으면 이 요청이 없거나 줄어듭니다.`
  - en 제목 `### The Google sign-in button on the home page`, 본문: `To show visitors signed in to Google its sign-in button, the public home page (larmu.app) loads that button from Google LLC (United States) when it opens. This is not needed to provide the service; it rests on the operator's legitimate interest (making sign-up and sign-in easy). Google receives your IP address, browser details, the page's origin (no path) and, through its cookies, whether you are signed in to Google, and handles them under Google's privacy policy. The operator does not receive them. Nothing signs you in and no account details are passed on until you press the button. Going straight to the sign-in page (/login) instead of the home page, or blocking third-party cookies and third-party sign-in in your browser, avoids or reduces these requests.`
  - “이전을 거부하려면”에 한 줄: ko `- 첫 페이지의 Google 로그인 버튼 요청은 로그인 페이지(/login)로 바로 들어오면 일어나지 않습니다.` / en `- The home page's Google sign-in button makes no request if you go straight to the sign-in page (/login).`
- 9절 표에 행을 더한다(세션 저장소 행 다음).
  - ko: `| 세션 저장소(sessionStorage) | 첫 페이지의 Google 버튼으로 로그인한 결과(`larmu:landingSignIn`: 계정 내부 번호, 이 로그인으로 로그아웃된 브라우저의 이름과 수, 계정을 새로 만들었는지) | 로그인 뒤 열리는 앱 화면에 알리기(로그아웃된 브라우저 안내, 가입 완료 안내) | 앱이 1분 안에 한 번 읽고 바로 삭제, 탭을 닫으면 삭제(1분이 지난 값은 쓰지 않음) |`
  - en: `| Session storage (sessionStorage) | The result of a sign-in with the home page's Google button (`larmu:landingSignIn`: the account's internal number, the names and number of browsers this sign-in signed out, whether it made the account) | Telling the app page that opens next (the signed-out browsers notice, the account made notice) | Read once by the app within 1 minute and deleted at once, or deleted when you close the tab (a value older than 1 minute is not used) |`
- 9절 표 아래 문단에 덧붙인다.
  - ko: `첫 페이지의 Google 로그인 버튼은 Google이 자기 쿠키(accounts.google.com)를 읽어 로그인 여부를 확인합니다. 운영자는 그 쿠키를 두거나 읽지 않습니다.`
  - en: `The Google sign-in button on the home page lets Google read its own cookies (accounts.google.com) to know whether you are signed in. The operator neither sets nor reads them.`
- 사용자 결정이 더 필요한 점: Google 쿠키를 읽는 위젯이라 EU ePrivacy(단말 정보 접근)를 엄격히 보면 위 결정 9(Cloudflare)보다 동의 요구 해석이 강하다. EEA, 영국, 스위스 방문자에게는 끄거나 동의를 받을지 정해야 한다(지금 코드는 지역을 가리지 않는다).

### C. 그룹 삭제와 닫힌 그룹 (PRD 개정 13, 브랜치 `group-leave`, 2026-12-09)

소유자가 혼자 남은 그룹을 삭제할 수 있게 됐다(`DELETE /groups/{id}`). 서버는 그룹, 그 그룹 알람(지움 표시 포함), 초대 링크, 멤버십(지난 기간 포함), 회차와 그 응답 기록(이미 나간 멤버의 것 포함)을 즉시 지운다. 기기에 이미 보낸 동기화 기록은 지금 4절의 보관 기간(30일) 그대로다. 지금 방침 문장과 어긋나지는 않는다(보유 기간보다 일찍 파기하는 쪽이고, 4절 첫 문장 “목적을 이루면 지체 없이 파기”에 들어간다). 그래서 **필수 개정은 아니고**, 다음 개정 때 함께 넣을 보완이다. 넣으면 의미가 더해지므로 위 “고칠 때” 절차를 따른다.

- 4절 표에 행을 더한다(“직접 지운 알람” 다음).
  - ko: `| 삭제한 그룹 | 혼자 남은 소유자가 그룹을 삭제하면 그룹, 그룹 알람, 초대 링크, 멤버십, 울림과 응답 기록(이미 나간 멤버의 기록 포함)을 바로 파기. 기기에 보낸 변경 기록은 30일 뒤 파기 |`
  - en: `| Deleted groups | When the owner left alone in a group deletes it, the group, its alarms, invite links, memberships, and ringing and response records (including those of members who already left) are deleted at once. Change records sent to devices are deleted after 30 days |`
- 8절 권리 표 “처리 정지와 동의 철회” 행 끝에 덧붙인다.
  - ko: `혼자 남은 그룹은 삭제할 수 있습니다`
  - en: `A group you are alone in can be deleted`
- 화면 용어: 앱과 웹은 이제 “보관”을 “닫힌 그룹”이라고 부른다. 4절 “계정을 삭제하면” 3번의 “멤버가 없으면 보관 처리합니다”는 뜻이 같으니 그대로 두어도 된다. 바꾼다면 ko `넘겨받을 멤버가 없으면 그룹을 닫습니다(앞으로의 알람 취소)`, en `if no one can take over, the group is closed (upcoming alarms canceled)`. 지금 문장의 “멤버가 없으면”은 실제 규칙(“넘겨받을 수 있는 멤버가 없으면”: 30일 미접속이나 삭제 중인 멤버는 빠짐)보다 좁게 읽힐 수 있어, 바꿀 때 함께 맞춘다.

### D. Play 제출 준비 (브랜치 `play-fixes`, 2026-12-09, 필수 아님)

docs/play/data-safety.md D1~D3, permissions.md P1에서 나온 것이다. 지금 방침과 어긋나는 사실은 없고(로그인 전 전송 없음은 코드로 확인, 생체 권한은 앱에서 뺌, 앱 문구의 “운영 로그 14일”은 앱 쪽을 고침), 아래는 정확도를 높이는 보완이다. 넣으면 위 “고칠 때” 절차를 따른다.

- 8절 권리 표 “열람과 내보내기”, “삭제(계정 삭제)” 행의 웹 화면 이름: 웹 메뉴는 지금 “계정”(`/account`, `web.nav.acct`)이고 “계정과 데이터”라는 화면은 없다(웹 v4 재디자인에서 또 바뀌면 그때 맞춘다).
  - ko: `웹의 계정과 데이터에서` → `웹의 계정 화면(larmu.app/account)에서`
  - en: `On the web: Account & data,` → `On the web: the Account page (larmu.app/account),`
- 8절 “삭제(계정 삭제)” 행 끝에 공개 안내를 더한다(Play 계정 삭제 URL과 같은 곳).
  - ko: `앱 없이 하는 방법과 로그인할 수 없을 때의 요청은 [지원 페이지](https://larmu.app/support/#delete)에 있습니다`
  - en: `How to do it without the app, and how to ask when you cannot sign in, is on the [support page](https://larmu.app/en/support/#delete)`
- 4절 운영 로그 문장(선택): 운영 로그는 기간이 아니라 크기로 지운다(`deploy/compose.oracle.yaml`, 서비스마다 `json-file` 10MB × 3).
  - ko: `운영 로그에는 개인정보를 남기지 않습니다(오류의 종류, 코드 위치, 요청 번호만 기록). 서버 구성요소마다 최근 로그 일정량(30MB)만 두고 오래된 것부터 지웁니다.`
  - en: `Operational logs hold no personal information (only the kind of error, where in the code it happened and a request number). Each server component keeps only a fixed amount of recent logs (30 MB) and deletes the oldest first.`
- 10절 권한 목록: 바꿀 것 없음. `USE_BIOMETRIC`, `USE_FINGERPRINT`는 다음 APK부터 빠져 지금 목록과 맞는다.

## 알려진 차이와 후속

- 앱 정책 링크(2026-12-03 연결): 설정의 문의, 이용약관, 개인정보 처리방침 행과 계정으로 시작 버튼 아래의 짧은 동의 문장과 두 링크. 알람 편집 화면의 작은 “계정으로 시작” 글자 버튼 아래에는 넣지 않았다(같은 경로의 다른 입구에서 보임).
- 삭제된 계정의 빈 기록에 언어와 시간대 같은 설정값이 남는다(방침 4절에 그대로 적었다). 지우려면 `Rights.purgeUser`를 고친다.
- 직접 지운 알람은 제목을 포함한 삭제 표시로 계정 삭제 때까지 남는다(방침 4절). 줄이려면 삭제 표시에서 제목을 비우는 서버 변경이 필요하다.
- 멤버가 아무도 남지 않은 닫힌 그룹(계정 삭제나 이전 앱의 “보관하고 나가기”로 생김)은 그룹 이름과 알람 지움 표시가 그대로 남는다(방침에 따로 적지 않음). 지우려면 이런 그룹을 정리하는 Housekeeping 작업이 필요하다(PRD 개정 13 뒤의 후속).
- 「개인정보의 안전성 확보조치 기준」의 접속기록 보관(개인정보처리시스템 접속 기록 1년 이상)은 운영자의 관리 접속 기록 이야기라 방침에 쓰지 않았다. 지금 보관 여부를 확인한다.
