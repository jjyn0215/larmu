# oracle-test3 배포·운영 런북

> **현재 상태(2026-12-31 08:07 UTC = 17:07 KST~):** `current`는 release **`20261231T080512Z`**다(운영 기록 (22)). **서버가 Go다**(G8 전환, (21)). **웹은 v4 화면이 기본이다**(웹 V8, (22)). Caddyfile·DB는 0.2.4 그대로다.
> - 서버: **Go** 이미지 `letsalarm-server-go:e451e61ee37b`(VM ID `1fbb83dc4f04`, 브랜치 `server-go-g8` CI #172 아티팩트, `.env`의 `SERVER_GO_IMAGE`), `mem_limit 512m`·`GOMEMLIMIT 400MiB`, tzdb 2026c(`/app/zoneinfo.zip`), Firebase 검증기·FCM 송신기 켬. 관찰 기간(S8, 4주) 중이다. 관찰 기간(~2027-01-27)에는 **Go release `20261230T103051Z`(웹 롤백 대상)와 Kotlin release `20261221T042002Z`(Kotlin 롤백 경로) 폴더, Kotlin 이미지를 지우지 않는다**. caddy·backup은 (22)부터 `20261231T080512Z` 폴더를 bind mount로 쓴다.
>   Go 전 Kotlin 서버: 이미지 `letsalarm-server:20261221T005608Z`(master `21061c86`, 운영 기록 (18), `.env`의 `SERVER_IMAGE`로 남음), **Firebase 모드(`auth=FIREBASE, push=FCM`)**. Flyway는 **V1~V9, V11~V13**이다(V10 없음, 아래 운영 기록 (10)의 번호 주의. V13은 `device_pairings` 플랫폼 제약에 `WEB`을 더함). 웹 QR 로그인과 그룹 삭제가 들어갔다.
> - 웹: master `1e03cd71`(웹 V8 병합 `f6bc3103`, 운영 기록 (22). 그 전은 `31808638`)의 `build:release`. **v4 화면이 기본**이고 `?ui=v3`로 옛 화면을 켜고 기억한다(V8 뒤 2주, V9에서 지움). 빌드 설정은 그 전과 같다(랜딩 Google 버튼 켬 `VITE_LANDING_GIS=1`, 클라이언트 ID는 `gis-*`·`googleSignIn-*` 청크에만). 랜딩은 로그아웃한 방문자에게 Google 버튼을 그린다(첫 페이지에서 Google 스크립트·스타일·버튼 프레임 요청, 처리방침 7절).
>   대기 중인 버튼 자리는 첫 화면부터 잡혀 있고 투명·`aria-hidden`·`inert`라 버튼이 와도 히어로가 움직이지 않는다((19). (18)의 `visibility: hidden`에서는 Google이 버튼 크기를 정하지 않아 버튼이 끝내 보이지 않았다). 버튼 칸은 `color-scheme: light`라 다크 화면에서도 Google 프레임 둘레가 희게 칠해지지 않는다((20)). 웹 v4는 `?ui=v4` 플래그 뒤(기본 꺼짐).
> - 개인정보처리방침 2026-12-21 시행(개정 B·D, 새 계정 정책 버전 `2026-12-21`), 약관 2026-12-04 그대로. `/support/#delete`에 계정 삭제 안내(ko·en·ja).
> - Caddyfile·compose·`backup/`·`server-runtime.Dockerfile`은 (17)과 같다(`cmp`·`diff -rq`). 로그인 화면은 브라우저의 Google 계정 선택 창(FedCM) 먼저, 못 쓰면 리디렉션(아래 “로그인 방식 2”), 그 아래 웹 QR.
>   CSP: 공개 페이지에 Google 버튼 출처(`gsi/client`·`gsi/style`·`gsi/`)와 `style-src 'unsafe-inline'`, 앱은 `connect-src`의 `https://accounts.google.com/gsi/`만(`style-src 'self'` 그대로). 처리방침 9절에 `larmu.fedcm`·`larmu:fedcmSkip`.
> - `https://larmu.app/apt`·`/rpm`·`/updates/linux.json`은 (15)대로 `~/letsalarm/linux-repo`(`.env` `LARMU_LINUX_REPO_DIR`)에서 나가고, 데스크톱 **0.1.2**와 0.1.1이 있다(`{"version":"0.1.2"}`, 운영 기록 (18)).
> 웹은 그 밖에 v4 앱(옛 v3 앱은 `?ui=v3`)과 랜딩(B2, 아침 하늘·밤 하늘, 3D 폰 무대), 서드파티 고지(`/third-party-notices.txt`), Larmu 알람음 7개(`/assets/*.ogg`, Safari는 `.wav`)다. 인앱 브라우저에는 실제 브라우저로 가라는 안내가 나온다.
> 응답 헤더는 `Referrer-Policy: no-referrer`다(모든 경로). 랜딩 HTML 3개(`/`·`/en/`·`/ja/`)의 referrer meta만 `strict-origin`(Google 버튼이 출처만 받음), 그 밖의 HTML은 `no-referrer`. 공개 페이지 CSP에만 Cloudflare Web Analytics 비컨 경로가 있다(운영 기록 (14)).
> auth 도메인은 `larmu.app`(`/__/auth` 프록시)이다. `/.well-known/assetlinks.json`은 release·debug 지문을 내준다.
> 되돌릴 때(아래 운영 기록 (22)·(21)·(20)·(19)·(18)·(17)·(16)·(15)·(14)·(13)·(12)·(11)·(10)):
> - **웹 V8만 되돌리기(서버·DB·`.env`·Caddyfile 무관, 아래 “웹 배포 (Go 서버 뒤)” 4)**: screen 안에서 `~/letsalarm/releases/20261231T080512Z/deploy/release/rollback-web.sh 20261230T103051Z`. caddy·backup을 G8 release의 웹(v3 기본, 0.2.4 웹)으로 다시 만들고 `current`를 `20261230T103051Z`로 돌린다. 저장소를 고쳐 다시 빌드하지 않는다.
> - **Go 서버를 Kotlin으로(DB 작업 없음, 아래 "Go 서버 전환 런북"의 롤백)**: screen 안에서 `~/letsalarm/releases/20261230T103051Z/deploy/release/rollback-go.sh 20261221T042002Z`. Kotlin compose로 `--no-deps server`를 올리고 `current`를 `20261221T042002Z`로 돌린다. 실패하면 같은 런북의 "롤백 실패". 전환 직전 dump는 `alarm-20261230T103208-105716.dump`(지우지 않는다).
> - **G8 뒤 웹만 되돌리기**: 아래의 Kotlin 시기 release로 `--no-deps caddy backup`을 올리는 줄들은 `current`를 서버 compose가 Kotlin인 release로 옮기므로 G8 뒤에는 쓰지 않는다. 웹은 `rollback-web.sh <Go release ID>`로 Go release끼리만 오간다(아래 “웹 배포 (Go 서버 뒤)”). 옛 웹 번들이 필요하면 그 번들을 `make-web-release.sh <새 ID> --dist <번들>`로 새 웹 release로 만든다.
> - 다크 흰 상자 수정만 되돌리기(서버·DB·`.env`·Caddyfile 무관): release `20261221T013345Z`의 compose로 `--no-deps caddy backup`, `current`를 `20261221T013345Z`로(다크 화면에서 버튼 둘레가 다시 흰 상자로 보일 뿐이라 쓸 일은 없다).
> - Google 버튼 표시 수정만 되돌리기(서버·DB·`.env`·Caddyfile 무관): release `20261221T005608Z`의 compose로 `--no-deps caddy backup`, `current`를 `20261221T005608Z`로(랜딩 버튼이 다시 안 보이게 될 뿐이라 쓸 일은 없다).
> - 0.2.4 웹을 (17)의 웹으로(DB·서버 무관): release `20261209T055326Z`의 compose로 `--no-deps caddy backup`, `current`를 `20261209T055326Z`로. 2026-12-21 판 방침과 랜딩 버튼이 함께 빠진다(그 번들은 버튼이 꺼진 빌드와 12-04 판).
>   저장소 소스의 날짜는 고치지 않고 다시 빌드하지 않는다. 다시 낼 때는 “웹 배포 절차” 1번부터 그날 날짜로(같은 절 7).
> - 0.2.4 서버까지(V13은 남김): `.env.bak-20261221T005608Z`를 `.env`로 복사하고 release `20261209T055326Z`의 compose로 `--no-deps server`, 이어서 `--no-deps caddy backup`, `current`를 `20261209T055326Z`로.
>   V13은 CHECK를 넓히기만 해서 남겨 둔다(옛 이미지는 Flyway 기본값으로 앞선 버전 파일을 무시하고 뜬다). 옛 서버가 `platform='WEB'` 페어링 행을 읽을 수 있는지는 확인하지 않았다: 되돌리기 전에 그 행 수를 보고, 있으면(만료된 것 포함, (18) 확인 때 1행) 먼저 확인한다. 사전 dump는 `alarm-20261221T005659-134513.dump`(지우지 않는다).
> - 리눅스 0.1.2: 저장소에서 내리지 않는다(캐시 1년, 같은 버전을 다른 내용으로 다시 못 씀). 잘못 냈으면 다음 버전으로 덮는다. 폴더를 (18) 전으로 돌려야 하면 `~/larmu-linux-repo-bak-20261221T0109Z.tar`(LXC, 600)를 풀어 아래 “Linux 저장소”의 두 줄로 올린다.
> - fedcm-dismiss만 되돌리기(DB·서버·`.env`·Caddyfile 무관): release `20261209T043745Z`의 compose로 `--no-deps caddy backup`, `current`를 `20261209T043745Z`로(웹은 (16)의 web-fedcm 번들, 방침에 `larmu:fedcmSkip` 줄 없음).
> - web-fedcm만 되돌리기(DB·서버·`.env` 무관): release `20261209T041822Z`의 compose로 `--no-deps caddy backup`, `current`를 `20261209T041822Z`로(웹은 리디렉션만인 0.2.3 번들, CSP에 `gsi` 없음, 저장소는 그대로 나감).
> - Linux 저장소만 내리기(DB·서버·웹 무관): `.env`에서 `LARMU_LINUX_REPO_DIR` 줄을 지우고(= `.env.bak-20261209T041822Z` 복사) **현재 release**의 compose로 `--no-deps caddy`(세 경로 404, 폴더는 남김).
> - Caddyfile까지 0.2.3으로: release `20261203T173424Z`의 compose로 `--no-deps caddy`, `current`를 `20261203T173424Z`로(그 compose는 이 변수를 읽지 않아 `.env` 줄은 남겨도 된다).
> - 0.2.3 이전으로(DB 변경 없음): `.env.bak-20261203T173424Z`를 `.env`로 복사하고 release `20261202T133315Z`의 compose로 `server`를 올린 다음 `caddy backup`을 올리고 `current`를 돌린다(약관·방침 정식본과 비컨 CSP도 빠진다).
> - 0.2.2 서버·웹 이전으로(DB 변경 없음): `.env.bak-20261202T133315Z`를 `.env`로 복사하고 release `20261202T063056Z`의 compose로 `server`를 올린 다음 `caddy backup`을 올리고 `current`를 돌린다.
> - sound 이전으로: `.env.bak-20261202T063056Z`를 `.env`로 복사하고 release `20261202T043514Z`의 compose로 `server`를 올린 다음 `caddy backup`을 올리고 `current`를 돌린다.
>   V12 열(`participations.sound`)은 남겨 둔다. 옛 이미지에는 V12 파일이 없지만 Flyway 기본값(`*:future` 무시)이라 기동 검증을 통과하고, 열은 `NOT NULL DEFAULT`라 옛 코드의 INSERT도 된다.
> - 웹만 GIS로: release `20261202T042607Z`의 compose로 `… --no-deps … caddy backup`을 올리고 `current`를 돌린다(서버는 그대로 두면 sound 웹만 빠진다).
> - 서버까지 더 앞으로: (10)의 방법을 쓴다. `.env.bak-20261202T042607Z`를 복사하고 `20261202T000752Z`의 compose로 `server`를 올린 다음 `caddy backup`을 올린다.
> **HTTPS(I4, deploy-plan 3.8 ①·②)**: `https://larmu.app`은 Cloudflare 엣지 → 터널 `cloudflared`(프로필 `tunnel`, 포트 없음) → `caddy:8081`(HSTS)로 온다.
> **2026-11-30 사용자가 Access를 해제해 공개 상태다(의도).** `/`(랜딩)·`/schedules`(앱)·`/api/*`가 Access 없이 열려 있다.
> 웹 세션은 `__Host-la_session`(Secure)이고 `WEB_ORIGINS=https://larmu.app`이다. Tailscale `http://100.89.229.73`은 health·운영 점검과 Android(bearer)용이고, 이 출처의 웹 로그인은 403 `ORIGIN_DENIED`다.
> 되돌리기:
> - 터널만 내리기·쿠키 되돌리기는 deploy-plan 4.6이다(`.env.bak-i4-20261029T073435Z`는 ① 직전, `.env.bak-i4c-20261029T073559Z`는 ② 직전).
> - 코드는 직전 release `20261102T131002Z`로 돌린다(`.env.bak-20261130T143459Z`). 다만 **V8 제약**이 있다: 연령이 NULL인 users 행이 생겼으면, 옛 이미지를 띄우기 **전에**
>   s1-verification 14.15의 표식 채우기 SQL을 먼저 실행한다. V7 열은 남겨 둬도 된다(14.14).
> 어느 쪽이든 **서비스를 지정한 `up`**만 쓴다(아래 “알려진 제약”). PITR(pgBackRest)은 아직 oracle 구성에 없다(일일 pg_dump만 사용).
> 이력:
> - 2026-10-18 `20261018T084254Z` disabled 배포(7절) → 15:32 Firebase 첫 시도 실패·롤백(8절) → 16:04 `20261018T160217Z`(9절) → 22:06 `20261018T220405Z`(10절) → 22:38 `20261018T223644Z`(12절).
> - 2026-10-25 03:32 `20261025T032454Z` → 04:59 `20261025T045345Z` → 2026-10-28 11:37 `20261028T112947Z` → 2026-10-29 07:35 HTTPS 켬 → 2026-11-02 13:16 `20261102T131002Z`.
> - 2026-11-30 14:47 `20261130T143459Z` → 2026-12-01 11:56 `20261201T114618Z`(웹만) → 13:29 `20261201T131853Z`(웹·Caddyfile).
> - 2026-12-02 00:20 `20261202T000752Z-proxy`(`/__/auth` 프록시만) → 00:33 `20261202T000752Z`(웹 GIS·auth 도메인) → 04:29 `20261202T042607Z`(서버 V9·V11·스누즈 범위, 새 랜딩) → 04:35 `20261202T043514Z`(웹 리디렉션 로그인·Caddyfile) → 06:32 `20261202T063056Z`(서버·웹 sound, Flyway V12) → 13:34 `20261202T133315Z`(서버·웹 today-fixes·ring-fixes, DB 변경 없음, 운영 기록 (13)).
> - 2026-12-03 17:36 UTC(2026-12-04 02:36 KST) **`20261203T173424Z`**(0.2.3: 서버·웹·Caddyfile, 약관·방침 시행 2026-12-04, DB 변경 없음, 아래 운영 기록 (14)).
> - 2026-12-09 04:20 UTC(13:20 KST) **`20261209T041822Z`**(caddy만: Linux 저장소 apt·rpm, 데스크톱 0.1.1, 아래 운영 기록 (15)) → 04:38 UTC(13:38 KST) **`20261209T043745Z`**(caddy·backup: 웹 web-fedcm·Caddyfile CSP, 아래 운영 기록 (16)) → 05:54 UTC(14:54 KST) **`20261209T055326Z`**(caddy·backup: 웹 fedcm-dismiss, 방침 `larmu:fedcmSkip`, 아래 운영 기록 (17)).
> - 2026-12-21 00:57 UTC(09:57 KST) **`20261221T005608Z`**(0.2.4: 서버 Flyway V13·웹 랜딩 Google 버튼 켬·방침 시행 2026-12-21, 리눅스 0.1.2 01:10 UTC, 아래 운영 기록 (18)) → 01:34 UTC(10:34 KST) **`20261221T013345Z`**(caddy·backup: 랜딩 Google 버튼이 보이게, 아래 운영 기록 (19)) → 04:21 UTC(13:21 KST) **`20261221T042002Z`**(caddy·backup: 다크 화면 Google 버튼 흰 상자 없앰, 아래 운영 기록 (20)).
> - 2026-12-30 10:32 UTC(19:32 KST) **`20261230T103051Z`**(server만 Kotlin → Go, G8, 아래 운영 기록 (21)).
> `dc` 함수는 `firebase.env`를 함께 읽으므로 **되돌리기에는 쓰지 않는다**(deploy-plan 4.2의 새 셸 명령을 쓴다).

## 운영 기록 2026-12-31 (22) — release `20261231T080512Z` (caddy·backup: 웹 V8, v4 화면 기본, 서버·DB·`.env`·Caddyfile 변경 없음, 사용자 승인 2026-12-31 “배포 뒤 확인”)

- 대상: master `1e03cd71`(웹 V8 병합 `f6bc3103` 뒤 TASKS만 바뀜). 빌드는 깨끗한 worktree(master로 detach)에서 `build:release`, 설정은 (18)과 같다(셸 `VITE_GOOGLE_CLIENT_ID` = release `google-services.json`의 client_type 3 값 하나, `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`, `VITE_LANDING_GIS=1`, `web/.env.local`). 가드 0, 로그의 클라이언트 ID 0건, ID는 `gis-*`·`googleSignIn-*` 청크에만. 번들: 랜딩 3개 `lp-gsi`·`strict-origin`, 나머지 HTML 8개 `no-referrer`, `gis-*`에 `gsi/client`, 자리표시자 0, 313파일.
- 순서: LXC `make-web-release.sh 20261231T080512Z`(tarball sha256 `56c45d45…` VM에서 일치, 웹 트리 `26bc7c58…`) → VM screen `prepare-web.sh`(모두 통과: 마이그레이션 12개·`compose.oracle.kotlin.yaml`이 G8 release와 같음, Caddyfile·`backup/`·`linux-repo/empty` 같음, `.env` 같음(`.env.bak-20261231T080512Z`), postgres·server·cloudflared 설정 해시 = 새 compose, caddy·backup은 `20261221T042002Z`에서 돌던 것과 폴더만 다름, dry-run은 caddy·backup만, `check-web.sh --before` 6개 통과) → `up-web.sh`(08:06:55 UTC 시작, `up` 17초, 종료 0).
- `check-web.sh` 모두 통과: caddy running·backup healthy, 재시작 0, 마운트 3개가 새 release, postgres(`b8f27072ccdb`)·server(`df1d3c11dcf8`)·cloudflared(`a054e31a89c7`)가 같은 컨테이너·시작 시각, 두 주소의 `/`·`/login` 200·`/api/health/ready` ready, Tailscale 주소에서 `/`·`/login`·첫 스크립트가 release 파일과 바이트까지 같음, caddy error 0, backup 첫 dump `alarm-20261231T080709-7.dump`.
- `snap.sh` 전후: 우리 caddy·backup만 바뀌었다. 다른 컨테이너·포트·네트워크 그대로이고, 원래 재시작을 되풀이하는 다른 서비스의 `sikr-backup-1`만 재시작 수가 늘었다(19169 → 19170, 무관, 건드리지 않음). VM: Mem 가용 10Gi, 디스크 49%, load 0.13.
- 밖에서 확인(LXC → `https://larmu.app`, 로그아웃 상태 실제 Chrome): `/login` 기본이 v4(`html.v4`, v4 로그인 카드), `?ui=v3`면 옛 화면이고 다음 `/login`에도 기억, `?ui=v4`로 다시 v4. 랜딩 `.lp-gsi` 있음. 콘솔은 앱 페이지의 Cloudflare 비컨 CSP 막힘((14), 의도), 로그아웃 상태의 `/sessions/csrf` 401, 랜딩 비컨의 연결 거부(이 LXC DNS)뿐. 공개 경로 16개 200, 인증 없는 `ring-plan` 401, 없는 asset 404. 로그인 뒤 사이드바(`.side`)는 운영에 로그인할 수 없어 보지 못했다(사용자 확인).
- 롤백 지점: 위 “현재 상태”의 첫 되돌리기(`rollback-web.sh 20261230T103051Z`). 사용자 실기기 확인은 V8 목록(데스크톱 Chrome·Firefox, 울리는 브라우저의 새로 고침 뒤 첫 클릭, 휴대폰 브라우저, 화면 낭독기, `?ui=v3`, 랜딩).

## 운영 기록 2026-12-30 (21) — release `20261230T103051Z` (server만 Kotlin → Go, G8 전환, DB·웹·Caddyfile 변경 없음, 사용자 승인 2026-12-30)

- 전환: 10:32:18 UTC(19:32 KST) `up --no-deps --wait server`, 6초 뒤 healthy. 밖에서 1.4초 간격으로 읽은 `/api/health`는 10:32:18.4 마지막 200 → 10:32:19.9·21.3에 502(Tailscale 두 번, `larmu.app` 한 번) → 10:32:22.7부터 두 주소 모두 200. 중단은 약 4초였다.
- 순서: LXC에서 `send-go-image.sh --image-only 52729507820`(CI #172, `server-go-g8` `e451e61e`, 로컬 `d39a7e2d`) → `make-go-release.sh 20261230T103051Z`(32파일, 마이그레이션 12) → VM screen에서 `prepare-go.sh`(모두 통과, Kotlin 상대 사전 확인 16개 통과, 이미지 ID 규칙은 "같은 ID") → `cutover-go.sh`(종료 0).
- dump `alarm-20261230T103208-105716.dump`(173,751 B, 600, sha256·`pg_restore --list` 통과). migrate는 `No migration necessary`, `flyway_schema_history` 전후 `12:8bc314e96aa5e3a6`로 같음.
- `check-go.sh` 전부 통과: 이미지·ID, healthy·재시작 0, 512m·0.55 CPU, uid 10001, `DEPLOY_ENV=production`·`GOMEMLIMIT=400MiB`·`ZONEINFO`, tzdb `2026c` 이름 595개(sha256 `b2d18a7c8fa81420`, go1.27.5), 스키마 13, Firebase 검증기·FCM 송신기 준비, ERROR·WARN 0, `delivery_outbox` 비어 있음, 정기 작업 한 번(바뀐 것 없음), 두 주소의 공개 API·`/login`·가짜 ID 토큰 401 `INVALID_ID_TOKEN`.
- 메모리: 10.1 MiB(cgroup peak 25.9 MB, 한도 512 MiB). Kotlin은 같은 자리에서 169 MiB 안팎이었다(G8 1부 B). VM 사용 메모리 1.7Gi → 1.5Gi.
- `snap.sh` 전후: 다른 컨테이너·포트·네트워크 그대로. 다른 서비스의 `sikr-backup-1`만 StartedAt·재시작 수가 바뀌었는데, 원래 재시작을 되풀이하는 컨테이너다(17878 → 17879회, 우리와 무관, 건드리지 않음).
- `.env`: `.env.bak-20261230T103051Z`(600)를 만든 뒤 `SERVER_GO_IMAGE` 한 줄만 더함. 실기기 확인(Android 로그인·동기화·FCM 원격 해제, 웹 로그인·알람 저장, QR)은 사용자가 한다(런북 "사용자 실기기 확인").
- 롤백 지점: 위 "현재 상태"의 첫 되돌리기(`rollback-go.sh 20261221T042002Z`). 관찰 기간에는 `20261221T042002Z` 폴더와 Kotlin 이미지 `letsalarm-server:20261221T005608Z`를 지우지 않는다.

## 운영 기록 2026-12-21 (20) — release `20261221T042002Z` (caddy·backup: 다크 화면 Google 버튼 흰 상자 없앰, 서버·DB·`.env`·Caddyfile 변경 없음, 사용자 승인 2026-12-21)

대상: master `31808638`(브랜치 `release-0.2.4-gsi-dark` 병합, 수정 `6b4fb6fe`, 그사이 들어온 fixture-spec 병합 `4af96739` 포함). 배포 시각 UTC 2026-12-21 04:21(KST 13:21). (19)(`05b21628`)과 다른 것:
- **웹**: 랜딩 Google 버튼 칸(`.lp-gsi-slot`)에 `color-scheme: light`. 다크 페이지 안의 Google 프레임은 라이트 문서라, 색 구성표가 다르면 Chrome이 프레임을 불투명한 흰색으로 칠했다(버튼 양옆 10px와 모서리가 흰 상자). e2e “Google’s button: under the title”이 칸의 `color-scheme`을 본다.
  번들에서 바뀐 것은 랜딩 CSS(`landing-BEQW2oMw.css`, 이 선언 하나), 그 이름을 가리키는 랜딩 JS(`landing-ZsbC4JTx.js`, CSS 이름만 다름), 랜딩 HTML 3개(자산 이름만 다름)뿐이다(313개 중 나머지 같음, 운영 (19) 파일과 비교).
- **서버·`.env`·Caddyfile·compose·`backup/` 변경 없음**: fixture-spec은 웹·배포 파일 밖(`shared/`·`server` 시험·fixture 도구·CI·문서)만 바꿔 웹 번들과 배포 파일에 닿지 않는다(`git diff 6b4fb6fe 31808638 -- web ui-contract docs/legal` 비어 있음). `server/`는 (19) release에서 복사(`diff -rq` 같음).

배포 전 검증:
- CI #25 `6b4fb6fe` 모두 초록(https://github.com/jjyn0215/larmu/actions/runs/50708822018), fixture-spec 병합 뒤 master CI #28 초록(사용자 확인).
- 로컬(병합 커밋, 워크트리 `alarm-gsifix`): `build:release`(Google 버튼 켬, 가드 0, 로그의 클라이언트 ID 0, 클라이언트 ID는 `gis-*`·`googleSignIn-*` 청크에만), 번들 확인(랜딩 HTML `lp-gsi` 대기 마크업·`strict-origin`, 그 밖의 HTML 8개 `no-referrer`, `/privacy/` 2026년 12월 21일·`/en/privacy/` December 21, 2026과 이전 판 줄), e2e caddy 12 통과(Caddy 2.10.0, 건너뜀 2), e2e landing GIS 켬 38 통과(건너뜀 1). 웹 파일 목록 해시 `1db5686b…`.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 47%. DB: Flyway `1~9, 11~13`, 감사 389, 페어링 1(WEB, (18) 확인 때 생긴 것) — (19) 뒤와 같음 |
| 2 release | `prepare-web.sh`: tarball sha256 `1636fd60…` 일치, server·backup·Dockerfile·compose·linux-repo/empty 같음, Caddyfile `357bd756…`(= (17)~(19)), 웹 313개 해시 `1db5686b…`(= 로컬). `.env` 같음(`.env.bak-20261221T042002Z`), config ok, 설정 해시 postgres·server·cloudflared 같음, caddy·backup 바뀜, 서비스 지정 dry-run은 caddy·backup만 |
| 3 올리기 | `up-web.sh` → 17초에 healthy, `current` → `20261221T042002Z`, backup 시작 백업 `alarm-20261221T042104-7.dump`(176,594 B, 600, `sha256sum -c` OK) |

스모크(로컬 LXC → `https://larmu.app`, 배포 뒤, 헤드리스 Chrome, 버튼은 누르지 않음):
- 다크 흰 상자: 프레임 양옆(안쪽 3px) 픽셀이 페이지 배경과 같다(ko·en·ja 다크 1440, en 다크 1024, ko·ja 다크 390). 대조로 칸의 `color-scheme`을 페이지 것으로 되돌리는 CSS를 이 브라우저에만 넣으면 같은 자리가 (255,255,255)로 돌아온다(측정이 흰 상자를 잡는다는 확인). 라이트(ko 1440, ja 390)도 배경과 같다.
- 진짜 Google 버튼: 위 8개 모두 2.5~3.6초 뒤 보인다(`data-wait`·`aria-hidden`·`inert` 없음, opacity 1, 프레임 420×44·369×44·370×44). CSP 위반 0, 1초 이후 이동 0~0.0003, 전체 CLS 1440 0.0011~0.0033, 1024 0.0126, 390 0.0019~0.0025.
- 원본(Tailscale `:80`)의 `/`·`/en/`·`/ja/`와 엣지의 랜딩 CSS가 빌드와 바이트가 같다. 주요 경로(`/`·`/en/`·`/ja/`·`/privacy/`·`/en/privacy/`·`/terms/`·`/support/`·`/schedules`·`/login`·`/app.html`·assetlinks·고지·`/api/health`·`/updates/linux.json`·InRelease·repomd) 200, `linux.json` 0.1.2, `/privacy/` 2026년 12월 21일.
- 사후 비교: 다른 컨테이너·TCP·네트워크·라우트·DB·`.env` 같음. 바뀐 것은 caddy·backup·`current`(리슨 목록의 veth mDNS 주소와 containerd 소켓은 컨테이너 재생성에 따른 것, sikr-backup-1 재시작 4584→4585는 배포 전부터, 우리와 무관). 로그 server·backup·postgres·cloudflared ERROR·WARN 0, caddy는 같은 설정 안내 WARN 6줄.

VM 기록은 `~/letsalarm/records/20261221T042002Z-*`(snap·prepare-web·up-web·logs와 출력 `pre`·`prepare`·`up`·`post`·`logs`)다. 스크립트 4개는 (19)와 바이트가 같다. 비밀값은 출력하지 않았다.

롤백 지점: release `20261221T013345Z`의 compose로 `docker compose -p letsalarm --env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env -f ~/letsalarm/releases/20261221T013345Z/deploy/compose.oracle.yaml up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup`, `current`를 `20261221T013345Z`로(다크 흰 상자가 돌아올 뿐). 그보다 앞은 위 “현재 상태”의 되돌리기.

## 운영 기록 2026-12-21 (19) — release `20261221T013345Z` (caddy·backup: 랜딩 Google 버튼이 보이게, 서버·DB·`.env`·Caddyfile 변경 없음, 사용자 결정 2026-12-21 “고쳐서 웹만 다시 배포”)

대상: master `05b21628`(브랜치 `release-0.2.4-gsi` 병합, 수정 `2a47ae9e`). 배포 시각 UTC 2026-12-21 01:34(KST 10:34). (18)(`21061c86`)과 다른 것:
- **웹**: 대기 중인 버튼 자리를 `visibility: hidden` 대신 `opacity: 0`·`pointer-events: none`, `aria-hidden="true"`·`inert`로 둔다(마크업 기본값, Google이 그리면 넷 다 푼다). `inert`는 지시한 셋에 더한 것이다(대기 중 0×0 프레임에 키보드 포커스가 가지 않게).
  번들에서 바뀐 것은 랜딩 CSS·JS, `signIn` 청크, 랜딩 HTML 3개뿐이다(313개 중 나머지 같음).
- **시험**: Google 대역(`web/e2e/gisStub.ts`)과 개발 목업(`web/src/dev/mockLanding.ts`)이 진짜 Google처럼 보이는 자리에서만 버튼 크기를 정한다(목업은 그때만 “그렸다”고 답한다). e2e는 `toBeVisible` 대신 대기 상태(`data-wait`·`aria-hidden`·`inert`·opacity)를 본다(`expectGoogleButton`).
  고치기 전 코드로는 새 테스트가 실패한다(목업 GIS 끔 2, Google 대역 GIS 켬 4, (18) 배포 번들의 caddy 1). CI의 e2e(GIS 끔, 목업)도 이제 이 회귀를 잡는다.
- **서버·`.env`·Caddyfile·compose·`backup/` 변경 없음**: `server/`는 (18) release에서 복사(`diff -rq` 같음), `.env.bak-20261221T013345Z`는 내용 그대로(`cmp` 같음).

배포 전 검증:
- 진짜 Google로 미리(운영 larmu.app, 헤드리스 페이지에 CSS만 주입, 운영 변경 없음): 투명한 대기 자리에서 버튼이 약 3초 뒤 420×44로 그려지고 1초 이후 이동 0(1440·390·1024), `inert`를 더해도 같다.
- 로컬: vitest(`signIn`·`site`) 54, `tsc -b`, e2e landing·inapp·responsive GIS 끔 310·GIS 켬 310 통과(각 건너뜀 1), 수정 커밋 `build:release`(가드 0, 로그의 클라이언트 ID 0) 뒤 e2e caddy 12 통과(Caddy 2.10.0). 병합 커밋에서 다시 빌드한 번들이 수정 커밋 빌드와 같다(파일 목록 해시 `5fc7f103…`).
- CI #23 `2a47ae9e` 모두 초록(https://github.com/jjyn0215/larmu/actions/runs/50706935071).

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 47%. DB: Flyway `1~9, 11~13`, 감사 389, 페어링 1 |
| 2 release | `prepare-web.sh`: tarball sha256 `ea47a105…` 일치, server·backup·Dockerfile·compose·linux-repo/empty 같음, Caddyfile `357bd756…`(= (17)·(18)), 웹 313개 해시 `5fc7f103…`(= 로컬). config ok, 설정 해시 postgres·server·cloudflared 같음, caddy·backup 바뀜, 서비스 지정 dry-run은 caddy·backup만 |
| 3 올리기 | `up-web.sh` → 17초에 healthy, `current` → `20261221T013345Z`, backup 시작 백업 `alarm-20261221T013426-7.dump` |

스모크(로컬 LXC → `https://larmu.app`, 배포 뒤):
- 랜딩의 진짜 Google 버튼(헤드리스 Chrome, 버튼은 누르지 않음): ko·en·ja 라이트·다크 1440, ko 라이트·en 다크 1024, ko 라이트·ja 다크 390 모두 2.6~3.9초 뒤 보인다(`data-wait`·`aria-hidden`·`inert` 없음, opacity 1, 프레임 420×44·369×44·370×44). CSP 위반 0, 1초 이후 이동 0.0000, 전체 CLS 1440 0.0008~0.0033, 1024 0.0126~0.0283(첫 0.5초 머리 막대, 전부터), 390 0~0.0025.
- `/`·`/en/`·`/ja/`·`/app.html`·`/privacy/` 원본(Tailscale `:80`)이 빌드와 바이트가 같다. 주요 경로 200, `/updates/linux.json` 0.1.2.
- 사후 비교: 다른 컨테이너·포트·네트워크·DB·`.env` 같음. 바뀐 것은 caddy·backup·`current`(sikr-backup-1 재시작 4418→4421, 우리와 무관). 로그 server·backup·postgres·cloudflared ERROR·WARN 0, caddy는 같은 설정 안내 WARN 6줄.

남은 것: **다크 화면에서 Google 버튼 둘레가 흰 사각형으로 보인다.** 페이지는 다크, Google 프레임은 라이트 문서라 Chrome이 색 구성표가 다른 프레임을 불투명하게 칠한다. 버튼 칸에 `color-scheme: light`를 주면 사라진다(운영 페이지에 주입해 확인). 수정은 브랜치 `release-0.2.4-gsi-dark`(`6b4fb6fe`)에 준비했고 (20)에서 배포했다.

VM 기록은 `~/letsalarm/records/20261221T013345Z-*`(snap·prepare-web·up-web·logs와 출력 `pre`·`prepare`·`up`·`post`·`logs`)다. 비밀값은 출력하지 않았다.

롤백 지점: release `20261221T005608Z`의 compose로 `docker compose -p letsalarm --env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env -f ~/letsalarm/releases/20261221T005608Z/deploy/compose.oracle.yaml up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup`, `current`를 `20261221T005608Z`로(버튼이 다시 안 보일 뿐). 0.2.4 이전으로는 위 “현재 상태”의 되돌리기.

## 운영 기록 2026-12-21 (18) — release `20261221T005608Z` (0.2.4: 서버 Flyway V13·웹(랜딩 Google 버튼 켬)·Linux 0.1.2, 방침 시행 2026-12-21, 사용자 승인 2026-12-21)

대상은 master `21061c86`(`release-0.2.4` 병합: 릴리스 준비 `006233c4`, 랜딩 버튼 자리 `cf5dbf15`, CI 한글 글꼴 `37924cf7`)다. 배포 시각은 UTC 2026-12-21 00:57~00:58(KST 09:57~09:58), 리눅스 저장소는 01:10 UTC다. 시행일(KST 날짜)과 배포일이 같다.
경위: 사용자 승인(“일단 배포”) → 배포 전 확인에서 랜딩 화면 튐 발견 → 사용자 결정 “먼저 고치고 배포”(`cf5dbf15`) → “웹 빼고 전부 중단” → “지금 배포” → CI #17 시계 테스트 실패(러너에 한글 글꼴이 없어 웹 글꼴이 올 때 히어로가 움직임, 0.0118·재실행 0.0104) → 사용자 결정: CI e2e에 고정한 Noto Sans KR(`37924cf7`) → CI #18 초록 → 병합 → 이 배포.
(17)(`d3c086cf`)과 비교하면:
- **서버**: Flyway **V13** `web_pairings`(`device_pairings_platform_check`를 `DESKTOP`에서 `DESKTOP, WEB`으로, DROP·ADD CONSTRAINT), 웹 QR 로그인(`POST /api/v1/pairings/web` 등, 허용 출처만), 그룹 삭제, 새 계정 정책 버전 `PRIVACY 2026-12-21`.
  새 jar의 마이그레이션 12개 중 기존 11개는 이름·해시가 같고 V13만 더해졌다. `lib` 파일 목록 같음(Firebase SDK 변경 없음). 새 env 변수 없음.
- **웹**: 처리방침 개정 B·D(시행 2026년 12월 21일 / December 21, 2026, 이전 버전 줄 12월 4일·12월 2일), 랜딩 Google 버튼 켬, 계정 삭제 안내, 랜딩 B2·아침 하늘·텍스트 효과, 웹 v4(플래그 꺼짐). 약관은 2026년 12월 4일 그대로.
- **deploy**: compose·Caddyfile·`server-runtime.Dockerfile`·`backup/`·`linux-repo/empty`가 (17)과 같다.

배포 전 검증:
- CI #18 `37924cf7` 모두 초록(https://github.com/jjyn0215/larmu/actions/runs/50702365371): build:release 가드 경고 없이 통과(“passes as the tree is”), e2e 6샤드 모두 Noto Sans KR 설치 뒤 시계 테스트 통과. 병합 커밋 CI #21 모두 초록(https://github.com/jjyn0215/larmu/actions/runs/50703881770).
- 로컬(병합 커밋, 깨끗한 워크트리): `:server:installDist`, 웹 `build:release`(셸 `VITE_GOOGLE_CLIENT_ID`는 `androidApp/src/release/google-services.json`의 client_type 3 값 하나, `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`, `VITE_LANDING_GIS=1`, `web/.env.local`): 가드 0, 로그의 클라이언트 ID 0건, ID는 `gis-*`·`googleSignIn-*` 청크에만.
  번들 확인(랜딩 3개 `lp-gsi`·`strict-origin`, 나머지 HTML 8개 `no-referrer`, `gis-*`에 `gsi/client`, 방침·약관 시행일, `/support/` ko·en·ja `id="delete"`, 자리표시자 없음), e2e caddy 12 통과(앞뒤 dist 같음). 메인 작업 트리의 옛 빌드(`web/dist`, `server/build/install`)는 쓰지 않았다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 47%, load 0.46. DB: Flyway `1~9, 11, 12`, 사용자 1, 감사 386, 알람 56, 그룹 2, 기기 38(살아 있는 3), 세션 61, 참여 50, 멤버십 2, 페어링 0, 평문 영수증 0 |
| 2 백업·복원 | `alarm-20261221T005659-134513.dump`(176,072 B, 600), checksum OK. 임시 DB 복원 → Flyway·사용자·감사·알람·그룹·기기·참여·세션 수가 운영과 같음 → 임시 DB 삭제(남은 것 0) |
| 3 release·이미지 | tarball sha256 `1c3a1119…`이 VM에서 일치. 런타임 이미지 arm64 `sha256:8028fb32…`. `.env.bak-20261221T005608Z`(600) 뒤 **`SERVER_IMAGE` 한 줄만** 바꿨다(키 목록 같음) |
| 4 dry-run | 설정 해시: postgres·cloudflared 같음, server·caddy·backup 바뀜. 서비스 지정 dry-run은 각각 server / caddy·backup만. **postgres·cloudflared는 없다** |
| 5 서버 | `--no-deps server` → 14초에 healthy. `Successfully validated 12 migrations`, `Migrating schema "public" to version "13 - web pairings"`, `Successfully applied 1 migration … now at version v13`(0.085초). 제약 `CHECK (platform = ANY (ARRAY['DESKTOP', 'WEB']))`. `auth=FIREBASE, push=FCM`, Firebase 초기화. 로그 ERROR·WARN 0, RestartCount 0 |
| 6 웹 | `up-web.sh`: `--no-deps caddy backup` → 17초에 healthy, `current` → `20261221T005608Z`. backup 시작 백업 `alarm-20261221T005825-7.dump` |

스모크(로컬 LXC → `https://larmu.app`, 배포 뒤):
- health: `/api/health`·`/api/health/ready`(`ready`) 200, Tailscale `:80` health 200.
- 인증 경계: 인증 없는 `GET /api/v1/ring-plan`·`POST /api/v1/sync/acks`·`GET /api/v1/groups`·`GET /api/v1/account/profile`·`POST /api/v1/pairings/approve` 401, 가짜 토큰 `POST /api/v1/sessions/web` 401 `INVALID_ID_TOKEN`, 다른 출처의 `POST /api/v1/pairings/web` 403 `ORIGIN_DENIED`.
- 200: `/`·`/ja/`·`/en/`·`/privacy/`·`/en/privacy/`·`/terms/`·`/en/terms/`·`/support/`·`/en/support/`·`/ja/support/`·`/schedules`·`/login`·`/invite`·`/settings`·`/pair`·`/.well-known/assetlinks.json`·`/__/auth/handler`·`/third-party-notices.txt`, 저장소 입구 파일. 404: `/apt/`, 없는 `/assets/…`.
- 본문: VM `web/dist` 313개가 로컬과 같다(정렬 목록 해시 `da6a65ae…`). `/`·`/ja/`·`/en/`·`/privacy/`·`/en/privacy/`·`/support/`·`/app.html` 원본이 빌드와 바이트가 같다. CSP는 (17)과 같다.
- 헤드리스 Chrome(로그인 버튼은 누르지 않음): 랜딩 ko·en·ja 라이트·다크 1440에서 CSP 위반 0, CLS 0.0008~0.0033, Google `gsi/client`·`gsi/style`·`gsi/button` 200. `/privacy/` 시행일 2026년 12월 21일, `/support/#delete` 보임.
  `/login`: 웹 QR이 보이고(`POST /api/v1/pairings/web` 201), `html.v4` 없음, v4 청크를 받지 않음(`?ui=v4` 없이 기존 화면). `/login`의 CSP 위반 1건은 엣지가 끼워 넣는 비컨(의도, (14)부터 같음).
- **예상과 다른 것: 랜딩 Google 버튼이 끝내 보이지 않았다.** 버튼 프레임은 받아졌지만(200) 0×0에 머물러 `.lp-gsi`가 `data-wait`인 채였다. 원인은 `cf5dbf15`가 대기 자리를 `visibility: hidden`으로 둔 것이다. Google은 보이는 자리에서만 버튼 프레임 크기를 정한다(헤드리스에서 숨김을 풀자 420×44로 그려짐).
  CI·로컬의 Google 대역과 개발 목업은 숨긴 자리에서도 크기가 생겨 잡지 못했다. 사이트는 정상이었고(사용자 화면은 (17)처럼 버튼 없는 랜딩), 방침 개정 B의 서술(첫 페이지에서 Google에 가는 정보)은 사실과 맞았다. 롤백하지 않고 멈춰 보고 → 사용자 결정(고쳐서 웹만 다시 배포) → (19).
- 확인 중에 생긴 것: 웹 QR 확인으로 `device_pairings`의 WEB 1행(만료되는 행)과 감사 3건(스모크 요청). 사용자 결정으로 그대로 둔다. cloudflared ERR 4줄은 그 QR 페이지를 닫을 때 끊긴 롱폴 요청이다(01:00:37).

리눅스 0.1.2(같은 병합 커밋, `-PenableAndroid=false -PenableDesktop=true`, 01:07~01:08 UTC 빌드):
- deb `larmu_0.1.2-1_amd64.deb` 82,710,208 B(sha256 `56cc4a60…`, `SHA256SUMS`와 같음): `dpkg-deb -I` larmu 0.1.2-1 amd64, `Recommends: fonts-noto-cjk`, 파일 286줄. 풀어서 `opt/larmu/bin/larmu --self-check` 통과(ledger v15, engine, timer, locale data, x11 activation, alarm sounds, runtime 17.0.19, “Larmu 0.1.2”).
  rpm `larmu-0.1.2-1.x86_64.rpm`(빌드본 sha256 `36ee22d5…`, 저장소의 서명본 `ac02a9d4…`), 0.1.2-1 x86_64, 파일 259개.
- LXC `~/larmu-linux-repo`를 백업(`~/larmu-linux-repo-bak-20261221T0109Z.tar`)한 뒤 `publish.sh`: apt·rpm 0.1.1-1·0.1.2-1, `updates/linux.json` `{"version":"0.1.2"}`, 서명 키 `0B68…E594`(고정 지문).
  공개 키만으로 `gpgv` InRelease·Release.gpg·repomd.xml.asc Good signature, `rpmkeys --checksig` RSA/SHA256 서명·다이제스트 OK, pool의 deb는 빌드본과 같은 바이트, Packages의 SHA256 일치. `test-publish.sh` 전부 통과.
- VM 반영(01:10 UTC): `tar … | ssh`와 `vm-sync.sh`. 파일 30개, 폴더 inode 그대로(caddy bind), LXC와 VM의 파일 해시 목록이 같다. Caddy 재시작 없음. VM의 이전 목록은 `records/20261221T005608Z-linuxrepo-before.txt`.
- 운영 스모크: `InRelease`(Date 01:09:22 UTC)·`repomd.xml`이 LXC와 같은 바이트, `/updates/linux.json` `{"version":"0.1.2"}`(Tailscale `:80`도), 0.1.2 deb·rpm 200 1년 immutable, 입구 파일 `no-cache`, `/apt/` 404.
- 클라이언트: `check-clients.sh`는 시험 장치가 0.1.0→0.1.1 버전에 고정돼 있어 돌지 못했다(`tampering missed a copy`에서 멈춤, 저장소 문제 아님). 대신 깨끗한 debian:12(apt)·fedora:41(dnf5) 컨테이너에서 운영 주소로 확인했다(이미지는 끝나고 지움).
  apt: `larmu.sources`(Signed-By)로 `apt-get update` 경고 없음, 후보 0.1.2-1(0.1.1-1도 목록에). dnf: `larmu.repo`를 받아 `makecache`(키 가져오기) 성공, repoquery 0.1.1-1·0.1.2-1. 설치·업그레이드는 하지 않았다(사용자 실기 확인).
- 산출물: `~/larmu-apks/larmu-0.1.2-1-amd64-21061c8.deb`·`larmu-0.1.2-1-x86_64-21061c8.rpm`(서명본)과 각 `.sha256`. `desktopApp/local.properties`가 없어 Google 로그인 없이 빌드했다(PC 로그인은 QR).

Android(같은 병합 커밋, 실기기 설치는 사용자):
- `~/larmu-apks/larmu-0.2.4-8-21061c8.apk`(50,669,087 B, sha256 `1593acc7…`)와 Play 업로드용 `larmu-0.2.4-8-21061c8.aab`(19,697,816 B, sha256 `48013ded…`), 각 `.sha256`(600). `app.larmu` versionCode 8 / 0.2.4, target 37, ABI 4종.
- `apksigner verify`: v2 서명, 서명자 1, 인증서 SHA-256 `31:29:69:DD:…:9C:01`이 assetlinks의 `app.larmu` 지문과 같다. AAB 인증서(`keytool -printcert -jarfile`)도 같다.
- 매니페스트에 `USE_BIOMETRIC`·`USE_FINGERPRINT` 없음(`checkReleasePlayManifest`: no biometric permissions, FCM auto-init off). `checkReleaseApkBoundary`·`checkReleaseBundleLanguages`(values·ko·ja) 통과. 릴리스 `google-services.json`이 있어 Google 로그인·FCM 포함.

사후 비교(VM `records/20261221T005608Z-{before,after}-*.txt`):
- 그대로: arcane·esphome·sikr-postgres·sikr-server·sikr-migrate·postgres·cloudflared의 ID·StartedAt·RestartCount, TCP 22/111/3552/6052/6055·`100.89.229.73:80`, Docker 네트워크.
- 바뀐 것: server·caddy·backup 컨테이너, `current`, `.env` 해시(`SERVER_IMAGE`), 지운 veth의 mDNS(5353) 소켓 이름, sikr-backup-1 재시작 수(4380→4386, 배포 전부터 반복, 우리와 무관). backup의 익명 볼륨(이미지의 VOLUME `/var/lib/postgresql/data`)은 2026-10-15에 만든 것이 그대로 붙었다.
- 로그: server·backup·postgres ERROR·WARN 0, caddy는 전과 같은 설정 안내 WARN 6줄.
- DB: Flyway `1~9, 11~13`, 감사 386→389, 페어링 0→1(WEB), 나머지 수는 같다.
- 자원: Mem 가용 10Gi, 디스크 47%.

VM 기록은 `~/letsalarm/records/20261221T005608Z-*`(snap·compare·backup·image·up-server·up-web·logs와 각 출력)다. 비밀값은 출력하지 않았다.

롤백 지점: 위 “현재 상태”의 되돌리기(0.2.4 웹만, 서버까지). 사전 dump `alarm-20261221T005659-134513.dump`는 지우지 않는다.

## 운영 기록 2026-12-09 (17) — release `20261209T055326Z` (caddy·backup: 웹 fedcm-dismiss, 방침 9절 `larmu:fedcmSkip`, 서버·DB·`.env`·Caddyfile 변경 없음, 사용자 승인 2026-12-09 web-fedcm 배포의 후속)

대상: master `d3c086cf`(fedcm-dismiss 병합). 배포 시각 UTC 2026-12-09 05:54(KST 14:54). (16)(`7ce56482`)과 비교하면:
- **웹**: 선택 창을 닫거나 창이 안 뜬 것은 한 줄 안내와 함께 이 탭의 다음 누름만 Google 로그인 페이지로(sessionStorage `larmu:fedcmSkip`), 7일 쉼(`larmu.fedcm` `off2:`)은 확실한 고장일 때만(데스크톱에서만 셈, `miss2:`). 위 “로그인 방식 2”.
  개인정보처리방침 9절 세션 저장소 행에 `larmu:fedcmSkip`(ko·en, 시행일·정책 버전 그대로, docs/legal/README A2).
- **서버·shared·deploy 설정 변경 없음**: `git diff 7ce56482 d3c086cf -- server shared deploy/Caddyfile deploy/compose*.yaml deploy/backup deploy/server-runtime.Dockerfile` 비어 있음. 바뀐 것은 `web/`·`docs/legal/`·`deploy/README.md`뿐.
- **서버 이미지·server 재생성·`.env` 변경 없음.** release의 `server/`는 (16) release에서 `cp -a`(`diff -rq` 같음). `.env.bak-20261209T055326Z`(600)는 내용 그대로(`cmp` 같음, `LARMU_LINUX_REPO_DIR` 그대로).

웹 빌드: 깨끗한 master 작업 트리에서 `build:release`, (16)과 같은 설정(셸 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`, `VITE_GOOGLE_CLIENT_ID`는 `androidApp/src/release/google-services.json`의 client_type 3 값 하나, `web/.env.local`, `VITE_LANDING_GIS` 없음).
- 번들 확인: 클라이언트 ID·`accounts.google.com/gsi`·FedCM 설정 주소·새 값 형식(`off2:`·`miss2:`)·`larmu:fedcmSkip`은 앱 첫 청크 `app-CIfEp-vq.js` 한 파일에만 있다. 랜딩·사이트 청크에 Google 참조 0, `gis-*` 청크·`lp-gsi` 마크업 0, 모든 HTML referrer `no-referrer`.
  빌드한 `/privacy/`·`/en/privacy/`에 `larmu:fedcmSkip`.
- **검증 중 실수**: 첫 검증 스크립트가 실행 명령줄을 로그에 찍어 클라이언트 ID 값이 LXC의 임시 로그에 남았다(번들에 들어가는 공개 값이지만 원문 출력 금지 위반). 로그에서 지웠고 스크립트를 고쳤다. 저장소·VM에는 남지 않았다.

로컬 검증(같은 커밋, larmu-heavy): `build:release`, 웹 `test` 863(파일 71), `test:gen`, `strings.mjs --check --release`·`check-tokens` 통과, e2e `login`·`landing`·`caddy` 전부 통과(Caddy 2.10.0 `LARMU_CADDY`; 함께 돌린 `plain-http`까지 46 통과·실패 1·건너뜀 2, 실패는 아래 plain-http, 앞뒤 dist 같음), `compose config`(compose.yaml·compose.oracle.yaml, `.env.example`) 통과.
서버 변경이 없어 `:server:test`·`test:contract`는 돌리지 않았다.
- **e2e `plain-http` 1건 실패(재실행 2회 모두 같음, 배포 대상 아님)**: 개발 서버에서 로그아웃 뒤 랜딩이 `ReferenceError: Cannot access 'LANDING_GIS' before initialization`.
  `web/src/site/landing/landing.ts`가 `startSite({ onLandingStays: googleButton })`를 `const LANDING_GIS` 선언보다 먼저 부르고, `startLanding`이 이미 로그아웃으로 아는 브라우저에서는 `await` 없이 바로 `onStay`를 부른다(TDZ). 이 코드는 (16)에 이미 있었다(b9b1a5b5).
  운영 빌드에서는 플래그가 꺼져 `googleButton`이 빈 함수로 접혀(`function D(){}`) 이 오류가 날 수 없다. 고치는 것(선언을 `startSite` 위로)은 웹 작업으로 남긴다.

tarball(`deploy/`의 compose.oracle.yaml·Caddyfile·server-runtime.Dockerfile·backup/·linux-repo/empty는 `git archive d3c086cf`, `web/dist`는 위 빌드) sha256 `1bfc5da2…`이 VM에서 일치했고, VM의 `web/dist` 파일 245개가 로컬과 같다(`LC_ALL=C` 정렬 목록 비교).

배포 스크립트는 이번부터 저장소의 `deploy/release/`(`snap.sh`·`prepare-web.sh`·`up-web.sh`·`logs.sh`, 웹만 배포용)를 VM `records/<ID>-*.sh`로 복사해 쓴다.
- `up-web.sh`: (16)의 `up.sh`가 멈춘 원인은 `docker inspect` 템플릿이 `missingkey=error`라 healthcheck 없는 caddy의 `.State.Health`에서 실패한 것이다(VM에서 재현). `index .State "Health"`로 바꾸고, `up` 성공 직후 `current`를 바꾼 뒤 inspect는 실패해도 멈추지 않게 했다. 이번에는 끝까지 돌았다.
- `prepare-web.sh`: 웹 파일 목록 해시를 `LC_ALL=C` 정렬로(LXC `en_US.UTF-8`과 VM 정렬 순서가 달라 같은 파일인데 해시가 달랐다).

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 40% |
| 2 release | `server/` 복사(같음), `deploy/`·`web/` 풀기. backup·server-runtime.Dockerfile·compose.oracle.yaml·linux-repo/empty 같음, Caddyfile sha256 `357bd756…`(= (16)) |
| 3 설정·dry-run | `config --quiet` 통과. 설정 해시: postgres·server·cloudflared 같음, caddy·backup 바뀜(release 경로). `--no-deps --dry-run caddy backup`은 caddy·backup만(**postgres·server·cloudflared 없음**) |
| 4 올리기 | `up-web.sh`: `up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup` → 17초에 healthy. caddy(health 없음)·backup(healthy) RestartCount 0, 마운트는 새 release의 Caddyfile·`web/dist`·`/linux-repo`(ro)·`caddy_data`, backup `deploy/backup` → `/scripts`(ro). 메모리·CPU·`unless-stopped`·포트 `100.89.229.73:80` 그대로 |
| 5 current | `current` → `20261209T055326Z`(스크립트 안에서, 손작업 없음) |
| 6 backup | 시작 백업 `alarm-20261209T055411-7.dump`(175,402 B, 600), `sha256sum -c` OK |

스모크(로컬 LXC → `https://larmu.app`, 배포 뒤):
- 200: `/`·`/ja/`·`/en/`·`/privacy/`·`/en/privacy/`·`/terms/`·`/en/terms/`·`/support/`·`/schedules`·`/login`·`/invite`·`/settings`·`/.well-known/assetlinks.json`·`/__/auth/handler`·`/third-party-notices.txt`·`/api/health`·`/api/health/ready`,
  `/apt/dists/stable/InRelease`(LXC 폴더와 같은 바이트)·`/rpm/repodata/repomd.xml`·`/updates/linux.json`(`{"version":"0.1.1"}`) 200 `no-cache`, `/apt/`·없는 `/assets/…` 404, `/assets/app-CIfEp-vq.js` 1년 immutable.
- 본문: `/`·`/ja/`·`/app.html`·`app-CIfEp-vq.js`가 로컬 빌드와 바이트가 같다. `/privacy/`·`/en/privacy/`는 원본(Tailscale `:80`)이 빌드와 같고, 둘 다 `larmu:fedcmSkip`과 `larmu.fedcm`이 있다. 운영 앱 청크에 `off2:`·`miss2:`·`larmu:fedcmSkip`.
- CSP·헤더: (16)과 같다(공개 페이지 `gsi/client`·`'unsafe-inline'`·비컨, 앱은 `connect-src`의 `gsi/`만, `Referrer-Policy: no-referrer` 모든 경로). Tailscale `:80`: `/api/health`·InRelease·`linux.json` 200, `/apt/` 404, HSTS 없음, `/login` CSP 값이 엣지와 같다.
- 헤드리스 Chrome(로그인 버튼은 누르지 않음): 랜딩 `/`·`/ja/`·`/en/`·`/privacy/`·`/en/privacy/` CSP 위반 0, Google 요청 0, `accounts.google.com` iframe 0, `lp-gsi` 0.
  `/login`·`/schedules`(larmu.app)는 엣지가 끼워 넣는 Cloudflare 비컨을 앱 CSP가 막은 위반 1건씩(의도, (14)·(16)과 같음), 원본 `http://100.89.229.73`으로는 0. 콘솔 오류는 비컨 연결 거부(LXC DNS)와 로그아웃 상태의 세션 확인 401뿐.
  실제 Chrome에서 선택 창을 닫은 뒤의 동작 확인은 사용자 몫이다.

사후 비교(VM `records/20261209T055326Z-{pre,post}.txt`):
- 그대로: arcane·esphome·sikr-postgres·sikr-server·sikr-migrate·letsalarm server·postgres·cloudflared의 ID·StartedAt·RestartCount, TCP 22/111/3552/6052/6055·`100.89.229.73:80`, 리슨 소켓 목록, Docker 네트워크.
- 바뀐 것: letsalarm-caddy-1(`463bd220…`), letsalarm-backup-1(`bcb319a0…`), `current`. sikr-backup-1은 배포 전부터 재시작 반복(361→363, 우리와 무관).
- 로그(배포 뒤): server·backup·postgres ERROR·WARN 0. caddy는 전과 같은 설정 안내 WARN 6줄(error 0). cloudflared ERR 2줄은 caddy를 다시 만드는 사이(05:54:02, caddy 시작 05:54:10) 요청 하나가 원본에 닿지 못한 것이다((16) 때도 같은 2줄). DB는 건드리지 않았다.
- 자원: Mem 가용 10Gi, 디스크 40%, caddy 약 14MiB, backup 약 1MiB.

VM 기록은 `~/letsalarm/records/20261209T055326Z-*`(`snap.sh`·`prepare-web.sh`·`up-web.sh`·`logs.sh`와 출력 `pre`·`prepare`·`up`·`post`·`logs`)다. 비밀값은 출력하지 않았다.

롤백 지점: release **`20261209T043745Z`**. 그 release의 compose로 `docker compose -p letsalarm --env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env -f ~/letsalarm/releases/20261209T043745Z/deploy/compose.oracle.yaml up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup`,
`current`를 `20261209T043745Z`로. `.env`·Caddyfile은 같으므로 그대로 둔다(저장소도 그대로 나간다). 웹은 (16)의 web-fedcm 번들로 돌아간다. 브라우저에 남은 `off2:`·`miss2:` 값은 옛 웹이 읽지 않고(옛 `off:`만 읽음) `larmu:fedcmSkip`은 탭을 닫으면 사라진다(해 없음).

## 운영 기록 2026-12-09 (16) — release `20261209T043745Z` (caddy·backup: 웹 web-fedcm, Caddyfile CSP, 서버·DB·`.env` 변경 없음, 사용자 승인 2026-12-09)

대상: master `7ce56482`(web-fedcm `11397e1f`·web-check `74da70b0` 병합 뒤, (15) 기록 커밋). 배포 시각 UTC 2026-12-09 04:38(KST 13:38). (15)(`72da5faf`)와 비교하면:
- **웹**: 로그인 화면 “Google로 계속하기”가 브라우저 계정 선택 창(FedCM)을 먼저 열고, 못 쓰면 리디렉션(아래 “로그인 방식 2”). 개인정보처리방침 9절 표에 `larmu.fedcm`(ko·en, 시행일·정책 버전 그대로). 랜딩의 Google 버튼은 꺼진 빌드다.
- **deploy**: `Caddyfile`만 바뀌었다(25줄: 앱 `connect-src`에 `https://accounts.google.com/gsi/`, 공개 페이지에 `gsi/client`·`gsi/style`·`gsi/`·`style-src 'unsafe-inline'`). compose·`server-runtime.Dockerfile`·`backup/`·`linux-repo/empty`는 (15)와 같다(`cmp`, `diff -rq`).
  `deploy/linux-repo/vm-sync.sh`는 저장소를 다시 올릴 일이 없어 이번에 쓰지 않았다(운영 미시험 그대로).
- **서버 이미지·server 재생성·`.env` 변경 없음.** release의 `server/`는 (15) release에서 `cp -a`(`diff -rq` 같음). `.env.bak-20261209T043745Z`(600)는 내용 변경 없이 남겼다(`cmp` 같음, `LARMU_LINUX_REPO_DIR` 그대로).

웹 빌드: 깨끗한 master 작업 트리에서 `build:release`. 셸에 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`과 `VITE_GOOGLE_CLIENT_ID`(Firebase Web client, `androidApp/src/release/google-services.json`의 client_type 3 값 하나 — debug 파일과 같은 값, (9)와 같은 출처, 값은 출력하지 않음)를 주고,
`web/.env.local`(600, 이 키는 없음)을 함께 썼다. `VITE_LANDING_GIS`는 넣지 않았다.
- 번들 확인: 클라이언트 ID와 FedCM 설정 주소(`gsi/fedcm/config/active.json`, `mode:"active"`, `mediation:"required"`)는 앱 첫 청크 `app-CnY112xy.js` 한 파일에만 있다. `accounts.google.com/gsi`를 가진 파일도 이것뿐이다.
  랜딩·사이트가 싣는 청크(`landing-*`, `common-*`, `schemeCore-*`, `preload-helper-*`, `site-*`, 랜딩이 동적으로 싣는 `stage-*`·`three-*`·`lenis-*`)에는 Google 참조가 없고, `gis-*` 청크와 `lp-gsi` 마크업이 없다. 모든 HTML의 referrer meta는 `no-referrer`다.

로컬 검증(같은 커밋, larmu-heavy 한 번에): `:server:test`(서버 변경 없어 Gradle UP-TO-DATE) 바로 뒤 `test:contract` 60 통과, `build:release`, 웹 `test` 847(파일 71), `test:gen` 25, `strings.mjs --check --release`(ja 1621/1621)·`check-tokens` 통과,
e2e `caddy`·`landing`·`login`·`plain-http` 46 통과·건너뜀 2(Caddy 2.10.0 `LARMU_CADDY`; 건너뜀은 위젯을 켠 빌드 전용 두 개), 앞뒤 dist 같음, `compose config`(compose.yaml·compose.oracle.yaml, `.env.example`) 통과.
tarball(`deploy/`는 `git archive 7ce56482`, `web/dist`는 위 빌드) sha256 `0727759b…`이 VM에서 일치했고, VM의 `web/dist` 파일 목록 해시가 로컬과 같다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 40%, load 0.08 |
| 2 release | `server/` 복사(같음), `deploy/`·`web/` 풀기. Caddyfile sha256 `357bd756…`(= master) |
| 3 설정·dry-run | `config --quiet` 통과. 설정 해시: postgres·server·cloudflared 같음, caddy·backup 바뀜. `--no-deps --dry-run caddy backup`은 caddy·backup만 재생성(**postgres·server·cloudflared 없음**) |
| 4 올리기 | `up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup` → 18초에 healthy. caddy·backup RestartCount 0, caddy 마운트는 새 release의 Caddyfile·`web/dist`·`/linux-repo`(ro)·`caddy_data`, backup은 새 release의 `deploy/backup` → `/scripts`(ro). 메모리·CPU·`unless-stopped`·포트 `100.89.229.73:80` 그대로 |
| 5 current | `current` → `20261209T043745Z`. `records/…-up.sh`는 caddy inspect 템플릿(`.State.Health`, caddy는 healthcheck 없음)에서 멈춰 inspect와 `current` 교체만 손으로 이어 했다(`up` 자체는 성공, 결과는 `…-up.txt`에 이어 적음) |
| 6 backup | 시작 백업 `alarm-20261209T043833-7.dump`(171,924 B, 600) 완료, `sha256sum -c` OK |

스모크(로컬 LXC → `https://larmu.app`, 배포 뒤):
- 200: `/`·`/ja/`·`/en/`·`/privacy/`·`/en/privacy/`·`/terms/`·`/en/terms/`·`/support/`·`/schedules`·`/login`·`/invite`·`/settings`·`/.well-known/assetlinks.json`·`/__/auth/handler`·`/third-party-notices.txt`·`/api/health`·`/api/health/ready`,
  Linux 저장소 `/apt/dists/stable/InRelease`(본문이 LXC 폴더와 같은 바이트)·`/rpm/repodata/repomd.xml`·`/updates/linux.json`(`{"version":"0.1.1"}`) 200 `no-cache`, `/apt/`·없는 `/assets/…` 404, `/assets/app-CnY112xy.js` 1년 immutable.
- 본문: `/`·`/ja/`·`/app.html`·`app-CnY112xy.js`가 로컬 빌드와 바이트가 같다. `/privacy/`는 원본(Tailscale `:80`)이 빌드와 같고, 엣지 응답은 Cloudflare 이메일 난독화만 다르다((9)부터 같음). `/privacy/`·`/en/privacy/`에 `larmu.fedcm`이 있다.
- CSP: 공개 페이지(`/`·`/ja/`·`/privacy/`·`/en/privacy/`·`/terms/`·`/support/`)에 `script-src …/gsi/client`, `style-src 'self' 'unsafe-inline' …/gsi/style`, `frame-src https://larmu.app https://accounts.google.com/gsi/`, `connect-src …/gsi/`, 비컨 경로.
  앱(`/schedules`·`/login`·`/invite`·`/settings`·`/app.html`)은 `style-src 'self'` 그대로, `connect-src`에 `https://accounts.google.com/gsi/`만 더해졌고 script·frame에 `gsi`·비컨 없음. `Referrer-Policy: no-referrer` 모든 경로. Tailscale `:80`도 같은 CSP, HSTS 없음, `/api/health`·InRelease·`linux.json` 200, `/apt/` 404.
- 헤드리스 Chrome(설치된 Chrome, `securitypolicyviolation` 이벤트와 콘솔, 로그인 버튼은 누르지 않음):
  - 랜딩 `/`·`/ja/`·`/en/`과 정책 페이지: CSP 위반 0, **Google 요청 0**(google.com·googleapis·gstatic·googleusercontent), `accounts.google.com` iframe 0, `lp-gsi` 0. 비컨 요청은 LXC DNS가 막아 연결 거부(네트워크 탓, (14)와 같음).
  - `/login`·`/schedules`(larmu.app): 위반 1건씩, 모두 Cloudflare 엣지가 앱 페이지에 끼워 넣는 비컨 `static.cloudflareinsights.com/beacon.min.js/v…`을 앱 CSP가 막은 것(의도, (14)와 같음). 같은 페이지를 엣지 주입이 없는 원본(`http://100.89.229.73`)으로 열면 위반 0이다.
    로그인 화면에는 우리 “Google로 계속하기” 버튼이 있고, 열기만 해서는 Google 요청이 없다(FedCM은 누를 때만). 실제 계정 선택 창은 사용자가 VM의 실제 Chrome으로 확인한다.

사후 비교(VM `records/20261209T043745Z-{pre,post}.txt`):
- 그대로: arcane·esphome·sikr-postgres·sikr-server·sikr-migrate·letsalarm server·postgres·cloudflared의 ID·StartedAt·RestartCount, TCP 22/111/3552/6052/6055·`100.89.229.73:80`, 리슨 소켓 목록, Docker 네트워크.
- 바뀐 것: letsalarm-caddy-1(`f0953dbe…`), letsalarm-backup-1(`41b85bd4…`), `current`. sikr-backup-1은 배포 전부터 재시작 반복(286→294, 우리와 무관).
- 로그(배포 뒤): server·backup·postgres·cloudflared ERROR·WARN 0. caddy는 전과 같은 설정 안내 WARN 6줄뿐(error 0). DB는 건드리지 않았다.
- 자원: Mem 가용 10Gi, 디스크 40%, caddy 약 13MiB, backup 약 2MiB.

VM 기록은 `~/letsalarm/records/20261209T043745Z-*`(`snap.sh`·`prepare.sh`·`up.sh`·`logs.sh`와 각 출력)다. 비밀값은 출력하지 않았다.

롤백 지점: release **`20261209T041822Z`**. 그 release의 compose로 `docker compose -p letsalarm --env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env -f ~/letsalarm/releases/20261209T041822Z/deploy/compose.oracle.yaml up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup`,
`current`를 `20261209T041822Z`로. `.env`는 바꾸지 않았으므로 그대로 둔다(저장소도 그대로 나간다). 웹은 0.2.3 번들(리디렉션만)로, CSP는 `gsi` 없는 것으로 돌아간다. 브라우저에 남은 `larmu.fedcm` 표시는 옛 웹이 읽지 않는다(해 없음).

## 운영 기록 2026-12-09 (15) — release `20261209T041822Z` (caddy만: Linux 저장소 apt·rpm, 데스크톱 0.1.1, 서버·웹·DB 변경 없음, 사용자 승인 2026-12-09)

대상: master `72da5faf`(준비 커밋: 데스크톱 `appVersion` 0.1.0 → 0.1.1, rpm은 시스템 `rpmbuild`·`createrepo_c`). 배포 시각 UTC 2026-12-09 04:20(KST 13:20).
배포 도중 master에 web-fedcm이 병합됐지만(`11397e1f`, Caddyfile CSP 변경) 이 배포의 Caddyfile은 그 전 `72da5faf`의 것이다(VM의 sha256 `6d35c6d0…` = `git show 72da5faf:deploy/Caddyfile`, 병합 뒤 master는 `357bd756…`). 새 CSP는 web-fedcm 배포 때 따로 올린다.

- **release 구성**: `deploy/`(compose.oracle.yaml·Caddyfile·server-runtime.Dockerfile·backup/·linux-repo/empty/)만 `git archive 72da5faf`로 보내고(tarball sha256 `53c01035…`, VM 일치),
  `server/`·`web/`는 VM에서 0.2.3 release `20261203T173424Z`의 것을 `cp -a`로 복사했다(`diff -rq` 같음, 웹 번들·서버 바꾸지 않음). `backup/`·`server-runtime.Dockerfile`도 (14)와 같다(`diff`, `cmp`).
  (14)와 다른 것은 Caddyfile(`@linux_repo` 한 블록)과 compose(caddy에 `/linux-repo` 읽기 전용 bind 한 줄)뿐이다.
- **저장소 폴더**: VM `~/letsalarm/linux-repo`(ubuntu 755, 파일 644, 24개). LXC `~/larmu-linux-repo`(publish.sh 결과)를 tar로 보내 풀었다. **VM에 rsync가 없어**(호스트 패키지 설치 금지) 문서의 `rsync` 대신 tar로 했고,
  다음 릴리스부터는 `deploy/linux-repo/vm-sync.sh`(위 “Linux 저장소”, LXC에서 시험: 결과가 게시 폴더와 같음, 폴더 inode 그대로)를 쓴다.
- **`.env`**: `.env.bak-20261209T041822Z`(600) 뒤 `LARMU_LINUX_REPO_DIR=/home/ubuntu/letsalarm/linux-repo` 한 줄만 더했다(키 목록 차이는 이 키 하나). 값·비밀은 출력하지 않았다.
- **compose**: `config --quiet` 통과, caddy 마운트는 Caddyfile·`web/dist`·`/linux-repo`(ro)·`caddy_data`. 서비스 지정 dry-run은 caddy만 재생성(**server·postgres·backup·cloudflared 없음**).
  `up -d --no-build --no-deps --wait --wait-timeout 180 caddy` → 2초에 시작, RestartCount 0, 메모리 150MiB·CPU 0.1·`unless-stopped`·포트 `100.89.229.73:80` 그대로. caddy WARN 6줄은 전과 같은 설정 안내(error 0). 이어서 `current` → `20261209T041822Z`.

로컬 검증(같은 커밋 `72da5faf`, larmu-heavy, `-PenableAndroid=false -PenableDesktop=true`): `:desktopApp:test` 101 통과(실패 0), `checkDesktopBoundary` 통과, `packageDeb`·`packageRpm`(시스템 `/usr/bin/rpmbuild`, `-Prpmbuild` 없음)·`packageChecksums`.
- deb `larmu_0.1.1-1_amd64.deb` 82,166,868 B(sha256 `f9b46830…`, `SHA256SUMS`와 같음): `dpkg-deb -I` larmu 0.1.1-1 amd64, `Recommends: fonts-noto-cjk`, 설치 크기 165 MB, postinst·postrm·preinst·prerm, 파일 286줄(`/usr/share/keyrings/larmu.gpg` 포함). 풀어서 `opt/larmu/bin/larmu --self-check` 통과(ledger v15, engine, timer, alarm sounds, runtime 17.0.19, “Larmu 0.1.1”).
- rpm `larmu-0.1.1-1.x86_64.rpm` 84,845,592 B(빌드본 sha256 `38491e31…`, 저장소에 든 서명본 `d44f41be…`): `rpm -qpi` 0.1.1-1 x86_64, 파일 259개(`/etc/pki/rpm-gpg/RPM-GPG-KEY-larmu`), 다이제스트 SHA-256(8), zstd. `rpm -qpR` `xdg-utils`와 soname 20개, 번들 라이브러리 26개 제외, Recommends `(google-noto-sans-cjk-fonts or google-noto-sans-cjk-vf-fonts)`.
- `publish.sh ~/larmu-linux-repo <deb> <rpm>`: 지문 고정 검사 통과(`0B68…E594`), apt 0.1.1-1, rpm 0.1.1-1(rpmsign), `updates/linux.json` `{"version":"0.1.1"}`. 공개 키만으로 다시 검증: `gpgv` InRelease·Release.gpg·repomd.xml.asc Good signature,
  `rpmkeys --checksig` RSA/SHA256 서명·다이제스트 OK, Release의 SHA256 목록·by-hash(SHA256·SHA512)·Packages의 deb 해시·repomd.xml의 repodata 6개 해시 모두 일치, pool의 deb는 빌드본과 같은 바이트(`Acquire-By-Hash: yes`).
- 산출물: `~/larmu-apks/larmu-0.1.1-1-amd64-72da5fa.deb`·`larmu-0.1.1-1-x86_64-72da5fa.rpm`(서명본)과 각 `.sha256`. **`desktopApp/local.properties`가 없어 Google 로그인 없이 빌드**(0.1.0과 같음, PC 로그인은 QR).
- 임시 rpm 도구 `~/.local/opt/larmu-rpm-tools`는 빌드 성공 뒤 지웠다(계획 W6 완료).

스모크(로컬 LXC → `https://larmu.app`, 배포 뒤):
- 입구 파일 200 `no-cache`: `/apt/dists/stable/{InRelease,Release,Packages}`(text/plain), `Release.gpg`·`repomd.xml.asc`(application/pgp-signature), `/rpm/repodata/repomd.xml`(application/xml), `/apt/larmu.{gpg,asc}`·`/rpm/larmu.asc`(application/pgp-keys), `/rpm/larmu.repo`, `/updates/linux.json`(application/json, `{"version":"0.1.1"}`).
  InRelease·repomd.xml 본문은 LXC 폴더와 같은 바이트.
- 이름이 내용·버전인 파일 200 `public, max-age=31536000, immutable`: `/apt/pool/main/l/larmu/larmu_0.1.1-1_amd64.deb`(application/vnd.debian.binary-package, 82,166,868 B, 범위 요청 206), by-hash, `/rpm/packages/larmu-0.1.1-1.x86_64.rpm`(application/x-rpm), `repodata/<해시>-primary.xml.gz`(application/gzip, 엣지 HIT).
  모두 `nosniff`, CSP 없음, 터널 HSTS. `.deb`·`.rpm`은 엣지가 캐시하지 않는다(`cf-cache-status: DYNAMIC`, 예상대로).
- 404 `no-cache`(앱 화면 아님, 본문 0): `/apt`, `/apt/`, `/apt/dists/`, `/rpm/`, `/rpm/packages/`, `/updates/`, 없는 deb·없는 `updates/*.json`. 배포 전에는 이 경로들이 앱 페이지(200 text/html)였다.
- **Cloudflare가 바꾸는 것**: `.gz`(Cloudflare 기본 캐시 확장자)는 원본의 `no-cache`가 엣지에서 `max-age=14400`으로 바뀐다(영역의 Browser Cache TTL 4시간; `Packages.gz` 200은 `REVALIDATED`, 없는 해시 `.gz` 404도). 원본(Tailscale `:80`)은 `no-cache`다.
  apt는 `Acquire-By-Hash`로 by-hash 파일(1년 immutable)을 받고 dnf는 `repomd.xml`(DYNAMIC, no-cache)이 가리키는 해시 이름을 받으므로 클라이언트 동작에는 영향이 없다. 바꾸려면 Cloudflare 콘솔(사용자) 작업이다. `/assets/nope.js` 404의 `max-age=14400`도 전부터 같은 설정이다.
- 회귀 없음: `/`·`/ja/`·`/en/`·`/privacy/`·`/terms/`·`/support/`·`/schedules`·`/login`·`/invite`·`/.well-known/assetlinks.json`·`/__/auth/handler`·`/third-party-notices.txt`·`/api/health` 200, `/assets/app-BImXJg14.js` 1년 immutable, 없는 `/assets/…` 404, `/apt-guide`는 여전히 앱.
  `/`·`/schedules` 본문 sha256이 배포 전과 같다. CSP: `accounts.google.com/gsi`·`'unsafe-inline'` 없음, 비컨은 공개 페이지에만(0.2.3 그대로). Tailscale `http://100.89.229.73`: `/api/health` 200, InRelease·`linux.json` 200 `no-cache`, `/apt/` 404, HSTS 없음.
- 운영 주소로 깨끗한 컨테이너(LXC docker, larmu-heavy, 이미지는 끝나고 지움):
  - debian:12(apt 2.6.2): pool의 0.1.1 deb를 받아(sha256 일치) 파일로 설치 → `larmu.sources`(`URIs: https://larmu.app/apt`, `Signed-By: /usr/share/keyrings/larmu.gpg`)와 표시 등록 →
    `apt-get update`가 `https://larmu.app/apt stable InRelease`를 패키지 키로 검증(W:/E: 없음) → `apt-cache policy` 후보 0.1.1-1(`https://larmu.app/apt stable/main`) → `apt-get download`가 같은 파일 → `--self-check` 통과.
  - fedora:41(rpm 4.20.1, dnf5 5.2.17): `packages/`의 서명된 0.1.1 rpm을 받아(sha256 일치) 파일로 설치 → `larmu.repo`(`baseurl=https://larmu.app/rpm`, `gpgcheck=1`, `repo_gpgcheck=1`, 패키지의 키 파일) 등록 →
    `dnf makecache --repo larmu`(`skip_if_unavailable=0`): 처음엔 키가 없어 dnf5가 “Signing key not found”를 보이고 패키지의 키 파일에서 지문 `0B68…E594`를 가져와 다시 읽어 성공(Fedora 정상 흐름) →
    `--refresh makecache` 오류 없음, `repoquery` larmu-0.1.1-1 → `dnf reinstall larmu`(저장소에서 받아 패키지 서명 gpgcheck 통과, 키가 rpmdb에 들어감) → `--self-check` 통과.
    검증 스크립트의 판정 두 군데(첫 “Signing key not found”를 실패로 봄, 메타데이터 키가 rpmdb에 있다고 봄 — dnf5는 저장소 키를 따로 둔다)를 고쳐 세 번째 실행에서 전부 통과했다. 제품·저장소 문제는 아니었다.

사후 비교(VM `records/20261209T041822Z-{pre,post}.txt`):
- 그대로: arcane·esphome·sikr-postgres·sikr-server·sikr-migrate·letsalarm server·postgres·backup·cloudflared의 ID·StartedAt·RestartCount, TCP 22/111/3552/6052/6055·`100.89.229.73:80`, 리슨 소켓 목록, Docker 네트워크.
- 바뀐 것: letsalarm-caddy-1(새 ID `4a80e71f…`), `current`, `.env` 해시(한 줄 추가). sikr-backup-1은 배포 전부터 재시작 반복(266→271, 우리와 무관).
- 로그(배포 뒤): server·backup·postgres·cloudflared ERROR·WARN 0. caddy는 위 WARN 6줄뿐. DB는 건드리지 않았다(서버·postgres 재생성 없음).
- 자원: Mem 가용 10Gi, 디스크 40%, caddy 약 13MiB.

VM 기록은 `~/letsalarm/records/20261209T041822Z-*`(스크립트 `snap.sh`·`prepare.sh`·`up.sh`와 각 출력)다.

롤백 지점(위 “현재 상태”):
- 저장소만 내리기: `cp -p ~/letsalarm/.env.bak-20261209T041822Z ~/letsalarm/.env`(= 그 한 줄 제거) 뒤 release `20261209T041822Z`의 compose로 `up -d --no-build --no-deps --wait --wait-timeout 180 caddy` → `/apt`·`/rpm`·`/updates`는 release의 빈 폴더라 404(다른 것은 그대로). `~/letsalarm/linux-repo`는 지우지 않는다.
- Caddyfile까지 (14)로: release `20261203T173424Z`의 compose로 같은 `--no-deps caddy`, `current`를 `20261203T173424Z`로(그 경로들은 다시 앱 페이지).
- 어느 쪽이든 `--env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env`와 서비스 지정 `up`만 쓴다(알려진 제약). 이미 0.1.1을 설치한 PC는 저장소가 사라져도 그대로 동작하고, `apt update`·`dnf`는 그 저장소만 실패(dnf는 건너뜀)한다.

## 운영 기록 2026-12-03 (14) — release `20261203T173424Z` (0.2.3: 서버·웹·Caddyfile, 약관·방침 시행 2026-12-04, DB 변경 없음, 사용자 승인 2026-12-04)

대상은 master `68b709e`(0.2.3 준비 커밋: 약관·방침 시행일 `docs/legal/effective.json` = 2026-12-04, 새 계정의 정책 버전 `2026-12-04`, Android 0.2.3/7)이다. 배포 시각은 UTC 2026-12-03 17:36~17:39, KST 2026-12-04 02:36~02:39다(시행일은 KST 날짜). (13)(`5173fdb`)과 비교하면:
- **서버**: 보유 기간 정리(Housekeeping: 전달 확인·가져오기·끝난 내보내기 30일, 끝난 삭제 작업과 철회 원장 파일 90일, 끝난 웹 기기 30일), 권리·계정·행동·동기화 변경, 새 계정의 정책 버전 상수. **마이그레이션 없음**: 새 jar의 `db/migration` 11개 파일 이름·해시가 (13)과 같고 `lib` 파일 목록도 같다(Firebase SDK 변경 없음). 새 env 변수 없음.
- **웹**: 약관·방침 정식본(`/privacy/`, `/terms/`, `/en/…`, 시행 2026년 12월 4일 / December 4, 2026), 새 계정의 정책 버전 `2026-12-04`, followup-023까지의 웹 수정(울림 화면 백업 알람 안내, 재로그인 안내, 초대 페이지의 Android “앱에서 열기”).
- **deploy**: `Caddyfile`만 바뀌었다(공개 페이지 `site_headers` CSP에 `https://static.cloudflareinsights.com/beacon.min.js/` 하나). compose·`server-runtime.Dockerfile`·`backup/`은 (13)과 같다(`cmp`, `diff -rq`).

로컬 검증(배포 전, 같은 커밋): Gradle `:shared:jvmTest`(52) `:shared:testAndroidHostTest`(46) `:shared:client:jvmTest`(35) `:shared:storage:jvmTest`(174) `:shared:ui:desktopTest`(444, 건너뜀 47) `:desktopApp:test`(93) `:server:test`(274) `:androidApp:testDebugUnitTest`(269) `:androidApp:assembleDebug` 실패 0 → 바로 `test:contract`(60). 웹 `test`(773), `test:gen`, `strings.mjs --check --release`·`check-tokens`, `build:release`(셸 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`, `web/.env.local`(600)), `compose config`(compose.yaml·compose.oracle.yaml, `.env.example`), `docker build -f deploy/server.Dockerfile` 통과. e2e `caddy`·`plain-http`·`landing` 27개 통과(Caddy 2.10.0, 앞뒤 dist 같음).
빌드는 깨끗한 master 작업 트리(`git status` 비어 있음)에서 했다. tarball sha256 `798a0eac…`이 VM에서 일치했다. VM 기록은 `~/letsalarm/records/20261203T173424Z-*`, 스크립트는 `records/20261203T173424Z-{compare,backup,image}.sh`와 `snap-20261202c.sh`다. 비밀값은 출력하지 않았다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10.0Gi, 디스크 39%, load 0.50. DB: Flyway `1~9, 11, 12`, 사용자 1, 감사 303, 알람 56, 그룹 2, 기기 35(살아 있는 3), 세션 58, 참여 50, 평문 영수증 0 |
| 2 백업·복원 | `alarm-20261203T173614-13287.dump`(172,617 B, 600), checksum OK. 임시 DB 복원 → Flyway·사용자·감사·알람·그룹·기기·참여·세션 수가 운영과 같음 → 임시 DB 삭제(남은 것 0) |
| 3 이미지 | 런타임 이미지 arm64 `sha256:7dff81ee…`. `.env.bak-20261203T173424Z`(600) 뒤 **`SERVER_IMAGE` 한 줄만** 바꿨다(키 목록 같음) |
| 4 dry-run | 설정 해시: postgres·cloudflared 같음, server·caddy·backup 바뀜. 서비스 지정 dry-run은 각각 server / caddy·backup만 재생성. **postgres·cloudflared는 없다** |
| 5 서버 | `--no-deps server` → 13초에 healthy. `Successfully validated 11 migrations`, `Schema "public" is up to date`(Flyway `1~9, 11, 12` 그대로). `auth=FIREBASE, push=FCM`, Firebase 초기화, `/api/health` 200·`/ready` ready. 첫 Housekeeping(기동 60초 뒤) 지운 것 없음(`{}`). 90초 뒤 ERROR·WARN 0, RestartCount 0 |
| 6 나머지 | `--no-deps caddy backup` → 17초에 healthy. `current` → 새 release. caddy WARN 6줄은 전과 같은 설정 안내(error 0). backup 시작 백업 완료(`alarm-20261203T173844-6.dump`) |

7 스모크(`https://larmu.app`, Tailscale `:80` health도 200):
- `/`·`/ja/`·`/en/`·`/privacy/`·`/terms/`·`/en/privacy/`·`/en/terms/`·`/support/`·`/schedules`·`/login`·`/invite`·`/.well-known/assetlinks.json`·`/__/auth/handler`·`/third-party-notices.txt`·`/api/health`·`/ready` 200, 없는 `/assets/…` 404, `/assets/*` 1년 immutable.
- 약관·방침 네 페이지에 시행일(2026년 12월 4일, December 4, 2026)이 있고 `{EFFECTIVE_DATE}`가 없다. 첫 청크 `app-BImXJg14.js`(정책 버전 `2026-12-04` 포함)와 `app.html`이 로컬 빌드와 바이트가 같다.
- CSP: 비컨 경로가 공개 페이지 8곳(`/`, `/ja/`, `/en/`, `/privacy/`, `/terms/`, `/en/privacy/`, `/en/terms/`, `/support/`)에만 있고, 앱 주소(`/schedules`, `/login`, `/invite`, `/pair`, `/settings`)와 정적 파일에는 없다(Tailscale `:80`도 같다). 엣지가 넣는 비컨 주소는 `…/beacon.min.js/v<버전>`(끝 `/` 접두와 맞음).
- 실제 Chrome(헤드리스): 공개 페이지에서는 비컨 요청이 CSP에 막히지 않는다(이 LXC의 DNS가 `static.cloudflareinsights.com`을 `::`로 막아 연결 거부로 끝남, 네트워크 탓). 앱 `/schedules`·`/login`에서는 같은 요청이 `csp`로 막힌다(의도). 방문 집계가 대시보드에 잡히는지는 사용자 확인(위 “Cloudflare Web Analytics” 운영 확인 5).
- 인증 경계: 인증 없는 `GET /api/v1/ring-plan`·`POST /api/v1/sync/acks` 401, 가짜 토큰 `POST /api/v1/sessions/web`은 401 `INVALID_ID_TOKEN`(Firebase 모드).

8 사후 비교:
- 그대로: esphome·arcane·sikr-postgres·sikr-server·postgres·cloudflared의 ID·StartedAt·RestartCount, TCP 22/111/3552/6052/6055·`:80`, Docker 네트워크·서브넷·경로.
- 바뀐 것: server·caddy·backup 컨테이너, 지운 veth의 mDNS(5353) UDP 소켓 이름(`veth…`→`if<번호>`, 주소 같음), `.env` 해시(`SERVER_IMAGE`), sikr-backup-1 재시작 수(16859→16863, 배포 전부터 반복, 우리와 무관).
- 로그(배포 뒤): server·backup·postgres·cloudflared ERROR·WARN 0(cloudflared는 이번에 `lookup caddy` 끊김도 없음), 비밀 패턴 0(5개 컨테이너).
- DB: 사전 기록과 모든 수가 같다(Flyway `1~9, 11, 12`).
- 자원: server 132MiB, caddy 14MiB, backup 1MiB, postgres 109MiB, cloudflared 20MiB. Mem 가용 10.1Gi, 디스크 39%.

롤백 지점: `.env.bak-20261203T173424Z`를 `.env`로 복사하고 release `20261202T133315Z`의 compose로 `--no-deps server`, 이어서 `--no-deps caddy backup`, `current`를 `20261202T133315Z`로(DB 변경 없음, 위 “현재 상태”). 이 배포 뒤 만든 계정의 정책 버전 `2026-12-04`는 옛 서버도 그대로 받는다(형식 검사만). 사전 dump `alarm-20261203T173614-13287.dump`는 지우지 않는다.

앱 산출물(같은 커밋 `68b709e`, 실기기 설치는 사용자):
- Android `~/larmu-apks/larmu-0.2.3-7-68b709e.apk`(sha256 `87171d67…`, `.sha256` 함께): `app.larmu` versionCode 7 / 0.2.3, 서명 SHA-256이 assetlinks의 `app.larmu` 지문(`31:29:69:DD:…:9C:01`)과 같다, API `https://larmu.app/api/v1`, ABI 4종, 공용 문구는 기본(en)·ko·ja(배포 언어), `checkReleaseApkBoundary` 통과, debuggable 아님. 릴리스 `google-services.json`이 있어 Google 로그인·FCM 포함.
- Linux `~/larmu-apks/larmu-0.1.0-1-amd64-68b709e.deb`(sha256 `7fc65212…`, 빌드의 `SHA256SUMS`와 같음): 첫 배포라 패키지 버전 0.1.0 그대로(docs/worklog.md 결정). `dpkg-deb -I` Package `larmu` 0.1.0-1 amd64, `Recommends: fonts-noto-cjk`, 파일 284개, 풀어서 `opt/larmu/bin/larmu --self-check` 통과(ledger v15, engine, timer, 알람음, runtime 17.0.19). **`desktopApp/local.properties`가 없어 Google 로그인 없이 빌드됐다**(데스크톱 OAuth 클라이언트 ID·Firebase 키가 비어 있음): PC 로그인은 QR(휴대폰 승인)뿐이다. API는 기본값 `https://larmu.app/api/v1`.

## 운영 기록 2026-12-02 (13) — release `20261202T133315Z` (서버·웹, today-fixes·ring-fixes, DB 변경 없음, 사용자 승인 2026-12-02)

대상은 master `5173fdb`이다(전체 검증 통과 커밋: server 260, storage 173, ui desktop 381, android unit 405, web 582, contract 59 — 이 배포에서 다시 돌리지 않음). (12)(`923b729`)과 비교하면:
- **서버**: 실행 보고 `POST /api/v1/sync/acks` 응답 `AckBatchResult`에 선택 필드 `reach`(회차별 도달)가 더해졌다(`shared-jvm.jar`에 `OccurrenceReach`). Routes·Actions·Alarms 변경, **마이그레이션 없음**: 새 jar의 `db/migration` 11개 파일 해시가 (12)와 같고, `lib` 이름 목록도 같다(Firebase SDK 변경 없음). 새 env 변수 없음.
- **웹**: 지난 한 번 알람이 꺼짐으로 보이고(목록·표·미리보기, 켜면 오늘·내일로 옮김, DI-05), 언어 구조(i18n S1, 배포 언어는 ko·en 그대로).
- **deploy**: compose·Caddyfile·`server-runtime.Dockerfile`·`backup/`이 (12)와 같다(`cmp`, `diff -rq`).

빌드는 깨끗한 worktree(`git worktree add --detach 5173fdb`)에서 했다. 로컬 확인은 `:server:installDist`, `docker build -f deploy/server.Dockerfile`, `compose config`(compose.yaml·compose.oracle.yaml, `.env.example`), 웹 `build`(`web/.env.local`(600)과 셸 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`, `VITE_GOOGLE_CLIENT_ID` 없음, 번들에 GIS 0)만 했다.
VM 기록은 `~/letsalarm/records/20261202T133315Z-*`, 스냅숏은 `records/snap-20261202c.sh`, 백업·복원은 `records/20261202T133315Z-backup.sh`다. 비밀값은 출력하지 않았다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 38%, load 0.33. DB: Flyway `1~9, 11, 12`, 사용자 1, 감사 271, 알람 49, 그룹 1, 기기 32(살아 있는 3), 세션 50, 참여 44, 평문 영수증 0 |
| 2 백업·복원 | `alarm-20261202T133356-3358.dump`(162,263 B, 600), checksum OK. 임시 DB 복원 → Flyway·사용자·감사·알람·그룹·기기·참여·세션 수가 운영과 같음 → 임시 DB 삭제(남은 것 0) |
| 3 전송 | tarball sha256 `a9778117…`이 VM에서 일치. 런타임 이미지 arm64 `sha256:13564477…` |
| 4 dry-run | `.env.bak-20261202T133315Z`(600) 뒤 **`SERVER_IMAGE` 한 줄만** 바꿨다(키 목록 같음). 설정 해시: postgres·cloudflared 같음, server·caddy·backup 바뀜. 서비스 지정 dry-run은 각각 server / caddy·backup만 재생성. **postgres·cloudflared는 없다** |
| 5 서버 | `--no-deps server` → 15초에 healthy. `Successfully validated 11 migrations`, `Schema "public" is up to date. No migration necessary`(Flyway `1~9, 11, 12` 그대로). `auth=FIREBASE, push=FCM`, Firebase 초기화, `/api/health` 200·`/ready` ready. 90초 뒤 로그 ERROR·WARN 0, RestartCount 0 |
| 6 나머지 | `--no-deps caddy backup` → 17초에 healthy. `current` → 새 release. caddy WARN 6줄은 전과 같은 설정 안내(error 0). backup 시작 백업 완료(`alarm-20261202T133604-7.dump`) |

7 스모크(`https://larmu.app`, Tailscale `:80` health도 200):
- `/`(새 랜딩 `lp-hero`)·`/en/`·`/schedules`·`/login`·`/privacy`·`/terms/`·`/support/`·`/.well-known/assetlinks.json`·`/__/auth/handler`·`/third-party-notices.txt`·`/api/health`·`/ready` 200.
- 첫 청크 `app-B-9CaQDN.js`와, 지난 한 번 알람 판정(`once.ts`)이 든 `ScheduleTable-CypHPWJQ.js`·`format-6uHrzIjo.js`가 로컬 빌드와 바이트가 같다.
- 인증 없는 `POST /api/v1/sync/acks`는 401 `UNAUTHENTICATED`다. 로그인한 기기의 `reach` 응답은 `RingingReportTest`(로컬)와 0.2.2 앱 동기화로 본다.
- 실제 Chrome(헤드리스): `/login`에 “Google로 계속하기” 1개, GIS 프레임 0, 누르면 `accounts.google.com/v3/signin/identifier`로 간다. 콘솔 오류는 이전과 같은 종류(Cloudflare 비컨 CSP·연결 거부, 로그아웃 상태 401 2건, 핸들러 `init.json` 404)다.

8 사후 비교:
- 그대로: esphome·arcane·sikr-postgres·sikr-server·postgres·cloudflared의 ID·StartedAt·RestartCount, TCP 22/111/3552/6052/6055·`:80`, Docker 네트워크·경로.
- 바뀐 것: server·caddy·backup 컨테이너, 재생성한 veth의 mDNS(5353) UDP 소켓, `.env` 해시(`SERVER_IMAGE`), sikr-backup-1 재시작 수(15181→15185, 배포 전부터 반복, 우리와 무관).
- 로그: server·backup ERROR·WARN 0, postgres ERROR 0, cloudflared ERR·WRN 0(15분), 비밀 패턴 0(5개 컨테이너).
- DB: 사전 기록과 모든 수가 같다(Flyway `1~9, 11, 12`).
- 자원: server 125MiB, caddy 12MiB, backup 1MiB, postgres 108MiB, cloudflared 19MiB.

앱은 0.2.2(versionCode 6, `5173fdb` + 버전 줄 = master `ae4472f`의 버전 커밋, docs/worklog.md 릴리스 APK)로 이어진다. `~/larmu-apks/larmu-0.2.2-6-5173fdb.apk`(sha256 `bd070f25…`),
서명 SHA-256이 assetlinks의 `app.larmu` 지문과 같고, API는 `https://larmu.app/api/v1`, ABI 4종, 앱 문자열·Compose 리소스는 기본(en)·ko뿐(en-XA·draft 언어 없음), `checkReleaseApkBoundary` 통과.
설치(`install -r`): WayDroid 13·J2 Pro(Lineage 11)는 0.2.1→0.2.2, `RECONCILE(MY_PACKAGE_REPLACED)`·`FOREGROUND` decisions 전후 같음(WayDroid 0, J2 2), 크래시 0. 둘 다 로그인 전 상태라 서버 동기화는 없다.
S24+는 설치하지 않았다: 22:33 KST에 휴대폰 화면의 제거 창(`UninstallerActivity`)으로 `app.larmu`가 지워진 상태였다(사람이 지움, 교체 아님).

## 운영 기록 2026-12-02 (12) — release `20261202T063056Z` (서버·웹, sound, Flyway V12, 사용자 승인 2026-12-02)

대상은 master `923b729`(sound 병합)이다. (11)(`a6a3e44`)과 비교하면:
- **서버**: Flyway **V12** `participation_sound` 하나(`participations.sound TEXT NOT NULL DEFAULT 'larmu_wind_chimes'` + 8개 값 CHECK). 추가만이다. 참여 API(`PUT /api/v1/alarms/{id}/participation`)·가입·가져오기가 `sound`를 받는다.
  새 jar의 마이그레이션은 V12만 더해졌고(기존 파일 해시 같음), `lib` 이름 목록이 같다(Firebase SDK 변경 없음). 새 env 변수 없음.
- **웹**: 알람음 7개(OGG, Safari용 WAV)가 `/assets/`에 해시 이름으로 들어갔다. 미리듣기는 `fetch`(CSP `connect-src 'self'`)라 Caddyfile 변경이 필요 없다.
- **deploy**: compose·Caddyfile·`server-runtime.Dockerfile`·`backup/`이 (11)과 같다(`cmp`, `diff -rq`).

빌드는 깨끗한 worktree(`git worktree add --detach`)에서 했다. 웹 빌드는 `web/.env.local`(600)과 셸 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`만 썼다(`VITE_GOOGLE_CLIENT_ID` 없음).
VM 기록은 `~/letsalarm/records/20261202T063056Z-*`, 스냅숏 스크립트는 `records/snap-20261202c.sh`(b에 `participations.sound` 열 확인을 더함)다. 비밀값은 출력하지 않았다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 38%, load 0.69. DB: Flyway `1~9, 11`, 사용자 1, 감사 215, 알람 40, 그룹 1, 기기 22(살아 있는 3), 세션 33, 참여 39, 평문 영수증 0 |
| 2 백업·복원 | `alarm-20261202T063138-930.dump`(145,185 B, 600), checksum OK. 임시 DB 복원 → Flyway·사용자·감사·알람·그룹·기기·참여·세션 수가 운영과 같음 → 임시 DB 삭제(남은 것 0) |
| 3 빌드·전송 | 로컬 검증: `:shared:jvmTest`(43), `:shared:storage:jvmTest`(168), `:server:test`(245) → 바로 `test:contract`(59). 웹 `test`(566, 빌드용 env 없이), strings·tokens·`test:gen`, `build` 통과. e2e landing·caddy·login·finish·manage·plain-http·ringing 62개 통과(Caddy 2.10.0), 앞뒤 dist가 같았다. `compose config`(compose.yaml·compose.oracle.yaml), `docker build -f deploy/server.Dockerfile` 통과. tarball sha256 `4d21c137…`이 VM에서 일치했다. 런타임 이미지는 arm64 `sha256:dc4251bb…`다 |
| 4 dry-run | `.env.bak-20261202T063056Z`(600) 뒤 **`SERVER_IMAGE` 한 줄만** 바꿨다(키 목록 같음). 설정 해시: postgres·cloudflared 같음, server·caddy·backup 바뀜(caddy·backup은 release 경로). 서비스 지정 dry-run은 각각 server / caddy·backup만 재생성했다. **postgres·cloudflared는 없다** |
| 5 서버 | `--no-deps server` → 14초에 healthy. `Migrating schema "public" to version "12 - participation sound"`, `Successfully applied 1 migration … now at version v12`(0.086초). Flyway `1~9, 11, 12` 모두 성공. 기존 참여 39행은 모두 `larmu_wind_chimes`. `auth=FIREBASE, push=FCM`, Firebase 초기화, `/api/health` 200·`/ready` ready. 90초 뒤 로그 ERROR·WARN 0, RestartCount 0 |
| 6 나머지 | `--no-deps caddy backup` → 17초에 healthy. `current` → 새 release. caddy WARN 6줄은 전과 같은 설정 안내다(error 0). backup 시작 백업 완료(`alarm-20261202T063404-7.dump`) |

7 스모크(`https://larmu.app`, Tailscale `:80` health도 200):
- `/`·`/en/`·`/schedules`·`/login`·`/privacy`·`/terms/`·`/support/`·`/.well-known/assetlinks.json`·`/__/auth/handler`·`/third-party-notices.txt`·`/api/health`·`/ready` 200.
- 첫 청크 `app-3Cm_kiB8.js`와 소리 URL을 가진 청크 `deviceName-Ll4Xf0Ty.js`가 로컬 빌드와 바이트가 같다.
- 알람음 OGG 7개 200 `audio/ogg`, WAV 200 `audio/x-wav`, 모두 1년 immutable이고 바이트가 빌드와 같다(웹 미리듣기·울림 자원).
- 인증 없는 `PUT /api/v1/alarms/{id}/participation`(`{"sound":…}`)은 401이다. 로그인한 상태의 `sound` 수용은 `SoundTest`(로컬)와 0.2.1 앱 설치 뒤 동기화로 본다.

8 사후 비교:
- 그대로: esphome·arcane·sikr-postgres·sikr-server·postgres·cloudflared의 ID·StartedAt·RestartCount, TCP 22/111/3552/6052/6055·`:80`, TCP 리스닝 소켓·Docker 네트워크·경로.
- 바뀐 것: server·caddy·backup 컨테이너, 재생성한 veth의 mDNS(5353) UDP 소켓, sikr-backup-1 재시작 수(14760→14763, 배포 전부터 반복, 우리와 무관).
- 로그: server·backup ERROR·WARN 0, postgres ERROR 0, 비밀 패턴 0(5개 컨테이너). cloudflared ERR 6줄(요청 3건)은 caddy를 다시 만드는 사이(06:33:59~06:34:00) `lookup caddy` 실패다((11)과 같은 몇 초의 끊김).
- DB: Flyway `1~9, 11, 12`, `participations.sound` 있음. 감사 215→216, 기기 22→23, 세션 33→34(배포 중 들어온 실제 기기 등록), 나머지 수는 같다.
- 자원: server 154MiB, caddy 13MiB, backup 1MiB, postgres 110MiB, cloudflared 19MiB.

남은 것(사용자 몫): 로그인한 웹에서 알람음 고르기·미리듣기, 수신자의 참여 소리 선택이 서버에 남는지. 앱은 0.2.1(docs/worklog.md 릴리스 APK)로 이어진다.

## 운영 기록 2026-12-02 (11) — release `20261202T043514Z` (웹·Caddyfile, 리디렉션 로그인, 사용자 승인 2026-12-02)

대상은 master `a6a3e44`이다. web-redirect(`b58cd84`)를 병합하면서 빠진 `shownScheme`을 이 커밋에서 되살렸다. (10)의 2차 배포다.
(10)(`f2fc8fe`)과 비교하면 server·shared·storage·gradle 차이는 0이다. deploy는 `Caddyfile`만 바뀌었다(25줄).
- CSP에서 GIS 출처(`accounts.google.com/gsi/` script·style·connect·frame)를 뺐다.
- `Referrer-Policy`를 `no-referrer`로 되돌렸다.

**서버 이미지·server 재생성·`.env` 변경은 없다.** release의 `server/`는 직전 release에서 `cp -a`로 넣었다(`diff -rq` 같음).
웹은 셸에 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app` 하나만 주고 빌드했다(`VITE_GOOGLE_CLIENT_ID` 없음).
번들에 GIS와 클라이언트 ID가 없고, `app.html`의 referrer meta는 `no-referrer`다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | DB: Flyway `1~9, 11`, 사용자 1, 감사 125, 기기 14, 세션 19 |
| 2 백업 | `alarm-20261202T043532-78.dump`(117,344 B, 600), checksum OK. DB를 바꾸지 않아 복원 리허설은 하지 않았다((10)에서 함). `.env.bak-20261202T043514Z`(600)는 내용 변경 없이 남겼다 |
| 3 빌드·전송 | 로컬 검증: 웹 `build`, `test`(559), `test:contract`(59), strings·tokens·`test:gen` 통과. e2e login·caddy·landing·finish·manage·plain-http 56개 통과, 앞뒤 dist가 같았다. `compose config` 두 개 통과. tarball sha256 `3b93aa70…`이 VM에서 일치했다. VM 비교: compose·Dockerfile·`backup/`·`server/`는 같고, Caddyfile 차이는 git diff와 같다 |
| 4 dry-run | 설정 해시: caddy·backup만 바뀌었고 postgres·server·cloudflared는 같다. `--no-deps caddy backup` 재생성 대상은 caddy·backup뿐이다 |
| 5 올리기 | `--no-deps --wait caddy backup` → 17초에 healthy. `current` → 새 release. caddy WARN 6줄은 전과 같은 설정 안내다(error 0) |

6 스모크(`https://larmu.app`, Tailscale `:80`도 주요 경로 같은 결과):
- `/`는 200이고 새 랜딩이다. 헤더:
  - `Referrer-Policy: no-referrer`
  - CSP `script-src 'self' https://apis.google.com; style-src 'self'; connect-src 'self' https://identitytoolkit.googleapis.com https://securetoken.googleapis.com; frame-src https://larmu.app`
  - `nosniff`, HSTS(larmu.app에만)
- 경로:
  - `/en/`·`/terms/`·`/privacy`·`/support/`·`/schedules`·`/login`·`/.well-known/assetlinks.json` 200
  - `/__/auth/handler` 200
  - `/third-party-notices.txt` 200(바이트가 빌드와 같음)
  - 첫 청크 `app-C8x7UtGn.js`가 로컬 빌드와 같다. 3D 청크도 같다.
- API는 (10)과 같다(health 200, 기기 목록·SSE 401, Origin 검사). 페어링 생성·취소를 한 번 더 했다(시험 행 1개 추가, 24시간 뒤 삭제).
- 실제 Chrome(헤드리스):
  - **랜딩**(ko·en): WebGL 캔버스 1280×800. 달 버튼(`shownScheme`)이 `aria-pressed` false → true로 바뀐다.
  - **로그인**: “Google로 계속하기” 버튼이 보이고 GIS 프레임은 0이다. 누르면 `larmu.app/__/auth/handler`를 거쳐 `accounts.google.com/v3/signin/identifier`(“로그인 - Google 계정”)로 간다. 로그인 완료는 사용자 몫이다.
  - **콘솔**: 우리 페이지의 CSP 위반은 Cloudflare가 넣는 Web Analytics 비컨 하나뿐이다(이전부터, 우리 코드 아님). (9)의 GIS 인라인 스타일 위반 4건은 없어졌다.
    - 그 밖의 오류는 로그아웃 상태의 세션 확인 401(`/api/v1/sessions/csrf`, `/api/v1/account/profile`)이다.
    - 핸들러 페이지에서는 `/__/firebase/init.json` 404(원본도 404, 전과 같음)와 비컨 연결 거부가 난다.
  - **카카오톡 UA**(Android 웹뷰, 412×915): `/login`과 `/invite#…`에 “Google 로그인은 이 앱 안에서 안 돼요” 안내가 뜨고 Google 버튼은 0개다.
    - “브라우저로 열기”는 `kakaotalk://web/openExternal?url=…` 링크다.
    - 초대에서는 fragment(`%23<토큰>`)가 주소에 남는다.

7 사후 비교:
- 그대로: esphome·arcane·sikr-postgres·sikr-server·postgres·server·cloudflared의 ID·StartedAt·RestartCount, TCP 응답·네트워크·경로.
- 바뀐 것: caddy·backup 컨테이너, 그 veth의 mDNS 소켓, sikr-backup-1 재시작 수(배포 전부터 반복)뿐이다.
- 로그:
  - server·backup ERROR·WARN 0, postgres ERROR 0, 비밀 패턴 0.
  - cloudflared ERR 4줄(요청 2건)은 caddy를 다시 만드는 사이(04:35:48~49, 새 caddy 시작 04:35:53)에 들어온 요청이 `lookup caddy` 실패로 끝난 것이다. 웹만 다시 만들 때 생기는 몇 초의 끊김이다.
- DB: 감사 125→128(스모크), 나머지 수는 같다.
- 자원: server 141MiB, caddy 13MiB, backup 1MiB, postgres 111MiB, cloudflared 21MiB.

남은 것(사용자 몫):
- 실제 계정으로 리디렉션 로그인을 끝까지 해 본다. 확인할 것:
  - 돌아와서 “로그인하는 중…” 뒤 세션이 생기는지, 초대 링크 왕복, 취소했을 때 “로그인을 마치지 않았어요.”
  - Safari·iOS
  - 카카오톡 실기기에서 외부 브라우저 열기
- “다시 로그인”과 내보내기·삭제 재확인은 팝업이다. 팝업이 `larmu.app/__/auth/handler`로 열리는지 본다.

## 운영 기록 2026-12-02 (10) — release `20261202T042607Z` (서버·웹, Flyway V9·V11, 새 랜딩, 사용자 승인 2026-12-02)

대상은 master `f2fc8fe`(ring-ux 병합)이다. 처음 지시는 `d8087c8`이었는데, 빌드하는 동안 ring-ux가 병합돼 대상을 올렸다. 서버가 0.2.0 앱보다 먼저 나가야 해서다.
web-redirect(`b58cd84`)는 이번에 넣지 않았다. 병합하면서 `schemeCore.shownScheme`이 빠져 웹 `tsc`가 실패했기 때문이다(뒤에 `a6a3e44`로 고침). 그래서 2차(caddy·backup)로 따로 낸다.
`f2fc8fe`와 `b58cd84` 사이에 server·shared·storage 차이는 0이다. 새로 들어간 것:
- **서버**:
  - m10-qr Flyway **V9**: `device_pairings`, `sessions.rotated_*`.
  - devices-cleanup **V11**: `devices.install_key_hash`, 부분 고유 인덱스.
  - ring-ux: 스누즈 1~30분 단계. Actions·ActionGate·Member가 바뀌었다.
  - 모두 추가만이다. 새 env 변수와 Firebase SDK 버전 변경은 없다(`lib` 이름 비교).
  - **번호 주의**: V10이 없다. Flyway는 outOfOrder를 허용하지 않는다. 그래서 운영에 V11이 있는 지금, V10 파일이 든 이미지는 기동 검증에서 멈춘다. sound는 V12로 올려서 내야 한다(sound 워크트리에서 진행 중).
- **웹**:
  - 랜딩 시제품 3: 3D 폰 무대(three.js, Lenis), 밝게·어둡게.
  - 서드파티 고지 `/third-party-notices.txt`.
  - 기기 화면의 휴대폰 이름.
  - 로그인은 그대로 GIS다.
- **deploy**: compose·Caddyfile·`server-runtime.Dockerfile`·`backup/`이 운영 중인 `20261202T000752Z`와 같다(`cmp`, `diff -rq`).

빌드는 깨끗한 worktree(`git worktree add --detach`)에서 했다. 웹은 셸에 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`과 `VITE_GOOGLE_CLIENT_ID`를 주고 빌드했다(값은 출력하지 않음).
VM 기록은 `~/letsalarm/records/20261202T042607Z-*`다. 스냅숏 스크립트는 `records/snap-20261202b.sh`, 백업·복원 스크립트는 `records/20261202T042607Z-backup.sh`다. 비밀값은 출력하지 않았다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 38%, load 0.15. DB: Flyway `1~8`, 사용자 1, 감사 122, 알람 28, 그룹 1, 기기 14(살아 있는 5), 세션 19, 참여 28, 평문 영수증 0 |
| 2 백업·복원 | `alarm-20261202T042652-1868.dump`(111,265 B, 600), checksum OK. 임시 DB 복원 → Flyway·사용자·감사·알람·그룹·기기·참여·세션 수가 운영과 같음 → 임시 DB 삭제(남은 것 0) |
| 3 빌드·전송 | 로컬 검증: `:shared:jvmTest`(39), `:shared:storage:jvmTest`(161), `:server:test`(240) → 바로 `test:contract`(59). 웹 `build`, `test`(517, 빌드용 env 없이), strings·tokens·`test:gen` 통과. e2e는 login·caddy·landing·manage·plain-http 43개가 통과했고, 앞뒤 dist가 같았다(Caddy 2.10.0). `compose config`(`.env.example`로 compose.yaml·compose.oracle.yaml), `docker build -f deploy/server.Dockerfile` 통과. tarball sha256 `6b03f5ea…`이 VM에서 일치했다. 새 jar의 마이그레이션은 V9·V11만 더해졌다(Flyway 11.8.2 같음). 런타임 이미지는 arm64 `sha256:ed637fe1…`다 |
| 4 dry-run | `.env.bak-20261202T042607Z`(600) 뒤 **`SERVER_IMAGE` 한 줄만** 바꿨다(키 목록 같음). 설정 해시: postgres·cloudflared 같음, server·caddy·backup 바뀜. 서비스 지정 dry-run은 각각 server / caddy·backup만 재생성했다. **postgres·cloudflared는 없다** |
| 5 서버 | `--no-deps server` → 14초에 healthy. `Migrating schema "public" to version "9 - device pairings"`·`"11 - device install key"`, `Successfully applied 2 migrations … now at version v11`(0.098초). Flyway `1~9, 11` 모두 성공. `auth=FIREBASE, push=FCM`, Firebase 초기화, `/api/health` 200·`/ready` ready. 90초 뒤 로그 ERROR·WARN 0, RestartCount 0 |
| 6 나머지 | `--no-deps caddy backup` → 17초에 healthy. `current` → 새 release. caddy WARN 6줄은 전과 같은 설정 안내다(error 0). backup 시작 백업 완료 |

7 스모크(`https://larmu.app`, Tailscale `:80`도 주요 경로 같은 결과):
- `/` 200 새 랜딩(`lp-hero`). CSP·`Referrer-Policy: strict-origin`·`nosniff`는 (9)와 같다. HSTS는 larmu.app에만 붙는다.
- `/en/`·`/terms/`·`/privacy`·`/en/privacy`·`/support/`·`/schedules`·`/login`·`/.well-known/assetlinks.json`·`/__/auth/handler` 200.
- `/third-party-notices.txt` 200 `text/plain`이고 바이트가 빌드와 같다.
- `/schedules`의 첫 청크 `app-D50i7wa1.js`가 로컬 빌드와 같고, 1년 immutable이다. 3D 청크 `stage-…`·`three-…`도 200이고 바이트가 같다.
- 실제 Chrome(헤드리스, ko·en):
  - 랜딩의 WebGL 캔버스가 1280×800이다. 스크롤하면 폰 화면이 장면을 따라 바뀐다(스크린샷 확인).
  - CSP 위반은 Cloudflare 비컨 1건뿐이다(이전부터).
  - 콘솔의 401 1건은 랜딩의 로그인 상태 확인(`/api/v1/account/profile`)이다. 로그아웃 상태라 정상이다.
- 로그인(`/schedules`): GIS 버튼 프레임이 420×44로 그려졌다(“Google 계정으로 로그인”). 콘솔 오류는 (9)의 GIS 인라인 스타일 CSP 3건과 One Tap “accounts list is empty”다(계정 없는 브라우저).
- API:
  - `/api/health`·`/ready` 200. 인증 없이 부르면 `/api/v1/devices`(기기 목록)·`/api/v1/events`(SSE)·`/ring-plan`이 401 `UNAUTHENTICATED`다.
  - `POST /sessions/web`(가짜 토큰): Origin `https://larmu.app`은 401 `INVALID_ID_TOKEN`, `https://evil.example`은 403 `ORIGIN_DENIED`다.
- 페어링(V9, 인증 없는 PC 쪽):
  - `POST /api/v1/pairings` 201(`pairingId`·`qrToken`·`pollSecret`·`code`·`expiresAt`).
  - `GET /pairings/{id}?wait=0` 200 `PENDING`, 틀린 비밀은 401.
  - `POST …/cancel` 204 뒤 `REJECTED`다. 이 시험 행 1개는 Housekeeping이 24시간 뒤 지운다.

8 사후 비교:
- 그대로: esphome·arcane·sikr-postgres·sikr-server·postgres·cloudflared의 ID·StartedAt·RestartCount, TCP 22/111/3552/6052/6055·`:80`, TCP 리스닝 소켓·Docker 네트워크·경로.
- 바뀐 것:
  - server·caddy·backup 컨테이너, 그 shim 소켓, 재생성한 컨테이너 veth의 mDNS(5353) UDP 소켓.
  - sikr-backup-1 재시작 수(14635→14640). 배포 전부터 반복 중이고 우리와 무관하다.
- 로그: server·backup ERROR·WARN 0, postgres ERROR 0, cloudflared ERR·WRN 0(15분), 비밀 패턴 0(5개 컨테이너).
- DB: Flyway `1~9, 11`. `device_pairings` 있음, `devices.install_key_hash` 있음. 감사 122→125(스모크), 나머지 수는 같다.
- 자원: server 137MiB, caddy 12MiB, backup 1MiB, postgres 108MiB, cloudflared 19MiB.

남은 것:
- 2차: web-redirect(고친 master)의 웹과 Caddyfile(GIS 출처 빼기, `no-referrer`). `--no-deps caddy backup`만 다시 만든다. 서버와 `.env`는 바뀌지 않는다.
- 실제 로그인한 상태의 확인은 사용자 몫이다: 기기 목록의 휴대폰 이름, 같은 폰에 재설치했을 때 행을 이어받는지(V11), PC QR 로그인 전체 흐름, SSE 이벤트, 스누즈 1~30분.
- 0.2.0 APK는 이 서버를 전제로 한다(서버 먼저 원칙은 지켜짐).

## 운영 기록 2026-12-02 (9) — release `20261202T000752Z` (웹·Caddyfile, GIS와 auth 도메인 `larmu.app`, 사용자 승인 2026-12-02)

대상은 master `55b3ef1`(web-authdomain 병합, Gemini 재리뷰 승인)이다. 지금 master `6dcdd50`과 web·deploy·server·shared/src가 같다.
(8)(`045ac90`) 뒤 server·shared/src 변경은 0이다. Flyway 최신은 V8이다. deploy는 `Caddyfile`(+34줄 차이), `compose.oracle.yaml`(+3줄, caddy에 `LARMU_FIREBASE_AUTH_UPSTREAM`)이 바뀌었다.
**서버 이미지·server 재생성은 없다.** 위 "운영 전환 순서" 2·3을 두 release로 나눠 했다.
빌드는 깨끗한 worktree(`git worktree add --detach 55b3ef1`)에서 했다.
- `web/.env.local`(600)을 넣고, 셸에 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`과 `VITE_GOOGLE_CLIENT_ID`를 줬다.
- 클라이언트 ID는 Firebase가 만든 Web client다. Android `google-services.json`의 client_type 3 값(하나)과 같다. 공개값이지만 출력하지 않았다.
- 번들에 auth 도메인 `larmu.app`과 클라이언트 ID가 들어갔다.

VM 기록은 `~/letsalarm/records/20261202T000752Z-*`다. 비밀값은 출력하지 않았다. `.env`는 키 이름과 바꾼 줄만 봤다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 38%, load 0.04. DB: Flyway `1~8`, 사용자 1, 감사 118, 알람 28, 그룹 1, 기기 13, 참여 28, 평문 영수증 0 |
| 2 백업 | `alarm-20261202T001932-5190.dump`(110,836 B, 600), checksum OK. DB를 바꾸지 않아 복원 리허설은 하지 않았다 |
| 3 빌드·전송 | 로컬 검증: 웹 `build`, `test`(517), strings·tokens·`test:gen`, `test:e2e` 342개 전부(Caddy 7 포함). e2e 뒤에도 dist 해시 목록이 같았다. `compose config`(`.env.example`로 compose.yaml·compose.oracle.yaml) 통과. tarball sha256 `3cf91467…`이 VM에서 일치했다. VM 비교: `server/`(직전 release에서 `cp -a`)·`backup/`·Dockerfile은 같고, compose 3줄·Caddyfile 34줄 차이는 git diff와 같다 |
| 4 1단계(프록시) | `.env.bak-20261202T000752Z`(600) 뒤 `LARMU_FIREBASE_AUTH_UPSTREAM=letsalarm-dev.firebaseapp.com` 한 줄을 더했다. release `20261202T000752Z-proxy`는 새 `deploy/`에 기존 웹(`20261201T131853Z`의 dist, `diff -rq` 같음)과 `server/`를 넣었다. 설정 해시는 caddy·backup만 바뀌었고, dry-run 재생성 대상도 caddy·backup뿐이었다. `--no-deps --wait caddy backup` → 17초에 healthy. 확인 결과는 아래 "1단계 확인"에 있다 |
| 5 2단계(새 웹) | `.env.bak-20261202T000752Z-proxy`(600) 뒤 `LARMU_FIREBASE_AUTH_DOMAIN`을 `larmu.app`으로 바꿨다(한 줄). 배포 전과 비교하면 키 추가는 UPSTREAM 하나, 삭제는 0이다. 해시와 dry-run은 1단계와 같다(caddy·backup). `--no-deps --wait caddy backup` → 16초에 healthy. `current` → `20261202T000752Z`. caddy WARN 6줄은 (8)과 같은 설정 안내다 |

1단계 확인(Tailscale·larmu.app):
- `/__/auth/handler`·`handler.js`·`iframe`이 200이다. 본문은 Firebase 원본과 바이트 단위로 같다. 우리 CSP는 없고 `nosniff`가 붙는다.
- `/`의 `Referrer-Policy`는 `strict-origin`이다.
- `/__/firebase/init.json`은 404인데, 원본(`letsalarm-dev.firebaseapp.com`)도 404다(Hosting 미배포, 전과 같음).
- 이 단계 동안(00:24) 사용자의 웹 로그인 1건이 기존 팝업으로 성공했다.

6 스모크(Tailscale `:80`과 `https://larmu.app` 같은 결과, (8) 항목도 전부 통과):
- `/`의 헤더:
  - CSP `frame-src https://accounts.google.com/gsi/ https://larmu.app`, script·style·connect에 `gsi` 경로가 있다.
  - `Referrer-Policy: strict-origin`, `nosniff`가 있고, HSTS는 larmu.app에만 붙는다.
- `/schedules`:
  - 첫 청크 `app-C-5zSwxu.js`가 로컬 빌드와 같다.
  - `app.html`의 referrer meta는 `strict-origin`이다.
  - Tailscale에서 `app.html`·청크·assetlinks·정책 페이지(ko·en)의 바이트가 빌드와 같다.
- `/.well-known/assetlinks.json`:
  - 200 `application/json`이다(Cloudflare `DYNAMIC`).
  - 지문은 `app.larmu`(release `31:29:69…`)와 `app.larmu.debug`(`BF:78:D8…`)다.
  - Google Digital Asset Links API도 두 문장을 읽는다.
- `/terms/`·`/privacy`·`/en/terms/`·`/en/privacy`·`/support/` 200.
  - larmu.app에서는 Cloudflare 이메일 난독화가 연락처 링크를 `/cdn-cgi/l/email-protection`으로 바꾼다. 그래서 바이트가 빌드와 다르다.
  - 브라우저에서는 `mailto:` 연락처로 복원된다(확인함).
- `/__/auth/handler` 200(Firebase 핸들러).
- 실제 Chrome(헤드리스, ko·en)으로 `https://larmu.app/schedules`를 열었다.
  - `gsi/client`·`gsi/style`·`gsi/status`·`gsi/button`·FedCM 설정이 200이다.
  - Google 버튼 프레임이 420×44로 그려졌다(“Google 계정으로 로그인”). 5초 대체(팝업 버튼)는 일어나지 않았다.
  - 계정 없는 브라우저라 One Tap은 “accounts list is empty”다(정상).
- 콘솔 설정(공개 엔드포인트로 확인):
  - Web client에 리디렉션 URI `https://larmu.app/__/auth/handler`가 등록돼 있다. 대조로 넣은 미등록 URI는 오류 페이지로 갔다.
  - Firebase 승인 도메인에 `larmu.app`이 있다.
  - Google 로그인 화면의 앱 이름은 “Larmu”다.

7 사후 비교:
- 그대로: esphome·arcane·sikr-postgres·sikr-server·postgres·server·cloudflared의 ID·StartedAt·RestartCount, TCP 소켓·Docker 네트워크·경로·TCP 응답.
- 바뀐 것: caddy·backup 컨테이너(두 번 재생성)와 그 shim 소켓, sikr-backup-1 재시작 수(14389→14405, 배포 전부터 반복)뿐이다.
- 로그: server·backup ERROR·WARN 0, 비밀 패턴 0.
  - postgres ERROR 2건은 사후 점검 쿼리의 셸 따옴표 실수다(`$$`가 PID로 바뀜, 운영 영향 없음).
- DB: 감사 118→121(스모크 `ORIGIN_DENIED` 2, 사용자 웹 로그인 1), 기기 13→14(그 로그인의 WEB 기기). 나머지 수는 같다.
- 자원: server 200MiB, caddy 13MiB, backup 1MiB, postgres 110MiB, cloudflared 18MiB.

남은 것:
- GIS 클라이언트가 넣는 인라인 스타일이 CSP `style-src`에 막혀 콘솔 오류 4건이 난다(`<style id="googleidentityservice_button_styles">`와 style 속성 3곳).
  - 보이는 버튼은 Google 프레임이라 정상이다(스크린샷 확인). 없애려면 CSP를 바꿔야 하므로 별도로 정한다.
- Cloudflare가 넣는 Web Analytics 비컨(`static.cloudflareinsights.com`)을 CSP가 막는다(이전부터). 쓰지 않으면 Cloudflare에서 끄고, 쓰려면 CSP에 더한다. → 2026-12-03 사용자 결정으로 켠다. 공개 페이지에만 허용(브랜치 `legal-analytics`, 아래 “Cloudflare Web Analytics” 절).
- Cloudflare 이메일 난독화 때문에 JS 없는 클라이언트에는 정책 페이지 연락처가 `[email protected]`로 보인다.
- `/__/auth/*` 응답에는 HSTS가 두 개 붙는다(Caddy, Firebase의 `includeSubDomains; preload`). 브라우저는 첫 것을 쓰고, `.app`은 HSTS 프리로드 TLD라 영향이 없다.
- 실제 로그인은 사용자 몫이다(계정 필요):
  - GIS 버튼과 One Tap으로 로그인한다.
  - 로그아웃 뒤 자동 선택이 되지 않는지 본다.
  - “다시 로그인”과 내보내기·삭제 재확인 팝업의 주소가 `larmu.app/__/auth/handler`인지 본다.
  - 동의 화면의 로고를 본다.
- Android 초대 App Links(`autoVerify`)는 이미 설치된 기기에서 다시 검증해야 한다(`adb shell pm verify-app-links --re-verify app.larmu`, 확인은 `pm get-app-links app.larmu`).

## 운영 기록 2026-12-01 (8) — release `20261201T131853Z` (웹·Caddyfile 재배포, 사용자 승인 2026-12-01)

대상은 master `045ac90`이다. (7)(`f351f57`) 뒤 server·shared/src 변경 0, deploy는 `Caddyfile`만(+11줄: `handle /scheme.js`, 있으면 1년 immutable, 없으면 404) 바뀌었다.
웹: 탭 파비콘 배경 제거와 `?v=dawnbell2`, 웹 다크 모드(`/scheme.js`, `schemeCore` 청크). **서버 이미지·server 재생성·`.env` 변경은 없다.**
빌드는 깨끗한 worktree(`git worktree add --detach`)에 `web/.env.local`(600)을 넣어서 했다(Firebase 웹 설정 5개가 빌드에 들어감, 값은 출력하지 않음).
release의 `server/`는 직전 release에서 `cp -a`로 넣었다(`20261130T143459Z`와 `diff -rq` 같음). VM 기록은 `~/letsalarm/records/20261201T131853Z-*`다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Mem 가용 10Gi, 디스크 37%. 컨테이너·소켓·네트워크·경로·TCP 22/111/3552/6052/6055·설정 해시. DB: Flyway `1~8`, 사용자 1, 감사 58, 알람 10, 기기 8, 참여 10. 평문 영수증 검사식을 "문자열 값을 가진 token 키"로 좁혔다(`hasPushToken` 불리언 제외) → 0 |
| 2 백업 | `alarm-20261201T131910-686.dump`(84,516 B, 600), checksum OK |
| 3 빌드·전송 | 웹 `build`·`test`(497)·`test:e2e`(338 전부, Caddy 포함, (7)의 간헐 실패 없음), `compose config` 통과. tarball sha256 `aa05cdb0…` VM에서 일치. VM에서 compose·Dockerfile·`backup/`·`server/` 같음, Caddyfile 차이 11줄(git diff와 같음) |
| 4 dry-run | 설정 해시는 caddy·backup만 바뀜. `--no-deps caddy backup` 재생성 대상은 caddy·backup뿐(postgres·server·cloudflared 없음) |
| 5 올리기 | `--no-deps --wait caddy backup`(`.env`+`firebase.env`) → 17초에 healthy. `current` → 새 release. caddy WARN 6줄은 (6)·(7)과 같은 설정 안내 |

6 스모크(Tailscale `:80`과 `https://larmu.app` 같은 결과, (7) 항목 전부 통과):
- `/schedules` 첫 청크 `app-3Q2ur-VC.js` = 로컬 빌드. `/` 랜딩은 `favicon.svg?v=dawnbell2`를 가리킨다.
- `/scheme.js?v=1`·`/scheme.js` 200 `text/javascript`, `public, max-age=31536000, immutable`. `/scheme-x.js`는 전처럼 catch-all(`app.html` 200 `no-cache`).
- `/favicon.svg?v=dawnbell2`에 `<rect>` 없음. `/`·`/en/`·`/schedules`·`/privacy`에 `<meta name="color-scheme" content="light dark">`와 `scheme.js?v=1`.
- `scheme.js`·`schemeCore-BPUgOvis.js`·favicon(ico·svg·32px)·apple-touch·OG·`index.html` 바이트가 빌드와 같다(larmu.app은 Cloudflare HIT·재검증).
- health·ready, 정책 페이지, 캐시, 없는 asset 404, `/api/v1/ring-plan` 401, `POST /sessions/web` larmu.app 401·evil 403.

7 사후 비교: esphome·arcane·sikr-postgres·sikr-server·postgres·server·cloudflared의 ID·StartedAt·RestartCount, TCP 소켓·네트워크·경로·TCP 응답 그대로.
바뀐 것은 caddy·backup 컨테이너, 그 shim 소켓, sikr-backup-1 재시작 수(배포 전부터 반복)뿐이다.
server·backup 로그 ERROR·WARN 0, cloudflared WRN 1(버전 안내), postgres ERROR는 (6)·(7) 때의 점검 쿼리 4건 그대로, 비밀 패턴 0.
감사 58→60은 스모크의 `ORIGIN_DENIED` 2건. 자원: server 182MiB, caddy 12MiB, backup 1MiB, postgres 103MiB, cloudflared 18MiB.

남은 것: `/scheme.js`는 버전 없는 요청도 1년 immutable이고 Cloudflare 엣지에 HIT로 남는다. 내용을 바꿀 때는 페이지의 `?v=`를 올려야 한다.
로그인한 상태의 다크 모드 화면과 선택 유지는 사용자 몫이다.

## 운영 기록 2026-12-01 (7) — release `20261201T114618Z` (웹만 재배포, 사용자 승인 2026-12-01)

대상은 master `0b98e43`의 웹이다. 직전 release `20261130T143459Z`(`834b40d`) 뒤 server·shared/src·compose·Caddyfile·backup 변경은 0이다(`git diff --stat`, VM에서 `cmp`·`diff -rq`).
새로 들어간 것은 웹뿐이다: 로그아웃하면 랜딩, 문구 정리, 웹 v3 밝은 단색, 모션, 새벽 자명종 로고·favicon(svg·ico·32px)·apple-touch·OG 이미지.
**서버 이미지 재빌드·server 재생성·`.env` 변경은 없다.** release의 `server/`는 직전 release에서 `cp -a`로 복사했다(같은 코드, `diff -rq` 같음).
VM 기록은 `~/letsalarm/records/20261201T114618Z-*`에 있다. 비밀값은 출력하지 않았다. 로그는 비밀 패턴 개수만 봤다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Compose 5.6.1. 컨테이너: esphome·arcane, `sikr` 4개(`sikr-backup-1`은 여전히 재시작 반복, 우리와 무관), 우리 5개. 소켓·네트워크·경로·TCP 22/111/3552/6052/6055, 설정 해시. Mem 가용 10Gi, 디스크 37%. DB: Flyway `1~8`, 사용자 1, 연령 NULL 0, 감사 50, 알람 9, 그룹 0, 기기 5, 참여 9. 비밀 토큰 평문 영수증 0(넓힌 검사식에 걸린 4행은 `hasPushToken` 불리언 키, 11-29 행). cloudflared WRN 1건은 (6)과 같은 버전 안내 |
| 2 백업 | `alarm-20261201T114648-9963.dump`(82,648 B, 600), checksum OK. DB를 바꾸지 않아 복원 리허설은 하지 않았다 |
| 3 빌드·전송 | worktree(`0b98e43`, 미커밋 0): 웹 `build`·`test`(481)·`test:e2e`(332 중 331, Caddy 6 포함, 아래 남은 것). 패키지는 codex가 만든 tarball(sha256 `fc1a612c…`)이다. worktree에 `web/.env.local`(Firebase 웹 설정)을 넣어 다시 빌드한 dist와 **바이트 단위로 같음**을 확인했다(설정 없이 빌드하면 청크 해시가 달라진다). 최종 dist로 Caddy e2e 6개 다시 통과. VM에서 sha256 일치 |
| 4 dry-run | 설정 해시: postgres·server·cloudflared 같음, caddy·backup만 바뀜(release 경로). `--no-deps caddy backup` dry-run 재생성 대상은 caddy·backup뿐 |
| 5 올리기 | `--no-deps --wait caddy backup`(`.env`+`firebase.env`) → 17초에 healthy. `current` → 새 release. caddy 시작 WARN 6줄은 (6)과 같은 설정 안내다 |
| 6 스모크 | 아래 |
| 7 사후 비교 | 아래 |

6 스모크(Tailscale `:80`과 `https://larmu.app` 같은 결과):
- health 200·ready. `/` 200 정적 랜딩(`Larmu - 그룹 알람`, 앱 스크립트 없음, `favicon.svg?v=dawnbell`), `no-cache`, CSP `frame-src` auth 도메인, `no-referrer`, `nosniff`, HSTS는 larmu.app에만.
- `/en/`·`/privacy`·`/terms/`·`/support/` 200. `/schedules` 200 `app.html`(`noindex`, 첫 청크 `app-CiP8yu-q.js` = 로컬 빌드).
- `/favicon.ico`(vnd.microsoft.icon)·`/favicon.svg?v=dawnbell`(svg+xml)·`/favicon-32.png`·`/apple-touch-icon.png`(png)·`/site/og-ko.jpg?v=dawnbell`·`/site/og-en.jpg`(jpeg) 200, 바이트가 빌드와 같음(larmu.app은 Cloudflare 재검증·MISS).
- asset 1년 immutable, 글꼴 30일. 없는 asset·`/site/` 파일 404, assetlinks 404. `/api/v1/ring-plan` 401.
- `POST /sessions/web`(가짜 토큰): Origin `https://larmu.app` → 401 `INVALID_ID_TOKEN`, `https://evil.example` → 403 `ORIGIN_DENIED`.

7 사후 비교:
- 그대로: esphome·arcane·sikr-postgres·sikr-server·postgres·server·cloudflared의 ID·StartedAt·RestartCount, TCP 소켓·Docker 네트워크·경로·TCP 응답. 바뀐 것은 caddy·backup 컨테이너와 그 containerd shim 소켓, sikr-backup-1 재시작 수(13638→13649, 배포 전부터)뿐.
- 로그: server·backup ERROR·WARN 0, cloudflared WRN 1(버전 안내), 비밀 패턴 0(5개). postgres ERROR 3건은 11-30 수동 점검 쿼리 오타이고, 이번 점검 쿼리의 열 이름 오류 1건이 더 남았다(운영 영향 없음).
- DB: 감사 50→52는 스모크의 `ORIGIN_DENIED` 2건. 나머지 수 같음.
- 자원: server 179MiB/2GiB, caddy 12MiB/150MiB, backup 3MiB/400MiB, postgres 104MiB/3GiB, cloudflared 18MiB/100MiB.

남은 것:
- e2e `v3.spec.ts:30`(피크 이름·시간대 x좌표)이 간헐 실패한다(5회 중 2회, 1px). 피크의 `peekIn` 슬라이드 중에 두 요소를 따로 재는 테스트 경합이다. 배포물과 무관하지만 테스트 수정이 필요하다.
- larmu.app의 정적 파일에는 Cloudflare가 `max-age=14400`을 붙인다(Caddy는 `no-cache`). 버전 없는 `/favicon.ico`·`/apple-touch-icon.png`는 이미 받은 브라우저에서 최대 4시간 옛 아이콘이 보일 수 있다.
- 로그인한 상태의 웹 v3 화면, 로그아웃 → 랜딩은 사용자 몫이다(세션 필요).

## 운영 기록 2026-11-30 (6) — release `20261130T143459Z` (서버·웹·Caddyfile 재배포, 사용자 승인 2026-11-30)

대상은 master `834b40d`이고, 깨끗한 worktree(`git worktree add --detach`)에서 빌드했다. 운영 직전 release는 `20261102T131002Z`(`b030e1c`, 39커밋 차이)다. 새로 들어간 것:
- **서버**:
  - s1d9 Flyway **V7**: `participations.opted_in_at` 추가.
  - age-gate Flyway **V8**: `users` 연령 열 NOT NULL 해제.
  - 둘 다 추가·완화만이다. 새 env 변수와 Firebase SDK 버전 변경은 없다.
  - s1d7 낮음·s1d8 초대 미리보기는 이미 (5)에 들어 있었다.
- **웹**: v2 전체. 정적 랜딩(`/`·`/en/`)과 정책 페이지(`/privacy`·`/terms`·`/support`)가 생겼고, 앱은 `app.html`이다.
- **Caddyfile**:
  - `handle /site/*` 추가(없으면 404).
  - `try_files {path} /index.html` → `try_files {path} {path}/index.html /app.html`.
  - compose·`server-runtime.Dockerfile`·`backup/`은 직전 release와 같다(`cmp`·`diff -rq`).
- Android는 배포 대상이 아니다. S24+ 앱은 오케스트레이터가 먼저 `0decddb` APK로 바꿨다(연령 필드 선택 `ProfileDto`, 14.15 배포 순서).
VM 기록은 `~/letsalarm/records/20261130T143459Z-*`에 있다. 비밀값은 출력하지 않았다. `.env`는 키 이름과 지정한 줄만, 로그는 비밀 패턴 개수만 봤다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Compose 5.6.1. 컨테이너: esphome·arcane, 새 프로젝트 `sikr` 3개(`sikr-backup-1`은 배포 전부터 재시작 반복, 우리와 무관·건드리지 않음), 우리 5개. 소켓·네트워크·경로·TCP 22/111/3552/6052/6055, 설정 해시. Mem 가용 10Gi, 디스크 37%. 운영 DB: Flyway `1~6`, 사용자 1, 연령 NULL 0, 감사 39, 알람 9, 그룹 0, 기기 4, 참여 9, 평문 영수증 0. `.env`: `WEB_ORIGINS=https://larmu.app`, `WEB_COOKIE_SECURE=true`, `COMPOSE_PROFILES=tunnel`, `LARMU_FIREBASE_AUTH_DOMAIN` 있음. 바깥: `https://larmu.app/`·`/api/health`가 Access 302가 아니라 **200**(우리 Caddy 응답)이어서 멈추고 보고했다 → **사용자가 2026-11-30 Access를 해제했다(의도)**고 확인해 공개 상태 기준으로 이어 갔다. cloudflared healthy, 24시간 WRN 1건은 “2026.10.3이 오래됨(2026.11.2 권장)”이다(이번 범위 밖, 기록만) |
| 2 백업·복원 | `alarm-20261130T144039-319522.dump`(79,743 B, 600), checksum OK. 임시 DB 복원 → Flyway·사용자·감사·알람·그룹·기기·참여 수가 운영과 같음 → 임시 DB 삭제(남은 것 0). `reapply-revocations`·`start-sync-generation`은 실행하지 않았다 |
| 3 빌드·전송 | worktree(`834b40d`, 미커밋 0): `:shared:jvmTest`(39)·`:server:test`(216)·`:server:installDist` · `test:contract`(59) · `:shared:storage:jvmTest`(160) · 웹 `build`·`test`(477)·`test:e2e`(326, Caddy 6 포함) · `compose config` 통과. tarball sha256 `d7909674…` 일치. 새 jar 마이그레이션은 V1~V6에 V7·V8만 더해짐(Flyway 11.8.2 같음). 새 이미지 arm64 `sha256:039eb099…` |
| 4 dry-run | `.env.bak-20261130T143459Z`(600) 뒤 **`SERVER_IMAGE` 한 줄만** 바뀜(키 목록 같음, 바뀐 줄 비교). 설정 해시: postgres·cloudflared 같음, server·caddy·backup 바뀜. 서비스 지정 dry-run은 각각 server / caddy·backup만 재생성, **postgres·cloudflared 없음** |
| 5 서버 | `--no-deps server` → 14초에 healthy. `Migrating schema "public" to version "7 - participation opted in at"`·`"8 - no age check"`, `Successfully applied 2 migrations … now at version v8`(0.093초). Flyway `1~8` 모두 성공, `participations.opted_in_at` 있음(모두 NULL), `users` 연령 두 열 NULL 허용. `auth=FIREBASE, push=FCM`, Firebase 초기화, `/api/health` 200·`/ready` ready. 82초 뒤 로그 ERROR·WARN 0, RestartCount 0 |
| 6 나머지 | `--no-deps caddy backup` → 16초에 healthy. `current` → 새 release. caddy 시작 WARN 6줄은 설정 안내다(의도한 `X-Forwarded-For` 덮어쓰기, Caddyfile 서식, TLS가 없어 HTTP/2·3 생략). 동작 오류는 없다. cloudflared는 건드리지 않았다 |
| 7 스모크 | 아래 표 |
| 8 사후 비교 | 아래 목록 |

7 스모크(Tailscale `:80`과 바깥 `https://larmu.app` 모두 같은 결과):

| 확인 | 결과 |
|---|---|
| health·ready | 200·ready |
| `/` | 200 정적 랜딩(`<title>Larmu · 함께 일어나는 그룹 알람</title>`, 앱 스크립트 없음). `no-cache`, CSP `frame-src https://letsalarm-dev.firebaseapp.com`, `no-referrer`, `nosniff`. HSTS는 larmu.app 쪽(`:8081`)에만 있다 |
| `/schedules` | 200 `app.html`(`noindex`, 첫 청크 `app-DEYEjQme.js` = 로컬 빌드와 같음) |
| 공개 페이지 | `/en/`·`/privacy`·`/support/` 200 |
| 캐시 | asset 1년 immutable, 글꼴 30일 |
| 없는 파일 | asset 404, `/site/없는파일` 404(있는 `/site/` 파일은 200) |
| assetlinks | 404(larmu.app은 + HSTS `max-age=31536000`) |
| 인증 경계 | `/api/v1/ring-plan` 401 |
| `POST /sessions/web`(가짜 토큰) | Origin `https://larmu.app` → 401 `INVALID_ID_TOKEN`(통과). `http://100.89.229.73`·`https://evil.example` → 403 `ORIGIN_DENIED` |
| 쿠키 설정 | server env `WEB_ORIGINS=https://larmu.app`·`WEB_COOKIE_SECURE=true` 유지 |

8 사후 비교:
- 그대로인 것: esphome·arcane·sikr-postgres·sikr-server·postgres·cloudflared의 ID·StartedAt·RestartCount, TCP 리스닝 소켓·Docker 네트워크·경로·TCP 응답.
- 바뀐 것:
  - sikr-backup-1은 배포 전부터 재시작을 반복 중이었다(12371→12385). 우리와 무관하다.
  - 유닉스 소켓은 재생성한 컨테이너의 containerd shim 소켓만 바뀌었다.
- cloudflared: healthy, 배포 뒤 ERR·WRN 0.
- DB: Flyway `1~8`, 사용자 1, 연령 NULL 0, 알람 9, 기기 4, 참여 9, 평문 영수증 0. 감사 39→43은 스모크의 `ORIGIN_DENIED` 4건이다.
- 로그 비밀 패턴 0(우리 4개 컨테이너).
- 자원: server 136MiB/2GiB, caddy 11MiB/150MiB, backup 1MiB/400MiB, postgres 105MiB/3GiB, cloudflared 17MiB/100MiB.

확인하지 못한 것(사용자 몫):
- 로그인한 상태의 웹 v2 화면. 일정 피크 저장·이탈 확인, 도움말·ⓘ, 그룹·기기·계정.
- S24+(`0decddb`)와 새 서버의 동기화·울림.
- SSE(Cloudflare 경유), 실제 `__Host-la_session` 발급.
- V7 `opted_in_at`은 다음 참여 켜기 때, V8 연령 NULL 행은 다음 새 계정 가입 때 처음 생긴다(운영에서 아직 없음).
- 공개 상태(Access 해제)에서의 남용 대비는 서버의 기존 한도·Origin 검사 그대로다. 별도 보호(Cloudflare WAF·속도 제한 등)는 사용자 결정 몫이다.

## 운영 기록 2026-11-02 (5) — release `20261102T131002Z` (서버·웹 재배포, 사용자 승인 2026-11-02)

대상은 master `b030e1c`의 서버·웹이고, 깨끗한 worktree(`git worktree add --detach`)에서 빌드했다. 새로 들어간 것:
- **웹**: 분 선택 1분 단위(00~59), 초대 화면의 알람 개수·구슬 색.
- **서버**: s1d7 리뷰 낮음(`start-sync-generation` 인자 검사), s1d8 `InvitePreview.alarmCount`·`orb`와 성공 조회 제한(계정·초대마다 시간당 30회), ApiStatus 상수·shared 프로토콜 변경.
- 같은 범위의 Android 변경은 배포 대상이 아니다. compose·Caddyfile·Dockerfile은 직전 release와 같고(`cmp`), deploy 파일 차이는 `backup/pitr-rehearsal.sh`뿐이다. Flyway는 V1~V6 그대로다.
VM 기록은 `~/letsalarm/records/20261102T131002Z-*`에 있다. 비밀값은 출력하지 않았다. `.env`는 지정한 줄과 차이만, 로그는 비밀 패턴 개수만 봤다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | Compose 5.6.1, 컨테이너 7개(esphome·arcane·우리 5개), 소켓·네트워크·경로·TCP 22/111/3552/6052/6055, 설정 해시. Mem 가용 10Gi, 디스크 31%. 운영 DB: Flyway `1~6`, 사용자 1행, 감사 26행, 평문 토큰 영수증 0. `.env`: `WEB_ORIGINS=https://larmu.app`, `WEB_COOKIE_SECURE=true`, `COMPOSE_PROFILES=tunnel` |
| 2 백업·복원 | `alarm-20261102T131020-57713.dump`(76,719 B), checksum OK. 임시 DB 복원 → Flyway·사용자·감사·알람(2)·그룹(0)·기기(6) 수가 운영과 같음 → 임시 DB 삭제(남은 것 0). `reapply-revocations`·`start-sync-generation`은 실행하지 않았다 |
| 3 빌드·전송 | worktree(`b030e1c`, 미커밋 0): `:shared:jvmTest :server:test`(shared 36·server 199) · `test:contract`(57) · `:shared:storage:jvmTest` · 웹 `build`·`test`(366)·`test:e2e`(43, Caddy 포함) · `compose config` 통과. tarball sha256 `68f8c699…` 일치. 새 이미지 arm64 |
| 4 dry-run | `.env.bak-20261102T131002Z` 뒤 **`SERVER_IMAGE` 한 줄만** 바뀜(다른 줄은 비교로 확인). 설정 해시: postgres·cloudflared 같음, server(이미지)·caddy·backup(release 경로) 바뀜. 서비스 지정 dry-run은 각각 server / caddy·backup만 재생성, **postgres·cloudflared 없음** |
| 5 서버 | `--no-deps server` → 14초에 healthy. `Schema "public" is up to date`, Flyway `1~6`, `auth=FIREBASE, push=FCM`, Firebase 초기화, `/api/health` 200·`/ready` ready. 77초 뒤 로그 ERROR·WARN 0, RestartCount 0 |
| 6 나머지 | `--no-deps caddy backup` → 17초에 healthy. backup은 스크립트가 release 안에 있어 함께 재생성했다. `current` → 새 release. cloudflared는 건드리지 않았다 |
| 7 스모크 | Tailscale `:80`: health·ready·웹 200(`no-cache`, `no-referrer`, `nosniff`, CSP `frame-src` auth 도메인), 첫 청크 `index-ByKAIIU2.js`(로컬 빌드와 같음) 1년, 글꼴 30일, 없는 asset 404, `/ring-plan` 401. `POST /sessions/web`: Origin `https://larmu.app` → 401 `INVALID_ID_TOKEN`(통과), `http://100.89.229.73`·외부 → 403 `ORIGIN_DENIED`. 바깥(이 LXC): `https://larmu.app/`·`/api/health` → Access 302, `/.well-known/assetlinks.json` → 404 + `Strict-Transport-Security: max-age=31536000`(터널로 새 caddy `:8081`까지 닿음). server env `WEB_ORIGINS`·`WEB_COOKIE_SECURE=true` 유지 |
| 8 사후 비교 | esphome·arcane·postgres·cloudflared는 ID·StartedAt·RestartCount **같음**. 소켓·Docker 네트워크·경로·TCP 응답 **같음**. cloudflared healthy, 최근 로그 ERR/WRN 0. 사용자·Flyway·평문 영수증 0 그대로, 감사 26→28은 스모크의 `ORIGIN_DENIED` 2건이다. 로그 비밀 패턴 0(4개 컨테이너). 자원: server 124MiB/2GiB, caddy 13MiB/150MiB, backup 1MiB/400MiB, postgres 104MiB/3GiB |

확인하지 못한 것(사용자 몫): 초대 미리보기의 개수·구슬과 성공 조회 제한은 세션이 필요해 운영에서 실제로 호출하지 않았다(로컬 테스트만). Access 통과 뒤 웹 로그인·분 선택·SSE·쿠키 속성 확인은 (4)의 남은 확인과 같다. 쿠키는 설정값 유지만 확인했고 실제 `__Host-la_session` 발급은 보지 않았다.

## 운영 기록 2026-10-29 (4) — HTTPS 켜기 (deploy-plan 3.8 ①·②, 사용자 승인 2026-10-29)

release `20261028T112947Z`(master `74560ea`) 그대로이고 코드는 다시 빌드하지 않았다. 바꾼 것은 `.env` 네 줄과 cloudflared 컨테이너 하나, server 재기동이다.
사전 상태는 오케스트레이터와 사용자가 확인했다:
- 토큰 파일 `~/letsalarm/cloudflared.token`: 600, ubuntu 소유, 한 줄.
- Cloudflare: `larmu.app` 프록시 DNS, Access가 `/`·`/api/health`를 막고 `/.well-known/assetlinks.json`은 Bypass, 터널 경로 `larmu.app → http://caddy:8081`.
- Firebase 승인 도메인에 `larmu.app`이 있다.
VM 기록은 `~/letsalarm/records/i4-20261029T073435Z-*`에 있다. 토큰·비밀값은 출력하지 않았다. 토큰 파일은 권한·주인·줄 수만, `.env`는 바꾼 줄만 확인했다.

| 단계 | 결과 |
|---|---|
| 사전 | 기존 서비스·포트·소켓·Docker 네트워크·경로 스냅숏. Compose 5.6.1. `token-ok`(600, 비어 있지 않음, 1줄), `owner-ok`(주인 UID = `BACKUP_UID`). `COMPOSE_PROFILES`·`CLOUDFLARED_TOKEN_FILE`·`WEB_COOKIE_SECURE` 없음, cloudflared 컨테이너 없음 |
| ① 터널 | `.env.bak-i4-20261029T073435Z` 뒤 `COMPOSE_PROFILES=tunnel`·`CLOUDFLARED_TOKEN_FILE=/home/ubuntu/letsalarm/cloudflared.token` 추가. `config --quiet` 통과, postgres·server·caddy·backup 설정 해시 그대로. dry-run(`--no-deps cloudflared`)은 cloudflared 생성뿐(postgres·server·caddy·backup 없음) → 기동 11초에 healthy. postgres·server·caddy 그대로. cloudflared: 이미지 `2026.10.3@sha256:faa8e0a1…`, user 1001:1001, 100MiB/0.05 CPU, 포트 없음, 네트워크 `letsalarm_tunnel`만, env에는 `TUNNEL_TOKEN_FILE` 경로만(토큰 값 없음). 로그: `Registered tunnel connection` 4개, 원격 설정의 ingress `larmu.app → http://caddy:8081`(그 밖 `http_status:404`). 시작 1초 전의 WRN(“No ingress rules … in provided config”)은 원격 설정을 받기 전 메시지이고 그 뒤로 ERR/WRN 없음. 바깥(이 LXC): `https://larmu.app/`·`/api/health` → 302 `salmakis.cloudflareaccess.com`(엣지 응답이라 HSTS 없음), `/.well-known/assetlinks.json` → 404 + `Strict-Transport-Security: max-age=31536000`(오리진 `:8081` 응답). Tailscale `:80` health 200. `letsalarm_tunnel` 172.20.0.0/16에 caddy·cloudflared |
| ② 쿠키·Origin | `.env.bak-i4c-20261029T073559Z` 뒤 두 줄만 교체: `WEB_ORIGINS=https://larmu.app`(임시 `http://localhost:18080`과 Tailscale HTTP 출처 제거), `WEB_COOKIE_SECURE=true`. 다른 줄은 그대로임을 비교로 확인. dry-run(`--no-deps server`)은 server뿐 → 13초에 healthy, server env 반영 확인, 마이그레이션 없음, `auth=FIREBASE, push=FCM`, `/ready` ready, 76초 뒤 로그 ERROR·WARN 0. postgres·cloudflared 그대로. Tailscale `:80`: health·ready·웹 200. `POST /sessions/web`의 Origin `http://100.89.229.73`·`http://localhost:18080`·외부 → 403 `ORIGIN_DENIED`, Origin `https://larmu.app` → 401 `INVALID_ID_TOKEN`(허용 목록 통과). 바깥 경로는 ①과 같음 |
| 사후 비교 | 기존 서비스·TCP 응답·리스닝 소켓·Docker 네트워크·경로 **같음**(호스트에 8081·20241 소켓 없음). 바뀐 것: cloudflared 추가(17MiB/100MiB, CPU 0.2% 안팎), server 재기동. 로그 비밀 패턴 0(cloudflared 포함) |

남은 확인(사용자 몫):
- `https://larmu.app`에서 Access를 통과한 뒤 Google 로그인. 쿠키 `__Host-la_session`(Secure·HttpOnly·SameSite=Strict), 기기 화면의 웹 행 이름, 알람 만들기·고치기.
- SSE `/api/v1/events` heartbeat(Cloudflare 경유).
- Access 세션 만료 뒤 동작(deploy-plan 3.8 ②의 알려진 제약).
- 보조 울림 T 표(이제 secure context), Safari·Firefox.
- 5.4의 SSH 포워드 경로(`localhost:18080`)는 끝났다.

## 운영 기록 2026-10-28 (3) — release `20261028T112947Z` (서버 재배포, 사용자 승인 2026-10-28)

대상은 master `74560ea`(s1d7 병합)의 서버·웹이고, 메인 트리의 다른 에이전트 미커밋 작업과 분리하려고 깨끗한 worktree에서 빌드했다. 새로 들어간 것:
- **s1d6**: 복원 뒤 sync 세대 cursor, 410 `SERVER_RESTORED`.
- **s1d7**: `reapply-revocations` 멱등, `start-sync-generation --after-restore` 별도 명령. 둘 다 이번에는 **실행하지 않았다**(복원이 아님).
- 그 사이 master의 서버 변경과 **i4 deploy 파일**: compose의 `cloudflared`(프로필 `tunnel`)·`tunnel` 네트워크, Caddy `:8081`, backup 400MiB/0.05 CPU.
- 웹 소스는 바뀌지 않았다. Flyway 마이그레이션은 V1~V6 그대로다.
VM 기록은 `~/letsalarm/records/20261028T112947Z-*`에 있다. 비밀값은 출력하지 않았고 키 이름·개수·해시로만 확인했다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | 기존 서비스 esphome·arcane(10-27 08:03 VM 재시작 뒤라 esphome ID·StartedAt이 지난 기록과 다름), 우리 컨테이너 4개, 포트, 자원, Docker 네트워크(172.17·18·19/16)·IPv4 경로(10.0.0.0/24, 169.254/16). 운영 DB: Flyway `1~6`, 사용자 0행, 감사 3행. `.env`: compose 필수 변수 7개 모두 있음. `.env.example`에만 있는 키(로컬 compose 전용·기본값 있음·터널 전환용)는 운영에 필요 없음. `COMPOSE_PROFILES`·`CLOUDFLARED_TOKEN_FILE`·`WEB_COOKIE_SECURE` 없음, 토큰 파일 없음 |
| 2 백업·복원 | `alarm-20261028T113018-13197.dump`(71,589 B), checksum OK. 임시 DB 복원 → 운영과 같음 → 삭제 |
| 3 빌드·전송 | worktree(`74560ea`): `:shared:jvmTest :server:test`(191) · `test:contract`(57) · `:shared:storage:jvmTest` · 웹 `build`·`test`(361)·`test:e2e`(39, Caddy `:80`·`:8081` 포함 — 로컬 `/tmp`의 Caddy가 지워져 있어 워크플로 고정 sha512로 확인해 다시 받음) 통과. tarball sha256 `5b21fe4f…` 일치. 마이그레이션 V1~V6 그대로, Flyway 11.8.2. deploy 파일은 Caddyfile·compose·pitr-rehearsal.sh 변경 |
| 3.4 dry-run에서 멈춤 | 서비스를 지정하지 않은 `up` dry-run이 **postgres Recreate**를 보였다(설정 해시 `a29c1f55…`는 컨테이너 라벨과 같음). 배포 전 상태의 옛 compose로도 같아서, 원인은 VM Compose v5.3.1 → **v5.6.1** 변경으로 판단했다(“알려진 제약”). `.env`를 배포 전 상태로 되돌리고 보고했다. 승인(A안) 뒤 서비스를 지정한 `up`으로 이어서 했다 |
| 4 서버만 | dry-run(`--no-deps server`)에서 server만 재생성 → 14초에 healthy. 마이그레이션 없음(`Schema "public" is up to date`), Flyway `1~6`. `auth=FIREBASE, push=FCM`, Firebase 초기화, `/api/health` 200·`/ready` ready. postgres는 같은 ID·같은 시작 시각. 75초 뒤 로그 ERROR·WARN 0, 행 수 변화 없음 |
| 5 나머지 | dry-run(`--no-deps caddy backup`): caddy·backup만 재생성, 네트워크 `letsalarm_tunnel` 생성, postgres·server·cloudflared 없음 → 17초에 healthy. `letsalarm_tunnel` = **172.20.0.0/16**(겹침 없음), internal=false, 붙은 컨테이너는 caddy만. backup 400MiB/0.05 CPU. `current` → 새 release. 스모크: 웹 200(CSP `frame-src` auth 도메인, `no-cache`, `no-referrer`, `nosniff`, `:80`에 HSTS 없음), asset 1년·글꼴 30일, 없는 asset·font·well-known 404, SPA 200, `/ring-plan` 401, 가짜 토큰 `POST /sessions/web`·`POST /devices` 401 `INVALID_ID_TOKEN`, 다른 Origin 403. **`:8081`**: 호스트 리스닝 소켓 0, caddy 포트 바인딩은 `100.89.229.73:80`뿐, tailnet에서 연결 안 됨. 컨테이너 안에서는 200이고 `Strict-Transport-Security: max-age=31536000`. 로그 비밀 패턴 0 |
| 6 사후 비교 | 기존 서비스·TCP 응답·리스닝 소켓 **같음**. 바뀐 것은 우리 네트워크 `letsalarm_tunnel`과 그 경로(172.20.0.0/16)뿐. postgres StartedAt 그대로, server·caddy·backup 새로 시작, backup 한도만 400MiB/0.05로 바뀜 |

남은 수동 확인은 (1)과 같다(deploy-plan 6절). 터널(3.8)은 사용자 작업과 별도 승인 뒤에 한다.

## 운영 기록 2026-10-25 (2) — release `20261025T045345Z` (서버 재배포, 사용자 승인 2026-10-25)

대상은 master `98dacef7760a4498486d68b98a178dde2fc49d34`의 서버·웹이고, 새로 들어간 것은 s1d4(`POST /devices` `alarmEnabled` 선택), s1d5(FCM FID 전송, 의도적으로 끝낸 세션의 `SESSION_REVOKED` 사유, 주소 정리), Flyway V6(`sessions.revoked_reason` CHECK 확장만)이다.
같은 커밋의 Android 변경은 배포 대상이 아니다. deploy 파일(compose·Caddyfile·Dockerfile·backup)은 실행 중이던 release와 해시가 같았고, HTTPS 관련 변경은 없었다. 절차는 deploy-plan 1~3절과 같고, VM 기록은 `~/letsalarm/records/20261025T045345Z-*`에 있다. 비밀값은 출력하지 않았다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | 기존 서비스 esphome·arcane, 우리 컨테이너 4개, 포트 22/111/3552/6052/6055·100.89.229.73:80, 리스닝 소켓, 자원. 운영 DB: Flyway `1,2,3,4,5`, 사용자 0행, 감사 2행, 평문 토큰 영수증 0. `.env` 필수 키(`SERVER_IMAGE`·`LARMU_FIREBASE_AUTH_DOMAIN`·`WEB_ORIGINS`) 있음 |
| 2 백업·복원 | `alarm-20261025T045358-683.dump`(71,399 B), checksum OK. 임시 DB 복원 → Flyway·영수증·행 수가 운영과 같음 → 임시 DB 삭제 |
| 3 빌드·전송 | 깨끗한 worktree(`98dacef`): `:shared:jvmTest :server:test`(185) · `test:contract`(57) · `:shared:storage:jvmTest` · 웹 `build`·`test`(361)·`test:e2e`(37, Caddy 포함) 통과. tarball sha256 `668e026d…` 일치. 새 jar에 V6만 추가, 두 release 모두 Flyway 11.8.2. `.env.bak-20261025T045345Z` 뒤 런타임 이미지(arm64) 빌드·`SERVER_IMAGE` 교체, `config --quiet` 통과. `--dry-run`: postgres Running(해시 동일), server·caddy·backup만 재생성 |
| 4 서버만 | 13초에 healthy. Flyway V6 10ms → `1,2,3,4,5,6`, 새 CHECK(사유 5종) 확인. `auth=FIREBASE, push=FCM`, Firebase 초기화, `/api/health` 200·`/ready` ready. 77초 뒤 로그 ERROR·WARN 0, 행 수 변화 없음 |
| 5 나머지 | caddy·backup 18초, 모두 healthy, `current` → 새 release. 스모크: 웹 200(CSP `frame-src` auth 도메인, `no-cache`, `no-referrer`, `nosniff`), asset 1년 immutable, 글꼴 30일, 없는 asset·font 404, SPA 200, `/ring-plan` 401, 가짜 토큰 `POST /sessions/web` 401 `INVALID_ID_TOKEN`, `alarmEnabled` 없는 `POST /devices`도 본문 거부(400) 없이 401 `INVALID_ID_TOKEN`(s1d4), 다른 Origin 403. 로그 비밀 패턴 0 |
| 6 사후 비교 | 기존 서비스·TCP 응답·리스닝 소켓 **같음**, postgres StartedAt 그대로(재생성 없음), 컨테이너 한도·포트 그대로, 자원 이상 없음 |

남은 수동 확인은 위 기록과 같다(deploy-plan 6절). 추가로 실기기에서 확인할 것: FCM이 FID로 실제 전달되는지(I2), 로그아웃·원격 로그아웃·기기 삭제·계정 삭제 뒤 401 `SESSION_REVOKED` 사유 표시.

## 운영 기록 2026-10-25 (1) — release `20261025T032454Z` (deploy-plan 1~3절, 사용자 승인 2026-10-25)

대상은 master `8b55630`(서버·웹)이다. s1d4(`POST /devices` `alarmEnabled` 선택화)는 넣지 않았다. 계획서 커밋 `def36a1` 이후 서버·웹·deploy 변경은 없고, 문구 계약에 앱 키만 더해졌다.
VM 기록은 `~/letsalarm/records/20261025T032454Z-*`(before/after 스냅숏, DB 상태, runtime build log, 직전 dump 이름)에 있다. 비밀값은 출력하지 않았고, 확인은 키 이름·개수·해시로만 했다.

| 단계 | 결과 |
|---|---|
| 1 사전 기록 | 기존 서비스 esphome·arcane(ID·StartedAt·RestartCount·health), 우리 컨테이너 4개, compose 해시, 포트 22/111/3552/6052/6055·100.89.229.73:80, 리스닝 소켓, 자원(MemAvailable 약 10.7GB, 디스크 29%). 운영 DB: Flyway `1,2`, 사용자·기기·그룹·알람 0행, 감사 1행(사실상 빈 DB), 평문 토큰 영수증 0 |
| 2 백업·복원 | `backup-once.sh` → `alarm-20261025T032607-72623.dump`(67,233 B), checksum OK. 임시 DB 복원 → Flyway·행 수가 운영과 같음 → 임시 DB 삭제 |
| 3 빌드·전송 | 깨끗한 worktree(`8b55630`)에서 `:shared:jvmTest :server:test`(175) · `test:contract`(57) · `:shared:storage:jvmTest` · `pnpm -C web build`·`test`(361)·`test:e2e`(37, Caddy 포함) 통과. tarball sha256 `7b274539…` 전송 후 일치. 두 release 모두 Flyway 11.8.2, 새 jar에 V3·V4·V5만 추가. `.env`: `LARMU_FIREBASE_AUTH_DOMAIN`(로컬 `VITE_FIREBASE_AUTH_DOMAIN`과 해시 일치)·`WEB_ORIGINS=http://100.89.229.73,http://oracle-test3,http://localhost:18080`(deploy-plan 2.3·5.4)을 넣은 뒤 `.env.bak-20261025T032454Z`, 원래 `.env`는 `.env.pre-env-20261025T032454Z`. VM에서 런타임 이미지 빌드(arm64). `config --quiet` 통과, `--dry-run`은 server·caddy·backup만 재생성(postgres 그대로) |
| 4 서버만 | `up --no-deps server` 13초에 healthy. Flyway V3·V4·V5 31ms → `1,2,3,4,5`. `auth=FIREBASE, push=FCM`, Firebase 초기화. `/api/health` 200, `/ready` ready. 기동 76초 뒤 평문 토큰 영수증 0(봉인할 행이 없었음), 로그 ERROR·WARN 0, 행 수 변화 없음 |
| 5 나머지 | caddy·backup 재생성 18초, 모두 healthy, `current` → 새 release. 스모크: 웹 200(CSP에 `frame-src https://<auth 도메인>`, `no-cache`, `no-referrer`, `nosniff`), `/assets/*` 1년 immutable, `/fonts/pretendard/*` 30일, 없는 asset·font·옛 전체 글꼴 404, SPA 경로 200, `/api/v1/ring-plan` 401, 가짜 토큰 `POST /sessions/web` 401 `INVALID_ID_TOKEN`, 다른 Origin 403. 로그에 비밀 패턴 0 |
| 6 사후 비교 | 기존 서비스·TCP 응답·리스닝 소켓이 사전 기록과 **같음**. postgres StartedAt 그대로(재생성 안 됨), 우리 컨테이너 메모리·CPU 한도와 포트 그대로. 자원 이상 없음 |

남은 수동 확인(deploy-plan 6절): 웹 Google 로그인(5.4 SSH 포워드 `http://localhost:18080` 또는 HTTPS 뒤), 웹 쓰기·세션 교체 안내, 보조 울림 T1·T11·T12·T12b·T17(secure context 필요), Safari·Firefox, 휴대폰·태블릿 브라우저, Android 실기기(I1 이후), 다음 날 03:15 KST 일일 백업.

`ubuntu@100.89.229.73`(oracle-test3)는 기존 서비스와 공용 VM이다. 우리 앱 `~/letsalarm`과
Compose 프로젝트 **letsalarm**만 배포/변경한다. 기존 컨테이너·포트·방화벽·호스트 패키지 변경과 전역 prune은 금지,
sudo·파괴적 작업은 사용자 승인 후에만 한다. 로컬 커밋만 하고 원격 추가·push는 하지 않는다(2026-10-22).
Docker 접근은 2026-10-15 승인된 `sudo -n usermod -aG docker ubuntu`로 설정됐으며 이후 배포에는 sudo를 쓰지 않는다.

## 배치와 접근

- `~/letsalarm/.env`: VM에서만 난수 DB 비밀번호 생성, 600. 로컬로 복사/출력하지 않는다.
- `~/letsalarm/releases/<UTC-ID>/`: deploy, 사전 빌드 server 배포본, web/dist.
- `~/letsalarm/current`: 현재 release 심볼릭 링크. Compose는 실제 release 경로를 사용한다.
- `~/letsalarm/backups`: 700, dump/checksum 각각 600. `records/`는 사전/배포/검증 기록.
- `~/letsalarm/linux-repo`: Linux 저장소 정적 폴더(아래 “Linux 저장소”). release 밖에 두고 release와 무관하게 갱신한다. `.env`의 `LARMU_LINUX_REPO_DIR`(선택: 없으면 release의 빈 `deploy/linux-repo/empty`, 404).
- Caddy **100.89.229.73:80만 publish**. 80 충돌 시 비어 있는 8088/8089를 선택해 `.env`의 CADDY_PORT만 변경한다.
- `compose.oracle.yaml`은 Tailscale IP를 고정하고 server/DB/backup 호스트 포트를 만들지 않는다.
- 제품 API `/api/v1/...`, health `/api/health`, 웹 base `/api/v1`. Caddy `handle /api/*`로 prefix 보존.
- Tailscale 안은 HTTP(`:80`)다. 공개 HTTPS는 **Cloudflare Tunnel**(I4, [deploy-plan](../docs/deploy-plan.md) 3.8)만 쓴다: `cloudflared` 컨테이너가 바깥으로만 연결하고
  `larmu.app` → `http://caddy:8081`(호스트에 공개하지 않는 내부 리스너)로 보낸다. 호스트 포트·인증서는 바꾸지 않고, Caddy는 ACME·TLS를 하지 않는다. Docker가 관리하는 브리지 `letsalarm_tunnel`이 하나 늘어난다(Docker가 서브넷·iptables 규칙을 더함, 배포 뒤 서브넷 겹침 확인 — deploy-plan 3.8 ①).
  프로필 `tunnel`(`.env`의 `COMPOSE_PROFILES=tunnel`)이 켜져야 뜨고, 토큰은 `~/letsalarm/cloudflared.token`(600, 토큰 문자열만)에만 두고 읽기 전용 마운트 + `TUNNEL_TOKEN_FILE`로 읽는다(Env·`docker inspect`에 없음). release·`.env`·저장소에는 두지 않는다.
  클라이언트 주소: `:80`은 피어 주소, `:8081`은 Cloudflare `CF-Connecting-IP`(사설 피어에서 온 올바른 IP만). Caddy가 `X-Forwarded-For` 한 줄로 덮어써 넘기고, 서버는 마지막 항목만 믿는다.
- 웹 응답 헤더(W13, `Caddyfile` `web_headers`): CSP(`script-src 'self' https://apis.google.com`, `style-src 'self'`, `worker-src 'self'`,
  `connect-src 'self'` + Google Identity Toolkit·Secure Token, `frame-src https://<Firebase auth domain>`, `frame-ancestors 'none'` 등),
  `Referrer-Policy: no-referrer`, `X-Content-Type-Options: nosniff`. 캐시는 `/assets/*` 1년 immutable, `/fonts/*` 30일, 그 밖(앱 페이지)
  `no-cache`. `/assets/*`·`/fonts/*`에 없는 파일은 앱 페이지가 아니라 404. **배포 전 `.env`에 `LARMU_FIREBASE_AUTH_DOMAIN`**(웹 빌드의
  `VITE_FIREBASE_AUTH_DOMAIN`과 같은 값)을 넣어야 웹 Google 로그인이 CSP에 막히지 않는다. **필수값**(W13 리뷰 M1): 없거나 비면
  `compose config`·`up`이 `LARMU_FIREBASE_AUTH_DOMAIN required`로 멈춘다(로그인이 막힌 채 뜨지 않게). 이 값이 없던 이전 릴리스의
  compose로 되돌릴 때는 영향이 없다. `backup/pitr-rehearsal.sh`는 자기 임시 env에 자리값을 넣는다.
- HSTS(`Strict-Transport-Security: max-age=31536000`)는 터널 리스너 `:8081`의 응답에만 붙는다(I4). Tailscale HTTP `:80`에는 없다
  (HTTP 응답의 HSTS는 브라우저가 무시하고, `.app`은 이미 HSTS 프리로드 TLD). `/.well-known/*`는 정적 파일만 내주고 없으면 404다(Access 우회 경로, 앱 화면 아님).

로컬 개발용 `compose.yaml`은 localhost:8088을 기본으로 사용하는 별도 구성이다.
운영에는 **runtime 전용 compose.oracle.yaml**을 사용해 원격 Gradle 빌드를 막는다.

## 빌드와 배포

G8(2026-12-30) 뒤 서버는 Go다. 아래의 서버 이미지 빌드(installDist, VM의 `server-runtime.Dockerfile`)는 Kotlin 시기의 절차로 남긴다. Go 서버 이미지는 CI 아티팩트로 옮기고(“Go 서버 전환 런북”), 웹만 바꾸는 배포는 아래 “웹 배포 (Go 서버 뒤)”다.

로컬 LXC에서 실행한다. `server:installDist`의 JVM jar는 CPU 독립적이며, 대상 ARM64 JRE 위에서 실행한다.
LXC는 다른 작업과 공용(4코어)이다. Gradle은 `nice -n 10 ./gradlew --max-workers=2 …`로 하나씩 실행하고 끝나면 `./gradlew --stop`을 실행한다.
`deploy/server.Dockerfile`은 `--build-arg GRADLE_MAX_WORKERS=<n>`(기본 2)을 받고, 내부 Gradle을 in-process Kotlin과 `nice`로 실행한다.
VM에서는 JRE 이미지에 배포본을 COPY하고 비특권 사용자를 만드는 가벼운 이미지 단계만 실행한다.
호스트/컨테이너 패키지 설치나 QEMU/binfmt 변경은 필요하지 않다.

```bash
./gradlew -PenableAndroid=false -PenableIos=false :shared:jvmTest :server:test :server:installDist --no-daemon
# 배포 웹 빌드는 언제나 build:release(LARMU_RELEASE=1)다. 약관과 방침의 자리표시자(시행일은 docs/legal/effective.json에 먼저 쓴다),
# 이전 버전보다 늦지 않은 시행일(새 판의 날짜를 아직 안 씀)이나 미완성 번역이 남으면 빌드가 실패해서, 그런 정책이 운영에 나가지 않는다.
# 그냥 build는 개발용이다. 랜딩의 Google 버튼은 켠다(VITE_LANDING_GIS=1, 사용자 결정 2026-12-09, 아래 “웹 배포 절차”).
# VITE_FIREBASE_AUTH_DOMAIN=larmu.app, VITE_GOOGLE_CLIENT_ID는 web/.env.local(600)에(운영 기록 (16)).
VITE_LANDING_GIS=1 PATH="$HOME/.local/bin:$PATH" pnpm -C web build:release
# 별도 staging 디렉터리에 다음 구조로 복사한다(.env/소스/Gradle 캐시 제외):
# server/ = server/build/install/server/ 내용
# web/dist/ = web/dist/
# deploy/ = compose.oracle.yaml, Caddyfile, server-runtime.Dockerfile, backup/, linux-repo/empty/ (LARMU_LINUX_REPO_DIR가 없을 때 Caddy가 붙이는 빈 폴더, 없으면 caddy가 뜨지 않음)
# tar/scp로 ~/letsalarm/releases/<UTC-ID>/ 에 전송한다.
# 서버 변경 없는 웹(·Caddyfile) 배포는 G8(2026-12-30) 뒤 아래 “웹 배포 (Go 서버 뒤)”의 make-web-release.sh로 묶는다(옛 Kotlin 시기 방법은 운영 기록 (17)).
```

배포/업데이트 전에 VM에서 `free -h`, `df -h /`, `ss -lnt`, `docker stats --no-stream`을 기록한다.
기존 서비스 지연/OOM·MemAvailable 2GB 미만/디스크80% 이상이면 새 배포를 보류한다.
기존 컨테이너 ID/StartedAt/RestartCount와 22/111/3552/6052/6055 TCP 응답을 전후 비교한다.

원격 VM에서 사용한다:

```bash
base="$HOME/letsalarm"
release="$base/releases/<UTC-ID>"
docker build -f "$release/deploy/server-runtime.Dockerfile" -t "letsalarm-server:<UTC-ID>" "$release"
docker image inspect --format '{{.Id}} {{.Architecture}}' 'letsalarm-server:<UTC-ID>'
# .env의 SERVER_IMAGE를 위 태그로 변경한다. DB_PASSWORD는 유지한다.
# 최초 .env는 VM의 secrets.token_urlsafe(48) 등으로 생성하며 umask 077 / chmod 600을 적용한다.
# 필요한 값: SERVER_IMAGE, CADDY_PORT, DB_NAME=alarm, DB_USER=alarm, DB_PASSWORD,
# JDBC_URL=jdbc:postgresql://postgres:5432/alarm, SERVER_HOST=0.0.0.0, SERVER_PORT=8080,
# BACKUP_DIR=/home/ubuntu/letsalarm/backups, BACKUP_UID=1001, BACKUP_GID=1001.
# SERVER_HOST=0.0.0.0은 컨테이너 내부 listen이며 호스트 publish는 Caddy Tailscale IP만이다.
# Firebase 모드(2026-10-18~)에서는 두 번째 env 파일을 반드시 겹친다. 빠뜨리면 server가 disabled 모드로 재생성된다.
docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$release/deploy/compose.oracle.yaml" config --quiet
# 서비스를 지정해 올린다(아래 “알려진 제약”): 서버 먼저, 그다음 웹·백업. postgres는 건드리지 않는다.
docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$release/deploy/compose.oracle.yaml" up -d --no-build --no-deps --wait --wait-timeout 300 server
docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$release/deploy/compose.oracle.yaml" up -d --no-build --no-deps --wait --wait-timeout 180 caddy backup
# 성공 후 current 링크를 해당 release로 교체한다. 실제 검증 전 기존 release/image를 삭제하지 않는다.
```

`.env` 전체나 `compose config`의 전체 출력은 비밀을 포함하므로 출력/공유하지 않는다.

### 웹 배포 절차 — 랜딩 Google 버튼 켜기와 방침 시행일 (사용자 결정 2026-12-09, 브랜치 `legal-b` 병합 뒤 첫 웹 배포부터)

개인정보처리방침 개정 B(랜딩 Google 버튼이 첫 페이지를 열 때 Google에 가는 정보, docs/legal/README.md “개정 B”)를 공지 없이 지금 판에 넣었다. 출시 전이라 공지 대상이 사실상 없다는 사용자 결정이다. 시행일은 이 판을 내보내는 웹 배포일이고, 그 배포부터 위젯을 켠다. 재동의는 받지 않는다. 서버, DB, Caddyfile은 바뀌지 않는다(랜딩 CSP의 Google 출처는 (16)에서 이미 운영 중이다). 그래서 (17)과 같은 caddy와 backup 웹 배포다.

1. **배포 직전(같은 날, KST 날짜)**: `docs/legal/effective.json`의 `"privacy"`를 배포일(`YYYY-MM-DD`)로 바꾼다. `"terms"`는 `2026-12-04` 그대로다(약관은 바뀌지 않음). 같은 커밋에서 shared `Api.kt` `PolicyVersions.PRIVACY`도 같은 값으로 바꾼다(앱의 다음 출시에 실림). 웹 정책 버전(`web/src/session/policy.ts`)은 effective.json을 그대로 읽는다.
   - 바꾸지 않으면 `build:release`가 `privacy-ko.md: effective 2026-12-04 is not after the previous version 2026-12-04`로 멈추고, `PolicyVersions`만 빠뜨리면 `:shared:jvmTest`의 `PolicyVersionsTest`가 실패한다.
   - KST 자정을 넘겨 배포하게 되면 날짜를 그날로 다시 쓴다(시행일은 실제로 게시한 날).
2. **로컬 검증**(larmu-heavy, 그 커밋): `./gradlew :shared:jvmTest -PenableAndroid=false -PenableIos=false`, `pnpm -C web test`, `test:gen`, `node ui-contract/scripts/strings.mjs --check --release`. 웹 빌드는 위 “빌드와 배포”의 `VITE_LANDING_GIS=1 … build:release`.
3. **번들 확인**: 랜딩 HTML(`dist/index.html`, `en/`, `ja/`)에 `class="lp-gsi"`와 `<meta name="referrer" content="strict-origin">`, 그 밖의 HTML은 `no-referrer`. `gis-*` 청크에 `accounts.google.com/gsi/client`. `/privacy/`와 `/en/privacy/`의 시행일이 배포일이고 이전 버전 줄이 “2026년 12월 4일 시행, 2026년 12월 2일 시행”. `/terms/`의 시행일은 2026년 12월 4일 그대로. 클라이언트 ID 값은 출력하지 않는다(있는지만 센다, (17)의 실수).
4. **e2e(위젯을 켠 그 빌드)**: `LARMU_CADDY=<caddy 2.10> pnpm -C web test:e2e caddy`에서 켠 빌드 전용 “Google’s button on the landing runs under its CSP”가 통과하고 끈 빌드 전용은 건너뛴다. `VITE_LANDING_GIS=1 pnpm -C web test:e2e landing`(개발 서버도 켬)에서 켬 전용 “the Google button on”이 통과하고 끔 전용은 건너뛴다. 실제 Google 스크립트로 CSP를 보려면 `LARMU_REAL_GIS=1`(네트워크, 선택).
5. **배포**: caddy와 backup만. `.env`와 서버 이미지는 그대로다. G8 뒤에는 아래 “웹 배포 (Go 서버 뒤)”의 스크립트로 한다(그 전에는 (17)과 같이 `snap`, 옛 `prepare-web`, `up-web`, `logs`).
6. **배포 뒤 확인**: 로그아웃한 브라우저로 `https://larmu.app/`를 열어 히어로에 Google 버튼(로그인한 Google 계정이 있으면 “OO(으)로 계속”)이 보이고 콘솔에 CSP 위반이 없는지, `/privacy/`에 새 시행일과 7절 “첫 페이지의 Google 로그인 버튼” 소절이 있는지 본다. 승인된 JavaScript 원본 `https://larmu.app`은 2026-12-02부터 있다(아래 “사용자 콘솔 작업” (d)).
   진짜 Google로 버튼이 실제로 보이는지(대기 자리 `data-wait`가 풀리는지)를 꼭 본다. e2e의 Google 대역은 진짜와 다를 수 있다((18)에서 대역은 통과했는데 운영 버튼은 0×0에 머물렀다, (19)에서 대역을 진짜처럼 고침).
7. **롤백**: 직전 release의 산출물을 그대로 다시 올린다(그 release의 compose로 `--no-deps caddy backup`, `current`를 그 ID로, (17)의 롤백 지점과 같은 방법. G8 뒤에는 `rollback-web.sh <직전 release ID>`). 그 번들에는 위젯이 꺼진 빌드와 2026-12-04 판 방침이 함께 들어 있다. **저장소 소스의 날짜는 고치지 않고 다시 빌드하지 않는다.** `effective.json`만 되돌리면 배포 빌드가 거부하고(이전 버전 줄의 2026-12-04보다 늦지 않음), 15절 이전 버전 줄까지 지우면 개정 B 본문이 옛 시행일로 나간다. 개정 B를 다시 내보낼 때는 1번부터 그 배포일로 한다. 그사이 만든 계정의 정책 버전은 배포일 값으로 남는다(서버는 비교하지 않는다).

**알려진 제약 — 서비스를 지정하지 않은 `up` 금지(2026-10-28)**: VM의 Docker Compose가 **v5.6.1**로 바뀐 뒤(컨테이너는 v5.3.1로 만들어졌다. 10-27 VM 재시작 무렵 호스트 갱신으로 보이며 우리 작업이 아니다)부터, 서비스를 지정하지 않은 `up`은 설정 해시가 같아도 **postgres를 재생성**한다. 배포 전 상태의 옛 compose로 dry-run해도 같았다. 그래서 이 런북과 deploy-plan의 `up`은 모두 `--no-deps`와 서비스 이름을 쓴다: 서버는 `… --no-deps … server`, 웹·백업은 `… --no-deps … caddy backup`, 터널은 `… --no-deps … cloudflared`. dry-run도 같은 서비스 지정으로 하고, 출력에 postgres가 없어야 한다. postgres를 다시 만들 일이 생기면(이미지 변경 등) 따로 승인받아 `--no-deps postgres`로만 한다.
기존 DB 볼륨이 있으면 POSTGRES_PASSWORD만 바꿔도 실제 DB 암호는 바뀌지 않는다. 이번 배포는 신규 볼륨/신규 비밀번호다.

### 웹 배포 (Go 서버 뒤) — G8 뒤 웹만 바꾸는 배포 (2026-12-30, 브랜치 `web-v8`)

G8 뒤 `current`는 Go release다(`20261230T103051Z`). 여기에는 Kotlin 시기의 `server/`(installDist)와 `server-runtime.Dockerfile`이 없어서, 현재 release의 `server/`를 복사하던 옛 `prepare-web.sh`는 쓸 수 없다. 웹(`web/dist`)과 Caddyfile·backup 스크립트만 바꾸는 배포는 아래 스크립트로 한다(`deploy/release/README.md` 표). 바꾸는 컨테이너는 caddy와 backup뿐이다(`--no-deps caddy backup`). server·postgres·cloudflared, `.env`의 내용, DB는 건드리지 않는다. CI 시험은 `.github/ci/web-release-trial.sh`(smoke go 잡): VM 모양의 가짜에 이 커밋의 Go 이미지와 웹 빌드로 배포, 손 롤백, 확인 실패의 자동 롤백, Kotlin release로의 롤백 거부, 서버가 바뀌는 prepare의 거부, server 컨테이너가 없을 때 prepare와 롤백의 거부, 추적하지 않는 파일이 있을 때 make-web-release의 거부.

**지금 VM의 모양(2026-12-30)**: caddy와 backup은 아직 Kotlin release `20261221T042002Z` 폴더에서 돈다(G8은 server만 다시 만들었다). 첫 웹 배포의 prepare는 두 컨테이너가 current(Go release)의 compose와 폴더만 다르고 설정과 파일(Caddyfile, `web/dist`, `linux-repo/empty`, `backup/`)이 같은지 확인한다. 그래서 첫 웹 배포의 롤백 대상은 current `20261230T103051Z`이고, 롤백하면 caddy와 backup이 그 폴더의 같은 파일로 돈다.

1. **LXC**: 배포할 커밋의 깨끗한 worktree에서(`web/.env.local`이 있어야 한다, 위 “빌드와 배포”)
   ```bash
   VITE_LANDING_GIS=1 PATH="$HOME/.local/bin:$PATH" pnpm -C web build:release
   deploy/release/make-web-release.sh <UTC-ID>     # web/dist, 그 커밋의 deploy 파일과 마이그레이션 → VM releases/, records/<ID>-prepare-web.sh
   ```
   web·ui-contract·docs/legal·deploy에 커밋하지 않은 변경이나 추적하지 않는 파일(gitignore된 것은 빼고)이 있으면 거부한다(빌드가 커밋과 다를 수 있음). `web/dist`는 파일마다 sha256 목록(`web/dist-manifest.sha256`)과 함께 가고, VM에서 그 목록으로 먼저 검사한다.
2. **VM**(screen 안, 05:00~10:00 KST는 피한다. Caddy가 휴대폰의 API도 나른다):
   ```bash
   ~/letsalarm/records/<ID>-prepare-web.sh <ID> 2>&1 | tee ~/letsalarm/records/<ID>-prepare.txt
   ~/letsalarm/releases/<ID>/deploy/release/up-web.sh <ID>
   ```
   - prepare는 아무 컨테이너도 바꾸지 않는다. 검사: tgz sha256, dist = 목록(파일 수까지), current가 Go release(`compose.oracle.kotlin.yaml`이 있음), 마이그레이션·`compose.oracle.kotlin.yaml`·caddy와 backup 밖의 서비스가 current와 같음(release 경로만 다름), Caddyfile·`backup/`·`linux-repo/empty`는 같음/바뀜을 알림, `.env.bak-<ID>`(cp -p, 내용 그대로), 실행 중인 postgres·server·cloudflared의 설정 해시 = 새 compose(postgres와 server는 떠 있어야 하고, 없어도 되는 것은 프로필인 cloudflared뿐), 실행 중인 caddy·backup = current가 주는 것, `--dry-run caddy backup`이 그 둘만 건드림, `check-web.sh --before`(지금 웹에 공개 확인: 거짓 실패로 좋은 배포를 되돌리지 않게), 마지막에 `records/<ID>-web.state`. 실패하면 상태 파일이 없고 up-web.sh는 시작하지 않는다(새 ID로 다시).
   - up-web은 가드(screen, 시간, current와 설정 해시가 prepare 때 그대로) 뒤 `up -d --no-build --no-deps --wait caddy backup`, `check-web.sh`, 모두 통과하면 `current`를 이 release로. 출력은 `records/<ID>-up-web.txt`에도 남는다. backup은 다시 뜰 때 첫 dump를 바로 만들고(`backup-loop.sh`), 건강 확인이 60초 간격이라 `--wait`가 1분 남짓 걸린다.
   - `up` 뒤 어느 확인이든 실패하거나 Ctrl-C·HUP·TERM이 오면 바로 `rollback-web.sh <직전 release>`로 되돌리고 exit 1, `current`는 그대로다. 롤백도 실패하면 exit 3이다(아래 “롤백 실패”).
3. **확인**(`check-web.sh <ID> <since>`, 배포 뒤 아무 때나 다시 돌려도 된다, 읽기만): caddy running·재시작 0, backup healthy·재시작 0, 마운트가 이 release(`/etc/caddy/Caddyfile`, `/srv` = `web/dist`, `/scripts` = `deploy/backup`), postgres·server·cloudflared가 prepare 때와 같은 컨테이너·시작 시각, `WEB_PUBLIC_URLS`(기본 `https://larmu.app http://100.89.229.73`)마다 `/`·`/login` 200(앱 루트), `/api/health/ready` = ready, Caddy 직접 주소(http)에서는 `/`·`/login`·app.html의 첫 스크립트가 release 파일과 바이트까지 같음(Cloudflare 캐시를 거치지 않는 쪽만 비교), caddy error 줄 수(정보), backup의 첫 dump와 실패 없음. 그다음 그 판의 사람 확인(예: 위 “웹 배포 절차” 6번, V8 판은 TASKS의 사용자 확인 목록).
4. **롤백(손으로)**: `~/letsalarm/releases/<ID>/deploy/release/rollback-web.sh <직전 release ID>`(어느 Go release의 사본이든 된다). 그 release의 compose가 실행 중인 postgres·server·cloudflared와 같을 때만 caddy와 backup을 그 release로 다시 만들고 `current`를 옮긴다(postgres나 server 컨테이너가 없으면 거부, 서버 쪽을 먼저 본다). Kotlin release(`20261221T042002Z`)나 서버가 다른 release는 거부한다(서버 롤백은 `rollback-go.sh`). 저장소 소스를 고쳐 다시 빌드하지 않는다(위 7번과 같은 이유).
   - **롤백 실패**: 출력의 `rollback-web:` 문구와 `docker logs letsalarm-caddy-1`(또는 `backup-1`)을 본다 → `rollback-web.sh <직전 release ID>`를 다시 → 그래도 caddy가 뜨지 않으면 방금 배포한 release로 `docker compose -p letsalarm --env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env -f ~/letsalarm/releases/<ID>/deploy/compose.oracle.yaml up -d --no-build --no-deps --wait caddy backup`(임시 복구, 그 compose의 서버 쪽은 prepare가 같다고 확인했다) → 바로 보고. 롤백 중에는 Ctrl-C를 누르지 않는다(docker CLI가 신호를 받아 중간에 멈출 수 있다).
5. **남는 것과 지우지 않을 것**: `records/<ID>-{prepare.txt,web.state,up-web.txt,snap-before.txt,snap-after.txt}`, `<UTC>-rollback-web.txt`, `.env.bak-<ID>`. 직전 release 폴더는 caddy와 backup의 롤백 원본이라 다음 웹 배포가 확인될 때까지 지우지 않는다. G8 관찰 기간(~2027-01-27)에는 Go release `20261230T103051Z`(첫 웹 배포의 롤백 대상)와 Kotlin release `20261221T042002Z`(지금 caddy·backup의 bind mount 원본이자 서버 롤백의 release), Kotlin 이미지를 지우지 않는다(“Go 서버 전환 런북”).
6. **서버 롤백과 겹칠 때**: 웹 배포 뒤 서버를 Kotlin으로 되돌리면(`rollback-go.sh 20261221T042002Z`) `current`는 Kotlin release로 가고 caddy와 backup은 웹 release에서 계속 돈다. 그 상태에서 prepare-web.sh는 current가 Go release가 아니라서 거부한다. 다시 Go로 전환한 뒤 웹을 배포한다.

## 검증·자원 예산

```bash
base="$HOME/letsalarm"
release="$(readlink -f "$base/current")"
# firebase.env(600)가 있으면 Firebase 모드로 겹친다. 없으면 disabled(fail-closed). 운영은 2026-10-18부터 이 파일이 있다.
fb=(); [ -f "$base/firebase.env" ] && fb=(--env-file "$base/firebase.env")
# .env의 COMPOSE_PROFILES=tunnel(I4)도 이 --env-file에서 읽힌다. 빼면 cloudflared는 다음 up에서 뜨지 않는다.
dc() { docker compose -p letsalarm --env-file "$base/.env" "${fb[@]}" -f "$release/deploy/compose.oracle.yaml" "$@"; }
dc ps
docker stats --no-stream
# 로컬 LXC에서:
curl --fail http://100.89.229.73/api/health
curl --fail http://100.89.229.73/
# 원격 VM에서:
dc exec -T postgres psql -U alarm -d alarm -c 'SELECT version, description, success FROM flyway_schema_history;'
```

PostgreSQL 3GiB/0.60 CPU, API+워커 2GiB/0.55 CPU(힙1280MiB), Caddy150MiB/0.10 CPU,
backup400MiB/0.05 CPU, cloudflared100MiB/0.05 CPU(I4, 프로필 `tunnel`; backup의 100MiB/0.05를 옮겨 우리 앱 합계는 그대로). 모든 컨테이너 `unless-stopped`, json-file 로그10MB×3 제한.
Docker inspect의 Memory/NanoCpus/RestartPolicy/PortBindings를 확인한다(Env 전체 출력 금지).
기존 서비스+OS 보호4GB/0.60 CPU, 관측100MB/0.05 및 캐시 여유는 다른 서비스에 재할당하지 않는다.
현재 측정은 단일 시점 smoke이며 공용 동시부하/장기 자원 SLI를 대신하지 않는다.

## 일일 백업·복원

`backup`은 같은 PostgreSQL17.5 ARM64 이미지로 실행하는 앱 전용 컨테이너다.
호스트 cron/systemd/패키지는 변경하지 않는다. 서버 health/Flyway 완료 후 시작하고 스키마가 없으면 백업을 거부한다.
실패 시 5분 뒤 재시도한다. 시작 시 1회, 이후 **매일 03:15 KST(18:15 UTC)** 실행한다.
인증은 VM `.env`→컨테이너 환경에서만 전달한다. `pg_dump -Fc --no-owner --no-acl`,
`pg_restore --list` 검사, 원자 rename, SHA256 기록 후 **7일 이상 된 앱 dump/checksum만** 삭제한다.
실패하면 완성본으로 표시하지 않으며 기존 백업을 먼저 지우지 않는다. 26시간 이내 완성 dump가 없으면 backup unhealthy다.

**일일 dump를 운영 DB로 되돌리는 복원**도 복원이다: 서버를 멈춘 채 dump를 복원한 뒤, 아래 “M3 복구 런북” 5번(Go 이미지면 `migrate` 다음 `reapply-revocations`)과
6번 `start-sync-generation --after-restore`를 서비스 개방 전에 그 순서로 반드시 실행한다(S1-d6·S1-d7). 이때 대상은 운영 DB(compose `postgres`) 자신이므로
5번의 `<restored>` 지정(`-e FLYWAY_URL`, `-e JDBC_URL`) 없이 `.env` 그대로 돌린다. 아래 임시 DB 복원 확인은 운영 DB를 바꾸지
않으므로 해당하지 않는다.

```bash
# 위 dc 함수가 정의된 원격 셸에서 수동 백업:
dc exec -T backup /bin/sh /scripts/backup-once.sh
docker logs --tail 10 letsalarm-backup-1
cd "$base/backups"
# 실제 선택한 파일의 checksum을 확인한다.
sha256sum -c 'alarm-<UTC>-<PID>.dump.sha256'
```

복원은 운영 DB에 덮어쓰지 않고 충돌하지 않는 **신규 임시 DB**에서 리허설한다:

```bash
restore_db="alarm_restore_$(date -u +%Y%m%d%H%M%S)"
backup_file="$base/backups/alarm-<UTC>-<PID>.dump"
dc exec -T postgres createdb -U alarm "$restore_db"
# pg_restore 실패 시에도 아래 dropdb로 이번에 만든 임시 DB만 정리한다.
dc exec -T postgres pg_restore -U alarm -d "$restore_db" --no-owner --no-acl --exit-on-error < "$backup_file"
dc exec -T postgres psql -U alarm -d "$restore_db" -c 'SELECT version, success FROM flyway_schema_history; SELECT count(*) FROM outbox;'
dc exec -T postgres dropdb -U alarm "$restore_db"
```

운영 복원은 API/backup을 중지하고 별도 복원 DB/볼륨에서 검증한 뒤 연결 전환한다.
삭제/동의/세션 epoch를 최신 외부 철회 원장으로 재적용하고 만료 큐를 정리해야 한다(M3 게이트).
**현재는 같은 VM의 일일 논리 백업으로, VM 소실 보호·WAL PITR·RPO5분을 제공하지 않는다.**
OCI Object Storage 자격증명 확보 후 암호화 pgBackRest/S3·지속 WAL·21일 PITR/최대30일 보존,
외부 철회 원장·키의 VM 외부 보관·외부 백업 실패 경보를 연결한다. pgbackrest.conf.example은 후속 참고일 뿐 활성 설정이 아니다.

## G8 운영 데이터 리허설 — 준비 (2026-12-30, 브랜치 `server-go-g8`, 스크립트 리뷰가 승인된 뒤 VM에서 실행)

근거: docs/server-go-plan.md 4.2 2·3·4·5·6, 사용자 승인 2026-12-30. 실제 전환(4.3)은 하지 않는다. 운영 데이터는 VM 밖으로 나가지 않는다(S6).

```bash
# LXC: CI가 초록인 server-go-g8 커밋의 CI run ID로. image arm64 잡이 남긴 아티팩트 server-go-image-arm64를 받아 VM에 로드한다(VM에서 빌드하지 않음).
deploy/rehearsal/send-go-image.sh <run id>     # 마지막 줄에 VM에서 돌릴 명령이 나온다(이미지 ID는 VM이 보는 값)
# VM(ubuntu@oracle-test3): 트래픽이 적은 시간대에, tmux(또는 screen) 안에서. 약 10분. 출력은 ~/letsalarm/rehearsal/<UTC>-g8-rehearsal.log에도 남는다.
tmux new -s g8-rehearsal
~/letsalarm/rehearsal/<sha12>/data-rehearsal.sh letsalarm-server-go:<sha12> sha256:<image id>
# ssh가 끊겼거나 정리 확인에 LEFT가 나오면, 다시 접속해서(다음 실행도 남은 것이 있으면 멈춘다):
~/letsalarm/rehearsal/<sha12>/data-rehearsal.sh --cleanup
```

이미지 ID: CI 러너의 docker(기존 저장소)는 이미지 ID로 설정(config) digest를, VM의 docker 29(containerd 이미지 저장소)는 매니페스트 digest를 낸다. 그래서
`send-go-image.sh`는 tar 안에서 태그의 매니페스트가 그 digest로 해시되고 설정이 아티팩트의 `image-id`인지 확인한 뒤, VM에 로드된 ID가 둘 중 하나면 받고 VM의
ID를 넣은 명령을 출력한다.

실행 조건:
- 트래픽이 적은 시간대에 돌린다. 복원과 두 리허설 서버의 읽기가 운영 postgres(CPU 0.6, 운영 DB와 같은 컨테이너)를 같이 쓴다.
- tmux나 screen 안에서 돌린다. ssh가 끊기면 HUP을 받아 정리가 돌지만(아래 9번, CI 시험), 정리 결과를 화면으로 볼 수 없다. 끊긴 뒤에는 다시 접속해
  로그 끝의 정리 확인을 보고, 끝을 못 봤거나 LEFT가 있으면 `--cleanup`을 돌린다.
- 멈추려면 Ctrl-C를 한 번만 누른다. `cleanup` 줄이 나온 뒤(정리 중)에는 누르지 않는다(9번).
- 실행하는 동안(약 10분) 두 리허설 서버는 dev 로그인(`AUTH_VERIFIER=dev-insecure`, 아무 subject로나 세션을 만들 수 있음)이 열려 있다. 게시 포트가 없고 caddy가
  가리키지 않아(`server` 별칭 없음) 프로젝트 네트워크 `letsalarm_default` 안(그 네트워크의 컨테이너와 VM 호스트)에서만 닿고, 붙은 DB는 사본 `alarm_rehearsal`뿐이다.
- `.env`의 `DB_PASSWORD`가 작은따옴표 없이 `$`를 품으면 compose는 변수로 풀고(`$$`는 `$` 하나) 스크립트의 `env_get`은 적힌 그대로 읽어 둘이 달라진다.
  그래서 그런 값이면 아무것도 만들기 전에 멈춘다(값은 출력하지 않음). 지금 운영 값이 그렇다면 리허설 전에 정한다.

`data-rehearsal.sh`가 하는 일(순서대로, 출력은 수·판정·고정 문구뿐):

1. 사전 확인: 우리 프로젝트의 postgres·server·backup 컨테이너가 하나씩, 두 이미지(Kotlin은 지금 운영 서버 컨테이너의 이미지 ID, Go는 받은 태그와 ID·arm64),
   MemAvailable 3 GiB·디스크 5 GiB 이상, 지난 실행이 남긴 것 없음. 운영 컨테이너(ID·시작 시각·재시작 수·상태)와 운영 DB `alarm`의 Flyway 기록을 적어 둔다(읽기만).
2. 복원: backup 컨테이너의 최신 일일 dump(그 안에서 `sha256sum -c`)를 postgres 컨테이너 안의 새 DB `alarm_rehearsal`로 `pg_restore`(backup 컨테이너의
   `cat`을 파이프로, 호스트에 dump 사본 없음). V13 확인, 표별 행 수.
3. 4.2 4: `users.display_zone_id`, 살아 있는 알람의 현재 판, 모든 판의 `alarm_versions.zone_id`의 서로 다른 값을 Go 이미지의 `check-zone-names`(그 이미지의
   zoneinfo.zip, ADR 0042)로 판정한다. `ok`가 아닌 이름은 이름과 행 수를 출력한다(시간대 이름은 개인정보가 아님).
4. 4.2 5: `own_kind='SNOOZED' AND own_snooze_until IS NULL` 행 수.
5. 4.2 2: Kotlin(운영 이미지)과 Go를 `alarm_rehearsal`에 붙인 일회성 컨테이너로 띄운다(`docker run`, 라벨 `larmu.rehearsal=g8`, 프로젝트 네트워크, 게시 포트 없음,
   `DEPLOY_ENV=rehearsal`, `AUTH_VERIFIER=dev-insecure`, `PUSH_SENDER=disabled`, `WORKER_ENABLED=false`, 실행마다 새로 만든 `APP_MASTER_KEY`, 메모리 한도는 운영 값
   (Kotlin 2g와 `JAVA_OPTS`, Go 512m·`GOMEMLIMIT 400MiB`), CPU는 둘이 합쳐 0.5). `compare_reads.py`가 활성 사용자마다 사본 안에서만 세션을 하나 만들고
   (Kotlin `POST /devices`, 알람을 받지 않는 ANDROID 기기라 기기 한도 없음, 사용자마다 다른 `X-Forwarded-For`), 두 서버의 읽기를 두 번씩 비교한다:
   프로필, 알람 목록(모든 페이지), 동기화 스냅숏과 첫 페이지, 계획·ring-plan(지금부터 2일), 그룹 목록과 그룹마다 상세·그룹 회차(모든 페이지), 기기, today, 기록(모든 페이지).
   읽기마다 Kotlin → Go → Kotlin 순이고, 두 Kotlin 답이 다른 자리(시각, requestId)만 가린다. 나머지는 상태·오류 코드·본문이 같아야 한다. 차이는 사용자 값이
   아니라 JSON 경로(배열 첨자·모르는 키는 접음)와 종류, 사용자 수로만 출력한다. 토큰은 메모리에만 있다.
6. 4.2 3: 5번 뒤 두 리허설 서버와 운영 서버(읽기만)의 `docker stats`와 cgroup `memory.peak`.
7. 4.2 6: Go 이미지를 `DEPLOY_ENV=production`, `AUTH_VERIFIER=disabled`(Firebase 호출 없음, 계정 삭제는 Noop), `PUSH_SENDER=disabled`, `WORKER_ENABLED=true`,
   원장은 tmpfs로 `alarm_rehearsal`에 띄워 `housekeeping` 줄이 두 번(1분 간격) 찍히는지와 WARN·ERROR(정기 작업·전달·LISTEN 실패)가 없는지 본다.
   NOTIFY는 DB마다 따로라 운영 `alarm`의 리스너와 섞이지 않는다.
8. `firebase.env`의 `FIREBASE_CREDENTIALS_B64`를 풀어 JSON `type` 값과 필드 이름(있는지)만 출력한다(G3 알려진 차이 16).
9. 정리(2번부터, 정상 종료·실패·Ctrl-C·`kill`·ssh 끊김 곧 EXIT·INT·TERM·HUP 모두): 라벨 붙은 컨테이너, `alarm_rehearsal`(`dropdb --force`), 작업 폴더
   (`~/letsalarm/rehearsal-work.*`, 600 env 파일)를 지우고, 남은 것이 없는지와 운영 컨테이너·`alarm`의 Flyway 기록이 1번과 같은지 확인해 출력한다. 정리
   자체는 INT·TERM·HUP·PIPE를 무시해서 로그 파이프가 끊겨도 끝까지 간다. 로그를 쓰는 `tee`도 INT·TERM·HUP을 무시해서 터미널의 Ctrl-C(프로세스 그룹 전체에
   감)에 먼저 죽지 않는다. 다만 docker CLI는 물려받은 INT 무시를 되돌리므로(Go `signal.Notify`) **정리 중(`cleanup` 줄 뒤)에는 Ctrl-C를 누르지 않는다.**
   누르면 컨테이너 삭제·`dropdb`·확인 명령이 끊길 수 있다. 확인 명령이 실패하면 빈 답으로 읽지 않고 LEFT로 친다(`(or the check failed)`). 운영 확인은 명령이
   끊기면 기록이 달라져 CHANGED로 나온다. 종료 코드는 신호면 130·143·129, 정리 확인에 LEFT나 CHANGED가 있으면 1이다. LEFT가 나오면 `--cleanup`을 돌린다.
   CI 시험이 프로세스 그룹 전체에 INT와 HUP을 보내 정리가 출력과 로그 끝까지 가고 남는 것이 없는지 확인한다.

건드리지 않는 것: 운영 서버·postgres·caddy·backup·cloudflared 컨테이너(재시작·재생성 없음), 운영 DB `alarm`(SELECT만), compose 파일, `.env`·`firebase.env`(읽기만),
다른 프로젝트의 컨테이너·포트·방화벽·호스트 패키지. sudo를 쓰지 않는다. `docker compose run --rm` 대신 `docker run`을 쓰는 것은 compose가 의존 서비스를
다시 만들지 않게 하고(알려진 제약), 운영 env(Firebase·FCM·마스터 키)가 리허설 서버에 들어가지 않게 하려는 것이다.

남는 것: Go 이미지 `letsalarm-server-go:<sha12>`(전환 때 다시 쓸 수 있음, 지우려면 `docker rmi letsalarm-server-go:<sha12>`), `~/letsalarm/rehearsal/`의 스크립트와
로그(개인정보·비밀 없음). CI는 같은 스크립트를 VM 모양의 가짜(`rtrial` 프로젝트, Kotlin을 운영으로)에 arm64에서 끝까지 한 번, 중간에 끊어(INT, HUP) 두 번
돌린다(`.github/ci/rehearsal-trial.sh`, image 잡).

결과(2026-12-30 17:43~17:46 KST, CI #165 아티팩트 `letsalarm-server-go:2681f2356318`, VM ID `8346fced3850`, 로그
`~/letsalarm/rehearsal/20261230T084355Z-g8-rehearsal.log`, 종료 0): 시간대 이름 1개 모두 ok, SNOOZED·끝 없음 0행, 활성 사용자 1명의 읽기 10종 다름 0,
메모리 Go 사본 10 MiB(최대 15)·운영 Kotlin 169 MiB(최대 207), 정기 작업 2번·실패 0, 자격 증명 `type=service_account`, 정리 확인·운영 불변 확인 통과.
수치는 docs/server-go-plan.md 4.2의 결과 줄. 첫 시도는 `send-go-image.sh`의 이미지 ID 대조에서 멈췄다(VM의 docker 29는 containerd 저장소, 위 "이미지 ID").

## Go 서버 전환 런북 (G8 2부, 2026-12-30, 브랜치 `server-go-g8`, 스크립트 리뷰가 승인된 뒤 VM에서 실행)

근거: docs/server-go-plan.md 4.3, 사용자 승인 2026-12-30("전환 준비 뒤 진행", `mem_limit 512m`·`GOMEMLIMIT 400MiB`, 그룹 비교 한계 수용). 리허설 결과는 위 "G8 운영 데이터 리허설"과 계획서 4.2.

**바뀌는 것**: `server` 컨테이너 하나(Kotlin → Go). postgres·caddy·backup·cloudflared 컨테이너, Caddyfile, `web/dist`, DB 스키마(V1~V9, V11~V13), `firebase.env`는 그대로다.
- `compose.oracle.yaml`의 `server`: `SERVER_GO_IMAGE`(VM에서 빌드하거나 pull하지 않고 CI 아티팩트를 `docker load`, `pull_policy: never`), `mem_limit 512m`·`cpus 0.55`, `GOMEMLIMIT 400MiB`, `ZONEINFO=/app/zoneinfo.zip`(ADR 0042), 헬스체크는 바이너리 자신(`/app/server healthcheck`, 이미지에 셸·curl 없음), `revocations` 볼륨 그대로(두 이미지 모두 uid 10001).
- 새 일회성 서비스 `migrate`(Flyway CLI 11.8.1, digest 고정): Kotlin 서버가 기동 때 하던 Flyway를 대신한다. `run --rm --no-deps migrate`로만 쓰고 `up`하지 않는다. release가 마이그레이션 파일을 저장소와 같은 경로(`server/src/main/resources/db/migration`)로 싣는다.
- `compose.oracle.kotlin.yaml`: 지금 배포된 Kotlin compose(master `31808638`, 머리 주석만 다름)를 얼린 것. 관찰 기간(S8, 4주) 동안 모든 Go release가 싣는 롤백 경로다. G9에서 Kotlin과 함께 지운다.

**운영 `.env`에 새로 넣는 값**(값은 여기 적지 않는다): `SERVER_GO_IMAGE` 하나(Go 이미지 태그 `letsalarm-server-go:<commit12>`, `prepare-go.sh`가 `.env.bak-<ID>`를 만든 뒤 한 줄 더함).
그 밖의 새 값은 없다. `SERVER_IMAGE`는 Kotlin 이미지로 남겨 롤백이 `.env`를 고치지 않고 된다. Go 서버는 Kotlin과 같은 이름의 변수(`DEPLOY_ENV`·`APP_MASTER_KEY`·`JDBC_URL`·`DB_*`·`AUTH_VERIFIER`·`PUSH_SENDER`·`FIREBASE_*`·`WEB_ORIGINS`·`WEB_COOKIE_SECURE`)를 읽고, `GOMEMLIMIT`·`ZONEINFO`는 compose에 고정했다. 운영 자격 증명은 `type=service_account`(G8 1부 B)라 Go가 받는다.

스크립트(`deploy/release/`, 비밀값을 출력하지 않음. compose의 해석된 설정은 메모리에서만 비교):

| 스크립트 | 어디서 | 하는 일 |
|---|---|---|
| `deploy/rehearsal/send-go-image.sh --image-only <run id>` | LXC | CI image arm64 잡의 아티팩트를 받아 sha256·태그·매니페스트를 확인하고 VM에 `docker load`, VM이 보는 이미지 ID를 출력 |
| `make-go-release.sh <ID>` | LXC | 그 커밋의 `git archive`(배포 파일과 마이그레이션만, 웹 빌드·Kotlin jar·비밀 없음)를 `releases/letsalarm-<ID>.tgz`(+`.sha256`)로, `prepare-go.sh`를 `records/<ID>-prepare-go.sh`로 보내고 VM에서 sha256 확인 |
| `prepare-go.sh <ID> <tag> <image id>` | VM | release 풀기(`web/dist`는 현재 release 것), Caddyfile·`backup/`·`linux-repo/empty`가 현재와 같음, 마이그레이션이 운영 Kotlin jar의 것과 바이트까지 같음, 이미지 ID·아키텍처·`ZONEINFO`·사용자, `.env.bak-<ID>`와 `SERVER_GO_IMAGE` 한 줄(다른 키 그대로), 실행 중인 컨테이너 설정 해시 = 현재 release compose(새 `.env`로) = `compose.oracle.kotlin.yaml`(server), 새 compose는 server(와 migrate)만 다르고 바뀐 키가 예상대로, 서비스 지정 dry-run이 server만, `check-go.sh --before`(아래 "전환" 2), Flyway 이미지 pull, Flyway `info`·`validate`(읽기만: 모두 Success, 체크섬 일치), 마지막에 상태 파일 `records/<ID>-go.state`(실패하면 없음) |
| `cutover-go.sh <ID>` | VM, screen 안 | 아래 "전환" 3~6. 출력은 `records/<ID>-cutover.txt`에도 |
| `check-go.sh <ID> <since>` | VM | 전환 뒤 확인(읽기만, 다시 돌려도 됨). 아래 "확인 항목" |
| `check-go.sh --before <auth>` | VM | `prepare-go.sh`가 부른다. 실행 중인 Kotlin 서버를 상대로, 어느 서버에도 성립하는 확인(공개 API·웹 전부)과 이미지 ID 규칙 |
| `rollback-go.sh <Kotlin release ID> [compose]` | VM | Kotlin compose로 `--no-deps server`, 헬스·ready·모드 확인, `current`를 그 release로. 출력은 `records/<UTC>-rollback-go.txt`에도 |

CI image amd64 잡의 `.github/ci/cutover-trial.sh`가 VM 모양의 가짜(프로젝트 `letsalarm`, Kotlin 서버를 운영으로, 이전 release는 `compose.oracle.kotlin.yaml`과 Kotlin 이미지의 jar)에서 이 스크립트들을 끝까지 돌린다: 전환 → 손 롤백 → 건강해지지 않는 이미지의 전환(스크립트가 롤백) → 확인이 실패하는 전환(스크립트가 롤백). 매번 `current`·서버 이미지·`flyway_schema_history`를 확인한다. 끝으로 Kotlin 상대 사전 확인이 실패하는 `prepare-go.sh`가 상태 파일 없이 멈추고, 그 ID의 `cutover-go.sh`가 시작하지 않는 것을 본다. caddy는 VM의 Tailscale 주소에 묶여 있어 띄우지 않고, 공개 확인은 서버 컨테이너에 직접 한다(`CUTOVER_PUBLIC_URLS=@server`).

**전환**(리뷰 승인 뒤. 05:00~10:00 KST는 피한다: `cutover-go.sh`도 그 시간이면 멈춘다):

```bash
# LXC: 리뷰한 server-go-g8 커밋의 worktree에서, 그 커밋의 CI run(초록)으로.
deploy/rehearsal/send-go-image.sh --image-only <run id>   # 마지막 줄: for prepare-go.sh: <tag> <VM의 image id>
ID=$(date -u +%Y%m%dT%H%M%SZ); deploy/release/make-go-release.sh "$ID"
# VM(ubuntu@oracle-test3), screen 안에서(VM에 tmux가 없다):
screen -S g8-cutover
~/letsalarm/records/<ID>-prepare-go.sh <ID> <tag> <image id> 2>&1 | tee ~/letsalarm/records/<ID>-prepare.txt
~/letsalarm/releases/<ID>/deploy/release/cutover-go.sh <ID>
```

1. 사전 조건: CI 초록(전환 시험 포함), 리뷰 승인, VM MemAvailable 2GB 이상·디스크 80% 미만(위 "빌드와 배포"), 진행 중인 배포 없음.
2. `prepare-go.sh`가 끝까지 통과해야 한다. 실패하면 Kotlin 서버는 그대로이고 `.env`에는 `SERVER_GO_IMAGE` 한 줄만 더해져 있다(Kotlin compose는 읽지 않음). 상태 파일은 마지막에 쓰므로 실패한 ID로는 `cutover-go.sh`가 시작하지 않는다. 원인을 고친 뒤 새 ID로 다시 한다.
   - **Kotlin 상대 사전 확인**(`check-go.sh --before`): 전환 뒤 확인 가운데 어느 서버에도 성립하는 것, 곧 공개 확인 전부(두 주소의 `/api/health`·`ready`, 세션 없는 401, `ORIGIN_DENIED`, `/login`, 가짜 ID 토큰 401 `INVALID_ID_TOKEN`. Kotlin도 같은 상태·코드를 낸다: `Routes.kt:221-224`, `Routes.kt:155-158`, `auth/Identity.kt:100-128`)와 이미지 ID 규칙을 실행 중인 Kotlin 서버에 먼저 돌린다. Caddy·Cloudflare·VM 망·이미지 저장소 탓으로 실패할 확인이 Go 전환을 거짓으로 롤백시키지 않게, 여기서 멈춘다. 가짜 ID 토큰 확인은 그 주소의 로그인 속도 제한을 한 번 더 쓴다.
   - **이미지 ID 규칙**: 컨테이너의 `.Image`가 이미지 ID와 같거나, 다르면 Docker가 그 digest를 같은 이미지 ID로 풀어야 한다. classic 저장소는 같은 값을 주지만 containerd 저장소(VM의 Docker 29)는 같은 이미지의 다른 digest(설정·매니페스트)를 줄 수 있다(`send-go-image.sh`와 같은 사정). 같은 규칙을 Kotlin 컨테이너로 먼저 시험하고, 어느 쪽으로 맞았는지 출력한다.
3. `cutover-go.sh` 가드: screen·tmux 안, 05:00~10:00 KST 밖, `current`와 실행 중인 서버가 `prepare-go.sh` 때 그대로, `.env`의 `SERVER_GO_IMAGE`와 이미지 ID가 같음. 어긋나면 아무것도 하지 않고 멈춘다.
4. **직전 수동 dump**: backup 컨테이너의 `backup-once.sh`(일일 백업과 같은 `pg_dump -Fc`, `pg_restore --list` 검사, 원자 rename)로 만들고, 스크립트가 `sha256sum -c`로 다시 확인한다. 이름은 출력과 로그에 남는다. 지우지 않는다(일일 백업의 7일 정리에만 맡김).
5. **migrate**: `run --rm --no-deps migrate`가 `Schema "public" is up to date. No migration necessary.`로 끝나야 하고 `flyway_schema_history`(행 수와 해시)가 전후로 같아야 한다. 아니면 여기서 멈춘다(서버는 Kotlin 그대로).
6. **서버 교체**: `up -d --no-build --no-deps --wait --wait-timeout 180 server`. 앞뒤로 `snap.sh`(다른 컨테이너·포트·자원)를 `records/<ID>-snap-{before,after}.txt`에 남긴다. 중단은 Kotlin이 멈추는 시간(`stop_grace_period` 20초 안)과 Go가 healthy가 되는 몇 초다. SSE는 `retry: 15000`으로 다시 붙고, 앱은 이미 예약된 알람을 그대로 울린다.
   이어서 `check-go.sh`. 모두 통과하면 `current`를 새 release로 바꾼다. **`up`부터 하나라도 실패하면(Ctrl-C·끊김 포함) 스크립트가 곧바로 `rollback-go.sh <이전 release>`를 돌린다**(`current`는 바꾸지 않은 채). 롤백 중에는 Ctrl-C를 누르지 않는다(docker CLI가 신호를 받아 멈출 수 있음).

**확인 항목**(`check-go.sh`, 하나라도 실패면 롤백):
- 컨테이너: `prepare-go.sh`가 확인한 이미지·ID(위 이미지 ID 규칙), running·healthy·재시작 0, 512m·0.55 CPU, uid 10001, `DEPLOY_ENV=production`·`GOMEMLIMIT=400MiB`·`ZONEINFO=/app/zoneinfo.zip`, 안에서 `/api/health/ready`.
- 로그(`up` 이후): `tzdb` 한 줄이 `/app/zoneinfo.zip`(판·이름 수·sha256 출력), `database schema` 13, `listening`, Firebase 검증기와 FCM 송신기 준비 줄(compose가 켤 때), ERROR 0(WARN은 메시지 종류만 출력), 마지막에 정기 작업(`housekeeping`) 한 번(기동 1분 뒤, 100초까지 기다림)과 그때도 ERROR 0.
- 워커: `delivery_outbox`의 상태별 수, 2분 넘게 밀린 pending·retry와 2분 넘게 만료된 lease가 없음(60초까지 기다림). `outbox`·`export_jobs`·`deletion_jobs` 상태별 수(출력만).
- 메모리: `docker stats`, cgroup `memory.peak`(못 읽으면 n/a).
- 공개 API·웹(`https://larmu.app`과 Tailscale `http://100.89.229.73`): `/api/health`·`/api/health/ready`(`ready`), 세션 없이 `ring-plan`·`groups`·`account/profile` 401, 다른 출처의 `POST /api/v1/pairings/web` 403 `ORIGIN_DENIED`, `/login`이 웹 앱(`<div id="root"`)으로 200, 첫 주소에서만 가짜 ID 토큰의 `POST /api/v1/sessions/web` 401 `INVALID_ID_TOKEN`(Google 공개 키 조회까지 확인, 그 주소의 로그인 속도 제한을 한 번 씀).

**사용자 실기기 확인**(전환 뒤, 사용자가 한다. 하나라도 이상하면 알려 주면 바로 롤백):
1. Android(옛 0.2.4): 로그인 상태 유지, 알람 목록·동기화(다른 기기에서 바꾼 것이 들어옴), 웹에서 회차를 끄면 폰이 원격 해제(FCM)되는지.
2. 웹 `https://larmu.app`: Google 로그인, 알람 하나 만들기·저장·지우기, 설정의 기기 목록.
3. QR 로그인: 웹 로그인 화면의 QR을 폰으로 승인(웹 QR), 데스크톱 0.1.x가 있으면 PC QR.
4. 다음 알람 하나가 실제로 울리는지(서버 전환은 이미 예약된 알람에 영향이 없어야 한다).

**롤백**(데이터베이스 작업 없음: 스키마·`.env`의 Kotlin 값·`flyway_schema_history`는 Go 서버와 Flyway CLI가 바꾸지 않는다. Go가 쓴 행을 Kotlin이 읽는 것은 롤백 게이트(계획서 4.3)로 확인했다):

```bash
# VM, screen 안에서. 이전 release(지금 20261221T042002Z)의 compose로 Kotlin 이미지를 다시 올리고 current를 그리로.
~/letsalarm/releases/<ID>/deploy/release/rollback-go.sh 20261221T042002Z
# 이전 release 폴더가 없어졌으면(관찰 기간에 Go release가 여럿 쌓인 뒤 등): 지금 release가 싣는 얼린 Kotlin compose로.
~/letsalarm/releases/<ID>/deploy/release/rollback-go.sh <ID> ~/letsalarm/releases/<ID>/deploy/compose.oracle.kotlin.yaml
```
- `rollback-go.sh`는 compose가 Kotlin 서버(`JAVA_OPTS`, Go가 아닌 이미지)인지, 이미지가 VM에 있는지, dry-run이 server만인지 본 뒤 `up -d --no-build --no-deps --wait --wait-timeout 300 server`, healthy·`/api/health/ready`·모드 줄(`auth=FIREBASE, push=FCM`)·ERROR 수를 보고 `current`를 옮긴다. Kotlin은 기동 때 자기 Flyway로 기록을 검증한다(적용할 것 없음).
- `.env`의 `SERVER_GO_IMAGE`는 남겨도 된다(Kotlin compose는 읽지 않음). 원래대로 하려면 `.env.bak-<ID>`를 `cp -p`로 되돌린다.
- **얼린 compose로 롤백하면 `current`는 Go release(`<ID>`)를 가리킨 채 남는다**(그 release의 `compose.oracle.yaml`은 Go 서버다. 스크립트도 `NOTE`로 알린다). 그 뒤에는 `current`의 compose로 server를 `up`하지 않는다(위 "검증·자원 예산"의 `dc`도 `current`를 쓰므로 server에는 쓰지 않는다). 다음 작업 전에 Kotlin compose를 실은 release를 새로 만들어 `current`를 옮기거나, 다시 전환한다.
- **관찰 기간(S8, 4주)에는 이전 Kotlin release 폴더(지금 `20261221T042002Z`)를 지우지 않는다.** 전환은 server만 다시 만들므로 caddy(`Caddyfile`, `web/dist`)와 backup(`backup/` 스크립트)은 그 폴더를 bind mount 원본으로 계속 쓴다. 지우면 다음에 그 컨테이너가 다시 만들어질 때 깨지고, 첫 번째 롤백 명령도 쓸 수 없다. 그 폴더를 정리하는 것은 caddy·backup을 새 release로 다시 만든 뒤다.
- 롤백 뒤에 다시 전환할 때는 원인을 고친 커밋으로 새 ID부터 다시 한다.

**롤백 실패**(`cutover-go.sh`가 `ROLLBACK FAILED`로 끝남(종료 3), 또는 손으로 돌린 `rollback-go.sh`가 실패). 롤백 중에도 Ctrl-C를 누르지 않는다(docker CLI가 신호를 받아 중간에 멈출 수 있음):
1. 어디서 실패했는지 본다: 출력과 `records/<UTC>-rollback-go.txt`의 `rollback-go: …` 줄(dry-run, 이미지 없음, healthy 안 됨, ready 실패 등), `docker ps -a --filter name=letsalarm-server`, `docker logs --tail 100 letsalarm-server-1`(화면에서만 보고 저장소·보고에 붙이지 않는다).
2. 원인이 일시적이면(시간 초과 등) screen 안에서 `rollback-go.sh <이전 release>`를 한 번 더 돌린다.
3. 그래도 Kotlin이 뜨지 않고 **방금 Go가 healthy였다면**(실패가 `up` 뒤의 확인이었던 경우) Go로 임시 복구한다:
   `docker compose -p letsalarm --env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env -f ~/letsalarm/releases/<ID>/deploy/compose.oracle.yaml up -d --no-build --no-deps --wait --wait-timeout 180 server`
   뒤에 `check-go.sh <ID> <그 up의 UTC 시각>`으로 상태를 보고, `current`는 옮기지 않는다. Go가 healthy가 된 적이 없었다면(`up` 실패) 이 길은 없다. DB는 전환에서 바뀌지 않았으므로 Kotlin 로그의 원인을 먼저 고친다.
4. 어느 경우든 바로 보고한다(실패한 줄, 지금 도는 서버 이미지, `current`).

끝나면: 위 "현재 상태"와 운영 기록 (21)을 쓴다(release, 이미지, 시각, 중단 시간, dump 이름, 확인 결과, 메모리).

## postgres `init: true` — 준비만 (2026-12-21, 브랜치 `pg-init`, 배포하지 않음, 시점은 따로 정함)

- **바뀐 것**: `deploy/compose.yaml`의 postgres에 `init: true`를 넣었다. PID 1은 docker-init이 되고 postmaster는 그 자식이 된다.
- **까닭**: `compose.yaml`의 postgres는 PID 1이고 pgBackRest `archive-async=y`다. archive-push가 띄운 비동기 프로세스는 부모가 끝나면 고아가 되어 postmaster 밑으로 들어간다.
  그 프로세스가 0·1이 아닌 코드로 끝나면(stanza 없음 103, 저장소 연결 실패 등) postmaster는 이를 백엔드 충돌로 본다. 그러면 모든 연결을 끊고 다시 초기화한다.
  CI server-go 스모크(arm64, 2026-12-21)에서 이 현상을 확인했다: `server process (PID …) exited with exit code 103` → `terminating any other active server processes`.
  docker-init은 고아 프로세스를 조용히 거두고, 이미지의 STOPSIGNAL(SIGINT, fast shutdown)은 postmaster에 그대로 넘긴다(LXC에서 `postgres:17.5-bookworm --init`으로 확인: PID 1 `docker-init`, postmaster PID 7, `docker stop`은 정상 종료·exit 0).
- **영향 범위**: 이 브랜치가 바꾸는 것은 `compose.yaml`(개발·리허설·CI)뿐이다. **지금 운영(oracle, `compose.oracle.yaml`)은 archive와 pgBackRest가 없어 이 문제가 없고, 이 브랜치는 그 파일을 건드리지 않는다.**
  oracle에서 PITR을 켤 때(`compose.oracle.yaml` 머리 주석 1~4) postgres에 `init: true`를 함께 넣는다. 그 전에 운영 postgres에 먼저 넣기로 정해도 아래 절차를 쓴다.

운영 적용 절차(사용자가 시점을 정한 뒤 조용한 시간에, 새 release 경로 `<R>`, 이전 release `<P>`):

1. 사전 확인: `<R>`의 compose로 `config --quiet`. 설정 해시를 비교해 postgres만 바뀌었는지(`init`만) 본다. 서비스를 지정한 dry-run `up -d --no-build --no-deps --dry-run postgres`에 postgres만 나와야 한다.
   esphome·arcane·sikr-* 등 다른 컨테이너의 ID·StartedAt·RestartCount와 22/111/3552/6052/6055를 적어 둔다.
2. DB 백업: `dc exec -T backup /bin/sh /scripts/backup-once.sh`, 새 dump를 `sha256sum -c`로 확인한다(위 “일일 백업·복원”). PITR이 켜져 있으면 `dc exec -T pgbackrest pgbackrest check`도 통과해야 한다.
3. postgres만 다시 만들기: `docker compose -p letsalarm --env-file ~/letsalarm/.env --env-file ~/letsalarm/firebase.env -f <R>/deploy/compose.oracle.yaml up -d --no-build --no-deps --wait --wait-timeout 180 postgres`.
   postgres가 다시 뜨는 동안(수 초~수십 초) API는 오류나 503을 낸다. 확인할 것: `docker inspect -f '{{.HostConfig.Init}}' letsalarm-postgres-1`이 `true`, 컨테이너 안 PID 1이 `docker-init`, 데이터 볼륨은 같은 것.
4. server 재연결과 health: server는 다시 만들지 않는다(Hikari가 새로 붙는다). `/api/health/ready`가 `ready`, server 로그에 재시작 순간의 연결 끊김 말고 ERROR가 없어야 한다. backup은 healthy를 유지해야 한다.
5. pgBackRest archive 확인(PITR이 켜진 경우만): `dc exec -T pgbackrest pgbackrest check`가 통과하고, postgres 로그에 `archive command failed`·`terminating any other active server processes`가 없어야 한다.
6. 사후 비교와 기록: 1에서 적은 다른 컨테이너·포트·네트워크가 그대로인지 보고, `current`를 `<R>`로 바꾼 뒤 운영 기록 (N)을 남긴다.

롤백: `<P>`의 compose로 3번과 같은 명령(`--no-deps … postgres`)을 실행해 init 없는 postgres로 다시 만들고, `current`를 `<P>`로 돌린다. 데이터 볼륨과 스키마는 그대로라 dump 복원은 필요 없다. 2번 dump는 확인이 끝날 때까지 지우지 않는다.
server-go 브랜치의 CI 스모크 덧붙임(`.github/ci/compose.smoke.yaml`)은 이 변경이 master에 들어가 필요 없어져 지웠다(2026-12-22, `server-go-g3`). 충돌 재시작 검사는 스모크에 남아 있다.

## 업데이트·롤백

Go 서버로 바꾸는 전환과 그 롤백은 위 "Go 서버 전환 런북"이다. 아래는 Kotlin 서버 release의 방법이다.

- 업데이트: 로컬 빌드/테스트→새 release 전송→VM 런타임 이미지 빌드→수동 백업→새 이미지 태그와 새 실제 release 경로로 `up -d --no-build --no-deps --wait server`, 이어서 `… caddy backup`(알려진 제약)→검증→current 교체.
  - 스키마 변경 확인: VM에 unzip이 없으므로 python3 zipfile로 이전/새 `lib/server.jar`의 `db/migration/*.sql` 목록·해시를 비교한다.
  - **Firebase SDK 업그레이드 체크리스트**: firebase-admin·google-api-client·google-http-client(jackson2 포함)·google-oauth-client 중 하나라도 버전이 바뀌면
    [m3-verification 11.1](../docs/m3-verification.md) 소스 대조(호출 순서·예외 래핑·HTTP 오류 변환)를 새 버전 태그로 다시 한다.
    이어서 11.2 분류표와 `FirebaseRuntimeTest`의 기대값을 갱신하고, jdeps 누락 참조와 installDist lib(`BoundaryTest`)를 다시 확인한 뒤 배포한다.
  - SERVER_IMAGE 교체 전 `cp -p .env .env.bak-<UTC-ID>`(600 유지), 이후 `sed -i 's|^SERVER_IMAGE=.*|SERVER_IMAGE=letsalarm-server:<UTC-ID>|'`.
  - postgres 정의가 같아도 Compose v5.6.1부터는 서비스를 지정하지 않은 `up`이 postgres를 재생성한다(알려진 제약). 그래서 서비스를 지정해 올리고, dry-run에 postgres가 없는지 본다. 기존 서비스(esphome/arcane) ID·StartedAt·RestartCount와 22/111/3552/6052/6055를 전후 비교한다.
- server/backup/Caddy 설정과 bind source가 바뀌면 해당 앱 컨테이너만 재생성한다. 기존 서비스에는 명령을 실행하지 않는다.
- 롤백: 이전 이미지 태그를 `.env`의 SERVER_IMAGE에 복원(`.env.bak-<배포 ID>`)하고 이전 release의 compose로 `up -d --no-build --no-deps --wait server`, 이어서 `… caddy backup`, current 교체, health/웹/DB 확인.
  `dc` 함수는 쓰지 않고 env 파일을 명시한다. `firebase.env`는 되돌릴 release가 Firebase 모드를 지원할 때만 붙인다(`20261018T160217Z` 이후).
  정확한 명령은 "운영 Firebase 모드 전환 → 되돌리기"에 있다.
- Flyway는 자동 down-migration을 하지 않는다. 비호환 DB 변경이 있으면 이미지 롤백만 하지 말고 사전 백업을 별도 DB로 복원해 호환성을 확인한다.
- 이전 release/image와 검증된 backup은 롤백 검증 전 유지한다. Docker 전역 prune/호스트 볼륨 rollback 금지.

## 완전 제거 절차 (이번 배포에서는 실행하지 않음)

제거 요청 시 필요한 dump를 별도 안전한 위치에 확보하고 이름/라벨이 letsalarm인지 확인한 뒤 실행한다.

```bash
# 현재 release로 정의한 dc 함수만 사용한다. 다른 Compose 프로젝트를 대상으로 하지 않는다.
dc down --volumes
# letsalarm_default, letsalarm_postgres_data, letsalarm_caddy_data가 제거됐는지 확인한다.
# 사용하지 않는 letsalarm-server:<해당 release> 태그만 docker image rm으로 제거할 수 있다.
# 공유 JRE/PostgreSQL/Caddy 이미지와 기존 서비스 이미지는 지우지 않는다.
# 마지막 명령은 release/.env/백업/기록을 모두 영구 삭제한다.
test "$base" = "$HOME/letsalarm" && rm -rf -- "$base"
```

호스트 Docker 그룹·기존 서비스·방화벽·다른 디렉터리는 제거 절차에서도 자동으로 변경하지 않는다.

## M3 재배포 체크리스트 (사용자 승인 후) — 2026-10-18 1~4 수행

V2에서 **M0(V1)로** 롤백할 때는 이미지만 되돌리면 안 된다. M0 서버는 V2에서 제거된 `outbox`를 쓰기 때문이다. server/backup을 중지하고 배포 직전 dump를 복원한 뒤 이전 이미지와 release로 올린다([일일 백업·복원](#일일-백업복원), [업데이트·롤백](#업데이트롤백)). V1·V2가 동일한 release 사이의 롤백과 구분한다.
`docker compose exec -T`는 원격 셸의 stdin을 소비한다. ssh heredoc으로 스크립트를 넘기면 뒷부분이 사라지므로 스크립트 파일을 쓰거나 `</dev/null`을 붙인다.

1. VM `.env`(600)에 새 비밀 추가: `APP_MASTER_KEY`(`python3 -c 'import base64,secrets;print(base64.b64encode(secrets.token_bytes(32)).decode())'`를
   VM에서 생성, 출력/복사 금지). 이 키가 바뀌면 세션·초대·푸시 토큰 암호화가 모두 무효가 되므로 VM 밖(오프라인)에도 보관한다.
2. 인증/전송: Firebase 서비스 계정 키가 준비되기 전에는 `AUTH_VERIFIER=disabled`, `PUSH_SENDER=disabled`(기본값). 로그인 API는 503
   `AUTH_NOT_CONFIGURED`, health/ready·웹 정적 파일은 정상. 키가 준비되면 `FIREBASE_CREDENTIALS_B64`(키 JSON base64, 600 env 파일)와
   `AUTH_VERIFIER=firebase`, `PUSH_SENDER=fcm`, `FIREBASE_PROJECT_ID`를 설정한다. `dev-insecure`는 `DEPLOY_ENV=production`에서 기동 거부.
   2026-10-18 16:04 UTC부터 Firebase 모드로 운영 중이다(현재 release `20261018T223644Z`). 키는 VM `~/letsalarm/firebase.env`(600)에 있다(아래 "운영 Firebase 모드 전환").
   **`20261018T084254Z` 및 그 이전 이미지**는 jackson2가 없어 Firebase 모드로 기동하지 못한다. 그 이미지로 되돌릴 때는 `firebase.env`를 빼야 한다.
   DB 복원 없이 돌아갈 수 있는 것은 정확히 `20261018T084254Z`뿐이고, 그보다 이전 M0 release는 V2 이전 dump 복원이 필요하다(아래 "되돌리기", m3-verification 11.4).
3. Flyway V2는 M0 `outbox` 테이블(제품 데이터 없음)을 제거하고 핵심 스키마를 만든다. 배포 전 수동 백업(`backup-once.sh`)을 받는다.
   `backup-once.sh`의 스키마 확인은 `public.users` 기준으로 바뀌었다(V2 이후).
4. healthcheck가 `/api/health/ready`(DB+LISTEN 연결)로 바뀌었다. `revocations` 볼륨(외부 철회 원장 sink)이 추가됐다.
5. PITR(pgBackRest) 이미지는 아직 oracle 구성에 넣지 않았다. VM은 런타임 전용(빌드 금지)이므로 CI buildx의 arm64
   `deploy/postgres-pitr.Dockerfile` 이미지를 digest로 가져오는 경로와 OCI Object Storage 자격증명이 준비된 뒤 별도 승인으로 전환한다.

## Linux 저장소 (apt·rpm) — 2026-12-09, 브랜치 `linux-repo`, **2026-12-09 04:20 UTC 운영 배포(데스크톱 0.1.1) — 운영 기록 (15)**, 0.1.2 2026-12-21 — 운영 기록 (18)

설계는 [m10-linux-plan 6.1](../docs/m10-linux-plan.md), 로컬 검증은 [m10-linux-verification](../docs/m10-linux-verification.md) 1절.

- 주소: `https://larmu.app/apt`(apt), `https://larmu.app/rpm`(dnf), `https://larmu.app/updates/linux.json`(앱의 “새 버전이 있어요”).
- Caddy(`Caddyfile` `@linux_repo`): 세 경로를 `/linux-repo`의 정적 파일로만 답한다. 목록 없음, 없는 파일·디렉터리는 앱 화면이 아니라 404, CSP 없음, `nosniff`, Content-Type 고정.
  캐시는 `pool/`·`by-hash/`·`packages/`·`repodata/<해시>-…` 1년 immutable, 나머지(InRelease·Release·repomd.xml·서명·키·`linux.json`) `no-cache`. 터널 리스너에는 HSTS.
- compose(두 파일 같음): caddy에 `${LARMU_LINUX_REPO_DIR:-./linux-repo/empty}` → `/linux-repo` 읽기 전용 bind(`create_host_path: false`).
  **선택 값**: 없으면 release에 든 빈 `deploy/linux-repo/empty`를 붙여 세 경로가 404이고 다른 것은 그대로다(저장소와 무관한 배포에 영향 없음).
  값을 둘 때는 Docker가 root 소유로 만들지 않게 폴더를 미리 만들어 둔다(없으면 caddy가 뜨지 않음). release staging에 `deploy/linux-repo/empty/`를 꼭 넣는다.
- Cloudflare: `.deb`·`.rpm`은 기본 캐시 확장자가 아니어서 엣지가 캐시하지 않고 VM이 낸다. `.gz`는 우리 헤더(1년 또는 no-cache)를 따른다.
  트래픽이 늘면 `/apt/pool/*`·`/rpm/packages/*` Cache Rule(“Eligible for cache”, 원본 헤더 존중)은 사용자 콘솔 작업이다.

### 첫 배포 (사용자 승인 후, 서비스는 caddy만) — 2026-12-09 수행, 운영 기록 (15)

**먼저 버전을 올린다**: 첫 저장소 릴리스는 `desktopApp/build.gradle.kts`의 `appVersion`을 0.1.0에서 올린 뒤(예: 0.1.1) 빌드한 패키지로 한다.
0.1.0 그대로 내면 이미 0.1.0을 가진 사용자에게는 업데이트도 “새 버전이 있어요”도 뜨지 않고(같은 버전), 저장소의 불변 규칙 때문에
0.1.0-1이라는 이름은 다른 내용으로 다시 쓸 수 없다(배포된 0.1.0 deb와 내용이 다름).

```bash
# VM: 폴더(ubuntu 소유 755)와 .env 값. .env는 백업 후 한 줄만 더한다.
mkdir -m 755 ~/letsalarm/linux-repo
cp -p ~/letsalarm/.env ~/letsalarm/.env.bak-<UTC-ID>
echo 'LARMU_LINUX_REPO_DIR=/home/ubuntu/letsalarm/linux-repo' >> ~/letsalarm/.env
# 로컬 LXC: 저장소 폴더를 올린다. VM에는 rsync가 없고 호스트 패키지는 설치하지 않으므로 tar로 옆 폴더에 받은 뒤
# vm-sync.sh가 제자리에서 맞춘다(새 파일 먼저, 입구 파일은 이름 바꾸기로, 지울 것은 마지막에. 폴더 자체는 바꾸지 않는다: caddy의 bind).
tar -C ~/larmu-linux-repo -cf - . | ssh ubuntu@100.89.229.73 \
    'rm -rf ~/letsalarm/linux-repo.in && mkdir -m 755 ~/letsalarm/linux-repo.in && tar -xf - -C ~/letsalarm/linux-repo.in --no-same-owner'
ssh ubuntu@100.89.229.73 'bash -s' < deploy/linux-repo/vm-sync.sh
# VM: 이 Caddyfile·compose가 든 release로 caddy만 다시 만든다(dry-run에 postgres가 없어야 함).
docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$release/deploy/compose.oracle.yaml" up -d --no-build --no-deps --wait --wait-timeout 180 caddy
```

스모크(로컬 LXC): `curl -fsSI https://larmu.app/apt/dists/stable/InRelease`(200, `no-cache`), `…/apt/pool/main/l/larmu/<deb>`(200, 1년),
`…/rpm/repodata/repomd.xml`, `…/updates/linux.json`, `…/apt/`(404, 앱 화면 아님), 기존 `/`·`/api/health`·`/assets/*` 헤더 그대로.
깨끗한 컨테이너에서 `apt update`(`W:`/`E:` 없음)와 `dnf makecache`가 운영 주소로 성공하는지 본다.
되돌리기: 이전 release의 compose·Caddyfile로 `up … caddy`(이전 compose는 이 변수를 읽지 않으므로 `.env` 줄은 남겨도 된다).
저장소만 내리려면 `.env`의 `LARMU_LINUX_REPO_DIR` 줄을 지우고 `up … caddy`(빈 폴더, 404).

### 릴리스 (새 데스크톱 버전마다)

1. `desktopApp/build.gradle.kts` `appVersion`을 올리고 `larmu-heavy ./gradlew :desktopApp:packageDeb :desktopApp:packageRpm :desktopApp:packageChecksums`.
   rpm 도구는 시스템 것(`/usr/bin/rpmbuild`·`createrepo_c`, 이 LXC는 2026-12-09 `apt install rpm createrepo-c`)을 쓴다. 다른 곳에 있을 때만 `-Prpmbuild=<경로>`.
2. `deploy/linux-repo/publish.sh ~/larmu-linux-repo <deb> <rpm>`: rpm 서명, apt·rpm 색인과 서명, `updates/linux.json`, 최근 3개, 공개 키로 검증 뒤 교체.
   서명 키는 `~/.larmu-signing/`(LXC에만). 실패하면 폴더는 그대로다.
3. 위 `tar … | ssh …`와 `vm-sync.sh` 두 줄로 VM에 올린다(2026-12-09: VM에 rsync 없음, 처음 문서의 `rsync` 줄 대체). Caddy 재시작은 필요 없다.
4. 스모크: `InRelease`의 `Date`, `linux.json`의 버전, 새 `.deb`·`.rpm` 200.

같은 버전을 다른 내용으로 다시 내면 `publish.sh`가 거부한다(캐시가 1년이라). 잘못 낸 버전은 다음 버전으로 덮는다. 폴더를 통째로 이전 상태로 돌리려면
LXC의 `~/larmu-linux-repo`를 백업에서 되살려 같은 두 줄로 올린다(색인이 이전 버전을 가리키면 apt·dnf는 그대로 둔다. 내려가지는 않는다).

## Cloudflare Web Analytics — 공개 페이지만 (2026-12-03, 브랜치 `legal-analytics`, 2026-12-03 17:38 UTC 운영 배포 — 운영 기록 (14))

사용자 결정(2026-12-03): Cloudflare Web Analytics를 켠다. 쿠키 없는 방문 통계이고 개인정보처리방침 2, 6, 7, 9절에 적었다.

- **비컨**: 프록시된 zone의 자동 설정이라 Cloudflare 엣지가 HTML에 직접 넣는다. 2026-12-03 `https://larmu.app/`과 `/schedules` 응답 모두에서 확인했다(토큰 값은 기록하지 않음).
  - 모양: `<script type="module" src="https://static.cloudflareinsights.com/beacon.min.js/v<버전>" integrity="sha512-…" data-cf-beacon='{"version":…,"token":…,"r":1,"spa":2}' crossorigin="anonymous">`.
- **CSP**(`deploy/Caddyfile`): 공개 페이지(`site_headers`, 빌드의 `<경로>/index.html`이 있는 주소 = `SITE_PAGES`)에만 `script-src`에 `https://static.cloudflareinsights.com/beacon.min.js/` 하나를 더했다.
  - 경로: 공식 FAQ의 예는 `…/beacon.min.js`(경로 정확 일치)다. 자동 설정의 주소는 `/beacon.min.js/v<버전>`이라 끝 `/`(접두 일치)가 있어야 맞는다. 호스트 전체는 열지 않는다.
  - `connect-src`는 그대로다. 프록시된 사이트의 비컨은 같은 도메인의 `/cdn-cgi/rum`(엣지가 응답)으로 보내므로 `'self'`로 충분하다(Web Analytics FAQ, “Data origin and collection”). `cloudflareinsights.com`은 수동 스니펫용이라 더하지 않았다(오케스트레이터 제안과 다름, 최소 출처).
  - SRI는 Cloudflare가 `integrity`를 넣는다. 외부 스크립트라 nonce나 해시가 필요 없다.
- **앱 화면은 제외**(app.html의 모든 경로, 정적 파일): CSP가 계속 막는다.
  - 초대(`/invite#…`)와 PC 로그인(`/pair#…`) 토큰이 주소의 `#` 뒤에 있다. 비컨이 보내는 주소에 fragment가 들어가는지 공식 문서에 없다.
  - 로그인한 사람의 사용 기록은 방문 통계가 아니다(최소 수집).
- **e2e**(`web/e2e/caddy.spec.ts`, `LARMU_CADDY`):
  - 공개 페이지 12개 주소(두 리스너)의 CSP = 앱 CSP + 비컨 경로 하나, 앱 주소와 정적 파일은 앱 CSP.
  - 엣지 주입을 흉내 낸 브라우저 시험: 같은 모양의 태그(버전 경로, SRI, module)를 HTML에 넣으면 공개 페이지에서는 실행되고 `/cdn-cgi/rum` 보고도 막히지 않는다. 같은 호스트의 다른 스크립트는 막힌다. 앱 화면에서는 둘 다 막힌다.
- **사용자 콘솔 작업**(배포 뒤, 선택):
  - Cloudflare 대시보드 Web Analytics의 규칙으로 앱 경로를 측정에서 빼면 앱 화면의 CSP 위반 콘솔 오류도 사라진다. 하지 않아도 CSP가 막는다.
  - EEA, 영국, 스위스 방문자 제외를 켜는 것을 권한다(docs/legal/README 결정 9).
- **운영 확인**(배포 뒤, 끝 `/` 접두 경로 판단의 확인):
  1. 브라우저 개발자 도구를 연 채 `https://larmu.app/`, `/privacy/`, `/en/terms/`를 새로 고친다.
  2. 요소 탭에서 비컨 `<script src>`가 `https://static.cloudflareinsights.com/beacon.min.js/v<버전>` 모양인지 본다(Cloudflare가 경로를 바꿨다면 CSP를 다시 본다).
  3. 콘솔에 `Refused to load the script 'https://static.cloudflareinsights.com/…'`(CSP 위반)이 없고, 네트워크 탭의 `beacon.min.js/v…`가 200, `/cdn-cgi/rum`이 막히지 않는지 본다.
  4. 앱 `/schedules`에서는 같은 스크립트의 CSP 차단 1건이 콘솔에 남는 것이 정상이다(대시보드 규칙 전). 그 밖의 CSP 위반은 없어야 한다.
  5. 몇 분 뒤 Cloudflare 대시보드 Web Analytics에 방문이 잡히는지 본다.
  - 2나 3에서 막히면 비컨 주소를 그대로 적어 두고 `site_headers`의 경로를 고친 뒤 Caddy만 다시 올린다(앱 CSP는 건드리지 않는다).

## Google 로그인 도메인 — `larmu.app/__/auth` (2026-12-01, 배포 전)

웹 Google 로그인 창에 Firebase 프로젝트 주소(`letsalarm-dev.firebaseapp.com`)가 그대로 보였다. Firebase의 [리디렉션 권장안](https://firebase.google.com/docs/auth/web/redirect-best-practices) 3번(자체 도메인에서 `/__/auth` 프록시)을 따라 auth 도메인을 `larmu.app`으로 옮긴다.

- **Caddy**: `/__/auth/*`와 `/__/firebase/*`를 `https://{$LARMU_FIREBASE_AUTH_UPSTREAM}`(Firebase Hosting)으로 프록시한다.
  - `Host`는 업스트림 호스트로 바꿔 보낸다.
  - 세션 쿠키, `CF-Connecting-IP`, `X-Forwarded-*`, `Forwarded`는 보내지 않는다. 응답에는 `X-Content-Type-Options: nosniff`를 붙인다. `..`로 이 경로를 벗어나는 요청이 Firebase로 가지 않는지 Caddy e2e가 확인한다.
  - 이 경로에는 `web_headers`(CSP 등)를 붙이지 않는다. 핸들러 페이지가 자체 스크립트와 정책을 쓰기 때문이다. 캐시 헤더도 업스트림 것을 그대로 쓴다.
  - 터널 리스너(`:8081`)의 HSTS는 이 경로에도 붙는다. 다른 경로는 바뀌지 않는다. Caddy e2e가 모의 업스트림으로 이것을 확인한다.
- **`.env`**: 새 필수값 `LARMU_FIREBASE_AUTH_UPSTREAM=letsalarm-dev.firebaseapp.com`이 생겼다. 없으면 `compose config`와 `up`이 멈춘다.
  - `LARMU_FIREBASE_AUTH_DOMAIN`은 웹 빌드와 같은 값인 `larmu.app`으로 바꾼다.
  - CSP `frame-src https://larmu.app`은 larmu.app에서는 `'self'`와 같다. 하지만 Tailscale 주소(`http://100.89.229.73`)에서는 다른 출처라 변수와 함께 남긴다.
- **웹 빌드**: release worktree에서 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app pnpm -C web build:release`로 빌드한다(배포 빌드, “빌드와 배포”). 셸 환경변수가 `web/.env.local` 값보다 우선한다. 로컬 개발의 `.env.local`은 그대로 둔다.
  - 로컬에서 auth 도메인을 `localhost:<port>`로 시험하려면 `VITE_FIREBASE_AUTH_UPSTREAM`을 함께 준다. 그러면 dev 서버와 preview도 같은 경로를 프록시한다(`web/vite.config.ts`). 그 출처의 `/__/auth/handler`는 승인된 리디렉션 URI에 있어야 한다.

### 로그인 방식 2 — 브라우저의 Google 계정 선택 창(FedCM)과 랜딩의 Google 버튼 (2026-12-09, 브랜치 `web-fedcm`, **2026-12-09 04:38 UTC 운영 배포(랜딩 버튼 꺼짐) — 운영 기록 (16)**)

사용자 결정(2026-12-09, “다 넣어보죠”)으로 세 가지를 더했다. 서버는 바뀌지 않는다. 받은 Google ID 토큰은 Firebase `signInWithCredential(GoogleAuthProvider.credential(token))`로 Firebase ID 토큰이 되고, 이후는 예전과 같은 `POST /sessions/web`이다. Firebase는 메모리 지속성이고 토큰을 읽은 즉시 로그아웃한다. 웹은 토큰을 저장하지 않는다.

**1. 랜딩 왼쪽의 Google 버튼 (GIS 개인화 버튼) — 빌드 플래그 `VITE_LANDING_GIS=1`일 때만, `legal-b` 병합 뒤 첫 웹 배포부터 켬**

- **켜기(사용자 결정 2026-12-09)**: 방침 개정 B를 공지 없이 지금 판에 넣고(docs/legal/README.md 결정 12, 13), 그 판을 내보내는 웹 배포부터 `VITE_LANDING_GIS=1`로 빌드한다. EEA, 영국, 스위스 방문자도 따로 처리하지 않는다(위험 수용). 순서는 위 “웹 배포 절차 — 랜딩 Google 버튼 켜기와 방침 시행일”. 플래그 자체는 남겨 둔다(끄려면 빼고 빌드). 아래는 켜기 전 기록이다.
- **기본 꺼짐(2026-12-09 리뷰 반영, 오케스트레이터 결정, 위 결정으로 끝남)**: 켜면 첫 페이지를 열기만 해도 Google에 IP·브라우저 정보·출처가 간다. 지금 개인정보처리방침은 Google에 가는 정보를 “로그인 때”로만 적는다. 그래서 방침 개정 초안(docs/legal/README.md “대기 중 개정” B)을 사용자가 정할 때까지 끈다. 꺼진 빌드는 랜딩에 버튼 마크업이 없고, referrer는 예전처럼 `no-referrer`이며, 랜딩 스크립트에 버튼 코드가 들어가지 않는다(빌드에서 빠짐). 그래서 Google에 스크립트·프레임·FedCM 조회를 하나도 하지 않는다(Caddy e2e·landing e2e로 확인). 개발 서버는 목(`?mock=`)을 위해 마크업을 늘 넣지만, 실제 Google 경로는 플래그를 따른다.

- **종류 결정**: One Tap이 아니라 GIS `renderButton`의 개인화 버튼(“OO(으)로 계속”)이다. 근거는 Google 문서다.
  - FedCM One Tap은 브라우저가 위치를 정한다. [FedCM 이전 가이드](https://developers.google.com/identity/gsi/web/guides/fedcm-migration): “The browser controls the size and position of user prompts, custom positions for One Tap on Desktop are not supported.” 그래서 페이지 왼쪽에 둘 수 없다. `use_fedcm_for_prompt`는 이제 “deprecated and will be ignored”다([JS 참조](https://developers.google.com/identity/gsi/web/reference/js-reference)).
  - 개인화 버튼은 서드파티 쿠키가 막히면 FedCM 버튼이 켜져 있어야 이름이 보인다([개인화 버튼 가이드](https://developers.google.com/identity/gsi/web/guides/personalized-button): “Third-party cookie is blocked, and FedCM version of button is not enabled”면 안 보임). 그래서 `use_fedcm_for_button: true`(Chrome 데스크톱 125+, Android 128+)로 켰다. 누르면 브라우저 계정 선택 창이 뜬다. 다른 브라우저는 GIS 팝업이다. `button_auto_select`와 `auto_select`는 끈다(누르지 않으면 로그인하지 않음).
  - 버튼 모양은 Google 흰 알약(`outline`, `pill`, `continue_with`, `large`), 폭은 열 너비(200~400px), 언어는 페이지 언어(zh-Hans·zh-Hant는 `zh_CN`·`zh_TW`)다.
- **위치**: 넓은 화면은 히어로 왼쪽 열 제목 아래, 좁은 화면은 Play 배지와 “웹에서 일정 관리” 아래다. 로그인 화면처럼 무료 플랜 웹 로그인 한도 문구(`web.login.limit`)가 버튼 바로 앞에 있다(FR-031).
- **보이는 조건**: 빌드에 `VITE_LANDING_GIS=1`과 `VITE_GOOGLE_CLIENT_ID`가 있고, 보안 컨텍스트이고(Tailscale HTTP 주소는 아님), 인앱 브라우저가 아니고, 랜딩의 로그인 확인이 “로그인 안 됨”(또는 답 없음)일 때다. 로그인돼 있으면 예전처럼 `/schedules`로 간다. Google이 5초 안에 버튼 프레임을 그리지 않으면(출처 거부, 차단) 숨긴다. 페이지의 로그인 링크는 그대로다.
- **불러오는 것**: 로그인 안 됨이 확인된 뒤에만 랜딩 로그인 코드(작은 청크 셋)와 Google 스크립트를 싣는다. API 클라이언트(zod)와 Firebase는 Google이 자격 증명을 넘긴 뒤에 싣는다. React와 앱 코드는 싣지 않는다.
- **흐름**: 자격 증명(이 버튼 nonce 확인, 1회) → Firebase → 쿠키 확인(그사이 다른 탭이 로그인했으면 그 세션으로 앱) → `POST /sessions/web` → 세션 힌트 `in`, 다른 탭에 알림(`larmu:session`), 앱으로(`location.replace('/schedules')`).
  - 앱에 넘기는 것은 이 로그인 응답만 아는 것뿐이다. 로그아웃시킨 이전 브라우저(`replaced[]`, FR-031 띠)와 계정을 새로 만들었는지다. sessionStorage `larmu:landingSignIn`에 두고, 앱이 1분 안에 한 번 읽고 지운다. 쿠키의 계정과 같을 때만 쓴다. 토큰은 없다.
  - 다른 계정 데이터 정리(`welcomeAccount`, W13)는 로그인한 탭인 랜딩이 앱을 열기 전에 한다. 인계 기록(sessionStorage 차단, 1분 초과)과 무관하다. 설정 키는 바로 지우고, 회차 원장은 최대 1.5초 기다린다. 인계 기록이 있으면 앱이 한 번 더 한다(같은 결과, 페이지 이동으로 끊긴 경우 대비). React 없이 쓰려고 `session/welcomeAccount.ts`로 뺐다.
  - 가입 대화상자가 열려 있는 동안 버튼은 쉰다(`data-busy`, `inert`, 다른 자격 증명 무시). 대화상자가 닫히면 풀린다. nonce는 자격 증명을 받으면 바로 쓴 것으로 하고, 버튼을 다시 그리지 않는다(앱이나 가입으로 넘어가는 중). 로그인이 이 페이지에서 끝나면(실패, 취소) 새 nonce로 다시 그린다(`renew`). nonce가 맞지 않는 자격 증명은 바로 새 nonce로 다시 그린다.
  - Google 계정에 Larmu 계정이 없으면(`ENROLLMENT_REQUIRED`) 랜딩에서 가입 대화상자를 연다. 앱 가입 단계와 같은 필드·문구(`web.signup.*`)이고, 약관·방침은 새 탭으로 연다. 토큰은 이 페이지 메모리에만 있고, 취소하면 버린다.

**2. 로그인 화면 “Google로 계속하기” → 브라우저 계정 선택 창 (FedCM 직접 호출)**

- **방법 조사**:
  - GIS의 `use_fedcm_for_button`은 GIS가 그린 버튼에만 적용된다. GIS에는 우리 버튼에서 FedCM 버튼 흐름을 여는 호출이 없다(JS 참조, 이전 가이드).
  - `navigator.credentials.get({identity})`로 Google을 직접 부르는 방식은 Google 문서에 없다. Chrome 문서는 “A relying party cannot use FedCM independently. If you are an RP, you can ask your IdP to provide instructions.”([FedCM 개요](https://developer.chrome.com/docs/identity/fedcm/overview))라고 하고, IdP가 SDK로 배포하길 권한다. 금지 문구는 없다.
- **결정**: 버튼 디자인 유지가 우선이므로 직접 호출한다. 다만 형식은 Google 자체 라이브러리를 따른다. `https://accounts.google.com/gsi/client`(2026-12-09판)의 버튼 흐름이 보내는 요청과 같다.
  - `configURL`: `https://accounts.google.com/gsi/fedcm/config/active.json`
  - `params`: `{response_type:'id_token', scope:'email profile openid', ss_domain:<origin>, nonce}`, 공급자 `nonce`, `fields:['name','email','picture']`
  - `mode:'active'`(GIS와 같이 Chromium 131+), `mediation:'required'`, `context:'signin'`
  - 응답은 GIS처럼 `JSON.parse(token).id_token`, 아니면 토큰 그대로 읽는다.
  - 비공식이라 바뀔 수 있다. 그래서 아래 대체 규칙과 7일 멈춤을 뒀다.
- **대체(2026-12-09 운영 실측 뒤 개정, 오케스트레이터 결정, 브랜치 `fedcm-dismiss`)**:
  - 미지원이면 바로 리디렉션이다. Chromium 131 미만, `IdentityCredential` 없음(Firefox·Safari·Brave 기본), 비보안 컨텍스트가 해당한다. 인앱 브라우저는 원래처럼 실제 브라우저 안내다.
  - **운영 실측(VM 실제 Chrome 158)**: 계정을 고르면 `POST /sessions/web` 201 뒤 `/schedules`로 정상이다. 그런데 사용자가 창을 닫으면 Chrome이 `NetworkError` “Error retrieving a token.”을 준다. 첫 판정(`AbortError`만 취소, 그 밖은 고장)은 이것을 고장으로 봐서, 닫았는데 같은 누름에서 Google 페이지로 보내고 7일 표시를 남겼다.
  - **한계**: 브라우저는 닫은 경우와 창을 못 띄운 경우(설정에서 꺼짐, 쿨다운, Google 설정·계정 조회 실패)를 같은 `NetworkError`로 거절한다. FedCM 명세는 이유를 알려 주지 않고, web-platform-tests도 대화상자 취소 뒤와 계정이 없을 때 모두 `NetworkError`를 기대한다. 창이 떴는지 알려 주는 API도 없다.
  - **판정**:
    - 닫음 또는 실패: `NetworkError`, `NotAllowedError`, `AbortError`. “로그인을 마치지 않았어요.”를 보이고 리디렉션하지 않는다. **이 탭에서만** 다음 누름이 리디렉션이다(sessionStorage `larmu:fedcmSkip` = `1`, 새로 고쳐도 이 탭이면 유지, 새 탭은 다시 창). 이 탭에서 세션이 생기면(어느 방법으로든 로그인) 지운다. 그래서 로그아웃 뒤 누름은 다시 창이다. 7일 표시는 남기지 않는다.
    - 확실한 고장(같은 누름에서 바로 리디렉션 + 7일): 응답이 왔는데 쓸 수 없음(null, 토큰 없음, 형식 불일치, nonce 불일치), 브라우저가 요청 형식을 거부(`TypeError`), Firebase의 토큰 거부(`auth/invalid-credential`·`auth/invalid-idp-response`·`auth/missing-or-invalid-nonce`), 그리고 아래 “연속 2회”.
    - 연속 2회(**데스크톱에서만**): 이 브라우저에서 `NetworkError`·`NotAllowedError`가 **창이 안 뜬 것으로 보이는 채** 24시간 안에 연달아 두 번이면 고장이다. 첫 번째는 `larmu.fedcm = miss2:<ms>`만 남긴다(두 번째는 보통 다른 탭이다. 같은 탭은 이미 리디렉션). 이미 7일 표시(`off2`)가 살아 있으면 `miss2`로 덮지 않는다.
    - 데스크톱 판정(오케스트레이터 결정 2026-12-09, `missesCounted`): 클라이언트 힌트가 모바일이 아니고(`userAgentData.mobile`), 주 입력이 hover 되는 정밀 포인터(`matchMedia('(hover: hover) and (pointer: fine)')`)일 때만 센다. 근거: 데스크톱의 선택 창은 페이지 위 대화상자라 페이지 포커스를 가져가고(`blur`), 사람이 닫기까지 시간이 든다. 휴대폰·태블릿은 같은 창 안의 시트라 `blur`가 확실하지 않고, 느린 기기와 빠른 손가락이 1초 근사를 흐린다. 그래서 그 밖의 환경(모바일, `matchMedia` 없음)에서는 세지 않는다. 닫음이든 실패든 한 줄과 이 탭의 다음 누름 리디렉션뿐이고 7일은 없다.
    - “창이 안 뜬 것으로 보임”의 근사(근거): 페이지가 묻는 동안 포커스를 잃으면(`blur`, 창이나 Google 로그인 창이 포커스를 가져감) 떴다고 본다. 그렇지 않고 거절이 **1초(`QUICK_MS`) 안**에 오면 안 떴다고 본다. 창이 뜨는 데 시간이 걸리고 사람이 닫는 데 또 걸리기 때문이다. 경과 시간은 단조 시계(`performance.now()`)로 재고, 표시에 남기는 시각만 벽시계다(묻는 사이 시계를 바꿔도 판정이 흔들리지 않는다). Chrome은 실패를 일부러 늦게 알릴 수 있어서, 고장이 닫음처럼 보일 수 있다. 그 경우는 안전한 쪽이다(한 줄 뒤 이 탭의 다음 누름은 리디렉션). 반대로 데스크톱에서 1초 안에 닫은 사람이 두 번 연달아 잡히면 7일 리디렉션이다(첫 배포와 같은 경험, 막힘 없음).
    - 연속이 끊기는 경우(`miss2` 지움, 모든 환경): **창이 뜬 것이 보이면 거절 종류와 무관하게 끊는다.** 창으로 로그인, 묻는 동안 포커스를 잃은 거절(어떤 종류든), `IdentityCredentialError`(Google이 창 안에 낸 오류라 창이 뜬 것이다), 1초 이상 걸린 `NetworkError`·`NotAllowedError`가 해당한다. 포커스를 잃지 않은 `AbortError`, 오프라인, 그 밖의 알 수 없는 거절은 연속을 바꾸지 않는다.
    - 그 밖의 거절(`IdentityCredentialError`, 알 수 없는 오류)과 Firebase의 다른 거절(`auth/user-disabled` 등)은 “로그인하지 못했어요…”를 보이고 이 탭의 다음 누름은 리디렉션이다. 7일 없음.
    - 거절 때 오프라인이면 네트워크다(한 줄, 다음에도 창).
  - **이전 값**: 첫 배포(운영 기록 (16))의 `off:<ms>`는 닫기로 남은 것인지 고장으로 남은 것인지 구분할 수 없다. 키 이름은 처리방침 9절 표에 있으므로 바꾸지 않고, 값 형식에 버전을 붙였다(`off2:<ms>`, `miss2:<ms>`). 옛 `off:` 값은 읽지 않으므로 배포 뒤 바로 다시 창을 묻는다. 옛 값은 이 브라우저가 키를 다시 쓸 때 덮인다.
  - 7일 표시는 지금부터 최대 7일만 믿는다(`until - now <= 7일`). 그보다 먼 값(시계를 되돌림, 손댄 값)은 무시해서 창이 영영 막히지 않는다.
  - 창은 누름 안에서 바로 연다(active 모드는 사용자 활성화가 필요하다). 고른 계정이 쓰이기 전에 쿠키를 다시 확인한다. 그사이 다른 탭이 로그인했으면 그 세션을 쓴다.
- **재로그인·재확인**: 401 대화상자의 “다시 로그인”과 내보내기·삭제 전 재확인은 지금처럼 Firebase 팝업이다.

**3. 공통**

- **nonce**: GIS와 FedCM 모두 요청마다 32바이트 난수를 쓴다. ID 토큰의 `nonce`가 그 값일 때 한 번만 쓴다. Firebase의 Google 자격 증명은 nonce를 검사하지 않아서 웹이 검사한다.
- **CSP**(Caddyfile 헤더 조각만 바꿈. 같은 파일의 `/apt`·`/rpm` 작업(linux-repo)과 겹치지 않게 했다)
  - 앱(`web_headers`): `connect-src`에 `https://accounts.google.com/gsi/`만 더했다. FedCM 설정 파일 요청은 페이지 CSP의 connect-src 검사를 받는다(이전 가이드의 오류 예: “Refused to connect to …/gsi/fedcm.json”). 앱에는 Google 스크립트·프레임·인라인 스타일이 없다.
  - 공개 페이지(`site_headers`): Google [CSP 안내](https://developers.google.com/identity/gsi/web/guides/get-google-api-clientid)대로 `script-src …/gsi/client`, `style-src …/gsi/style`, `frame-src …/gsi/`를 더했다. 여기에 `style-src 'unsafe-inline'`도 더했다.
  - `'unsafe-inline'`을 쓴 이유: gsi/client가 `<style id="googleidentityservice_button_styles">`를 넣고, 페이지 안 버튼 HTML에 style 속성(폭, 로고 clip-path)을 쓴다. 운영 기록 (9)의 콘솔 오류 4건이 이것이다. `<style>`은 같은 id 요소가 있으면 건너뛰고 스크립트 nonce를 따르지만, style 속성은 nonce로 허용할 수 없다. 해시도 폭마다 값이 달라 쓸 수 없다.
  - 공개 페이지는 빌드 때 만든 우리 글뿐이다. 계정 데이터나 사용자 입력이 없어 스타일 주입 표면이 없다. 정책 페이지도 같은 조각을 써서 같은 허용을 받지만 Google을 싣지 않는다. 앱은 `style-src 'self'` 그대로다.
- **Referrer**: Caddy 헤더는 모든 경로 `no-referrer` 그대로다. 랜딩 버튼을 켠 빌드(`VITE_LANDING_GIS=1`)에서만 랜딩 HTML이 `<meta name="referrer" content="strict-origin">`으로 문서 정책을 바꾼다(꺼진 빌드는 `no-referrer`). GIS가 referrer로 페이지 출처를 확인하기 때문이다. Google 권장값 `strict-origin-when-cross-origin`과 교차 출처 동작이 같고(출처만), 운영 (9)에서 `strict-origin`으로 GIS가 동작했다. 정책 페이지와 앱은 `no-referrer`다. FedCM 요청은 브라우저가 referrer 없이 보낸다(Origin만).
- **빌드**: `VITE_GOOGLE_CLIENT_ID`에 Firebase가 만든 Web OAuth 클라이언트 ID(공개값)를 release 빌드 셸이나 `web/.env.local`에 넣는다. 없으면 둘 다 꺼진다. 랜딩 버튼은 없고, 로그인 버튼은 리디렉션만 한다(지금 운영과 같다). 랜딩 버튼은 여기에 더해 `VITE_LANDING_GIS=1`이 있어야 켜진다(배포 빌드는 `legal-b` 병합 뒤부터 켠다, 위 “웹 배포 절차”).
  - CSP(`site_headers`)는 플래그와 무관하게 Google 버튼 출처를 허용한 채로 둔다. 허용일 뿐 꺼진 빌드는 요청하지 않는다. 위젯을 끈 채 오래 갈 거라면 `site_headers`의 Google 출처와 `'unsafe-inline'`을 걷어낼지 정한다.
- **사용자 확인 항목**(배포 전. 2026-12-09 배포 뒤 실제 Chrome의 FedCM 창 확인은 사용자가 한다, 운영 기록 (16))
  - Google Cloud 콘솔 → 사용자 인증 정보 → Firebase가 만든 Web client의 **승인된 JavaScript 원본에 `https://larmu.app`이 남아 있는지** 확인한다. GIS 버튼과 FedCM 둘 다 필요하다. 2026-12-02에 추가한 기록은 있다(아래 (d)).
  - 실제 Chrome에서 FedCM 직접 호출을 확인한다. 로컬에서는 Google 계정이 없어 확인하지 못했다. 응답 형식은 GIS 코드와 맞췄다. 확실한 고장이면 한 번 뒤 7일 동안 리디렉션으로 물러난다. 2026-12-09 VM 실제 Chrome 158에서 계정 선택·로그인은 확인됐고, 창 닫기 처리는 `fedcm-dismiss`에서 고쳤다(위 “대체”). `fedcm-dismiss` 배포 뒤 닫기 → 안내만, 같은 탭 다시 누름 → 리디렉션을 실제 Chrome으로 다시 확인한다. 1초 근사와 `blur` 신호가 실제 Chrome(데스크톱)에서 맞는지는 아직 실측하지 않았다(모바일은 세지 않으므로 해당 없음).
  - **개인정보처리방침**: A(localStorage `larmu.fedcm`, 로그인 화면 FedCM이 기본으로 켜지므로 지금 방침에도 해당)는 9절 표에 사소한 보완으로 반영했다(사용자 결정 2026-12-09, 시행일 그대로, docs/legal/README.md “반영된 보완”). `fedcm-dismiss`의 sessionStorage `larmu:fedcmSkip`도 같은 방식으로 9절 세션 저장소 행에 넣었다(“반영된 보완” A2). 개정 B(랜딩 버튼을 켤 때의 2, 3, 6, 7, 8, 9절, sessionStorage `larmu:landingSignIn` 포함)는 브랜치 `legal-b`에서 방침에 넣었다(docs/legal/README.md “개정 B”, 사용자 결정 2026-12-09). 시행일은 그 판을 내보내는 웹 배포일이고 그때 위젯을 켠다(위 “웹 배포 절차”). B가 든 방침 없이 `VITE_LANDING_GIS=1`로 빌드하지 않는다.
- **개발과 e2e**: 개발 서버 `/?mock=out`·`/?mock=new`의 랜딩 버튼은 목이다(`dev/mockLanding.ts`, “지민(으)로 계속”, 플래그와 무관). `?gis=off`는 Google이 그리지 않는 경우를 흉내 낸다. 로그인 화면은 `?fedcm=on|close|abort|none|fail`이 선택 창을 흉내 낸다(`on` 계정 고름, `close`·`abort` 닫음·안 뜸·중단으로 한 줄 뒤 이 탭 다음 누름 리디렉션, `none` 확실한 고장으로 바로 리디렉션, `fail` 그 밖의 실패. 값이 없으면 선택 창 없음). 연속 2회·데스크톱 판정은 목이 아니라 단위·통합 테스트(`fedcm.test.ts`, `chooser.test.tsx`)가 본다.
  - Playwright 개발 서버는 가짜 클라이언트 ID에 플래그를 끈 채 뜬다. landing e2e는 목 없는 랜딩이 Google에 아무 요청도 하지 않는지 본다(외부 요청, `navigator.credentials.get`, iframe, 버튼 코드 모듈). `VITE_LANDING_GIS=1 pnpm test:e2e landing`이면 개발 서버도 켠 채 뜨고, 모든 테스트에서 Google 출처를 대역(`e2e/gisStub.ts`)이 받는다. 켬 전용 테스트는 목 없는 랜딩이 Google의 `/gsi/`만, 출처만 실어(strict-origin) 요청하고 버튼이 보이는지, 정책 페이지는 Google에 요청하지 않는지 본다.
  - Caddy e2e는 빌드에 따라 둘 중 하나를 본다. 끈 빌드는 랜딩이 Google 요청, 외부 요청, FedCM 조회, 버튼 청크가 없고 `no-referrer`인지 본다. 켠 빌드는 Google 대역 스크립트로 GIS가 쓰는 style 요소·속성·프레임이 랜딩 CSP를 통과하는지, 앱 CSP는 여전히 인라인 스타일을 막는지 본다. 둘 다 돌리려면 `VITE_GOOGLE_CLIENT_ID=<아무 값>` 빌드를 `VITE_LANDING_GIS` 없이, 있이 각각 한 번씩 한다.

### 로그인 방식 — Google로 갔다가 돌아오기(리디렉션) (2026-12-02, 브랜치 `web-redirect`, 2026-12-02 04:35 UTC 운영 배포 — 운영 기록 (11))

사용자 결정(2026-12-02)으로 GIS 위젯(Google 버튼 iframe·One Tap)을 걷어냈다. 이제 우리 버튼 “Google로 계속하기”를 누르면 페이지 전체가 Google 로그인으로 넘어갔다가 돌아온다(Firebase `signInWithRedirect`). 운영의 GIS는 아래 “이전: Google Identity Services” 절에 남겨 둔다. 이 브랜치를 배포하면 그 절은 지난 기록이 된다.

- **흐름**
  1. 누르면 이 탭의 sessionStorage(`larmu:signInReturn`)에 돌아올 주소와 초대 토큰을 적는다. 그리고 `larmu.app/__/auth/handler`를 거쳐 Google로 간다.
  2. Google에서 고른 계정으로 돌아오면 그 기록을 한 번만 꺼내고 바로 지운다. 화면에는 “로그인하는 중…”이 보인다.
  3. `getRedirectResult`로 Firebase ID 토큰을 읽고 Firebase를 로그아웃한다. 이어서 `POST /sessions/web`을 한 번 보낸다. 계정이 없으면 예전처럼 가입 단계로 간다.
- **중복 막기**
  - 돌아온 결과는 페이지당 한 번만 읽는다. 개발 모드의 StrictMode처럼 effect가 두 번 돌아도 같다. 새로 고치면 기록이 이미 없으니 다시 보내지 않는다.
  - 누를 때 이미 로그인돼 있으면(다른 탭) 떠나지 않는다. 쿠키 세션을 먼저 확인한다.
  - 돌아왔을 때 이미 로그인돼 있으면 결과는 버리고 아무것도 보내지 않는다.
  - `POST /sessions/web` 직전에도 한 번 더 확인한다(Gemini 리뷰). Google을 기다리는 사이나 돌아오는 사이에 다른 탭이 로그인했으면 그 세션을 쓴다. 새로 만들면 무료 플랜의 웹 로그인 1개가 그 탭을 로그아웃시키기 때문이다. 팝업 로그인도 같다. “다시 로그인”은 새 세션을 만드는 것이 목적이라 이 확인을 하지 않는다.
- **돌아올 주소 검사**(Gemini 리뷰): 기록은 저장소에서 읽은 값이라 믿지 않는다. `/login?next=`와 같은 함수(`router/sitePath.ts`)로 확인한다.
  - `/` 하나로 시작해야 하고, `//`와 `\`는 거부한다(`/\evil`은 브라우저가 `//evil`로 읽는다).
  - `new URL`로 풀어도 이 사이트여야 한다. 탭이나 줄바꿈이 낀 `/\t/evil`도 여기서 걸린다.
  - 통과하면 풀린 `pathname`과 `search`만 쓴다.
  - 걸리면 복귀가 아닌 것으로 보고 평소 로그인 화면을 보여 준다.
  - 도착한 주소가 기록과 다르면 기록의 주소로 고친다.
  - 초대 토큰은 `/invite`에서 떠날 때만 기록하고, `/invite`로 돌아올 때만 되살린다. 다른 주소로 돌아오면 쥐고 있는 토큰을 비운다.
- **복귀 직후 화면**: 쿠키 세션을 확인하는 첫 순간부터 “로그인하는 중…”이 보인다. “로그인 상태를 확인하는 중…”은 보이지 않는다.
- **취소·실패**
  - Google에서 뒤로 오거나 동의하지 않으면 원래 화면에 “로그인을 마치지 않았어요.”가 한 줄 나온다.
  - 브라우저 캐시(bfcache)로 이 페이지가 되살아나도 같다(`pageshow`).
  - Firebase 오류는 예전과 같은 문구(“로그인하지 못했어요…”, 연결 필요)다.
  - 15분이 지난 기록은 쓰지 않는다. Google 화면에 둔 탭을 나중에 다시 연 경우다.
- **초대 링크**
  - `/invite#<token>`의 토큰은 원래대로 첫 렌더에서 주소창에서 빠져 메모리에만 있다. Firebase가 `location.href`를 핸들러에 `redirectUrl`로 보내기 때문이다.
  - 왕복하는 동안만 이 탭의 sessionStorage에 둔다. 돌아오면 메모리로 옮기고 지운다. URL·서버 로그·Google에는 가지 않는다.
- **팝업은 대체로만 남긴다**
  - auth 도메인이 지금 페이지의 호스트와 다르면 팝업을 쓴다. 예: Tailscale `http://100.89.229.73`, `/__/auth` 프록시 없는 로컬. 이때 돌아오는 길이 다른 사이트 저장소를 읽어야 해서 서드파티 저장소 차단에 막히기 때문이다.
  - sessionStorage를 쓸 수 없을 때도 팝업이다. 팝업은 누른 그 클릭 안에서 바로 연다.
- **재인증은 팝업 유지**: “다시 로그인”(401 대화상자)과 내보내기·계정 삭제 전 재확인(`POST /sessions/reauth`)은 페이지 한가운데에서 하는 확인이다.
  - 401 대화상자는 기다리는 요청을 같은 Idempotency-Key로 다시 보내야 한다. 재확인은 열려 있는 내보내기·삭제 단계를 이어 가야 한다. 리디렉션하면 둘 다 잃는다.
  - 그래서 둘 다 팝업이다. auth 도메인이 같은 출처라 팝업도 퍼스트파티다.
  - 규칙은 하나다. 잃을 것이 없는 로그인 화면은 페이지 전체로 가고, 작업 중인 화면은 제자리에서 확인한다.
- **브라우저별 근거**: Firebase [리디렉션 권장안](https://firebase.google.com/docs/auth/web/redirect-best-practices) 3번(자체 도메인에서 `/__/auth` 프록시)을 따른다.
  - **Safari(ITP)**: 돌아온 뒤 Firebase는 auth 도메인의 숨은 iframe(`/__/auth/iframe`)으로 결과를 읽는다. auth 도메인이 `larmu.app` 자신이라 이 iframe은 같은 출처(퍼스트파티)다. 그래서 ITP의 서드파티 저장소 분리·차단을 받지 않는다. auth 도메인이 `firebaseapp.com`이던 때는 바로 이 부분이 막힌다.
  - **Chrome 서드파티 쿠키 차단, Firefox 전체 쿠키 보호**: 같은 이유로 영향이 없다. 우리 세션 쿠키(`__Host-la_session`)도 퍼스트파티다.
  - **모바일 브라우저**: iOS Safari·Chrome, Android Chrome·삼성 인터넷은 같은 탭에서 이동했다 돌아온다. 팝업 차단과 무관하고, 새 탭이 생기지 않는다. Firebase는 모바일·Safari에서 iframe을 미리 띄운다(`_shouldInitProactively`). 이것도 같은 출처다.
  - **인앱 브라우저**: 메신저나 SNS 앱 안의 웹뷰다. **Google이 임베디드 웹뷰의 OAuth를 막는다**([`disallowed_useragent`](https://developers.google.com/identity/protocols/oauth2/policies#browsers)). 리디렉션이든 팝업이든 Google 화면에서 거부된다. 그래서 아래 “인앱 브라우저” 절대로 Google 버튼 대신 실제 브라우저로 보낸다.
    - Android에서 앱이 설치돼 있으면 초대 링크(`/invite`)는 App Links로 앱이 연다.
    - iOS의 SFSafariViewController나 Chrome Custom Tabs처럼 시스템 브라우저를 쓰는 인앱 보기는 Google이 허용한다. UA도 일반 브라우저와 같아 우리 판별에 걸리지 않는다.
  - **sessionStorage**: 탭마다 따로라서 같은 탭의 왕복에만 쓰인다. 사생활 보호 모드에서도 탭 안에서는 유지된다. 쓸 수 없으면 팝업이다.
- **저장되는 것**: 왕복 동안만 이 탭의 sessionStorage에 두 가지가 있고, 돌아오면 둘 다 지워진다.
  - 우리 기록(주소, 초대 토큰, 시각)
  - Firebase의 “리디렉션 진행 중” 표시(`firebase:pendingRedirect:…`)
  - 사용자·토큰은 예전처럼 메모리에만 있고 읽은 즉시 로그아웃한다.
- **CSP·Referrer**: GIS용으로 더했던 `accounts.google.com/gsi/*`(script·style·connect·frame)를 Caddyfile에서 뺐다. `Referrer-Policy`와 `app.html`의 referrer meta는 `no-referrer`로 되돌렸다. GIS만 referrer로 출처를 확인했고, Firebase는 확인하지 않는다(예전 팝업 운영과 같다). 남은 외부 출처는 예전 팝업과 같다.
  - `apis.google.com`: Firebase의 gapi
  - auth 도메인 frame
  - Identity Toolkit·Secure Token
  - 이렇게 해서 GIS 인라인 스타일 CSP 콘솔 오류 4건도 없어진다(운영 기록 (9)의 남은 것).
- **빌드·설정**:
  - `VITE_GOOGLE_CLIENT_ID`는 더 쓰지 않는다. 운영 빌드는 `VITE_FIREBASE_AUTH_DOMAIN=larmu.app` 하나만 필요하다. (2026-12-09 web-fedcm부터 다시 넣는다: 로그인 화면의 FedCM, 위 “로그인 방식 2”, 운영 기록 (16).)
  - `.env`의 `LARMU_FIREBASE_AUTH_DOMAIN=larmu.app`과 `LARMU_FIREBASE_AUTH_UPSTREAM`은 그대로 쓴다. 콘솔 설정도 그대로다. 리디렉션 URI `https://larmu.app/__/auth/handler`와 Firebase 승인 도메인 `larmu.app`은 2026-12-02에 확인했다.
  - 콘솔의 JavaScript 원본 `https://larmu.app`은 GIS용이었으니 남겨도 해가 없다.
- **개발과 e2e**: `?mock=` 개발 서버의 “Google”은 같은 주소를 다시 여는 것이다(`dev/mockApi.ts` `mockGoogle`). 답은 sessionStorage에 둔다.
  - 그래서 돌아오는 길은 실제처럼 새 페이지에서 돈다. 메모리가 없어진 상태라 초대 토큰 복원도 함께 시험된다.
  - `?google=cancel`은 계정 없이 돌아오기, `?redirect=off`는 팝업 대체를 흉내 낸다.

### 인앱 브라우저 — 실제 브라우저로 보내기 (2026-12-02, 브랜치 `web-redirect`, 2026-12-02 04:35 UTC 운영 배포)

Google은 앱 안의 웹뷰에서 로그인을 거부한다. 리디렉션과 팝업 모두 해당하며, 오류는 `403 disallowed_useragent`다. 그래서 로그인 화면과 초대 페이지(로그아웃 상태)에서는 웹뷰로 판별되면 Google 버튼 대신 안내를 보여 준다. “Google 로그인은 이 앱 안에서 안 돼요” 한 줄과 실제 브라우저로 가는 길이다. 이때 Firebase는 받지 않는다. 코드는 `web/src/platform/inAppBrowser.ts`와 `web/src/session/InAppNotice.tsx`에 있다.

- **판별**: 사용자 에이전트 문자열로 한다. 각 앱이 UA에 자기 표식을 붙이므로 그 표식을 찾는다. 예시 UA는 `inAppBrowser.test.ts`에 있다.

  | 앱 | UA 표식 | 플랫폼 |
  |---|---|---|
  | 카카오톡 | `KAKAOTALK` | Android, iOS |
  | 네이버 앱 | `NAVER(inapp;` | Android, iOS |
  | 라인 | `Line/<버전>` | Android, iOS |
  | 인스타그램 | `Instagram <버전>` | Android, iOS |
  | 페이스북 | `FBAN/`, `FBAV/`, `FB_IAB/` | Android, iOS |
  | 밴드 | `BAND/<버전>` | Android, iOS |
  | 다음 앱 | `DaumApps/` | Android, iOS |
  | 그 밖의 Android 웹뷰 | `; wv)` | Android |

  - `; wv)`는 Android WebView가 붙이는 표식이다. Google도 이 표식으로 웹뷰를 가린다. 그래서 위 목록에 없는 Android 앱도 잡힌다.
  - Chrome Custom Tabs, 삼성 인터넷, 웨일 같은 브라우저에는 이 표식이 없다.
  - iOS의 이름 없는 WKWebView는 판별하지 않는다. 홈 화면에 추가한 웹 앱과 UA가 비슷해 잘못 막을 수 있어서다. 위에 이름이 있는 앱만 판별한다.
- **브라우저로 여는 방법**:
  - **카카오톡**(Android, iOS): `kakaotalk://web/openExternal?url=<인코딩한 주소>` 링크를 쓴다. 카카오톡이 기본 브라우저로 연다.
  - **그 밖의 Android 앱**: Chrome intent 링크를 쓴다.
    - 형식: `intent://<호스트><경로>?<쿼리>#<fragment>#Intent;scheme=https;package=com.android.chrome;end`
    - Android `Intent.parseUri`는 마지막 `#`(`#Intent;…;end`) 앞까지를 데이터 주소로 읽는다. 그래서 페이지의 fragment(초대 토큰)가 Chrome이 여는 주소에 남는다.
    - 링크는 스크립트가 아니라 `<a href>`다. 앱이나 시스템이 받아 처리하고, 이 페이지는 직접 이동하지 않는다.
  - **실패할 때**: 앱이 intent를 막거나 Chrome이 없을 수 있다. 1.5초 뒤 “브라우저가 열리지 않았다면 링크를 복사해 여세요.”와 “링크 복사” 버튼이 나온다.
  - **iOS의 다른 앱**: 외부 브라우저를 여는 공용 방법이 없다. 처음부터 “링크를 복사해 Safari에서 여세요.”와 “링크 복사” 버튼을 보여 준다.
  - **클립보드를 못 쓸 때**: 앱이 막으면 “링크를 복사하지 못했어요…”를 띄우고 주소를 선택된 입력칸에 보여 준다. 손으로 복사할 수 있다.
- **초대 토큰 보존**:
  - 토큰은 원래대로 첫 렌더에서 주소창에서 빠져 메모리에만 있다.
  - 브라우저로 넘길 주소를 만들 때만 fragment에 다시 넣는다(`pageUrlToOpen`). 그래서 실제 브라우저에서도 같은 초대가 열린다. 단위·e2e 테스트가 이 주소를 확인한다.
- **새지 않는 근거**:
  - 토큰은 앱 스킴(`kakaotalk://`, `intent://`)의 인자나 클립보드로만 간다. 이건 HTTP 요청이 아니라 Referer도 없다. 페이지의 정책도 `no-referrer`다.
  - 실제 브라우저가 여는 `https://larmu.app/invite#…`의 fragment는 서버와 Cloudflare로 가지 않는다.
  - e2e가 이 흐름 동안 페이지의 모든 요청 주소와 Referer에 토큰이 없는지 확인한다.
  - 카카오톡이나 다른 앱이 이 주소를 볼 수는 있다. 하지만 그 앱은 링크가 공유될 때 이미 전체 주소를 받았다. 새로 늘어나는 노출은 없다.
- **문구**(ko/en, `web.inApp.*`):
  - 새로 넣은 것: “Google 로그인은 이 앱 안에서 안 돼요”, “브라우저에서 열면 로그인할 수 있어요.”, “브라우저로 열기”, “브라우저가 열리지 않았다면 링크를 복사해 여세요.”, “링크를 복사해 Safari에서 여세요.”, 입력칸 이름 “이 페이지 링크”
  - 다시 쓴 것: “링크 복사”, “링크를 복사했어요”, 복사 실패 문구
- **남은 것**:
  - 실제 기기에서 확인해야 한다. 카카오톡 스킴과 각 앱의 intent 처리, 그 안에서 fragment가 보존되는지다.
  - 라인은 주소에 `openExternalBrowser=1`을 붙이면 외부 브라우저로 연다(LINE 공식). 지금은 쓰지 않는다(Android는 intent, iOS는 복사).

### 이전: Google Identity Services (GIS) — 로그인 버튼과 One Tap (2026-12-02, 2026-12-02 04:35 UTC까지 운영, 리디렉션으로 대체)


로그인 화면(초대 페이지의 로그인 포함)은 이제 Firebase 팝업 창 대신 Google이 그리는 “Google로 로그인” 버튼과 One Tap을 쓴다.

- **동작**
  - 버튼은 페이지의 밝게/어둡게와 ko/en을 따른다.
  - One Tap은 로그인 화면에서만 띄운다. FedCM(`use_fedcm_for_prompt`)을 쓰고, 사용자가 닫으면 GIS 기본 쿨다운을 그대로 따른다.
  - 공개 랜딩에서는 One Tap을 띄우지 않는다. 로그인을 고르기 전에 Google 스크립트를 싣지 않고, 정적 페이지에서 세션으로 자격 증명을 넘길 길도 없기 때문이다.
  - 받은 Google ID 토큰은 Firebase `signInWithCredential(GoogleAuthProvider.credential(token))`로 Firebase ID 토큰이 된다. 이후 흐름은 같다(`POST /sessions/web`). 서버 변경은 없다.
  - 페이지마다 무작위 nonce를 만든다. GIS에는 그 SHA-256을 주고, 웹이 토큰의 `nonce`가 이 페이지 것이며 한 번만 쓰였는지 확인한다. Firebase의 Google 자격 증명에는 nonce 매개변수가 없다.
- **대체 경로**: 클라이언트 ID가 없거나, 스크립트가 막혔거나, 보안 컨텍스트가 아니면(Tailscale HTTP 주소) 예전 Firebase 팝업 버튼이 나온다. “다시 로그인”과 내보내기·삭제 전 재확인도 팝업을 쓴다. `larmu.app/__/auth` 프록시와 `apis.google.com`은 이 경로 때문에 남는다.
- **Referrer-Policy**: `no-referrer`에서 `strict-origin`으로 바꿨다(Caddy 헤더와 `app.html`). GIS 버튼과 One Tap이 referrer로 페이지 출처를 확인하고, 없으면 거부하기 때문이다. 경로와 쿼리는 여전히 보내지 않는다. 초대 토큰은 fragment라 원래 나가지 않는다.
- **그려지지 않을 때**: Google이 버튼 프레임의 크기를 5초 안에 잡지 않으면(출처 거부, 프레임 차단) 팝업 버튼으로 바꾼다.
- **세션 확인 중**: 이때는 GIS와 One Tap을 시작하지 않는다. 로그아웃하면 `disableAutoSelect`를 부른다.
- **중복 막기**: 로그인이 진행 중이면 다른 시도(키보드 연타, One Tap과 버튼이 동시에 온 자격 증명)는 조용히 버린다. 그래서 `POST /sessions/web`은 한 번만 나간다.
- **CSP**(Caddyfile `web_headers`): Google 문서대로 아래만 더했다.
  - `script-src https://accounts.google.com/gsi/client`
  - `style-src https://accounts.google.com/gsi/style`
  - `connect-src https://accounts.google.com/gsi/`
  - `frame-src https://accounts.google.com/gsi/`
- **빌드**: `VITE_GOOGLE_CLIENT_ID`에 Firebase가 만든 Web OAuth 클라이언트 ID를 넣는다(공개값). release 빌드 셸이나 `web/.env.local`에 둔다. 없으면 팝업만 쓴다.
- **개발과 e2e**: `?mock=` 개발 서버에서는 GIS를 모의로 대신한다(`dev/mockGis.ts`). Google은 부르지 않고, `?gis=off`로 대체 경로를 볼 수 있다.

### 사용자 콘솔 작업 (배포 전에 먼저)

- [ ] (a) (2026-12-02: 앱 이름 “Larmu”는 확인, 로고·앱 도메인은 미확인) Google Cloud 콘솔 → Google Auth Platform → 브랜딩
  - 앱 이름: `Larmu`
  - 로고: [firebase/larmu-logo-120.png](firebase/larmu-logo-120.png)(새벽 자명종, 120×120 PNG)
  - 사용자 지원 이메일: 운영 연락처
  - 앱 도메인
    - 홈: `https://larmu.app`
    - 개인정보처리방침: `https://larmu.app/privacy`
    - 서비스 약관: `https://larmu.app/terms`
  - 승인된 도메인: `larmu.app`
  - 로고를 바꾸면 Google 확인이 필요할 수 있다. 확인 전에는 로고 없이 이름만 보일 수 있다.
- [x] (b) (2026-12-02 확인: 리디렉션 URI 등록됨) Google Cloud 콘솔 → API 및 서비스 → 사용자 인증 정보 → Firebase가 만든 Web client(“Web client (auto created by Google Service)”)
  - 승인된 JavaScript 원본: `https://larmu.app` 추가
  - 승인된 리디렉션 URI: `https://larmu.app/__/auth/handler` 추가
  - 기존 `https://letsalarm-dev.firebaseapp.com/__/auth/handler`는 되돌리기용으로 남긴다.
- [x] (c) (2026-12-02 확인: 승인 도메인에 있음) Firebase 콘솔 → Authentication → 설정 → 승인된 도메인: `larmu.app`이 있는지 확인한다. 없으면 추가한다.
- [x] (d) (2026-12-02 확인: 운영에서 GIS 버튼이 그려짐. 리디렉션 방식(`web-redirect`)에서는 필요 없음, 남겨도 해가 없다) GIS: 같은 Web client의 승인된 JavaScript 원본에 `https://larmu.app`이 있는지 확인한다(사용자가 2026-12-02에 추가함). GIS 버튼과 One Tap(FedCM 포함)에는 리디렉션 URI가 필요 없다. 콘솔에서 FedCM을 따로 켤 것도 없다.
  - 로컬에서 실제 GIS를 시험하려면 그 출처(예: `http://localhost:5173`)를 JavaScript 원본에 더한다. 모의 개발 서버에는 필요 없다.
  - 브랜딩 (a)의 앱 이름과 로고는 One Tap과 버튼의 계정 선택 화면에도 쓰인다.

CLI로 (a)의 이름과 리디렉션 URI를 맞출 때는 [firebase/firebase.auth.example.json](firebase/firebase.auth.example.json)을 아래 “Firebase 인증 공급자” 절차대로 쓴다. 로고, 앱 도메인, JavaScript 원본은 콘솔에서만 바꿀 수 있다.

### 운영 전환 순서

1. 위 콘솔 작업 (a)~(c)를 끝낸다. 추가만 하므로 지금 운영에는 영향이 없다.
2. `.env`에 `LARMU_FIREBASE_AUTH_UPSTREAM=letsalarm-dev.firebaseapp.com`을 넣는다. 이 Caddyfile을 배포하고 caddy만 다시 만든다(`--no-deps`).
   - 확인: `curl -sI https://larmu.app/__/auth/handler`가 200이고 우리 CSP가 없어야 한다. 본문은 Firebase 핸들러다. 아직 auth 도메인이 firebaseapp라 로그인은 그대로다.
3. `VITE_FIREBASE_AUTH_DOMAIN=larmu.app`으로 빌드한 웹을 배포한다. `.env`의 `LARMU_FIREBASE_AUTH_DOMAIN=larmu.app`으로 바꾸고 caddy를 다시 만든다.
4. 확인: 웹 로그인 창 주소가 `larmu.app/__/auth/handler`인지, 동의 화면에 “Larmu”가 보이는지, 로그인, 로그아웃, 재로그인이 되는지 본다. Tailscale 주소에서도 로그인해 본다.

**되돌리기**: 이전 웹 release(auth 도메인 firebaseapp)로 돌리고, `.env`의 `LARMU_FIREBASE_AUTH_DOMAIN`을 `letsalarm-dev.firebaseapp.com`으로 되돌린 뒤 caddy를 다시 만든다. 프록시와 `LARMU_FIREBASE_AUTH_UPSTREAM`, 콘솔에 추가한 항목은 남겨도 해가 없다. 기존 firebaseapp 리디렉션 URI를 지우지 않았으면 바로 돌아간다.

## Firebase 인증 공급자 (`letsalarm-dev`) — 2026-10-19 Google 활성화

`firebase.json`은 저장소 루트에 두지 않는다. 지원 이메일은 개인정보이기 때문이다. 예시 파일은 [firebase/firebase.auth.example.json](firebase/firebase.auth.example.json)이다.
모든 명령에 `--project letsalarm-dev`를 붙인다. 같은 계정의 다른 프로젝트는 대상으로 삼지 않는다.

1. `umask 077; d=$(mktemp -d)`로 임시 디렉터리를 만들고, 예시를 `$d/firebase.json`으로 복사한다. 이어서 `<SUPPORT_EMAIL>`을 그 자리에서 바꾼다. 이 값은 로그인 계정 또는 그 계정이 관리하는 그룹 주소이며, 출력하거나 커밋하지 않는다.
2. `cd "$d" && firebase deploy --only auth --project letsalarm-dev --dry-run --non-interactive`로 미리 본 뒤 `--dry-run`을 빼고 실행한다.
   CLI는 기존 Web 앱으로 `provisionFirebaseApp`을 호출해 Google 공급자를 켠다. Web 앱이 없으면 `Default Web App`을 새로 만든다.
3. `rm -rf "$d"`. 실패하면 `$d/firebase-debug.log`에 요청 본문(이메일 포함)이 남을 수 있으므로 함께 지운다.
4. 확인: Identity Toolkit Admin v2 `GET projects/letsalarm-dev/defaultSupportedIdpConfigs/google.com`의 `enabled`만 본다. clientSecret은 출력하지 않는다.
   FCM은 Service Usage `GET projects/letsalarm-dev/services/fcm.googleapis.com`의 `state`를 본다.
5. 공급자를 바꾼 뒤에는 `firebase apps:sdkconfig ANDROID <appId> --project letsalarm-dev --out <staging>`으로 설정을 다시 받는다.
   받은 파일은 `~/.config/letsalarm/firebase/`(600, 이전 파일은 `.bak`)와 `androidApp/src/debug/google-services.json`에 반영한다. 저장소 안에는 `.bak`를 두지 않는다.
6. 서비스 계정 키(2026-10-19 확보): 콘솔 프로젝트 설정 → 서비스 계정 → Firebase Admin SDK → "새 비공개 키 생성".
   로컬에서는 `~/.config/letsalarm/firebase-admin-letsalarm-dev.json`(600)에 둔다. 운영은 아래 절차를 따른다.

### 운영 Firebase 모드 전환 (oracle-test3)

`compose.firebase.yaml`은 로컬 `compose.yaml`용이고 release에 들어가지 않는다. 운영은 `compose.oracle.yaml`의 passthrough 변수에 **두 번째 env 파일**을 겹친다.
`.env`는 바꾸지 않는다. 이 파일을 빼고 실행하면 disabled 모드가 된다(fail-closed).

```bash
# 로컬 LXC: 키 base64를 stdin 파이프로만 보낸다(인자·history·평문 사본 없음)
{ printf 'AUTH_VERIFIER=firebase\nPUSH_SENDER=fcm\nFIREBASE_PROJECT_ID=letsalarm-dev\nFIREBASE_CREDENTIALS_B64='
  base64 -w0 ~/.config/letsalarm/firebase-admin-letsalarm-dev.json; printf '\n'; } |
  ssh ubuntu@100.89.229.73 'umask 077; t=$(mktemp ~/letsalarm/.firebase.env.XXXXXX); cat > "$t"; chmod 600 "$t"; mv "$t" ~/letsalarm/firebase.env'
# VM: 전환(server만 재생성). 사전에 config --hash '*'로 server만 바뀌는지, --dry-run으로 재생성 대상을 확인한다.
dcf() { docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$release/deploy/compose.oracle.yaml" "$@"; }
dcf up -d --no-build --no-deps --wait --wait-timeout 180 server
# 되돌리기는 dc 함수를 쓰지 않는다(firebase.env를 자동으로 겹치므로 disabled가 되지 않는다). 아래 "되돌리기"의 명시적 명령을 쓴다.
```

- 전환 뒤 확인: 시작 로그 `auth=FIREBASE, push=FCM`와 `firebase admin initialized`, 로그에 키 흔적 없음, health/ready/웹 200,
  가짜·만료 토큰으로 로그인하면 503이 아니라 401(`INVALID_ID_TOKEN`/`ID_TOKEN_EXPIRED`), 세션 API 401, 기존 서비스 전후 동일.
- 위 "검증·자원 예산"의 `dc` 함수는 `firebase.env`가 있으면 자동으로 겹친다. 직접 `docker compose`를 칠 때도 두 env 파일을 모두 준다.
- 이력: 2026-10-18 15:32 UTC 시도는 `NoClassDefFoundError: …jackson2.JacksonFactory`로 실패해 25초 만에 롤백했다(m3-verification 8절).
  같은 날 16:04 UTC에 jackson2를 추가한 release `20261018T160217Z`를 배포해 전환했다(9절). 이어서 22:06 `20261018T220405Z`(10절), 22:38 `20261018T223644Z`(12절)을 같은 방식으로 배포했다.
  새 release는 caddy·backup도 경로가 바뀌어 함께 재생성된다.
- 되돌리기(`dc` 함수 금지 — env 파일을 명시한다. `base=$HOME/letsalarm`):
  - disabled 모드로, 같은 release 유지:
    `docker compose -p letsalarm --env-file "$base/.env" -f "$base/releases/<현재 ID>/deploy/compose.oracle.yaml" up -d --no-build --no-deps --wait server`.
  - Firebase 모드를 유지한 채 직전 release로(직전 release도 jackson2 포함, 현재는 `20261018T220405Z`):
    `cp -p "$base/.env.bak-<현재 배포 ID>" "$base/.env"` →
    `docker compose -p letsalarm --env-file "$base/.env" --env-file "$base/firebase.env" -f "$base/releases/<직전 ID>/deploy/compose.oracle.yaml" up -d --no-build --no-deps --wait server`,
    같은 명령으로 `caddy backup`(알려진 제약) → `ln -sfn "$base/releases/<직전 ID>" "$base/current"`.
  - **정확히 `20261018T084254Z`로**(jackson2 없음, Firebase 모드 불가): `cp -p "$base/.env.bak-20261018T160217Z" "$base/.env"` →
    `docker compose -p letsalarm --env-file "$base/.env" -f "$base/releases/20261018T084254Z/deploy/compose.oracle.yaml" up -d --no-build --no-deps --wait server`, 같은 명령으로 `caddy backup`(**firebase.env 없이**, 알려진 제약)
    → current 교체. 이 release와 Firebase 전환 release들의 스키마는 같다(V1·V2). 이 경우에만 DB 복원 없이 되돌린다.
  - **더 이전 M0 release**(예: `20261015T090459Z`, V1·`outbox` 테이블 필요)는 위 명령의 적용 대상이 아니다.
    [M3 재배포 체크리스트](#m3-재배포-체크리스트-사용자-승인-후--2026-10-18-14-수행)와 [일일 백업·복원](#일일-백업복원)에 따라
    server/backup 중지 → V2 적용 전 dump를 별도 DB로 복원·검증 → M0 DB/이미지/release로 복귀한다. 파괴적 DB 복원은 사용자 승인 후 수행한다.

## M3 PITR (pgBackRest) — 로컬 검증 완료, OCI 연결은 자격증명 대기

- 선택: **pgBackRest**(PRD 6.7 결정 유지). WAL-G 대비: repository 암호화(aes-256-cbc)·time 기반 보존·S3 호환(OCI)·비동기
  archive-push spool 상한·`check`/`info`/`restore --type=time` 런북이 한 도구로 정리되고 PGDG 패키지로 버전 고정이 쉽다.
- 구성(`compose.yaml`): postgres = `postgres-pitr.Dockerfile`(postgres:17.5 digest + pgbackrest 2.59.3 고정), `archive_mode=on`,
  `archive_timeout=60`(저트래픽 RPO 상한), `archive_command=pgbackrest … archive-push`. sidecar `pgbackrest`(같은 이미지, 500MiB/0.10 CPU)가
  stanza 생성 → 첫 full(당일 18:30 중복 방지) → 매일 18:30 UTC diff(일요일 full) → 매시 `check`. 보존: full 21일(time), diff 7개, 최대 30일 내 만료.
  healthcheck `pitr-health.sh`: repo의 최신 백업 ≤26시간·마지막 archive check ≤90분이 아니면 unhealthy.
- OCI Object Storage: `pgbackrest.conf`의 repo1을 env로 덮어쓴다(`PGBACKREST_REPO1_TYPE=s3`, `…_S3_ENDPOINT=<namespace>.compat.objectstorage.ap-chuncheon-1.oraclecloud.com`,
  `…_S3_REGION=ap-chuncheon-1`, `…_S3_URI_STYLE=path`, `…_S3_BUCKET`, `…_S3_KEY/KEY_SECRET`=Customer Secret Key, `PGBACKREST_REPO1_CIPHER_PASS`).
  bucket은 비공개·버전/삭제 권한 분리, 암호 passphrase와 S3 키는 VM 밖에도 보관.
- 리허설: `deploy/backup/pitr-rehearsal.sh`(로컬 전용, 별도 프로젝트 `letsalarm-pitr`, 비밀은 임시 600 디렉터리에서 생성·미출력).
  스모크 → full 백업 → T 이전/이후 쓰기·동의 철회 → WAL switch·check → 정지 → **새 볼륨**에 `restore --type=time --target=T` →
  검증 → `server reapply-revocations <journal-dir>` → `server start-sync-generation <journal-dir> --after-restore` → 검증 → 정리. 결과는 docs/m3-verification.md.

## M3 복구 런북 (PRD 6.7)

> **운영(oracle-test3)에는 PITR(pgBackRest)을 아직 도입하지 않았다.** 2026-12-30 사용자 결정: Go 전환(G8) 뒤 관찰 기간(S8, 4주)이 끝나면
> 도입한다. `compose.oracle.yaml`의 postgres는 pgBackRest가 없는 `postgres:17.5`이고 WAL 보관도 없다. 그래서 아래 3·4번(시각 T로 PITR 복원)은 운영에서
> 지금 쓸 수 없고 로컬 `compose.yaml` 구성에만 해당한다. 그동안 운영의 복구 경로는 아래 **"PITR 도입 전 복구 경로"**의 둘이다(되돌릴 수 있는 시점은
> dump를 뜬 때뿐이다).

### PITR 도입 전 복구 경로 (운영, 2026-12-30부터 PITR 도입까지)

- **일일 dump**: backup 서비스가 매일 03:15 KST(18:15 UTC)에 뜨고 7일 보존한다(위 "일일 백업·복원"). 잃는 쓰기는 최대 마지막 dump 이후(26시간 안팎)다.
- **전환·위험 작업 직전 수동 dump**: Go 전환(server-go-plan 4.3)과 같은 위험 작업 바로 전에 뜬다. 그 작업을 되돌릴 때 잃는 쓰기가 없거나 거의 없다.
  `dc exec -T backup /bin/sh /scripts/backup-once.sh` → `docker logs --tail 5 letsalarm-backup-1`의 `Backup complete: <파일>` → `cd "$base/backups" && sha256sum -c <파일>.sha256`.
  파일 이름과 sha256 결과를 `records/`에 적는다.

어느 dump든 운영 DB로 되돌리는 순서(쓰기를 멈춘 채, 원래 DB는 지우지 않고 이름만 바꿔 둔다):

1. `dc stop caddy server backup`(쓰기와 백업 중지) → 영향 공지. 고를 dump의 `sha256sum -c`를 먼저 확인한다.
2. 원래 DB 보존: `dc exec -T postgres psql -U alarm -d postgres -c 'ALTER DATABASE alarm RENAME TO alarm_before_<UTC>'`(연결이 남아 있으면 거부되므로 1번 뒤에).
3. 빈 DB에 복원: `dc exec -T postgres createdb -U alarm alarm` → `dc exec -T postgres pg_restore -U alarm -d alarm --no-owner --no-acl --exit-on-error < "$base/backups/<파일>"`.
4. 아래 5번(스키마 맞추기와 철회 원장 재적용)과 6번(`start-sync-generation --after-restore`)을 **이 운영 DB에** 그 순서로 돌린다. 대상이 compose의
   `postgres` 자신이므로 5번의 `<restored>` 지정(`-e JDBC_URL`, `-e FLYWAY_URL`)은 하지 않는다. 이미지는 지금 운영 이미지를 쓴다(Go 전환 뒤면 Go
   이미지와 `migrate`, 롤백으로 Kotlin에 돌아가는 중이면 Kotlin 이미지).
5. `dc up -d --no-build --no-deps --wait server`(healthcheck가 healthy가 될 때까지 기다림) → `dc up -d --no-build --no-deps --wait caddy backup`.
6. 확인이 끝나기 전에는 `alarm_before_<UTC>`를 지우지 않는다. 지우는 것은 사용자 승인 뒤 `dc exec -T postgres dropdb -U alarm alarm_before_<UTC>`.

아래 1~8번은 PITR을 도입한 뒤의 순서다(5·6번은 위 경로도 쓴다).

1. 외부 경보/장애 확인 → `dc stop caddy server`(쓰기 중지) → 영향 공지.
2. 대상 시각 T 결정(장애 직전 또는 오류 쓰기 직전). 기존 볼륨은 지우지 않는다.
3. 새 볼륨에 복원: `docker run --rm --user postgres --env-file <pgbr env> -v <new-vol>:/var/lib/postgresql/data -v <repo or S3 env> <pitr image>
   pgbackrest --stanza=alarm --type=time --target="T" --target-action=promote restore`.
4. 복원 볼륨으로 postgres 기동(원본과 같은 `max_connections` 이상), 승격 확인(`SELECT NOT pg_is_in_recovery()`). **운영에는 아직 도입하지 않음(관찰 기간 뒤 도입,
   2026-12-30 사용자 결정)**: 3·4번은 운영에 pgBackRest와 WAL 보관이 생긴 뒤에만 쓴다. 그 전에는 위 "PITR 도입 전 복구 경로"를 쓴다.
   compose의 `postgres`가 아니라 따로 띄운 컨테이너다(아래에서 `<restored>`, 볼륨 교체는 7번). 5·6번이 붙을 수 있게 프로젝트 네트워크에 둔다:
   `docker run -d --name <restored> --network letsalarm_default --user postgres -v <new-vol>:/var/lib/postgresql/data <pitr image> postgres -c archive_mode=off`
   (리허설 `pitr-rehearsal.sh`와 같음).
5. **서비스 개방 전** 스키마 맞추기와 외부 철회 원장 재적용. 이미지에 따라 순서가 다르다(Go 전환 G8 전까지 운영 이미지는 Kotlin).
   - **대상 DB**: 5·6번의 모든 명령은 4번의 `<restored>`에 붙인다. `.env`의 `JDBC_URL`(과 그 기본값 `postgres:5432/alarm`)은 compose의
     `postgres`, 곧 원래 볼륨이라 그대로 두면 원래 DB를 바꾸고 복원된 DB는 그대로 남는다. 서버 이미지 명령은
     `docker run --rm --network letsalarm_default --env-file .env -e JDBC_URL=jdbc:postgresql://<restored>:5432/alarm -e AUTH_VERIFIER=disabled -e PUSH_SENDER=disabled -v <revocations 볼륨>:/var/lib/letsalarm/revocations <server image> <명령>`
     (리허설 `pitr-rehearsal.sh`와 같음, 아래 `docker run --rm … <server image>`는 이 앞부분이다).
   - **Go 이미지**(docs/server-go-plan.md 4.2 7): 먼저 G8에서 `compose.oracle.yaml`에 넣는 `migrate` 서비스(Flyway CLI 일회성)를 복원된 DB에 돌려
     이 이미지의 스키마로 올린다: `dc run --rm --no-deps -e FLYWAY_URL=jdbc:postgresql://<restored>:5432/alarm migrate`(이미 최신이면 적용할 것 없음으로 끝남,
     `-e`를 빼면 그 서비스의 기본 `FLYWAY_URL: ${JDBC_URL}`이라 원래 DB에 돈다). 지금 `compose.oracle.yaml`에는 `migrate`가 없다(초안은
     `compose.server-go.yaml`). 그다음 `docker run --rm … <server image> reapply-revocations /var/lib/letsalarm/revocations`.
     Go 서버는 운영 명령에서도 마이그레이션을 하지 않고 스키마가 기대 버전(V13)인지만 본다. 아니면 로그 `database schema`와 함께 1로 끝나고
     아무것도 바꾸지 않는다(그때는 migrate가 `<restored>`에 돌았는지, 곧 `FLYWAY_URL`을 확인한다).
   - **Kotlin 이미지**(지금 운영): `docker run --rm … <server image> reapply-revocations /var/lib/letsalarm/revocations`가 `JDBC_URL`의 DB(`<restored>`)에
     migrate를 먼저 한다. 따로 migrate 단계는 없다.
   - Go는 원장 디렉터리가 없거나, 읽을 수 없는 줄(크래시로 잘린 항목 중 다른 줄에 온전히 남지 않은 것 포함)이 있으면 **아무것도 바꾸지 않고**
     1로 끝나며 그 파일·줄을 로그에 남긴다. 그 줄을 확인해 고치거나 지운 뒤 다시 실행한다(server-go/README 'G6 3단계 뒷부분'). 끝 상태 2는
     명령줄 오류다. Kotlin은 같은 경우 예외로 실패하고(파일·줄 없음), 없는 디렉터리는 비어 있는 원장으로 읽는다(`entries=0`이면 경로부터 확인).
   - 하는 일(두 이미지 같음): 계정 삭제·세션/기기 철회·멤버십 종료·행동 동의 철회·공유 OFF를 원장 epoch 기준 값 멱등으로 재적용 — 복원 상태가 더 새면 유지,
     낡았으면 원장 epoch까지 올림, 행이 없으면 OFF로 생성; 원장 재기록 없음; 만료 큐/effect 폐기. 필요 시 `POST /sessions/revoke ALL` 대체로
     모든 사용자 재인증(account_epoch 증가)을 운영 SQL로 수행. **멱등**이라 다시 돌려도 바뀌는 것이 없다. 이 명령은 sync 세대를 건드리지 않는다(S1-d7).
6. **서비스 개방 전, 5번 다음, 복원 직후 한 번만** 새 sync 세대 시작:
   `docker run --rm … <server image> start-sync-generation /var/lib/letsalarm/revocations --after-restore`(S1-d6·S1-d7, s1-verification 14.12).
   Go 이미지는 원장 디렉터리가 없으면 만들지 않고 1로 끝난다(Kotlin은 만든 뒤 세대를 적는다. 틀린 경로면 진짜 원장 디렉터리에 세대가 남지 않는다).
   - 하는 일: 모든 사용자의 로그가 새 세대의 시작값부터 이어지고 바닥도 그리로 올라간다. 그래서 복원 전에 받은 모든 cursor는 410
     `FULL_SYNC_REQUIRED` + 사유 `SERVER_RESTORED`를 받아 스냅숏으로 다시 맞춘다. 이 단계를 빼면 복원 시점을 지난 cursor를 가진 기기는 빈 페이지만
     받고 복원 뒤 이벤트를 놓친다.
   - 세대 번호는 원장 디렉터리의 `sync-generation` 파일에도 남는다(DB 밖이라 복원을 견딤, 그보다 이전 시점으로 다시 복원해도 같은 세대를 다시
     쓰지 않음). 그래서 원장 디렉터리는 **쓰기 가능**하게 마운트한다(5번은 읽기 전용이어도 된다). 스키마는 옮기지 않는다(Kotlin은 5번의 reapply가, Go는 5번의
     `migrate`가 이미 옮김. Go는 V13인지 다시 확인한다).
   - `--after-restore` 없이 실행하면 거부하고 하는 일만 출력한다. 실행하면 같은 설명과 `sync generation started generation=<n> recorded-before=<m>`을
     남기며, 이를 `records/`에 기록한다.
   - **복원 없이 실행하지 않는다.** 실행할 때마다 세대가 하나 오른다. 복원 없이 돌리면 그 뒤 모든 기기가 410 `SERVER_RESTORED`를 받고, 다음
     스냅숏을 “복원된 서버”로 처리한다(서버 값이 revision과 상관없이 기기 값을 덮어씀). 그러면 아직 서버로 가지 않은 기기의 대기 중 변경
     (예: 동의 켜기)이 사라질 수 있다. 같은 복원 직후, 개방 전에 실수로 한 번 더 돌린 것은 그 사이 동기화가 없었으므로 해가 없다. 실행 전
     `records/`에 이번 복원의 실행 기록이 이미 있는지 확인한다.
7. compose의 postgres 볼륨을 복원 볼륨으로 바꿔 기동 → health/ready → API/SSE/FCM smoke → 개방. RPO/RTO 실측을 records/에 남긴다.
