# 권한과 Play 신고

작성 2026-12-09. 기준은 `androidApp/src/main/AndroidManifest.xml`과 실제 배포한 0.2.3 릴리스 APK(`~/larmu-apks/larmu-0.2.3-7-68b709e.apk`)의 `aapt2 dump permissions`다(라이브러리가 병합한 권한 포함). targetSdk 37.

공식 근거:

- [Permissions and APIs that Access Sensitive Information](https://support.google.com/googleplay/android-developer/answer/16558241?hl=en)(정확 알람, 전체 화면 인텐트 절)
- [Understanding foreground service and full-screen intent requirements](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en)(FGS 신고 항목과 영상, FSI 신고)
- [Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/9888379?hl=en)(FGS 권한 정책: systemExempted 예외)
- Android: [Schedule alarms](https://developer.android.com/develop/background-work/services/alarms/schedule), [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)

## 1. 전수 목록

| 권한 | 출처 | 종류 | Play 신고 | 앱에서 쓰는 곳 |
|---|---|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | 앱 | 일반 | 없음 | 서버 동기화, 연결 상태 |
| `SCHEDULE_EXACT_ALARM`(maxSdk 32) | 앱 | 특별 접근(사용자 허용) | 없음(아래 2.1) | Android 12, 12L에서만 정확 알람 |
| `USE_EXACT_ALARM` | 앱 | 제한(설치 시 허용) | **정확 알람 신고** | Android 13+ 정확 알람 |
| `USE_FULL_SCREEN_INTENT` | 앱 | Android 14+ 특별 접근 | **전체 화면 인텐트 신고** | 잠금 화면 울림 화면 |
| `FOREGROUND_SERVICE` | 앱 | 일반 | | 울림 서비스 |
| `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` | 앱 | 일반 | **FGS 신고(systemExempted)** | 울림 서비스(진동, Android 14+) |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | 앱 | 일반 | **FGS 신고(mediaPlayback)** | 울림 서비스(알람 소리) |
| `RECEIVE_BOOT_COMPLETED` | 앱 | 일반 | 없음 | 재부팅 뒤 다시 예약 |
| `POST_NOTIFICATIONS` | 앱 | 런타임 | 없음 | 울림 알림, 상태 알림 |
| `VIBRATE`, `WAKE_LOCK` | 앱 | 일반 | 없음 | 울리는 동안 진동, 깨우기 |
| `CAMERA`(`camera.any` required=false) | 앱 | 런타임 | 없음(데이터 보안: 수집 안 함) | PC 로그인 QR 읽기 |
| ~~`USE_BIOMETRIC`, `USE_FINGERPRINT`~~ | androidx.biometric 1.1.0(androidx.credentials 1.6.0의 compile 의존) | 일반 | 없음 | 쓰지 않음. **`play-fixes`에서 뺌**(P1), 0.2.3 APK에만 있음 |
| `com.google.android.c2dm.permission.RECEIVE` | firebase-messaging 26.0.1 | 일반 | 없음 | FCM 수신 |
| `app.larmu.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | androidx.core | 앱 내부 서명 권한 | 없음 | 내부 수신기 보호 |

debug 매니페스트의 진단 화면, 스파이크, 프로브는 릴리스에 없다(`checkReleaseApkBoundary`). `scheduleExact` 맛은 스파이크 전용으로 릴리스에 쓰지 않는다.
위치, 연락처, 저장소, 마이크, 근처 기기, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `SYSTEM_ALERT_WINDOW`, `AD_ID`는 없다.

예정된 정책 변경(2027-01-27, 2027-08-25: 위치, 연락처, 연락처 관리, 로컬 네트워크 권한 신고)은 위 권한을 쓰지 않아 해당이 없다(같은 정책 문서의 “Changes are coming”). 로컬 네트워크 권한은 targetSdk 37 앱에 신고를 요구하지만 Larmu는 그 권한을 선언하지 않는다.

## 2. 신고가 필요한 것

### 2.1 정확 알람: `USE_EXACT_ALARM`(Android 13+)과 `SCHEDULE_EXACT_ALARM`(Android 12, 12L)

- 무엇을 쓰나: Android 13 이상은 `USE_EXACT_ALARM`(설치 때 허용, 이용자가 끌 수 없음). Android 12와 12L은 `USE_EXACT_ALARM`이 없으므로 `SCHEDULE_EXACT_ALARM`(maxSdk 32, 이용자가 “알람 및 리마인더”에서 허용). Android 10, 11은 권한이 필요 없다.
- 정책: `USE_EXACT_ALARM`은 제한 권한이고 “앱의 핵심 기능이 알람 또는 타이머 앱”이면 허용된다. 콘솔 신고로 앱 기능을 밝힌다. 요건을 못 맞추면 게시가 막힌다(정책 원문 “The app is an alarm or timer app”, “Complete Play Console declaration to indicate app functionality”).
- Larmu의 근거: 앱의 유일한 핵심 기능이 이용자가 정한 시각에 울리는 알람이다(등록 문구 첫 문장, PRD 1절). 알람은 기기 안에서 `setAlarmClock` 계열 정확 알람으로 예약된다(docs/worklog.md 결정/한계, PRD 5.2).
- 콘솔 화면과 선택지 이름은 **확인 필요**(정책은 “Play Console declaration”만 말함). 앱 콘텐츠에 정확 알람 항목이 뜨면 “알람 시계 또는 타이머”에 해당하는 선택지를 고른다.
- 제출 문구:
  - ko: `Larmu는 알람 앱입니다. 이용자가 직접 정한 시각(개인 알람과, 그룹이 함께 정한 그룹 알람)에 정확히 울리는 것이 앱의 핵심 기능입니다. 알람은 기기 안에 정확 알람으로 예약되어 네트워크 없이도 정한 시각에 울립니다. 정확 알람은 이용자가 만든 알람 회차에만 쓰고, 동기화나 그 밖의 작업에는 쓰지 않습니다.`
  - en: `Larmu is an alarm clock app. Its core function is ringing at the exact time the user sets, for personal alarms and for group alarms agreed in a group. Alarms are scheduled on the device as exact alarms so they ring on time without a network connection. Exact alarms are used only for the alarm occurrences the user created, never for sync or other background work.`
- 거부 시 흐름(Android 12, 12L에서 허용하지 않았을 때): 울림 준비 화면에 “정확한 알람” 항목과 “설정 열기”(시스템의 알람 및 리마인더 화면)가 뜬다. 허용 전에는 울림 서비스를 시작하지 않고 “알림으로만 울려요” 제한 알림으로 알린다(`app.ring.limited`). 무음 오디오로 우회하지 않는다(docs/worklog.md, ADR 0016).

### 2.2 전체 화면 인텐트: `USE_FULL_SCREEN_INTENT`

- 정책: targetSdk 34+는 특별 접근 권한이다. 핵심 기능이 알람 설정이거나 전화, 영상 통화 수신인 앱만 기본으로 허용된다. 콘솔 앱 콘텐츠에서 핵심 기능 신고를 해야 기본 허용 대상이 된다. 신고하지 않거나 승인되지 않으면 새 설치에서 이용자에게 허용을 받아야 하고, 거부되면 기능을 낮춰야 한다(13392821 “Full-screen intent requirements”).
- 신고 선택: “알람 설정”이 핵심 기능(알람 시계).
- 제출 문구:
  - ko: `Larmu는 알람 앱입니다. 전체 화면 인텐트는 이용자가 예약한 알람이 울리는 순간에만, 잠금 화면 위에 울림 화면(끄기, 다시 울림 버튼)을 띄우는 데 씁니다. 광고, 홍보, 그 밖의 알림에는 쓰지 않습니다. 이용자가 Android 설정에서 끄면 같은 알람이 소리와 진동, 헤드업 알림으로 울리고, 알림을 누르면 울림 화면이 열립니다.`
  - en: `Larmu is an alarm clock app. The full-screen intent is used only when an alarm the user scheduled starts ringing, to show the ringing screen (Stop and snooze buttons) over the lock screen. It is never used for ads, promotions or other notifications. If the user turns it off in Android settings, the same alarm rings with sound, vibration and a heads-up notification, and tapping the notification opens the ringing screen.`
- 앱 내 흐름: Android 14+에서 `canUseFullScreenIntent()`가 거짓이면 울림 준비 화면에 “전체 화면 알림”(`ready.fullscreen`, 이유 “잠금 화면에 알람을 띄우려면 허용하세요.”)과 “설정 열기”(`ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`)가 뜬다. 방침 10절에 선택 권한으로 적혀 있다.

### 2.3 포그라운드 서비스(FGS): `AlarmRingingService` 하나, 유형 `systemExempted|mediaPlayback`

- 매니페스트: `android:foregroundServiceType="systemExempted|mediaPlayback"`. 병합된 릴리스 매니페스트에서 FGS 유형을 가진 서비스는 이것뿐이다(WorkManager의 서비스는 유형 없음).
- 동작: 알람이 울리는 동안에만 돈다. Android 14+는 진동만이면 `systemExempted`, 소리를 내면 `systemExempted|mediaPlayback`으로 시작한다. Android 10~13은 `systemExempted`를 넘기지 않는다. 끄기, 다시 울림, 그 회차의 마감(최대 10분 또는 회차 만료)에 멈춘다. 알림(끄기, N분 뒤 다시)이 늘 보인다(docs/worklog.md 결정/한계, `AlarmRingingService` 주석).
- 정책: 신고는 targetSdk 34+ 앱이 쓰는 유형마다 한다. 유형마다 기능 설명, 시스템이 미루면 생기는 영향, 중단하면 생기는 영향, **기능을 보여 주는 영상 링크**, 용도 선택이 필요하다(13392821). `systemExempted`는 FGS 사용 기준의 예외 유형이다(9888379 “exempt … systemExempted”). Android 문서상 `systemExempted`는 `SCHEDULE_EXACT_ALARM` 또는 `USE_EXACT_ALARM`을 가진 앱이 쓸 수 있다.
- **확인 필요**: 콘솔 신고 목록에 `systemExempted`가 따로 나오는지, 나오면 영상도 요구하는지. 공식 표의 용도 목록에는 없다(비완전 목록이라 직접 입력 가능). 아래 문구와 영상을 두 유형에 같이 쓰도록 준비한다.
- mediaPlayback 용도: 목록의 “미디어 재생(Media Playback)”이 가장 가깝지만 공식 설명은 “백그라운드에서 오디오, 영상 재생을 이어감”이고 영상 요건은 “이용자가 재생을 시작하는 장면”이다. 알람 소리는 이용자가 미리 예약한 재생이므로 **용도를 직접 입력**(“알람 울림 소리”)하는 쪽을 제안한다. 반려되면 문구를 보완한다.

제출 문구:

| 칸 | ko | en |
|---|---|---|
| 기능 설명 | `이용자가 예약한 알람이 울리는 동안 알람 소리(mediaPlayback)와 진동(systemExempted)을 내고 울림 알림을 보여 줍니다. 이용자가 끄거나 다시 울림을 누르거나 정해진 울림 시간(최대 10분)이 지나면 바로 멈춥니다.` | `While an alarm the user scheduled is ringing, the service plays the alarm sound (mediaPlayback) and vibrates (systemExempted) and shows the ringing notification. It stops as soon as the user stops or snoozes it, or when the ringing time (at most 10 minutes) ends.` |
| 시스템이 미루면 | `알람이 정한 시각에 울리지 않아 이용자가 일어나지 못하거나 약속을 놓칩니다. 알람 앱의 핵심 기능이 동작하지 않습니다.` | `The alarm does not ring at the set time, so the user may oversleep or miss what the alarm was for. The core function of the alarm app fails.` |
| 시스템이 중단하면 | `울리던 알람 소리와 진동이 이용자가 끄기 전에 멈춰 알람을 듣지 못할 수 있습니다.` | `The alarm sound and vibration stop before the user turns them off, so the user may not hear the alarm.` |
| 영상 링크 | 4절 영상(비공개 링크) | same |

### 2.4 신고가 필요 없는 것(사용 흐름만)

- `POST_NOTIFICATIONS`(Android 13+): 울림 준비 화면의 “알림”(`ready.notif`, “울림과 스누즈 알림을 받으려면 허용하세요.”)에서 이용자가 누를 때 시스템 대화상자로 묻는다. 거부해도 알람은 울리지만 울림 알림이 보이지 않을 수 있다(방침 10절).
- `CAMERA`: 설정 > PC에서 로그인(`app.pc.entry`)으로 스캐너를 열 때만 묻는다. 프레임은 기기 안에서 해석하고(zxing, Google Play 서비스 없음) 저장하거나 보내지 않는다. 카메라가 없거나 거부하면 시스템 카메라 앱으로 찍어도 된다(`app.pc.camera`, App Link `https://larmu.app/pair`).
- `RECEIVE_BOOT_COMPLETED`: `RecoveryReceiver`가 부팅, 잠금 상태 부팅, 잠금 해제, 앱 업데이트, 시각과 시간대 변경 때 알람을 다시 예약만 한다(울림 서비스는 알람 시각에 시작, AGENTS.md “Boot Receiver는 예약만”).
- `VIBRATE`, `WAKE_LOCK`: 울리는 동안만.

## 3. 정리할 것

| # | 내용 | 제안 |
|---|---|---|
| P1 | `USE_BIOMETRIC`, `USE_FINGERPRINT`가 APK에 들어 있지만 앱은 생체 인증을 쓰지 않는다. 방침 10절에도 없다 | **고침**(`play-fixes`): 출처는 androidx.credentials 1.6.0 → androidx.biometric 1.1.0의 매니페스트. 메인 매니페스트에 `tools:node="remove"` 두 줄, APK 검사가 병합 매니페스트에 다시 생기면 실패. 앱 코드에 생체 인증 호출이 없고 Google 로그인은 `GetGoogleIdOption`(화면은 Play 서비스 프로세스)이라 영향 없다고 봄. 실기기 Google 로그인 한 번 확인은 남음 |
| P2 | README(지금 docs/worklog.md) “매니페스트의 자동 확인 경로는 `/invite` 하나”는 옛 문장이다. 지금 매니페스트는 `/pair`도 자동 확인한다 | **고침**(`play-fixes`, README App Links 줄, 지금 docs/worklog.md) |
| P3 | 콘솔의 정확 알람 신고 화면, FGS 목록의 systemExempted 표시는 실제 콘솔에서 확인해야 한다 | 첫 AAB 업로드 뒤 앱 콘텐츠의 “조치 필요” 탭을 보고 이 문서를 고친다 |

## 4. FGS와 FSI 영상 시나리오

공식 요건: 이용자가 앱에서 그 기능을 시작하기까지의 단계를 보여 준다(13392821). 링크로 제출한다(호스팅은 비공개 YouTube가 흔하지만 형식 요건은 **확인 필요**).

1. 릴리스 빌드(또는 내부 테스트 트랙에서 받은 앱)를 새로 설치한 휴대폰(Android 14 이상, 실기기 S24+ 제안)에서 시작.
2. 오늘 화면에서 새 알람을 만들고 지금부터 1~2분 뒤로 저장(또는 저장 결과의 “1분 시험 울림”). 울림 방식은 소리+진동.
3. 화면을 끄고 잠근다.
4. 알람 시각에 화면이 켜지며 잠금 화면 위로 울림 화면이 뜨고 소리가 난다(FSI, mediaPlayback). 알림 창을 내려 울림 알림(끄기, N분 뒤 다시)을 보여 준다.
5. “N분 뒤 다시”를 눌러 멈추는 것, 다시 울린 뒤 “끄기”로 끝내는 것을 보여 준다.
6. 울림 방식을 진동만으로 바꾼 알람으로 3~5를 짧게 반복(systemExempted).

화면에 개인 정보(실제 이메일, 실제 이름)가 나오지 않게 시험 계정이나 로그인 없는 개인 알람으로 찍는다.
