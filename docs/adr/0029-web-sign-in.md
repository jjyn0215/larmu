# 0029. 웹 Google 로그인 방식

- 상태: 채택
- 날짜: 2026-12-02(리디렉션), 2026-12-09(FedCM, 랜딩 버튼)

## 맥락

팝업 로그인은 인앱 브라우저와 팝업 차단에서 자주 실패했다. GIS One Tap은 위치를 정할 수 없고, 랜딩에서 Google 위젯을 띄우면 페이지를 열기만 해도 Google에 정보가 간다.

## 결정

- “Google로 계속하기”는 먼저 브라우저의 Google 계정 선택 창(FedCM)을 열고, 쓸 수 없으면 페이지 전체가 Google로 갔다 돌아오는 리디렉션으로 간다.
  선택 창을 닫으면 그렇다고만 알리고 그 탭의 다음 누름은 리디렉션이다. 분명히 고장 난 선택 창만 데스크톱에서 일주일 쉰다.
- auth 도메인은 `larmu.app/__/auth`(Firebase Hosting 프록시). Firebase는 메모리 지속성이고 웹은 토큰을 저장하지 않는다. 받은 토큰은 `POST /sessions/web`으로 세션이 된다.
- 인앱 브라우저는 실제 브라우저로 열도록 안내한다.
- 랜딩의 Google 버튼(GIS 개인화 버튼)은 빌드 플래그 `VITE_LANDING_GIS=1` 뒤에 있고, 방침 개정 B를 내보내는 웹 배포부터 켠다. EEA 방문자도 따로 처리하지 않는다(위험 수용).
- QR 로그인은 Google 아래의 대안이다([0021](0021-qr-sign-in.md)).

## 결과

- 배포 `.env`에 `LARMU_FIREBASE_AUTH_DOMAIN`과 `LARMU_FIREBASE_AUTH_UPSTREAM`이 있어야 한다(Compose 필수값). 웹 빌드에 `VITE_GOOGLE_CLIENT_ID`가 있어야 선택 창과 랜딩 버튼이 켜진다.

## 출처

- deploy/README.md “로그인 방식”·“로그인 방식 2”·“Google 로그인 도메인”, [worklog](../worklog.md) 머리말
- 커밋 `b58cd84b`(web-redirect), `11397e1f`(web-fedcm), `d3c086cf`(fedcm-dismiss)
