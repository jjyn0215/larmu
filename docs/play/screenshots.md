# 스토어 그래픽, 스크린숏, 심사용 로그인

작성 2026-12-09. 그래픽 제작과 업로드는 사용자 몫이고, 이 문서는 목록과 찍는 방법이다.

근거: [Add preview assets](https://support.google.com/googleplay/android-developer/answer/9866151?hl=en), [Google Play icon design specifications](https://developer.android.com/distribute/google-play/resources/icon-design-specifications), [Prepare your app for review](https://support.google.com/googleplay/android-developer/answer/9859455?hl=en)(앱 액세스).

## 1. 필요한 그래픽

| 자산 | 필수 | 규격(공식) | 지금 | 할 일 |
|---|---|---|---|---|
| 앱 아이콘 | 필수 | 512×512, 32비트 PNG(알파), sRGB, 1,024KB 이하. **꽉 찬 정사각형**으로 내고 모서리와 그림자는 넣지 않는다(Play가 크기의 30% 반경으로 둥글리고 그림자를 붙임). 순위, 가격, 카테고리를 암시하는 배지나 글자 금지 | 저장소에 512 PNG가 없다. 원본은 적응형 아이콘 `androidApp/src/main/res/drawable/ic_launcher_{background,foreground}.xml`(새벽 자명종, design/icon/applied) | 배경과 전경을 512 정사각형으로 합쳐 내보낸다. 로고는 아이콘 키라인 안에 둔다 |
| 그래픽 이미지(feature graphic) | 필수 | 1024×500, JPEG 또는 24비트 PNG(알파 없음). 주요 요소는 가운데, 작은 글씨 피하기, 아이콘과 같은 큰 로고 반복 피하기 | 없음 | 새벽 그라데이션 하늘(design/final 방향)에 휴대폰 여러 대가 같은 시각에 울리는 장면 같은 그림 제안. 글자는 넣지 않거나 아주 짧게(언어별로 따로 만들 필요가 없게) |
| 휴대폰 스크린숏 | 필수 2~8장 | PNG 또는 JPEG, 8MB 이하, 한 변 320~3,840px. 9:16 세로 권장. **추천 영역에 나오려면 1080px 이상 4장 이상**(세로 9:16이면 최소 1080×1920) | 없음 | 2절. 언어마다 6장(최소 4장) |
| 홍보 영상 | 선택 | YouTube 링크 | 없음 | 생략 가능. FGS 신고 영상과는 별개(permissions.md 4절) |
| 태블릿, 폴더블, 크롬북 | 선택 | 태블릿 4장 이상, 폴더블 3~8장 | 없음 | 휴대폰 전용으로 시작. 넓은 화면 배치(docs/desktop-layout-plan.md)가 Android에 들어간 뒤 검토 |

스크린숏과 그래픽에는 “최고”, “#1”, “새로운”, 할인, 다운로드 수 같은 말을 쓰지 않는다. 어린이 캐릭터나 유아풍 그림도 쓰지 않는다(대상 연령 13+, content-rating.md).

## 2. 찍을 화면(휴대폰, 세로 1080×1920)

순서가 곧 스토어 표시 순서다. 첫 2장이 가장 많이 보인다.

| # | 화면 | 보여 줄 것 | 데이터 |
|---|---|---|---|
| 1 | 오늘(Today) | 오늘의 알람 목록: 개인 알람과 그룹 알람이 섞여 있고 다음 울림이 보임 | 개인 “평일 기상 6:30”, 그룹 “아침 러닝 6:00”(그룹 색), “스터디 9:00” |
| 2 | 그룹 알람 상세 또는 함께(Together) | 그룹 멤버와 “참여” 켜기, 각자 받을 알람만 켜는 구조 | 그룹 “아침 러닝” 멤버 4명(가상 이름), 일부 참여 |
| 3 | 울림 화면 | 끄기, N분 뒤 다시. 그룹 알람 이름과 시각 | 시험 울림 또는 실제 회차 |
| 4 | 울림 준비 상태 | 정확한 알람, 전체 화면 알림, 알림, 알람 음량이 모두 준비됨 + 1분 시험 울림 | 모든 권한 허용 상태 |
| 5 | 알람 편집 | 시각 다이얼, 반복 요일, 알람음, 울림 방식(소리+진동, 소리만, 진동만) | 새 알람 |
| 6 | 해제와 스누즈 범위 또는 응답 공유 | “내 기기에만”이 기본이고 허락한 멤버끼리만 함께 끄기 | 그룹 설정 화면 |
| (예비) | 설정 > 내 데이터 | 내보내기와 계정 삭제(신뢰 메시지) | |
| (0.2.4 뒤) | 웹 QR 승인 화면 | 휴대폰으로 웹 로그인 승인 | 0.2.4 병합 뒤 |

언어: ko-KR, en-US, ja-JP 각각 같은 6장. 앱 언어는 앱별 언어 설정(설정 > 언어)이나 시스템 언어로 바꾼다. 문구가 잘리면 찍기 전에 고친다(`LanguageSheets` 잘림 단언).
시간 형식: ko, ja는 12시간(오전/오후) 또는 24시간 중 하나로 통일, en은 12시간.

### 찍는 방법

i18n-plan 4.2는 “desktopTest 시트에서 고른 화면을 휴대폰 프레임에 넣는다”고 정했다. 다만 시트는 데스크톱 Skia 렌더링이라 Android의 블러(유리), 상태 표시줄, 시스템 알림과 다를 수 있다. Play는 스크린숏이 앱을 정확히 보여 주기를 요구하므로 **Android 실제 렌더링으로 찍는 것을 제안**한다. 시트는 잘림 점검과 화면 고르기에 쓴다. 두 방식의 결과를 나란히 보고 다르면 Android 캡처를 쓴다(사용자 확인).

1. **서버와 가짜 데이터**: 운영 서버에 가짜 계정을 만들지 않는다. 로컬 스택 `web/webcheck/stack.sh`(Caddy, 서버, PostgreSQL, `AUTH_VERIFIER=dev-insecure`의 `dev:<subject>` 토큰, `DEPLOY_ENV=production`이면 기동 거부)를 쓴다. 멤버 4명의 dev 계정으로 API(`POST /groups`, 초대 만들기와 수락, 그룹 알람, 참여)를 불러 시드한다. `flows/support.ts`의 `Phone` 도우미가 같은 방식이다. 시드 스크립트는 아직 없다(남은 이슈).
2. **앱**: debug 빌드를 로컬 서버에 붙인다. `-PlarmuApiBaseUrl=http://<기기에서 보이는 주소>:<포트>/api/v1 -PlarmuDevAuth=true -PlarmuFirebase=false`(build.gradle.kts 주석). debug는 라벨과 기기 목록 이름에 `-debug`가 붙으니 그 화면은 찍지 않거나 확인한다. 기기에서 로컬 스택 주소가 보이는지(redroid 10.0.11.3, 공식 에뮬레이터의 `10.0.2.2`)는 **확인 필요**.
3. **기기**: 공식 에뮬레이터를 1080×1920(420dpi 안팎) 프로필로 만들거나 redroid 해상도를 1080×1920으로 띄운다(메모리 기록: redroid와 공식 에뮬레이터는 교대로, 쓸 때만 켬). 실기기 S24+는 1080×2340이라 9:16이 아니다(잘라 내면 화면이 달라지므로 비추천).
4. **상태 표시줄**: 시스템 UI 데모 모드로 시각(예: 6:00), 배터리 가득, 알림 아이콘 없음으로 고정한다.
   `adb shell settings put global sysui_demo_allowed 1`, `adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 0600`, `-e command battery -e level 100 -e plugged false`, `-e command notifications -e visible false`.
5. **울림 화면**: 저장 결과의 1분 시험 울림 또는 1분 뒤 알람으로 띄우고 `adb exec-out screencap -p`로 찍는다.
6. 이름과 데이터는 모두 가상: 예) ko 민지, 지훈, 서연, 도윤 / en Mina, Jay, Sara, Leo / ja ミナ, ハル, サキ, リク. 실제 이메일이나 Google 프로필 사진은 화면에 나오지 않게 한다.

## 3. 그래픽 이미지(1024×500) 시안 메모

- 배경: 앱과 같은 새벽 그라데이션.
- 가운데: 휴대폰 3대(또는 휴대폰 2대와 PC 브라우저 1개)에 같은 시각이 떠 있는 장면.
- 글자: 넣는다면 영어 한 줄(`Wake up together`)만, 또는 언어별로 만든다. Play는 언어별 그래픽을 따로 올릴 수 있다.
- 가장자리는 잘릴 수 있으니 요소를 가운데에 둔다.

## 4. 언어별 정리

| 언어 | 스크린숏 | 그래픽 이미지 | 아이콘 |
|---|---|---|---|
| en-US(기본) | 6장 | 공용(글자 없으면) | 공용 |
| ko-KR | 6장 | 공용 또는 ko | 공용 |
| ja-JP | 6장 | 공용 또는 ja | 공용 |

## 5. 심사용 로그인(앱 액세스)이 필요한가

필요하다. 공식 문서: “앱 전체나 일부가 로그인 정보로 제한되면 접근에 필요한 모든 정보를 제공해야 한다”. Larmu는 개인 알람은 로그인 없이 되지만, 그룹, 여러 기기 동기화, 웹 관리, PC 로그인 승인은 Google 로그인이 있어야 열린다. 등록 문구가 그룹을 핵심으로 소개하므로 심사자가 그룹 기능에 닿을 수 있어야 한다.

제약:

- 로그인은 Google 계정뿐이다(아이디와 비밀번호 없음). 운영 서버는 dev 토큰을 받지 않는다.
- 초대 링크는 기본 24시간, 최대 7일이라(PRD 7.1 Invite) 오래 쓰는 초대 링크를 줄 수 없다.
- 무료 플랜은 계정당 알람 받는 기기 3대(`Entitlements.FREE`). 심사 기기가 늘면 한도에 닿을 수 있다.

제안:

1. 심사 전용 Google 계정 2개를 만든다(A: 심사자에게 줄 계정, B: 같은 그룹의 다른 멤버). 둘 다 성인으로, 개인 정보 없이.
2. 운영 앱에서 A가 그룹 “Larmu Review”를 만들고 B를 초대해 가입시킨 뒤, 그룹 알람 2개(B가 참여)를 둔다. A의 기기 목록은 비워 둔다.
3. 콘솔 앱 액세스에 A의 이메일과 비밀번호, 아래 안내를 넣는다. 비밀번호는 저장소와 문서에 쓰지 않는다.
4. 새 기기 로그인 때 Google이 추가 확인(전화, 기기 확인)을 요구할 수 있다. 2단계 인증을 켜지 않은 계정으로 두는 것과 그 경우의 확인 방법은 **확인 필요**(Google 계정 보안 정책은 Play 문서 밖). 막히면 “아무 Google 계정으로 로그인해 새 그룹을 만들어도 된다”를 함께 적는다.
5. 심사가 끝나면 A의 기기 목록을 정리한다(알람 기기 3대 한도).

콘솔 “기타 안내” 칸 문구:

- en: `Personal alarms work without signing in. Groups, sync across devices and web management need Google sign-in. Tap "Start with an account" (in Settings or on the Together tab) and sign in with the test Google account above. It is already in the group "Larmu Review" with a second member and two group alarms. Joining a group turns no alarm on: open a group alarm and turn on "My participation" to have it ring on this phone. Any other Google account also works; it can create its own group. The 1-minute test in Ring readiness checks the sound.`
- ko(참고): `개인 알람은 로그인 없이 됩니다. 그룹, 기기 간 동기화, 웹 관리는 Google 로그인이 필요합니다. 설정이나 함께 탭의 “계정으로 시작”을 눌러 위 시험용 Google 계정으로 로그인하세요. 이 계정은 이미 그룹 “Larmu Review”에 다른 멤버 1명, 그룹 알람 2개와 함께 들어 있습니다. 그룹에 들어가도 알람은 켜지지 않으니, 그룹 알람을 열어 “내 참여”를 켜면 이 휴대폰에서 울립니다. 다른 Google 계정으로 로그인해 새 그룹을 만들어도 됩니다. 울림 준비의 1분 시험 울림으로 소리를 확인할 수 있습니다.`

버튼 이름(`common.startAccount` “계정으로 시작”/Start with an account, `edit.join` “내 참여”/My participation, `tabs.together` “함께”/Together)은 0.2.4 빌드의 실제 문구와 맞춰 제출 전에 고친다(`ui-contract/i18n/strings.json` en 값).
