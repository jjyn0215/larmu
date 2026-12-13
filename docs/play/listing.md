# Play 스토어 등록 정보 (listing)

작성 2026-12-09, 기준 master `61ef9c3d`(앱 0.2.3, versionCode 7). 콘솔 입력은 사용자가 한다.

**문구 원본은 `docs/store/listing.json`이다**(i18n-plan 4.2, `web/scripts/languages.test.mjs`가 길이, 가운데 점, 용어를 검사).
아래 본문은 그 파일을 그대로 옮긴 것이다. 고칠 때는 listing.json을 먼저 고치고 이 문서를 맞춘다.
Play는 언어마다 앱 이름 30자, 짧은 설명 80자, 전체 설명 4,000자까지 받는다(전각과 반각 같은 수로 셈).
근거: [Create and set up your app](https://support.google.com/googleplay/android-developer/answer/9859152?hl=en).

## 1. 언어별 문구

| Play 로캘 | 앱 이름(자) | 짧은 설명(자) | 전체 설명(자) | 상태 |
|---|---|---|---|---|
| en-US(기본 언어) | 20 | 78 | 1,156 | 등록 가능 |
| ko-KR | 20 | 51 | 605 | 등록 가능 |
| ja-JP | 22 | 51 | 641 | 등록 가능 |
| zh-CN, zh-TW(zh-HK 복사), es-419(es-ES 복사), de-DE, fr-FR(fr-CA 복사) | 없음 | | | 앱에서 그 언어가 `shipped`가 된 뒤에만 연다 |

- 기본 언어는 en-US로 둔다(콘솔 기본값, 등록하지 않은 언어에는 기본 언어나 자동 번역이 보임).
- 세 언어 모두 가운데 점이 없고 한도 안이다(2026-12-09 다시 셈).

### ko-KR

- 앱 이름: `Larmu - 함께 맞추는 그룹 알람`
- 짧은 설명: `가족, 스터디, 러닝 모임이 같은 시각에 함께 울리는 그룹 알람. 받을 알람은 각자 골라요.`
- 전체 설명:

```text
가족, 스터디, 러닝 모임이 같은 시각에 일어나도록 알람을 함께 맞추는 그룹 알람이에요. 받을 알람은 각자 골라요.

같은 시각에 함께 울려요
그룹 알람은 참여한 멤버의 휴대폰마다 따로 예약돼서, 정한 시각에 모두 함께 울려요. 시작 시간을 바꾸면 모두의 휴대폰에 새 시각으로 다시 예약돼요.

받을 알람만 켜요
그룹에 들어가도 알람은 꺼진 채로 시작해요. 알람마다 내가 받을지 직접 골라요.

끄는 건 각자
해제와 스누즈는 기본으로 내 기기에만 적용돼요. 서로 허락한 멤버끼리만 함께 끌 수 있고, 허락은 언제든 거둘 수 있어요.

인터넷이 끊겨도 울려요
알람은 휴대폰 안에 예약돼요. 비행기 모드에서도, 휴대폰을 다시 켠 뒤에도 제시간에 울려요. 처음에는 1분 시험 알람으로 소리를 확인해요.

일정은 웹에서도 관리해요
PC 브라우저에서 알람을 만들고 고치면 멤버 휴대폰에 반영돼요.

내 알람은 로그인 없이 바로 써요. 그룹을 만들거나 들어갈 때만 Google 계정으로 로그인해요.

무료로 써요. 알람 받는 기기, 웹 로그인, 그룹 수 같은 사용량에 한도가 있어요.

Android 10 이상에서 쓸 수 있어요. 휴대폰이 꺼져 있거나 앱을 강제로 종료했다면 울릴 수 없어요.
```

### en-US

- App name: `Larmu - Group alarms`
- Short description: `Group alarms that ring at one shared time. Everyone picks what rings for them.`
- Full description:

```text
Group alarms that set one wake-up time for your family, study group or running club. Everyone picks what rings for them.

One time, every phone rings
A group alarm is scheduled on each member's own phone, so they all ring at the time you set. Move the start time and every phone reschedules to the new one.

Turn on only what you want
Joining a group turns nothing on. You decide, alarm by alarm, what rings for you.

Dismiss your own
Dismiss and snooze reach only your own devices by default. Members can dismiss together only if they allow it, and they can take it back any time.

Rings with no connection
Alarms are scheduled on the phone itself. They ring in airplane mode and after a restart. A one-minute test alarm checks the sound first.

Manage schedules on the web too
Create and edit alarms in a desktop browser and they reach members' phones.

Your own alarms work without an account. Sign in with Google only to create or join a group.

It's free. The free plan has usage limits, such as on devices that receive alarms, web sign-ins and groups.

Works on Android 10 or later. A phone that is off, or an app that was force-stopped, cannot ring.
```

### ja-JP

- アプリ名: `Larmu - 一緒に起きるグループアラーム`
- 簡単な説明: `家族、勉強会、ランニングクラブで同じ時刻に鳴るグループアラーム。受け取るアラームはそれぞれが選びます。`
- 詳しい説明:

```text
家族、勉強会、ランニングクラブの起きる時刻をひとつにそろえるグループアラームです。受け取るアラームはそれぞれが選びます。

同じ時刻に一緒に鳴ります
グループアラームは参加したメンバーのスマートフォンごとに設定されるので、決めた時刻にみんな一緒に鳴ります。開始時刻を変えると、みんなのスマートフォンに新しい時刻で設定し直されます。

受け取るアラームだけをオンに
グループに参加しても、アラームはオフのまま始まります。受け取るかどうかはアラームごとに自分で選びます。

止めるのはそれぞれ
解除とスヌーズは初期設定で自分の端末にだけ適用されます。お互いに許可したメンバー同士だけが一緒に止められ、許可はいつでも取り消せます。

オフラインでも鳴ります
アラームはスマートフォンの中に設定されます。機内モードでも、再起動した後でも時間どおりに鳴ります。最初に1分後のテストアラームで音を確かめます。

予定はWebでも管理できます
PCのブラウザでアラームを作成したり編集したりすると、メンバーのスマートフォンに反映されます。

自分のアラームはログインなしですぐに使えます。グループを作成したり参加したりするときだけ、Googleアカウントでログインします。

無料で使えます。アラームを受け取る端末、Webログイン、グループの数など、利用量には上限があります。

Android 10以降で使えます。スマートフォンの電源が切れていたり、アプリを強制停止していたりすると鳴りません。
```

### 정책 대조(문구)

- 순위, 수상, “최고”, “#1”, 가격 홍보 표현이 없다. 스크린숏과 그래픽에도 쓰지 않는다([Add preview assets](https://support.google.com/googleplay/android-developer/answer/9866151?hl=en) “Do not include … Best, #1, Top, New, Discount”).
- 키워드 반복이 없다(같은 문서의 “Repetitive or irrelevant keyword usage” 경고).
- “가족”이 나오지만 아동 대상 홍보가 아니다. 그래픽에 어린이 캐릭터나 유아풍 그림을 쓰지 않는다(대상 연령 13+ 신고와 맞추기, [target audience](https://support.google.com/googleplay/android-developer/answer/9867159?hl=en) “Apps primarily designed for children”).
- 실제 기능과 맞다: 웹 관리(운영 중), 오프라인 울림, 1분 시험, 로그인 없는 개인 알람, 무료 한도(약관 무료 한도 표).

### 0.2.4 때 넣을 수 있는 문구(제안, 선택)

0.2.4(그룹 나가기와 삭제, 웹 QR 승인 화면)는 등록 문구를 꼭 바꿀 변경이 아니다. 웹 QR 로그인이 운영에 나간 뒤 넣고 싶다면 “일정은 웹에서도 관리해요” 문단 끝에 한 문장을 더한다. listing.json에 먼저 넣고 `languages.test.mjs`를 돌린다.

- ko: `휴대폰으로 QR을 찍어 웹에 로그인할 수도 있어요.`
- en: `You can also sign in on the web by scanning a QR code with your phone.`
- ja: `スマートフォンでQRコードを読み取ってWebにログインすることもできます。`

## 2. 카테고리와 태그(제안)

근거: [Choose a category and tags](https://support.google.com/googleplay/android-developer/answer/9859673?hl=en)(태그 최대 5개, 목록에서 고름).

- 앱 유형: 앱(게임 아님). 무료.
- 카테고리: **도구(Tools)** 제안. 다른 후보는 생산성(Productivity), 라이프스타일(Lifestyle). 알람과 시계 앱이 주로 도구에 있다는 것은 관찰이고 정책 요건이 아니다.
- 태그: 콘솔의 “추천 태그”에서 알람, 시계 계열을 먼저 고른다. 후보는 알람 시계(Alarm clock), 시계(Clock), 일정 또는 생산성 계열. **정확한 태그 이름은 콘솔 목록에서 확인 필요**(공식 문서에 전체 목록이 없음).

## 3. 연락처와 URL(스토어 설정, 앱 콘텐츠)

| 항목 | 값 | 비고 |
|---|---|---|
| 이메일(필수) | `web/src/operator.json`의 `email` | 웹과 앱의 문의 주소와 같은 값(docs/worklog.md: 공개 게시 지시). 사이트 `/support/`와 같다 |
| 웹사이트 | `https://larmu.app/` | 로그인 없이 열림(2026-12-09 200 확인) |
| 전화 | 비움 | 선택 항목 |
| 개인정보처리방침(앱 콘텐츠, 칸 1개) | `https://larmu.app/en/privacy/` 제안 | 심사자와 대부분의 언어가 en. ko 원본 `https://larmu.app/privacy/`와 서로 링크됨(hreflang ko/en/x-default 확인). ko로 넣어도 요건은 같다 |
| 개인정보처리방침 ko | `https://larmu.app/privacy/` | 원본 |
| 개인정보처리방침 en | `https://larmu.app/en/privacy/` | 동등 번역. ja 등 다른 언어 사이트도 이 페이지로 연결 |
| 이용약관 | `https://larmu.app/terms/`, `https://larmu.app/en/terms/` | Play에 넣는 칸은 없음. 앱과 웹에서 연결됨 |
| 계정 삭제 URL(데이터 보안) | data-safety.md 4절 | 지금 공개 페이지에 별도 삭제 안내가 없음(남은 이슈) |

처리방침 URL 요건(공개, 유효한 SSL, 지역 제한과 로그인 없음, PDF 아님, 앱에 특정): [Prepare your app for review](https://support.google.com/googleplay/android-developer/answer/9859455?hl=en). `/privacy/`와 `/en/privacy/`는 2026-12-09 이 LXC에서 200이었다. Cloudflare Access가 공개 페이지를 막지 않는지는 해외 접속으로 한 번 더 본다(예전 기록에 Access가 `/`를 막던 시기가 있음, deploy/README).
