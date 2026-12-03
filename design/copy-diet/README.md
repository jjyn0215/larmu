# 알람 화면 문구 정리와 배지 대체안

2026-12-01 / master `bccebeb` 기준 설계. 앱은 Android와 공통 Compose 화면을 조사했다. 웹에는 가운데점과 배지 규칙을 적용하고, 화면 문구 정리는 `web-simple` 작업과 맞춘다. 이 문서의 제안 문구는 기존 키의 모든 호출부를 한꺼번에 바꾸라는 뜻이 아니다. 같은 키의 역할이 다르면 화면별 표시를 먼저 나눈다.

## 1. 울림 화면부터 줄인다

`AlarmActivity`와 앱 내부 울림 진입점이 공유하는 `RingScreen`의 기본 화면에는 **시각, 알람 이름, 스누즈, 해제, 이 기기만 해제**를 둔다. 개인·그룹·시험·오프라인 배지와 반복 요일, 스누즈 사용량 문장, 잠금 해제 안내, 화면 하단 초 단위 문구를 걷어낸다. `울리는 중`은 TalkBack의 창 제목에 남긴다. 큰 시각과 궤도 진행 표시, 크림색 해제와 유리 스누즈 재질은 시안 A를 따른다. 자동 종료는 궤도로 표시하고 접근성에서 필요할 때 확인할 수 있게 한다. 매초 읽지 않는다.

| 조건 | 화면에 남길 정보와 동작 |
| --- | --- |
| 개인·한 회차·정상 | 시각(12시간제면 오전/오후 포함), 이름, `스누즈 5분` / `Snooze 5 min`, `해제` / `Dismiss`. 각 동작의 현재 범위 `내 기기만` / `My devices only`를 짧은 버튼 보조 줄로 표시한다. 별도 `이 기기만 해제` / `Dismiss on this device only`는 항상 보인다. |
| 동의한 그룹 대상으로 전송 | 해당 버튼에 `동의한 멤버` / `Consenting members`를 표시한다. 오프라인이면 같은 보조 정보 영역에 `연결되면 전송` / `Sends when connected`를 추가한다. 그룹 전송을 시도했을 때만 2분 제한을 짧게 알린다. 버튼에는 전송 대기 조건을 먼저 표시한다. 로컬 처리는 즉시 가능하다. 수신 완료 없이 `그룹 해제 완료`를 표시하지 않는다. |
| 스누즈 제한 | 남은 횟수는 버튼 접근성 레이블과 진행 표시로 제공한다. 횟수를 다 쓰면 비활성 버튼에 `스누즈 한도 도달` / `Snooze limit reached`를 표시한다. 다른 이유로 스누즈 불가인 경우도 기존 disabled 및 별도 안내 조건을 검증한다. |
| 여러 회차가 울림 | 현재 회차 조작 아래에 다른 회차의 시각과 이름만 보인다. `이 기기에서 {n}개 해제` / `Dismiss {n} here`는 2개 이상에서만 보인다. 회차 하나를 해제·스누즈하면 다음 회차가 조작 대상으로 올라온다. |
| 잠금 또는 첫 잠금 해제 전 | 이름은 `알람` / `Alarm`으로 표시한다. 일정 이름, 그룹 메타 정보, 다른 회차 이름의 노출을 막는 현행 조건을 유지한다. 엔진이 동작에 적용하는 잠금 상태와 범위 판정을 그대로 사용한다. 잠금 해제 전 이름·그룹 정보가 접근성 노드와 피드백에도 남지 않는지 확인한다. |
| 시험·제한 모드 | 시험은 이름 `시험 알람` / `Test alarm`과 해제만 표시하고 실제로 들렸는지는 종료 후 묻는다. 제한 모드는 발생한 제한과 다음 행동 한 줄을 표시한다. 정확한 알람 권한이 원인이면 울림 준비에서 허용할 수 있게 한다. 알림의 제한 상태도 같은 의미를 유지한다. |
| 조작 피드백 | 나머지 알람의 존재, 그룹 전송 대기·서버 송신, 뒤로 가기 제한처럼 다음 판단에 영향을 주는 경우만 짧게 표시한다. 다른 회차 이름을 알리는 피드백에는 잠금 시 일반 이름을 사용한다. |

PRD 개정 8의 울림 화면 원칙과 §6.3–6.5, §9–10을 기준으로 했다. [PRD-SRS](../../docs/PRD-SRS.md) [시안 A 및 최종 시안](../final/README.md)

### 기존 시안 캡처

- 동시 울림에서 상단 배지, 이름 아래 문장, 모두 해제의 중복 설명을 확인했다. [동시 울림](../final/screenshots/06-ring-multi.png)
- en 12시간제와 글자 크기 200%에서는 분류 배지와 긴 스코프 문장이 시각과 조작을 밀어낸다. [영문 200%](../final/screenshots/10-ring-en-12h-200pct.png)
- 오늘은 날짜와 하늘 이름, 알람 종류와 기기 수가 겹친다. 편집은 다이얼 아래 하늘 설명과 시간대 정보가 길다. [오늘](../final/screenshots/01-today-dawn.png) [그룹 편집](../final/screenshots/02-edit-group-dial.png)

## 2. 배지 대체안

| Mobbin에서 확인한 화면 | 관찰 |
| --- | --- |
| Amazon Alexa (iOS) | 큰 시각 아래 회색 기기 이름 한 줄, 오른쪽에 스위치가 있다. [알람 목록](https://mobbin.com/screens/03ba08f4-f793-4fae-9a81-0eb63353fc2f) |
| Me+ (iOS) | 카드에서 이름, 시각, 반복 요일을 다른 줄에 두고 스위치에 on/off를 맡겼다. [알람 화면](https://mobbin.com/screens/271bcaf6-57d2-4d0d-9233-51731dd4004f) |
| Docusign (웹) | 다른 분야의 예시다. 기록 표에서 시간과 상태를 독립된 열에 두고 상태를 일반 텍스트로 표시한다. [Envelope History](https://mobbin.com/screens/3b9577ec-b873-41e6-8a9b-82588f79da3b) |
| WHOOP (iOS) | 일정 카드의 모드에는 색 면이 있다. 카드 아래 완료 상태는 면 없이 체크 아이콘과 한 줄로 표시한다. [My Schedule](https://mobbin.com/screens/7af269fb-2a3b-40f9-8730-8ae018912a96) |

**권장안은 보조 줄과 상태 열이다.** 알람 이름·시각 아래 배경 없는 보조 글자를 한 줄 둔다. PC 표는 날짜·범위·상태를 각 열에 놓고, 좁은 화면에서는 주 줄과 보조 줄로 접는다. 스위치와 문맥이 이미 알려 주는 상태는 생략한다. 실패와 전송 대기처럼 알아야 할 상태만 기존 경고·시계 아이콘과 짧은 문구를 쓴다. 그룹 정보는 이름만 표시한다. 이름이 없는 그룹 알람은 공통 그룹 레이블을 사용한다. 가는 숫자 주변의 면적이 줄어 들고, 유리 카드는 정보를 담는 하나의 면으로 읽힌다.

**대안은 배경 없는 아이콘과 텍스트다.** 같은 행에서 적용 상태를 훑어야 하는 기기·전송 목록에 적합하다. 체크·시계·경고·꺼짐처럼 모양을 달리하고 색은 보조 단서로만 쓴다. 그룹 색 점은 구슬과 의미가 겹치므로 그룹 식별 아이콘 하나만 쓴다. 이름 없이도 의미를 알 수 있는 조작 아이콘은 기존 접근성 레이블을 유지한다. 예약, 서버 저장, 실제 적용, 미확인은 모두 다른 의미로 남긴다.

시안 A의 카드·배경과 기존 터치 영역을 활용한다. 텍스트를 둘러싼 고정 폭과 배지 패딩을 제거한다. 글자 크기 200%에서 보조 줄 줄바꿈을 허용하고 어두운 하늘과 밝은 하늘 양쪽에서 대비를 확인한다. 기존 상태 알림의 `role=status`와 TalkBack 읽기 순서를 보존한다.

| 플랫폼 / 사용처 | 상태·레이블 | 대체 |
| --- | --- | --- |
| Compose `components/Badge.kt` | 배경 면, 색 점/아이콘, 텍스트 | 호출부 이관 뒤 제거. 예외 상태에는 기존 `ApplyStatusIcon`과 평문을 사용한다. |
| Android `ring/RingScreen.kt` `TopBadges` | 울리는 중, 그룹, 시험, 개인, 오프라인 | 전부 화면 상단에서 삭제. 접근성 창 제목, 시험 이름, 해당 버튼 상태로 이동한다. |
| Compose `today/TodayScreen.kt` 히어로 | 그룹 이름, 개인, 이 기기, 내 기기 N대 | 그룹명만 이름 아래. 기본 개인·이 기기 표시는 삭제. 여러 기기는 편집·기기 상세로 이동. |
| Compose `TodayScreen.kt` 목록 행 | 그룹 이름, 꺼짐, 미참여, 스누즈 중 | 그룹명 보조 줄. 스위치가 알려 주는 꺼짐 삭제. 꺼짐과 구분되는 미참여는 평문 유지. 스누즈는 재울림 시각 한 줄. |
| Compose `TodayScreen.kt` 동기화·동의 | 저장 대기, 적용 실패, 일정 충돌, 재동의 미반영, 원격 미확인 | 경고/대기 아이콘 + 짧은 평문. 여러 상태가 있는 카드에는 긴급한 한 건을 표시하고 나머지는 편집 상세에서 확인한다. 실패·충돌·재동의 문제를 단순 전송 대기로 합치지 않는다. |
| Compose `TodayScreen.kt` 시간대 | 다른 시간대, 서머타임 시작/종료 | 기준 도시와 이 기기 시각을 보조 줄로. 서머타임 전환 날짜와 새 시각은 영향받는 경우 편집의 다음 울림에 표시. |
| Compose `editor/EditorScreen.kt`, `GroupEditorScreen.kt` | `이 기기` 상태 행, 그룹/rev 메타, 반복/그룹 선택 | 상태 행은 아이콘과 글자, 그룹명만 보조 줄. rev는 충돌 상세에 둔다. 반복 및 그룹 선택은 체크/선택 상태가 있는 목록·요일 행으로 바꾸고 터치 영역을 유지한다. |
| Compose `history/HistoryScreen.kt` 및 `components/Segmented.kt` | 기록 필터, 오늘 알람 종류 등 선택 조작 | 선택 글자 굵기 + 밑줄. 선택 의미와 탭 이동, 키보드 조작 유지. |
| Compose `components/TabBar.kt` | 활성 탭의 내부 알약 | 기존 아이콘·라벨을 유지하고 활성 탭에 짧은 밑줄 또는 강조색을 적용한다. 탭 바 전체 유리 배경은 한 면으로 둔다. |
| Compose `components/Buttons.kt`, `ring/RingScreen.kt` | 큰 해제·스누즈, 일반 텍스트 버튼 | 조작에는 기존 크림/유리 역할을 사용한다. 전체가 캡슐로 보이는 큰 버튼은 중간 모서리 반경의 라운드 사각형을 검토한다. |
| Compose `together/TogetherScreen.kt` | 참여 N/M, 응답 공개/비공개, 보관 | 참여를 보조 수치로 표시한다. 기본 비공개 표기는 그룹 상세에 두고, 공개와 보관은 각각 상태가 필요한 곳에 평문을 쓴다. |
| Compose `together/MembersScreen.kt` 읽기 전용 역할 | 역할 텍스트 배경 | 이름 옆 끝 열의 평문. 역할 선택 메뉴의 조작성 유지. |
| Compose `conflict/ConflictScreen.kt` | 409 | 화면에서 삭제. 충돌 제목과 두 값 비교가 남는다. 진단에서 코드와 revision을 찾을 수 있게 한다. |
| Compose `result/DraftResultScreen.kt` | 별도 배경의 실패/전송 대기 상태 줄 | 면 제거. 아이콘과 전송 상태만 표시하고 제목과 같은 정보는 한 번만 표시한다. |
| Android `ComponentCatalogActivity.kt` | 그룹·개인·꺼짐·대기·미확인·스누즈·시험 예제 | 배지 예제를 새 상태 줄 예제로 교체한다. |
| 웹 `components/Badge.tsx`, `theme/base.css` | 공용 배지와 점, 래퍼 | 상태 열/일반 행으로 이관한 뒤 미사용 스타일을 걷어낸다. |
| 웹 `ringing/RingScreen.tsx` | 울림·개인/그룹·보조 알람 | 상단 배지 삭제. 기기 범위는 조작 버튼에, 탭 제한은 설정/권한과 오류 시점에 둔다. 웹의 기본 조작은 이 브라우저에 한정한다. |
| 웹 `schedules/ScheduleTable.tsx`, `StatusLine.tsx`, `GroupAlarms.tsx` | 꺼짐·미참여·적용 상태 | 각각 다음 울림/적용 열의 평문. 조작 옆 상태는 중복 시 삭제한다. |
| 웹 `account/AccountPage.tsx` | 프로필·표시 형식의 읽기 전용 ×2 | 반복 배지 삭제. 변경 경로가 필요한 경우 한 고정 안내로 합친다. |
| 웹 `devices/DevicesPage.tsx` | 이 브라우저, 422 한도 코드 | 현재 기기는 이름 옆 작은 글자. 한도 대화상자는 해결 행동만 남기고 코드는 진단에 둔다. |
| 웹 `groups/GroupMembers.tsx` | 회수됨, 만료 | 상태 열 평문. 좁은 화면에서는 링크 정보 아래 한 줄. |
| 웹 `ringing/RingSetupDialog.tsx` | 422 브라우저 한도 코드 | 제한과 다른 브라우저 끄기 행동을 남긴다. |
| 웹 `dev/Catalog.tsx` | 표의 꺼짐/적용과 배지 예제 전부 | 상태 열·아이콘 예제와 동일한 화면 사례로 교체한다. |

## 3. 가운데점 대체 규칙

| 규칙 | 적용 |
| --- | --- |
| A. 한쪽 또는 문구 삭제 | 중복 상태, 하늘 이름, 내부 코드, 제목에서 반복되는 안내를 없앤다. |
| B. 주 줄 + 보조 줄 | 날짜·시각·회차·출처 등 필요한 메타데이터는 읽는 순서대로 구조화한다. 넓은 표는 열을 사용한다. 메뉴 항목처럼 한 줄이 필수면 괄호를 쓴다. |
| C. 아이콘 + 텍스트 | 대기/경고/실패는 면 없는 기존 아이콘과 짧은 평문. 색에만 의존하지 않는다. 스위치로 뜻이 분명하면 반복 라벨은 A를 적용한다. |
| D. 문장과 조작 | 실패·권한·동의·전파 대기는 상태를 한 문장으로, 후속 행동은 다음 문장이나 버튼으로 옮긴다. 되돌릴 수 없는 조작의 영향은 확인 화면에 남긴다. |
| E. 목록과 복합어 | 짧은 반복 요일에는 쉼표 또는 요일 슬롯. 일반 명사 열거는 쉼표나 `와/과`로 연결하고 반복 기능명은 짧게 쓴다. |
| F. 특수 표면 | 브라우저 제목은 화면 제목만 또는 하이픈. 브라우저 기기의 새 기본 이름은 `Chrome (Windows)`형으로 생성하고, 기존 저장 이름과 사용자 입력은 원문을 표시한다. 장식용 점 글리프는 빈 셀 표현 또는 아바타 아이콘으로 바꾼다. |

브라우저와 기기 이름 등 표시 값은 입력 그대로 쓴다. 기존 레코드의 가운데점을 치환하는 마이그레이션은 별도 작업이다. 장식 도형과 TalkBack용 시각 구두점은 해당 의미에 따라 처리한다. 문자열 두 개를 연달아 공백만 넣어 붙이거나, 가운데점 전역 치환으로 사용자 데이터까지 바꾸지 않는다.

### 코드 조합 위치

| 위치 | 규칙 | 처리 |
| --- | --- | --- |
| `LarmuApp.kt` [417](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/app/LarmuApp.kt#L417) | A | 오늘 헤더에서 하늘 이름만 생략. |
| `ApplyStatusIcon.kt` [149](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/components/ApplyStatusIcon.kt#L149) | C | 상태와 상세를 독립 텍스트로 배치하며 읽기 순서 유지. |
| `ConflictScreen.kt` [243](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/conflict/ConflictScreen.kt#L243) | B | 위 규칙을 해당 표시 값에 적용. |
| `EditorScreen.kt` [439](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/editor/EditorScreen.kt#L439) | B | 위 규칙을 해당 표시 값에 적용. |
| `TimeZoneSheet.kt` [96](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/editor/TimeZoneSheet.kt#L96) | B | 위 규칙을 해당 표시 값에 적용. |
| `HistoryScreen.kt` [194](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/history/HistoryScreen.kt#L194) [226](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/history/HistoryScreen.kt#L226) [227](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/history/HistoryScreen.kt#L227) | B | 이름과 기록 종류·전송 상태를 별도 요소로. |
| `ReadinessSheet.kt` [115](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/readiness/ReadinessSheet.kt#L115) | C | 항목 이름과 상태를 각각 배치. 제한/허용 필요만 아이콘과 레이블 표시. |
| `RingScreen.kt` [275](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/ring/RingScreen.kt#L275) [318](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/ring/RingScreen.kt#L318) [347](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/ring/RingScreen.kt#L347) | A | 요일·사용 횟수 제거. 버튼에는 범위와 전송 상태를 구조화하고 횟수는 접근성과 진행 표시로 제공. |
| `DeleteAccountScreen.kt` [172](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/DeleteAccountScreen.kt#L172) [246](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/DeleteAccountScreen.kt#L246) [248](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/DeleteAccountScreen.kt#L248) | B | 실패 제목과 다음 행동은 D. 그룹명은 보조 줄이고 역할과 자동 승계는 보조 상태. |
| `DevicesScreen.kt` [136](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/DevicesScreen.kt#L136) [213](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/DevicesScreen.kt#L213) [215](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/DevicesScreen.kt#L215) [224](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/DevicesScreen.kt#L224) | B | 내 기기 상태는 보조 글자. OS 및 최근 접속은 별도 값. 웹 제한은 해당 상태 행에 한 번. |
| `SettingsScreen.kt` [217](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/SettingsScreen.kt#L217) [221](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/SettingsScreen.kt#L221) [279](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/SettingsScreen.kt#L279) [290](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/SettingsScreen.kt#L290) [321](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/settings/SettingsScreen.kt#L321) | B | 시간 예시는 하나, 도시와 UTC는 별도, 전송 실패는 C. 브랜드와 버전은 평문 한 줄. |
| `TodayScreen.kt` [371](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/today/TodayScreen.kt#L371) | B | 위 규칙을 해당 표시 값에 적용. |
| `GroupNow.kt` [86](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/together/GroupNow.kt#L86) [120](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/together/GroupNow.kt#L120) [121](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/together/GroupNow.kt#L121) [133](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/together/GroupNow.kt#L133) | B | 위 규칙을 해당 표시 값에 적용. |
| `GroupScreen.kt` [344](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/together/GroupScreen.kt#L344) [445](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/together/GroupScreen.kt#L445) | B | 반복과 조작 범위를 분리. 역할 옆 자동 승계는 줄바꿈 또는 괄호. |
| `InviteScreen.kt` [259](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/together/InviteScreen.kt#L259) | B | 위 규칙을 해당 표시 값에 적용. |
| `TogetherScreen.kt` [146](../../shared/ui/src/commonMain/kotlin/app/larmu/ui/together/TogetherScreen.kt#L146) | B | 위 규칙을 해당 표시 값에 적용. |
| `DeletePanel.tsx` [178](../../web/src/account/DeletePanel.tsx#L178) [288](../../web/src/account/DeletePanel.tsx#L288) | D | 실패 제목과 행동 분리. 옵션의 역할은 이름 뒤 괄호. |
| `recentSignIn.tsx` [85](../../web/src/account/recentSignIn.tsx#L85) | B | 위 규칙을 해당 표시 값에 적용. |
| `App.tsx` [96](../../web/src/app/App.tsx#L96) | F | 위 규칙을 해당 표시 값에 적용. |
| `Catalog.tsx` [33](../../web/src/dev/Catalog.tsx#L33) [34](../../web/src/dev/Catalog.tsx#L34) [35](../../web/src/dev/Catalog.tsx#L35) [64](../../web/src/dev/Catalog.tsx#L64) [65](../../web/src/dev/Catalog.tsx#L65) [101](../../web/src/dev/Catalog.tsx#L101) | A | 디버그 샘플 메타데이터를 별도 줄로 배치. |
| `DevicesPage.tsx` [127](../../web/src/devices/DevicesPage.tsx#L127) [128](../../web/src/devices/DevicesPage.tsx#L128) [144](../../web/src/devices/DevicesPage.tsx#L144) | B | 수신 기기 수와 웹 브라우저 한도는 각 섹션에 배치. OS와 앱 버전은 상세로. |
| `GroupAlarms.tsx` [62](../../web/src/groups/GroupAlarms.tsx#L62) | C | 위 규칙을 해당 표시 값에 적용. |
| `GroupStatus.tsx` [21](../../web/src/groups/GroupStatus.tsx#L21) [22](../../web/src/groups/GroupStatus.tsx#L22) [50](../../web/src/groups/GroupStatus.tsx#L50) [51](../../web/src/groups/GroupStatus.tsx#L51) [53](../../web/src/groups/GroupStatus.tsx#L53) [65](../../web/src/groups/GroupStatus.tsx#L65) | B | 시각과 동작을 분리. 공개 시각 옆 읽기 전용 안내는 삭제. 제목과 보조 줄을 따로 배치하고 aria-label은 자연스럽게 읽히도록 조합. |
| `GroupsPage.tsx` [139](../../web/src/groups/GroupsPage.tsx#L139) [175](../../web/src/groups/GroupsPage.tsx#L175) | C | 위 규칙을 해당 표시 값에 적용. |
| `InvitePage.tsx` [109](../../web/src/groups/InvitePage.tsx#L109) [135](../../web/src/groups/InvitePage.tsx#L135) | D | 위 규칙을 해당 표시 값에 적용. |
| `browserName.ts` [43](../../web/src/platform/browserName.ts#L43) | F | 위 규칙을 해당 표시 값에 적용. |
| `RingRuntime.tsx` [105](../../web/src/ringing/RingRuntime.tsx#L105) | F | 브라우저 알림 제목은 이름. 시각이 필요하면 별도 본문에서 제품 계약과 조정. |
| `RingScreen.tsx` [122](../../web/src/ringing/RingScreen.tsx#L122) [139](../../web/src/ringing/RingScreen.tsx#L139) | B | 범위와 남은 횟수를 같은 문장에 결합하지 않는다. 내 기기 모두 설명을 해당 조작의 보조 정보로. |
| `ConflictDialog.tsx` [77](../../web/src/schedules/ConflictDialog.tsx#L77) [78](../../web/src/schedules/ConflictDialog.tsx#L78) [88](../../web/src/schedules/ConflictDialog.tsx#L88) | B | 반복 종료와 UTC는 보조값. 409/rev 부연은 사용자 흐름에서 생략. |
| `SchedulePeek.tsx` [103](../../web/src/schedules/SchedulePeek.tsx#L103) [152](../../web/src/schedules/SchedulePeek.tsx#L152) [241](../../web/src/schedules/SchedulePeek.tsx#L241) | B | 그룹명만 남기고 rev 생략. UTC 오프셋은 옵션 안 괄호. 앱에서만 가능한 기능은 행동이 필요한 맥락에 안내. |
| `ScheduleTable.tsx` [37](../../web/src/schedules/ScheduleTable.tsx#L37) [38](../../web/src/schedules/ScheduleTable.tsx#L38) | B | 그룹·역할·반복을 필요한 열에 배치. 개인은 문맥상 중복 시 생략. |
| `StatusLine.tsx` [42](../../web/src/schedules/StatusLine.tsx#L42) | C | 상태와 실패 상세를 별도 요소로. |
| `WeekCalendar.tsx` [65](../../web/src/schedules/WeekCalendar.tsx#L65) | F | 빈 캘린더 셀에서 장식 글리프 제거. 없음 텍스트/접근성은 보존. |
| `format.ts` [143](../../web/src/schedules/format.ts#L143) [155](../../web/src/schedules/format.ts#L155) | B / E | 요일은 E의 쉼표. 도시와 UTC는 B로 배열하며 IANA ID는 상세에 표시. |
| `AccountFooter.tsx` [20](../../web/src/session/AccountFooter.tsx#L20) | F | 이름 없는 아바타에 사람 아이콘을 사용. |
| Android `res/values*/strings.xml` | D / B | `ringing_at`은 시각만. `limited_text`에는 제한 사유와 시각을 한 문장으로 표시. 아래 Android 표 참고. |

코드 표는 제품과 웹 개발 카탈로그의 조합을 포함한다. 테스트 기대값과 소스 주석은 제품 표시 위치와 구분했다. 예를 들어 `browserName.test.ts`, `devices.test.tsx`, `step4.test.tsx`, `HistoryUiTest` 및 `GroupAlarmUiTest`에 영향이 있다.

### 문자열 계약 키

`ui-contract/i18n/strings.json`의 **259키**, ko/en 값 합계 **534개**의 U+00B7을 확인했다. 각 키를 대표 규칙에 배정했다. 앱에서도 쓰는 키와 웹·시안·계약 전용 범위를 함께 포함한다. 유형이 겹치면 화면의 역할에 맞춰 조합한다.

**A (36키)**

- `app.cf.savedRev`, `consent.draftOff`, `consent.snoozeSub`, `data.exc1`, `data.inc1`, `data.rowSub`, `edit.locked`, `edit.personalScopeB`
- `edit.snoozeRule`, `gn.rule1`, `gn.rule4`, `grp.hiddenSub`, `grp.notProof`, `heard.okToast`, `hero.snzLine`, `hist.appliedNote`
- `mem.callout`, `mem.calloutShort`, `nav.homeDemo`, `nav.recentDemo`, `own.newBody`, `own.transferBy`, `phase.desc.dawn`, `phase.desc.day`
- `phase.desc.dusk`, `phase.desc.night`, `res.nameIs`, `ring.offline`, `scope.selfMeans`, `set.langNote`, `set.operatorVal`, `toast.dismissed`
- `web.col.onJoin`, `web.delSignOut`, `web.p.applyMore`, `week.help`

**B (44키)**

- `badge.groupOf`, `badge.otherTz`, `badge.snoozing`, `cs.f.allowV.snooze`, `cs.step1`, `cs.step2`, `data.localBody`, `data.serverBody`
- `edit.groupRev`, `edit.tzConv`, `grp.scopes`, `hero.nextOn`, `hist.allDevice`, `hist.appliedDismiss`, `hist.appliedDismissAnon`, `hist.appliedSnooze`
- `hist.appliedSnoozeAnon`, `hist.kicker`, `hist.kickerLocal`, `hist.snoozeLine`, `inv.meta`, `inv.metaAnon`, `mem.counts`, `plan.freeLine`
- `res.nextRing`, `ring.dismissAll`, `tg.inviteFrom`, `tg.inviteMeta`, `tg.membersRole`, `tg.membersRole.one`, `web.calNote`, `web.delAuto`
- `web.delAutoNone`, `web.delAutoUnknown`, `web.inv.meta`, `web.inv.metaAnon`, `web.schedSub`, `web.site.hero.sampleCaption`, `wn.missedA11y`, `wr.again`
- `wr.dismissAllHere`, `wr.missedB`, `wr.snzBandB`, `wrl.row`

**C (26키)**

- `app.cf.applied`, `app.hero.mayNotRing`, `badge.draftDef`, `badge.draftNew`, `badge.draftRejected`, `consent.revokeSync.applied`, `consent.revokeSync.queued`, `consent.revokeSync.saved`
- `consent.revokedLine`, `draft.resNewSubRejected`, `exp.failed`, `exp.preparing`, `ready.a11yIssues`, `ready.a11yOk`, `ready.stripIssue`, `rev.refused`
- `rev.retrying`, `rev.retrying.one`, `st.d.failed`, `st.d.queued`, `st.d.unknown`, `web.joinOn`, `web.savedToast`, `web.top.denied`
- `web.top.on`, `wrp.soundLocked`

**D (122키)**

- `a11y.closeSheet`, `app.editor.nothingSaved`, `app.exp.notSaved`, `app.groupCreated`, `app.onNoRingHere`, `app.ring.limited`, `app.savedJoinOff`, `app.test.scheduled`
- `app.toast.onFailed`, `app.toast.unjoinedOnly`, `app.toast.unjoinedRevokedOnly`, `cf.keepTheirs`, `cf.mineBase`, `cf.mineDraft`, `cf.onlyMine`, `cf.onlyTheirs`
- `consent.revoked`, `consent.revokedNow`, `consent.revokedOffline`, `cs.allowed`, `cs.f.offV`, `cs.risk.snooze.1`, `data.exported`, `data.exportedLocal`
- `del.archive`, `del.doneToast`, `del.s3Sub`, `del.what1`, `del.what2`, `del.what3`, `dev.offQueuedOther`, `dev.offQueuedThis`
- `dev.onToast`, `dev.webAssist`, `dev.webNever`, `draft.dropped`, `draft.droppedNew`, `draft.resNewSub`, `dst.overlapRow`, `edit.optOutRevokes`
- `exp.ready`, `exp.readyLocal`, `grp.onlyMe`, `heard.noToast`, `il.freshTitle`, `il.r2`, `il.revoked`, `inv.shared1`
- `inv.shared3`, `inv.shared4`, `leave.toast`, `leave.toastHanded`, `login.joined`, `login.moved`, `login.moved.one`, `logout.pendingBody`
- `notif.noToast`, `offline.groupDelete`, `offline.write`, `own.leaveAutoRow`, `own.transferred`, `ready.fixed`, `region.help`, `res.myDevices`
- `res.snack`, `res.snackOff`, `ring.groupOffline`, `ring.noneToRing`, `set.loggedOut`, `share.body1`, `share.offQueued`, `share.offToast`
- `st.failedWhy`, `toast.deviceOnly`, `toast.groupOfflineStop`, `toast.groupSending`, `toast.groupSent`, `toast.joined`, `toast.onIn`, `toast.snoozeGroup`
- `toast.snoozeGroupOffline`, `toast.snoozeGroupOnline`, `toast.snoozed`, `toast.snoozed.one`, `toast.unjoined`, `toast.unjoinedRevoked`, `web.accountSub`, `web.banner`
- `web.bannerMobile`, `web.delDone`, `web.dev.nameHelp`, `web.dev.resyncDone`, `web.joinOff`, `web.joinOffRevoked`, `web.off`, `web.on`
- `web.own.transferBy`, `web.revokeDone`, `web.revokedToast`, `web.ring.hiddenHint`, `web.ring.sub`, `web.ring.unsupported`, `web.top.signedOut`, `web.wr.allH`
- `wn.ringBody`, `wr.allNote`, `wr.dismissedAll`, `wr.dismissedAllDevices`, `wr.dismissedHere`, `wr.dismissedHereMaybe`, `wr.late`, `wr.needOnline`
- `wr.phoneMaybe`, `wr.phoneStill`, `wr.snoozeAll`, `wrp.alarmOff`, `wrp.sub`, `wrs.limit3`, `wrs.onToast`, `wrs.sleepTip`
- `wrs.stillDenied`, `wrs.yes`

**E (30키)**

- `app.days.join`, `app.editor.groupForbidden`, `del.s2`, `edit.ampm`, `google.body`, `head.meIn`, `head.meOut`, `rev.consent`
- `role.desc.admin`, `role.desc.owner`, `rules.title`, `set.remote`, `set.support`, `set.title`, `share.toggle`, `st.d.off`
- `web.acc.format`, `web.acc.help`, `web.can1`, `web.can3`, `web.cannot1`, `web.help.mobile`, `web.nav.account`, `web.noActions`
- `web.site.f3.body`, `web.site.faq.a2`, `wl.account`, `wrs.fix1`, `wrs.notHeard`, `wrs.permNote`

**F (1키)**

- `web.site.meta.title`

## 4. 앱 문구 전수 표

계약 1,349키에서 `shared/ui/src/commonMain`, `shared/ui/src/androidMain`, `androidApp/src/main`의 `Res.string`, `Res.plurals`, `LarmuText` 참조를 리소스 이름으로 역매핑했다. 앱 참조가 확인된 **808키**에는 호출 위치를 상속하는 영문 단수형도 포함한다. 같은 키는 한 번 판정하고 교차 화면은 사용처 열에 표기했다. 웹·시안에만 있는 키와 테스트 fixture는 앱 문구 표 대상에서 제외한다. XML 엔진 문자열은 §5에 따로 있다.

삭제는 해당 표시를 걷어내는 판정이다. 도움말 이동은 설명을 설정·권한·편집 또는 해당 기능 도움말에서 필요할 때 열 수 있도록 하는 판정이다. 단축안에서 활용되지 않는 기술 자리표시자는 호출부와 함께 정리하고, 공유 키는 새 용도의 키로 분리한다. 숫자와 시간이 있는 항목은 ko/en의 표시 순서와 단수형을 함께 맞춘다. 원문 열의 가운데점은 기존 문구를 찾는 근거다.

### 4.1 울림 화면 (44키)

| 키 | 현재 ko / en | 판정 | 제안 ko / en 또는 근거 | 사용처 |
| --- | --- | --- | --- | --- |
| `app.ring.limited` | 제한 모드예요 · 정확한 알람이 허용되지 않아 알림으로만 알려요. 울림 준비에서 고칠 수 있어요.<br>Limited mode · exact alarms aren’t allowed, so this rings as a notification only. Fix it in Readiness. | 짧게 | 알림만 표시돼요. 울림 준비에서 정확한 알람을 허용하세요.<br>Notification only. Allow exact alarms in Alarm readiness. | RingScreen |
| `badge.groupOf` | 그룹 · {name}<br>Group · {name} | 짧게 | {name}<br>{name} | RingScreen, TodayScreen |
| `badge.offline` | 오프라인<br>Offline | 삭제 | 항상 뜨는 정보 대신 영향받는 버튼에 전송 상태를 표시한다. | RingScreen |
| `badge.personal` | 개인<br>Personal | 유지 | 개인/그룹 선택과 필터에서 구분한다. 개인 히어로 배지는 제거한다. | RingScreen, TodayScreen |
| `badge.test` | 시험<br>Test | 삭제 | 울림에서 시험 이름이 종류도 알려 준다. | RingScreen |
| `filter.group` | 그룹<br>Group | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen, GroupEditorScreen, RingScreen, TodayScreen |
| `ring.alsoRinging` | 같이 울리는 알람 {n}개<br>{n} more ringing | 짧게 | 동시 울림 {n}개<br>{n} more ringing | RingScreen |
| `ring.autoStop` | {time} 후 자동 종료<br>Stops by itself in {time} | 도움말로 이동 | 시각적 진행과 접근성 제공을 남기고 시간 제한 설명을 옮긴다. | RingScreen |
| `ring.backBlocked` | 울림 화면은 해제나 스누즈로만 닫혀요<br>Close the alarm with Dismiss or Snooze | 짧게 | 해제하거나 스누즈하세요.<br>Dismiss or snooze to close. | RingFeedback |
| `ring.deviceOnly` | 이 기기만 해제<br>Dismiss on this device only | 유지 | 전파 범위와 무관한 로컬 탈출 조작이다. | RingScreen |
| `ring.dismiss` | 해제<br>Dismiss | 유지 | 울림을 멈추는 주 조작이다. | RingScreen |
| `ring.dismissAll` | 내 현재 알람 모두 해제 (이 기기만 · {n}개)<br>Dismiss all my ringing alarms (this device · {n}) | 짧게 | 이 기기에서 {n}개 해제<br>Dismiss {n} here | RingScreen |
| `ring.dismissAllSub` | 그룹에는 보내지 않아요<br>Nothing is sent to groups | 삭제 | 조작명에 이 기기 범위가 들어간다. | RingScreen |
| `ring.generic` | 알람<br>Alarm | 유지 | 잠금 중 이름 노출을 가린다. | RingFeedback, RingScreen |
| `ring.groupNote` | 그룹 전체는 같은 동의를 켠 참여 멤버에게만 보내요. 받은 기기만 멈추고, 결과는 늦게 확인될 수 있어요.<br>“Whole group” goes only to consenting members. Only devices that receive it stop, and results may come late. | 도움말로 이동 | 울림 조작의 필수 정보는 버튼에 두고 상세 조건은 편집 도움말에 둔다. | RingScreen |
| `ring.groupOffline` | 오프라인이에요. 이 기기의 해제·스누즈는 바로 되고, 그룹에는 연결되면 보내요. 2분 안에 연결되지 않으면 그룹에는 보내지 않아요.<br>You’re offline. Dismiss and snooze work on this device now; the group is told when you reconnect. If that takes over 2 minutes, nothing is sent to the group. | 짧게 | 연결되면 그룹에 보내요. 요청 후 2분이 지나면 만료돼요.<br>Sends when connected. The request expires after 2 min. | RingScreen |
| `ring.groupSnzLimit` | 원격 스누즈는 받는 사람마다 회차당 최대 2번이고, 이미 다 받았거나 스누즈 중인 사람에겐 적용되지 않아요. 결과는 공개한 멤버 것만 보여요.<br>Remote snooze reaches each person at most 2 times per alarm and skips anyone already snoozed or out of remote snoozes. Only public members’ results are shown. | 도움말로 이동 | 울림 조작의 필수 정보는 버튼에 두고 상세 조건은 편집 도움말에 둔다. | RingScreen |
| `ring.left` | 남은 {n}회<br>{n} left | 도움말로 이동 | 별도 도움말과 버튼 접근성 레이블로 옮긴다. | RingScreen |
| `ring.nextStill` | ‘{name}’은 아직 울리고 있어요<br>“{name}” is still ringing | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | RingFeedback |
| `ring.offline` | 오프라인이어도 이 기기의 해제·스누즈는 바로 돼요.<br>Dismiss and snooze work on this device even offline. | 삭제 | 시각, 이름, 현재 조작에 필요 없는 반복 정보다. | RingScreen |
| `ring.ringing` | 울리는 중<br>Ringing | 유지 | 시각 표시는 생략하고 TalkBack 창 제목으로 유지한다. | RingScreen |
| `ring.snooze` | 스누즈 {min}분<br>Snooze {min} min | 유지 | 조작과 다음 울림 간격을 표시한다. | RingScreen |
| `ring.snoozeA11y` | 스누즈 {min}분, {scope}, 남은 {n}회<br>Snooze {min} minutes, {scope}, {n} left | 유지 | 조작 범위와 남은 횟수를 읽는다. | RingScreen |
| `ring.snoozeA11yLocked` | 스누즈 {min}분, 남은 {n}회<br>Snooze {min} minutes, {n} left | 유지 | 잠금 중 세부 범위 분리와 남은 횟수에 필요하다. | RingScreen |
| `ring.snoozeSpent` | 스누즈 3회를 모두 사용했어요<br>All 3 snoozes used | 짧게 | 스누즈 3회 사용 완료<br>All 3 snoozes used | RingScreen |
| `ring.snoozeSpentShort` | 스누즈를 모두 썼어요<br>No snoozes left | 짧게 | 스누즈 한도 도달<br>Snooze limit reached | RingScreen |
| `ring.snzUsed` | 스누즈 {n}/3회 사용<br>Snooze {n}/3 used | 삭제 | 시각, 이름, 현재 조작에 필요 없는 반복 정보다. | RingScreen |
| `ring.unlockForMore` | 자세한 내용은 잠금 해제 후 보여요<br>Unlock to see details | 삭제 | 시각, 이름, 현재 조작에 필요 없는 반복 정보다. | RingScreen |
| `ring.whenOnline` | 연결되면 그룹에<br>group when online | 짧게 | 연결 후 전송<br>Sends when connected | RingScreen |
| `scope.device` | 이 기기만<br>This device only | 유지 | 현재 기기 조작 범위를 구분한다. | HistoryScreen, RingScreen |
| `scope.group` | 그룹 전체(동의한 멤버)<br>Whole group (consenting members) | 짧게 | 동의한 멤버<br>Consenting members | GroupScreen, RingScreen |
| `scope.self` | 내 기기만<br>My devices only | 유지 | 본인 기기 대상 조작임을 알린다. | GroupScreen, RingScreen |
| `test.meta` | 실제 소리가 들리는지 확인하세요<br>Check that you can actually hear it | 삭제 | 시각, 이름, 현재 조작에 필요 없는 반복 정보다. | RingScreen |
| `test.name` | 1분 시험 울림<br>1-minute test | 짧게 | 시험 알람<br>Test alarm | ReadinessSheet, RingScreen |
| `toast.allDismissed` | 이 기기의 현재 알람 {n}개를 해제했어요<br>Dismissed {n} ringing alarms on this device | 짧게 | 이 기기에서 {n}개를 해제했어요.<br>Dismissed {n} alarms on this device. | RingFeedback |
| `toast.allDismissed.one` | 이 기기의 현재 알람 {n}개를 해제했어요<br>Dismissed {n} ringing alarm on this device | 짧게 | 이 기기에서 {n}개를 해제했어요.<br>Dismissed {n} alarm on this device. | RingFeedback |
| `toast.deviceOnly` | 이 기기만 해제했어요 · 그룹에는 보내지 않았어요<br>Dismissed on this device only · nothing sent to the group | 짧게 | 이 기기만 해제했어요.<br>Dismissed on this device only. | RingFeedback |
| `toast.dismissed` | 해제했어요 · 기록에 남겼어요<br>Dismissed · saved to history | 삭제 | 시각, 이름, 현재 조작에 필요 없는 반복 정보다. | RingFeedback |
| `toast.groupOfflineStop` | 이 기기는 멈췄어요 · 그룹에는 연결되면 보내요(2분 지나면 보내지 않음)<br>Stopped here · the group is told when you reconnect (not after 2 minutes) | 짧게 | 이 기기는 멈췄어요. 그룹 전송은 2분 내 연결이 필요해요.<br>Stopped here. Reconnect within 2 min to send to the group. | RingFeedback |
| `toast.groupSending` | 해제했어요 · 그룹 해제를 서버에 보냈어요(받을 수 있는 동의 멤버에게만)<br>Dismissed · group dismiss sent to the server (consenting members only) | 짧게 | 그룹 해제를 서버에 보냈어요.<br>Group dismissal sent to the server. | RingFeedback |
| `toast.snoozeGroupOffline` | 이 기기는 {min}분 뒤 다시 울려요 · 그룹에는 연결되면 보내요(2분 지나면 보내지 않음)<br>Rings again here in {min} min · the group is told when you reconnect (not after 2 minutes) | 짧게 | 이 기기에서 {min}분 스누즈. 그룹 전송은 2분 내 연결이 필요해요.<br>Snoozed here for {min} min. Reconnect within 2 min to send to the group. | RingFeedback |
| `toast.snoozeGroupOnline` | {min}분 뒤 다시 울려요 · 그룹 스누즈를 서버에 보냈어요(받을 수 있는 동의 멤버에게만)<br>Rings again in {min} min · group snooze sent to the server (eligible consenting members only) | 짧게 | 이 기기에서 {min}분 스누즈. 서버에 보냈어요.<br>Snoozed here for {min} min. Sent to the server. | RingFeedback |
| `toast.snoozed` | {min}분 뒤에 다시 울려요 · 남은 스누즈 {n}회<br>Rings again in {min} min · {n} snoozes left | 짧게 | {min}분 후 다시 울려요.<br>Rings again in {min} min. | RingFeedback |
| `toast.snoozed.one` | {min}분 뒤에 다시 울려요 · 남은 스누즈 {n}회<br>Rings again in {min} min · {n} snooze left | 짧게 | {min}분 후 다시 울려요.<br>Rings again in {min} min. | RingFeedback |

### 4.2 오늘 (85키)

| 키 | 현재 ko / en | 판정 | 제안 ko / en 또는 근거 | 사용처 |
| --- | --- | --- | --- | --- |
| `app.ago.days` | {n}일 전<br>{n} days ago | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.ago.hour` | {n}시간 전<br>{n} hr ago | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.ago.min` | {n}분 전<br>{n} min ago | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.ago.now` | 지금<br>just now | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.ago.yesterday` | 어제<br>yesterday | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.badge.conflict` | 비교 필요<br>Needs a look | 짧게 | 일정 충돌<br>Schedule conflict | TodayScreen |
| `app.date.today` | 오늘<br>Today | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.date.tomorrow` | 내일<br>Tomorrow | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.date.yesterday` | 어제<br>Yesterday | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.hero.mayNotRing` | 이 기기에 예약하지 못했어요 · 울리지 않을 수 있어요<br>Couldn’t schedule it here · it may not ring | 짧게 | 이 기기 예약 실패<br>Couldn’t schedule on this device | TodayScreen |
| `app.hero.nearest` | 가장 가까운 알람<br>Nearest alarm | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | TodayScreen |
| `app.onNoRingHere` | 켰어요 · 이 기기에서는 울리지 않아요<br>On · it won’t ring on this device | 짧게 | 이 기기에서는 울리지 않아요.<br>This alarm won’t ring here. | TodayViewModel |
| `app.remain.day` | {n}일 후<br>in {n} days | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.remain.day.one` | {n}일 후<br>in {n} day | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.remain.dayHour` | {n}일 {h}시간 후<br>in {n} days {h} hr | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | Formats |
| `app.remain.dayHour.one` | {n}일 {h}시간 후<br>in {n} day {h} hr | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | Formats |
| `app.remain.hour` | {h}시간 후<br>in {h} hr | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.remain.hourMin` | {h}시간 {m}분 후<br>in {h} hr {m} min | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | Formats |
| `app.remain.min` | {n}분 후<br>in {n} min | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.remain.soon` | 곧<br>soon | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | Formats |
| `app.time.order` | {ap} {time}<br>{time} {ap} | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | Formats |
| `app.time.spoken` | {ap} {h}시 {m}분<br>{h}:{m} {ap} | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | Formats |
| `app.time.spokenHour` | {ap} {h}시<br>{h} {ap} | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | Formats |
| `app.toast.onFailed` | 켰어요 · 이 기기에 예약하지 못했어요. 준비 상태를 확인해 주세요.<br>On · couldn’t schedule it on this device. Check readiness. | 짧게 | 예약 실패. 울림 준비를 확인하세요.<br>Couldn’t schedule it. Check alarm readiness. | TodayViewModel |
| `app.toggleFailed` | 바꾸지 못했어요. 다시 시도해 주세요.<br>Couldn’t change it. Try again. | 짧게 | 변경 실패. 다시 시도하세요.<br>Couldn’t change it. Try again. | GroupEditorViewModel, GroupScreen, TodayViewModel |
| `badge.applyFail` | 적용 실패<br>Not applied | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `badge.consentRejected` | 재동의 미반영<br>Consent not applied | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `badge.dstEnd` | 서머타임 종료 {date}<br>DST ends {date} | 유지 | 편집 미리보기에서 전환 관계를 설명한다. | TodayScreen |
| `badge.dstStart` | 서머타임 시작 {date}<br>DST starts {date} | 유지 | 편집 미리보기에서 전환 관계를 설명한다. | TodayScreen |
| `badge.myDevices` | 내 기기 {n}대<br>{n} of my devices | 유지 | 여러 기기의 범위를 기기 상세에서 확인한다. | TodayScreen |
| `badge.notJoined` | 참여 안 함<br>Not joined | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `badge.off` | 꺼짐<br>Off | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConflictScreen, TodayScreen |
| `badge.otherTz` | {zone} 기준 · {here} {time}<br>{zone} time · {time} in {here} | 짧게 | {zone} 기준<br>{here} {time}<br>{zone} time<br>{time} in {here} | TodayScreen |
| `badge.remoteUnconfirmed` | 원격 미확인<br>Remote unconfirmed | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `badge.snoozing` | 스누즈 중 · {time}<br>Snoozing · {time} | 짧게 | {time}에 다시 울림<br>Rings again at {time} | TodayScreen |
| `badge.syncWait` | 저장 대기<br>Waiting to sync | 짧게 | 전송 대기<br>Waiting to send | TodayScreen |
| `badge.thisDevice` | 이 기기<br>This device | 유지 | 편집의 적용 행에서 예약 대상을 식별한다. | EditorScreen, TodayScreen |
| `card.a11y` | {time}, {name}, {days}{state}. 편집<br>{time}, {name}, {days}{state}. Edit | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | TodayScreen |
| `card.a11yOff` | , 울리지 않음<br>, won’t ring | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | TodayScreen |
| `empty.body` | 계정 없이 이 기기에서 바로 울려요.<br>It rings on this device right away—no account needed. | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | TodayScreen |
| `empty.cta` | 알람 만들기<br>Create alarm | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `empty.title` | 첫 알람을 만들어 보세요<br>Make your first alarm | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | TodayScreen |
| `fab.add` | 알람 추가<br>Add alarm | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | LarmuApp |
| `filter.all` | 전체<br>All | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | TodayScreen |
| `filter.personal` | 개인<br>Personal | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen, GroupEditorScreen, TodayScreen |
| `head.meIn` | 계정·기기·설정 ({name})<br>Account, devices & settings ({name}) | 짧게 | 설정 ({name})<br>Settings ({name}) | LarmuApp |
| `head.meOut` | 계정·설정 (로그인 전)<br>Account & settings (signed out) | 짧게 | 설정<br>Settings | LarmuApp |
| `hero.next` | 다음 울림<br>Next alarm | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `hero.nextOn` | 다음 울림 · {day}<br>Next · {day} | 짧게 | {day} 다음 울림<br>Next alarm {day} | TodayScreen |
| `hero.none` | 없음<br>None | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | TodayScreen |
| `hero.noneSub` | 켜진 알람이 없어요<br>No alarms are on | 짧게 | 켜진 알람 없음<br>No active alarms | TodayScreen |
| `hero.snoozed` | 스누즈 후 다시<br>Again after snooze | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `hero.snzLine` | 스누즈 {n}/3회 사용 · {time}에 다시 울려요<br>Snooze {n}/3 used · rings again at {time} | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | TodayScreen |
| `offline.write` | 연결된 뒤 다시 시도하세요 · 서버가 확정해야 하는 변경이에요<br>Try again once connected · the server has to confirm this change | 짧게 | 연결 후 다시 시도하세요.<br>Reconnect and try again. | DevicesScreen, GroupNewScreen, GroupScreen, GroupViewModel, InviteLinkSheet, InviteScreen, LarmuApp, SettingsScreen, TodayViewModel |
| `phase.dawn` | 새벽<br>Dawn | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | LarmuApp |
| `phase.day` | 아침<br>Morning | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | LarmuApp |
| `phase.desc.dawn` | 새벽 하늘 · 해 뜨기 전<br>Dawn sky · before sunrise | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | EditorScreen |
| `phase.desc.day` | 아침 하늘 · 해가 뜬 뒤<br>Morning sky · after sunrise | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | EditorScreen |
| `phase.desc.dusk` | 황혼 하늘 · 해 질 무렵<br>Dusk sky · around sunset | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | EditorScreen |
| `phase.desc.night` | 밤하늘 · 잠든 시간<br>Night sky · while you sleep | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | EditorScreen |
| `phase.dusk` | 황혼<br>Dusk | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | LarmuApp |
| `phase.night` | 밤<br>Night | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | LarmuApp |
| `ready.battery` | 배터리 최적화<br>Battery optimization | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `ready.dnd` | 방해 금지<br>Do Not Disturb | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `ready.exact` | 정확한 알람<br>Exact alarms | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `ready.fullscreen` | 전체 화면 알림<br>Full-screen alerts | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `ready.notif` | 알림<br>Notifications | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `ready.stripIssue` | 울림 준비 · 확인 필요 {n}개<br>Readiness · {n} to check | 짧게 | 울림 설정 {n}개 확인<br>Check {n} alarm settings | SettingsScreen, TodayScreen |
| `ready.tapFix` | 눌러서 해결<br>tap to fix | 삭제 | 주 화면에서 제목이나 상태와 겹친다. | TodayScreen |
| `ready.volume` | 알람 음량<br>Alarm volume | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `snack.undo` | 실행 취소<br>Undo | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | LarmuApp, TodayScreen |
| `sw.join` | 내 참여<br>my participation | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | GroupScreen, InviteScreen, TodayScreen |
| `sw.on` | 켜기<br>on | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | TodayScreen |
| `tabs.history` | 기록<br>History | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | LarmuApp |
| `tabs.today` | 오늘<br>Today | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | LarmuApp |
| `tabs.together` | 함께<br>Together | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | LarmuApp |
| `toast.joined` | 참여했어요 · 내 기기에 예약했어요<br>Joined · scheduled on my devices | 짧게 | 이 기기에 예약했어요.<br>Scheduled on this device. | GroupScreen, TodayViewModel |
| `toast.off` | 껐어요<br>Turned off | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayViewModel |
| `toast.onIn` | 켰어요 · {when} 울려요<br>On · rings {when} | 짧게 | {when} 예약됨<br>Scheduled for {when} | TodayViewModel |
| `toast.unjoined` | 참여를 껐어요 · 이 기기에서 바로 취소했어요<br>Left · cancelled on this device now | 짧게 | 참여를 끄고 이 기기 예약을 취소했어요.<br>Participation off. Alarms canceled here. | GroupScreen, LarmuApp, TodayViewModel |
| `toast.unjoinedRevoked` | 참여를 껐어요 · 이 알람의 원격 해제·스누즈 받기 허용도 철회했어요<br>Left this alarm · remote dismiss/snooze permission revoked too | 짧게 | 참여와 원격 수신을 껐어요.<br>Participation and remote actions turned off. | GroupScreen, LarmuApp, TodayViewModel |
| `today.filter` | 알람 종류 필터<br>Alarm type filter | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TodayScreen |
| `today.noneOfKind` | 이 종류의 알람이 없어요.<br>No alarms of this type. | 짧게 | 해당 알람 없음<br>No matching alarms | TodayScreen |
| `today.now` | 지금<br>Now | 유지 | 다이얼의 현재 시각 표식이다. | TodayScreen |
| `today.title` | 오늘<br>Today | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | LarmuApp |

### 4.3 편집과 저장 결과·충돌·동의 (212키)

| 키 | 현재 ko / en | 판정 | 제안 ko / en 또는 근거 | 사용처 |
| --- | --- | --- | --- | --- |
| `a11y.close` | 닫기<br>Close | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | EditorScreen, GroupEditorScreen, GroupNewScreen, InviteScreen |
| `act.dismiss` | 해제<br>dismiss | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupEditorViewModel, SettingsScreen |
| `act.snooze` | 스누즈<br>snooze | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupEditorViewModel, SettingsScreen |
| `alarm.default` | 알람<br>Alarm | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen, GroupEditorScreen, ResultScreen |
| `app.cf.applied` | 고른 대로 저장했어요 · 보내는 중<br>Saved your picks · sending | 짧게 | 저장하고 보내는 중<br>Saved and sending | LarmuApp |
| `app.cf.elsewhere` | 다른 기기나 웹<br>Another device or the web | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | ConflictScreen |
| `app.cf.invalid` | 이 조합으로는 일정을 만들 수 없어요. 겹친 항목에서 다른 값을 골라 주세요.<br>These picks don’t make a valid schedule. Choose differently where the changes overlap. | 짧게 | 일정이 유효하지 않아요. 겹친 값을 다시 골라 주세요.<br>Invalid schedule. Choose different values for the conflicting fields. | ConflictScreen |
| `app.cf.savedRev` | {name} · rev {rev}로 저장했어요<br>{name} · saved rev {rev} | 삭제 | 편집 필드·선택 상태와 중복된다. | ConflictScreen |
| `app.days.join` | {a}·{b}<br>{a}, {b} | 짧게 | {a}, {b}<br>{a}, {b} | Formats |
| `app.editor.groupForbidden` | 이 그룹의 알람은 소유자·관리자만 만들거나 바꿀 수 있어요.<br>Only the group’s Owner and Admins can make or change its alarms. | 짧게 | 소유자와 관리자만 편집할 수 있어요.<br>Only owners and admins can edit. | LarmuApp |
| `app.editor.nothingSaved` | 연결된 뒤 다시 저장하세요 · 참여·범위·스누즈 간격은 서버가 확정해야 해서 일정 초안도 보관하지 않았어요<br>Save again once connected · joining, scope and snooze length need the server, so the schedule draft wasn’t kept either | 짧게 | 초안을 저장하지 못했어요. 연결 후 다시 저장하세요.<br>Draft not saved. Reconnect and save again. | LarmuApp |
| `app.editor.saveFailed` | 저장하지 못했어요. 다시 시도해 주세요.<br>Couldn’t save. Try again. | 짧게 | 저장 실패. 다시 시도하세요.<br>Couldn’t save. Try again. | DataScreen, DevicesScreen, GroupNewScreen, GroupViewModel, InviteLinkSheet, InviteScreen, LarmuApp, SettingsScreen |
| `app.groupCreated` | {group}에 알람을 만들었어요 · 참여를 켜야 내 기기에서 울려요<br>Alarm made in {group} · Join it to ring on your devices | 짧게 | {group}에 저장했어요. 울리려면 참여를 켜세요.<br>Saved in {group}. Join the alarm to receive it. | LarmuApp |
| `app.res.failed` | 이 기기에 예약하지 못했어요. 준비 상태를 확인하고 다시 저장해 주세요.<br>Couldn’t schedule it on this device. Check readiness, then save again. | 짧게 | 예약에 실패했어요. 울림 준비를 확인하세요.<br>Couldn’t schedule the alarm. Check alarm readiness. | ResultScreen |
| `app.res.saved` | {days} {time} 알람을<br>저장했어요<br>{days} {time}<br>alarm is saved | 짧게 | {days} {time} 저장됨<br>Saved for {days} at {time} | ResultScreen |
| `app.savedJoinOff` | 저장했어요 · 참여를 켜야 내 기기에서 울려요<br>Saved · Join it to ring on your devices | 짧게 | 울리려면 참여를 켜세요.<br>Join the alarm to receive it. | LarmuApp |
| `app.tz.none` | 찾는 시간대가 없어요.<br>No matching time zone. | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | TimeZoneSheet |
| `app.tz.search` | 도시나 시간대 검색<br>Search a city or time zone | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | TimeZoneSheet |
| `cf.apply` | 고른 대로 저장 (rev {rev})<br>Save my picks (rev {rev}) | 짧게 | 고른 값 저장<br>Save choices | ConflictScreen |
| `cf.base` | 원래 {v}<br>was {v} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConflictScreen |
| `cf.compare` | 무엇이 바뀌었나요<br>What changed | 삭제 | 편집 필드·선택 상태와 중복된다. | ConflictScreen |
| `cf.discardMine` | 최신 그대로 두기 (내 변경 버리기)<br>Keep latest (discard mine) | 짧게 | 최신 유지<br>Keep latest | ConflictScreen |
| `cf.f.days` | 반복<br>Repeat | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | ConflictScreen |
| `cf.f.enabled` | 켜기<br>On/off | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | ConflictScreen |
| `cf.f.name` | 이름<br>Name | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | ConflictScreen |
| `cf.f.start` | 시작일<br>Start date | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | ConflictScreen |
| `cf.f.time` | 시각<br>Time | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | ConflictScreen |
| `cf.f.tz` | 시간대<br>Time zone | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | ConflictScreen |
| `cf.keepTheirs` | 최신 유지 · {name}<br>Keep latest · {name} | 짧게 | 최신 유지 ({name})<br>Keep latest ({name}) | ConflictScreen |
| `cf.keptToast` | 최신 rev {rev}을 그대로 두었어요<br>Kept latest rev {rev} | 짧게 | 최신 일정 유지<br>Kept latest schedule | LarmuApp |
| `cf.mineBase` | 내 편집은 rev {rev}에서 시작했어요 · 서버 응답 409<br>Your edit started from rev {rev} · server replied 409 | 짧게 | 편집 중 일정이 바뀌었어요.<br>The schedule changed while you edited it. | ConflictScreen |
| `cf.mineDraft` | 내 오프라인 초안은 rev {rev}에서 시작했어요 · 서버 응답 409<br>Your offline draft started from rev {rev} · server replied 409 | 짧게 | 초안을 저장한 뒤 일정이 바뀌었어요.<br>The schedule changed after you saved the draft. | ConflictScreen |
| `cf.nConflicts` | 겹친 항목 {n}개<br>{n} overlapping | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConflictScreen |
| `cf.on` | 켜짐<br>On | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConflictScreen |
| `cf.onlyMine` | 나만 바꿈 · 내 변경 적용<br>Only you changed · applied | 짧게 | 내 변경 적용<br>Use my change | ConflictScreen |
| `cf.onlyTheirs` | {name}님만 바꿈 · 최신 유지<br>Only {name} changed · kept | 짧게 | {name}의 변경 유지<br>Keep {name}’s change | ConflictScreen |
| `cf.reedit` | 다시 편집<br>Edit again | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConflictScreen |
| `cf.rule` | 고른 값만 최신(rev {rev}) 위에 다시 적용해 rev {next}로 저장하고, 멤버 기기에는 저장 뒤에 전달돼요.<br>Only what you pick is reapplied on top of rev {rev} and saved as rev {next}, then delivered to members. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | ConflictScreen |
| `cf.ruleB` | 자동으로 합치지 않아요. <br>Nothing is merged automatically.  | 삭제 | 편집 필드·선택 상태와 중복된다. | ConflictScreen |
| `cf.same` | 둘 다 같은 값으로 바꿈<br>Both changed to the same value | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConflictScreen |
| `cf.someone` | 다른 관리자<br>Another admin | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConflictScreen |
| `cf.title` | 일정이 먼저 바뀌었어요<br>Someone changed it first | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConflictScreen |
| `cf.useMine` | 내 변경<br>My change | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConflictScreen |
| `cf.who` | {name}님이 {ago} rev {rev}로 저장했어요<br>{name} saved rev {rev} {ago} | 짧게 | {name}님이 {ago} 수정<br>Edited by {name} {ago} | ConflictScreen |
| `common.cancel` | 취소<br>Cancel | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | DataScreen, DeleteAccountScreen, EditorScreen, GroupScreen, MembersScreen, OpenInviteSheet, SettingsScreen |
| `common.later` | 나중에 할게요<br>Later | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | ResultScreen |
| `common.min` | {n}분<br>{n} min | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen |
| `common.ok` | 확인<br>OK | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | DeleteAccountScreen, DevicesScreen, DraftResultScreen, GroupNewScreen, GroupScreen, InviteScreen, LarmuApp, ResultScreen |
| `common.save` | 저장<br>Save | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen, GroupEditorScreen |
| `common.startAccount` | 계정으로 시작<br>Start with an account | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen, SettingsScreen, TogetherScreen |
| `consent.casRejected` | 최신 동의와 달라 재동의가 반영되지 않았어요. 꺼짐을 확인하고 다시 동의하세요.<br>Consent changed, so your new permission was not applied. Check that it is off and consent again. | 짧게 | 재동의 실패. 꺼짐을 확인하고 다시 동의하세요.<br>Consent update failed. Check that it’s off, then consent again. | GroupEditorScreen, ResultScreen |
| `consent.casRejectedN` | 재동의 {n}건이 반영되지 않았어요<br>{n} consents weren’t applied | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | LarmuApp |
| `consent.casRejectedOne` | ‘{name}’ 재동의가 반영되지 않았어요<br>Consent for “{name}” wasn’t applied | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | LarmuApp |
| `consent.desc` | 기본은 꺼짐이에요. 켜면 늦잠 위험이 생겨요.<br>Off by default. Turning it on adds oversleep risk. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | GroupEditorScreen |
| `consent.dismiss` | 해제 받기 허용<br>Allow dismiss from others | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | GroupEditorScreen |
| `consent.dismissA11y` | 다른 멤버가 내 알람을 해제하는 것 허용<br>Allow other members to dismiss my alarm | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | GroupEditorScreen |
| `consent.dismissSub` | 동의한 멤버의 그룹 해제가 내 기기에서도 울림을 멈춰요.<br>A consenting member’s group dismiss also stops mine. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | GroupEditorScreen |
| `consent.draftOff` | 꺼 두었어요 · 아직 허용한 적이 없어 바뀐 것은 없어요<br>Turned off · it was never allowed, so nothing changed | 삭제 | 편집 필드·선택 상태와 중복된다. | GroupEditorViewModel |
| `consent.provisional` | 오프라인에서 켠 허용은 확인 대기 중이에요. 연결 후 승인돼야 다른 기기에 반영돼요.<br>Offline permission is awaiting confirmation. It reaches other devices only after acceptance online. | 짧게 | 동의 승인 대기. 연결 후 다른 기기에 반영돼요.<br>Consent pending. Other devices update after approval. | GroupEditorScreen, ResultScreen |
| `consent.retry` | 저장하면 다시 요청해요<br>Saving sends the request again | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | GroupEditorScreen |
| `consent.revokeRule` | 허용은 위험 확인 뒤 저장해야 적용돼요. 끄기(철회)는 저장하지 않아도 바로 적용되고, 편집을 버려도 되돌아가지 않아요.<br>Allowing takes effect after the risk check and Save. Turning it off (revoking) applies at once, even if you discard the edit. | 짧게 | 켜기는 저장 후 적용돼요. 철회는 이 기기에서 즉시 적용돼요.<br>Turning on takes effect after saving. Turning off takes effect here immediately. | GroupEditorScreen |
| `consent.revokeSync.queued` | 오프라인 · 서버와 내 다른 기기에는 연결되면 반영(그 전에 도착한 명령은 막을 수 없어요)<br>Offline · server and your other devices update when you reconnect (commands that arrived earlier can’t be stopped) | 짧게 | 이 기기는 차단됐어요. 다른 기기는 연결 전까지 받을 수 있어요.<br>Blocked here. Other devices may still receive commands until they reconnect. | GroupEditorScreen |
| `consent.revoked` | 철회했어요 · 이 기기는 바로 막고, 꺼져 있는 기기는 연결되면 반영돼요<br>Revoked · blocked here now; offline devices update when they reconnect | 짧게 | 이 기기에서 철회했어요. 다른 기기는 연결되면 반영돼요.<br>Revoked here. Other devices update when connected. | GroupEditorViewModel |
| `consent.snooze` | 스누즈 받기 허용<br>Allow snooze from others | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | GroupEditorScreen |
| `consent.snoozeA11y` | 다른 멤버가 내 알람을 스누즈하는 것 허용<br>Allow other members to snooze my alarm | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | GroupEditorScreen |
| `consent.snoozeSub` | 지금 울리는 중일 때만 · 회차당 원격 최대 2회 · 내가 직접 쓸 1회는 항상 남겨요.<br>Only while ringing · up to 2 remote snoozes · 1 is always kept for you. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | GroupEditorScreen |
| `consent.title` | 다른 멤버가 내 알람을 멈추는 것<br>Letting others stop my alarm | 짧게 | 원격 해제와 스누즈 받기<br>Allow remote dismiss and snooze | GroupEditorScreen |
| `cs.allow` | 허용하기<br>Allow | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.allowed` | {what} 받기를 허용했어요 · 저장해야 적용돼요<br>Allowed remote {what} · save to apply | 짧게 | {what} 받기는 저장 후 적용돼요.<br>Save to allow remote {what}. | GroupEditorViewModel |
| `cs.checkAll` | 모두 확인했어요<br>I’ve read all of these | 유지 | 선택 확인을 완료하는 조작명이다. | ConsentSheet |
| `cs.f.alarm` | 알람<br>Alarm | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.f.allow` | 허용<br>Allowing | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.f.allowV.dismiss` | 다른 멤버의 해제<br>Dismiss from other members | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.f.allowV.snooze` | 다른 멤버의 스누즈 · 최대 2번<br>Snooze from others · up to 2 | 짧게 | 다른 멤버의 스누즈 최대 2번<br>Up to 2 snoozes from other members | ConsentSheet |
| `cs.f.off` | 끄는 법<br>To turn off | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.f.offV` | 알람 편집에서 바로 · 이 기기는 즉시 차단<br>Anytime in Edit · blocked here instantly | 짧게 | 편집에서 끄면 이 기기는 즉시 차단<br>Turn off in Edit to block it here immediately | ConsentSheet |
| `cs.f.when` | 적용<br>Takes effect | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.f.whenV` | 저장한 뒤부터<br>After you save | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.finalNote` | 이 동의는 ‘그룹 전체’ 범위를 고를 수 있게도 해 줘요. 받기만 하고 보내지 않을 수도 있어요.<br>This also lets you choose “Whole group” for your own presses. You can receive without sending. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | ConsentSheet |
| `cs.finalTitle` | ‘{name}’에서만 원격 {what}를 받을게요<br>Receive remote {what} only for “{name}” | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.mineOnly` | 동의는 나만 바꿀 수 있고 언제든 바로 끌 수 있어요.<br>Only you can change this, and you can turn it off anytime. | 삭제 | 편집 필드·선택 상태와 중복된다. | ConsentSheet |
| `cs.next` | 다음<br>Next | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.no` | 동의하지 않을래요<br>Don’t allow | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.only` | ‘{name}’에만 적용돼요.<br>Applies only to “{name}”. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | ConsentSheet |
| `cs.prev` | 이전으로<br>Back | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ConsentSheet |
| `cs.req` | [필수] <br>[Required]  | 유지 | 필수 확인 항목이라는 의미가 있다. | ConsentSheet |
| `cs.risk.dismiss.1` | 동의한 멤버가 ‘그룹 전체’로 해제하면 내 알람도 꺼져요<br>A “whole group” dismiss from a consenting member turns mine off too | 삭제 | 편집 필드·선택 상태와 중복된다. | ConsentSheet |
| `cs.risk.dismiss.2` | 누군가 껐다고 내가 일어난 건 아니에요<br>Someone else turning it off doesn’t mean you’re awake | 유지 | 원격 해제와 기상 확인의 차이를 동의 전에 알린다. | ConsentSheet |
| `cs.risk.dismiss.3` | 오프라인이면 늦게 적용되거나 결과를 모를 수 있어요<br>Offline devices may apply it late or never confirm | 유지 | 오프라인의 지연과 미확인 가능성을 동의 전에 알린다. | ConsentSheet |
| `cs.risk.snooze.1` | 지금 울리고 있을 때만 적용돼요 · 스누즈 중엔 안 받아요<br>Applies only while ringing · not while already snoozed | 짧게 | 울리는 중에만 적용돼요.<br>Applies only while ringing. | ConsentSheet |
| `cs.risk.snooze.2` | 다른 멤버는 최대 2번, 내가 직접 쓰는 1번은 남겨 둬요<br>Others get at most 2; one is always kept for you | 유지 | 원격 2회와 직접 1회 보호 조건을 동의 전에 알린다. | ConsentSheet |
| `cs.risk.snooze.3` | 같은 사람은 이 회차에 60초에 한 번만 보낼 수 있어요<br>The same person can send once per 60 seconds | 도움말로 이동 | 재전송 간격은 설정 도움말에서 안내한다. 필수 확인에서 빼려면 수신 동의 계약을 검토한다. | ConsentSheet |
| `cs.riskGroup` | 확인할 내용<br>Please confirm | 삭제 | 편집 필드·선택 상태와 중복된다. | ConsentSheet |
| `cs.riskTitle` | 다른 멤버가 내 알람을 {what}해도 될까요?<br>Let other members {what} your alarm? | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | ConsentSheet |
| `cs.step1` | 1/2 · 위험 확인<br>1 of 2 · Risks | 짧게 | 1/2 위험 확인<br>1/2 Review risks | ConsentSheet |
| `cs.step2` | 2/2 · 최종 확인<br>2 of 2 · Confirm | 짧게 | 2/2 최종 확인<br>2/2 Confirm | ConsentSheet |
| `cs.warn.dismiss` | 동의한 멤버가 그룹 해제를 누르면 내가 일어나지 않았어도 내 기기의 울림이 멈춰요.<br>If a consenting member presses group dismiss, your alarm stops even if you’re not up. | 짧게 | 다른 멤버가 내 울림을 멈출 수 있어요.<br>Other members can stop my alarm. | ConsentSheet |
| `cs.warn.snooze` | 동의한 멤버가 그룹 스누즈를 누르면 내 울림이 미뤄져요.<br>If a consenting member presses group snooze, your alarm is pushed back. | 짧게 | 다른 멤버가 내 울림을 미룰 수 있어요.<br>Other members can snooze my alarm. | ConsentSheet |
| `cs.warnB` | 늦잠 위험이 있어요. <br>You could oversleep.  | 삭제 | 편집 필드·선택 상태와 중복된다. | ConsentSheet |
| `days.every` | 매일<br>Every day | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen, Formats |
| `days.once` | 한 번<br>Once | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen, Formats |
| `days.weekdays` | 평일<br>Weekdays | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen, Formats |
| `days.weekend` | 주말<br>Weekends | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen, Formats |
| `draft.drop` | 초안 버리기<br>Discard draft | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupEditorScreen |
| `draft.dropped` | 초안을 버렸어요 · 확정 일정 그대로예요<br>Draft discarded · the confirmed schedule stays | 짧게 | 초안을 버렸어요.<br>Draft discarded. | GroupEditorViewModel |
| `draft.editing` | 확정 일정은 {time} (rev {rev})이고, 연결될 때까지 그대로 울려요.<br>The confirmed schedule is {time} (rev {rev}) and keeps ringing until you reconnect. | 짧게 | 확정 일정 {time}으로 울려요.<br>The confirmed {time} schedule still rings. | GroupEditorScreen |
| `draft.editingB` | 보내기 대기 초안을 편집 중이에요. <br>Editing an unsent draft.  | 삭제 | 편집 필드·선택 상태와 중복된다. | GroupEditorScreen |
| `draft.offline` | 그룹 일정을 바꿔 저장하면 ‘보내기 대기 초안’으로만 보관하고, 확정 일정은 그대로 울려요(멤버에게 공유되지 않음).<br>Saving a group schedule change keeps it as an unsent draft; the confirmed schedule keeps ringing (not shared). | 짧게 | 오프라인에서는 초안만 저장돼요. 확정 일정으로 울려요.<br>Offline changes save as drafts. The confirmed schedule still rings. | GroupEditorScreen |
| `draft.offlineB` | 오프라인이에요. <br>You’re offline.  | 삭제 | 편집 필드·선택 상태와 중복된다. | GroupEditorScreen |
| `draft.rejected` | 일정 관리 권한이 없어 전송이 거절됐어요. 초안은 보관했어요.<br>Sending was rejected because you no longer manage this schedule. Your draft was kept. | 짧게 | 권한이 없어 전송하지 못했어요. 초안은 보관했어요.<br>You don’t have permission to send it. Draft kept. | GroupEditorScreen |
| `draft.rejectedShort` | 전송 거절<br>Rejected | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DraftResultScreen |
| `draft.res` | 그룹 일정 변경({time})을<br>보내기 대기 중이에요<br>Group change ({time})<br>is waiting to send | 짧게 | {time} 변경 전송 대기<br>Waiting to send the {time} change | DraftResultScreen |
| `draft.resFoot` | 서버가 그 사이 바뀌었으면 보내기 전에 비교 화면이 떠요.<br>If the server changed meanwhile, you’ll compare before sending. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | DraftResultScreen |
| `draft.resKeep` | 연결될 때까지 확정 일정 {time} (rev {rev})으로 울려요<br>Until then it rings at the confirmed {time} (rev {rev}) | 짧게 | 확정 일정 {time}으로 울려요.<br>The confirmed {time} schedule still rings. | DraftResultScreen |
| `draft.resKeepRejected` | 확정 일정 {time} (rev {rev})으로 계속 울려요<br>It keeps ringing at the confirmed {time} (rev {rev}) | 짧게 | 확정 일정 {time}으로 울려요.<br>The confirmed {time} schedule still rings. | DraftResultScreen, GroupEditorScreen |
| `draft.resNew` | 새 그룹 알람({time})을<br>보내기 대기 중이에요<br>New group alarm ({time})<br>is waiting to send | 짧게 | {time} 알람 생성 대기<br>Waiting to create the {time} alarm | DraftResultScreen |
| `draft.resNewRejected` | 새 그룹 알람({time})을<br>보내지 못했어요<br>New group alarm ({time})<br>was not sent | 짧게 | {time} 알람 생성 실패<br>Couldn’t create the {time} alarm | DraftResultScreen |
| `draft.resNewSub` | 연결되면 그룹에 만들어요 · 그 전에는 울리지 않아요<br>It’s created in the group when you reconnect · it won’t ring before then | 짧게 | 서버에 저장되면 울려요.<br>Rings once saved on the server. | DraftResultScreen |
| `draft.resNewSubRejected` | 그룹에 만들지 않았어요 · 울리지 않아요<br>Not created in the group · it won’t ring | 짧게 | 울리지 않아요.<br>This alarm won’t ring. | DraftResultScreen |
| `draft.resNotShared` | 멤버에게는 아직 공유되지 않았어요<br>Members haven’t received it yet | 유지 | 서버에 전달되지 않은 초안임을 알려 준다. 앞 문구와 중복이면 한 번만 표시한다. | DraftResultScreen |
| `draft.resRejected` | 그룹 일정 변경({time})을<br>보내지 못했어요<br>Group change ({time})<br>was not sent | 짧게 | {time} 변경 전송 실패<br>Couldn’t send the {time} change | DraftResultScreen |
| `draft.whenOnline` | 연결되면 보내요<br>sends when online | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DraftResultScreen, SettingsScreen |
| `dst.after` | {date}부터는 {here} 기준 {time}에 울려요.<br>From {date} it rings at {time} in {here}. | 짧게 | {date}부터 {here} {time}<br>From {date}: {time} in {here} | EditorScreen |
| `dst.endNote` | {zone} 서머타임이 {date}에 끝나요.<br>{zone} DST ends on {date}. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | EditorScreen |
| `dst.gapRow` | 서머타임으로 1시간 뒤에<br>shifted 1 h by DST | 짧게 | 서머타임으로 1시간 늦게 울림<br>Rings 1 hour later due to daylight saving | EditorScreen |
| `dst.overlapRow` | 두 번 있는 시각 · 먼저 한 번<br>repeated time · first only | 짧게 | 먼저 오는 시각에 한 번 울림<br>Rings once at the first time | EditorScreen |
| `dst.startNote` | {zone} 서머타임이 {date}에 시작해요.<br>{zone} DST starts on {date}. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | EditorScreen |
| `edit.dec` | {unit} 줄이기<br>Decrease {unit} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TimeEntry |
| `edit.delete` | 알람 삭제<br>Delete alarm | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.devOnSave` | 저장하면 바로 이 기기에 예약<br>Scheduled here as soon as you save | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.devices` | 울릴 기기<br>Rings on | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.dialA11y` | 울릴 시각 (화살표 5분, Page Up/Down 1시간)<br>Alarm time (arrows 5 min, Page Up/Down 1 hour) | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | EditorScreen |
| `edit.groupHint` | 참여는 멤버마다 따로 켜요. 만든 사람도 기본은 꺼짐이에요.<br>Each member opts in separately. Even the creator starts off. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | EditorScreen |
| `edit.groupMine` | 그룹에서 나의 설정<br>My settings in this group | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupEditorScreen |
| `edit.groupNeedLogin` | 그룹 알람은 로그인 후 만들 수 있어요.<br>Group alarms need an account. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | EditorScreen |
| `edit.groupNoAdmin` | 관리자인 그룹이 없어요.<br>You’re not an admin of any group. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | EditorScreen |
| `edit.groupRev` | 그룹 · {name} · 일정 rev {rev}<br>Group · {name} · schedule rev {rev} | 짧게 | {name}<br>{name} | GroupEditorScreen |
| `edit.how` | 이 기기에서 울리는 방식<br>How it rings here | 짧게 | 울림 방식<br>Ringing mode | EditorScreen |
| `edit.inc` | {unit} 늘리기<br>Increase {unit} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TimeEntry |
| `edit.join` | 이 알람에 참여<br>Join this alarm | 짧게 | 내 참여<br>My participation | GroupEditorScreen |
| `edit.joinSub` | 켜야 내 기기에서 울려요. 가입만으로는 켜지지 않아요.<br>Turn on to ring on your devices. Joining the group doesn’t do it. | 짧게 | 참여를 켜야 내 기기에서 울려요.<br>Join to ring on your devices. | GroupEditorScreen |
| `edit.kind` | 알람 종류<br>Alarm type | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen, GroupEditorScreen |
| `edit.locked` | 아래의 내 참여·소리·스누즈·범위·수신 동의만 바꿀 수 있어요.<br>You can change your participation, sound, snooze, scopes and consents below. | 삭제 | 변경 가능한 필드만 활성 상태로 보여 준다. | EditorScreen |
| `edit.lockedB` | 일정은 그룹 관리자만 바꿀 수 있어요. <br>Only group admins can change the schedule.  | 짧게 | 소유자와 관리자만 일정을 바꿀 수 있어요.<br>Only owners and admins can edit the schedule. | EditorScreen |
| `edit.mine` | 내 설정<br>Just mine | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.name` | 이름<br>Name | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.namePh` | 예: 출근 준비<br>e.g. Get ready for work | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.next` | 다음 울림<br>Next rings | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.onlyMe` | 나만 바꿀 수 있어요<br>Only you can change these | 삭제 | 편집 필드·선택 상태와 중복된다. | GroupEditorScreen |
| `edit.optOutRevokes` | 참여를 끄고 저장하면 이 알람의 원격 해제·스누즈 받기 허용도 철회돼요. 다시 참여해도 되살아나지 않아요.<br>Saving with participation off also revokes remote dismiss/snooze permission for this alarm. Rejoining won’t restore it. | 짧게 | 참여를 끄고 저장하면 원격 수신도 꺼져요. 다시 참여해도 꺼진 채예요.<br>Saving participation off also disables remote actions. They stay off if you rejoin. | GroupEditorScreen |
| `edit.personalScope` | 그룹에는 보이지 않아요.<br>Groups never see them. | 삭제 | 편집 필드·선택 상태와 중복된다. | EditorScreen |
| `edit.personalScopeB` | 개인 알람의 해제·스누즈는 내 기기에만 적용돼요. <br>Personal alarms only affect your devices.  | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | EditorScreen |
| `edit.pickGroup` | 그룹 선택<br>Choose group | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.repeat` | 반복<br>Repeat | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.repeatDays` | 반복 요일<br>Repeat days | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.ringAt` | 울릴 시각<br>Rings at | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.ringsIn` | {when} 울려요<br>Rings {when} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.snoozeGap` | 스누즈 간격<br>Snooze length | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.snoozeRule` | 스누즈는 회차당 최대 3회 · 10분 동안 응답이 없으면 자동으로 멈춰요.<br>Up to 3 snoozes per alarm · stops by itself after 10 minutes without a response. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | EditorScreen |
| `edit.sound` | 소리와 진동<br>Sound & vibration | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.soundOnlyMuted` | 소리가 들리지 않는 동안 진동으로 알려요.<br>While it can't be heard, it vibrates instead. | 짧게 | 음량 0. 진동으로 알려요.<br>Volume is zero. The device will vibrate. | EditorScreen |
| `edit.soundOnlyMutedB` | 알람 음량이 0이에요. <br>Alarm volume is 0.  | 삭제 | 편집 필드·선택 상태와 중복된다. | EditorScreen |
| `edit.title` | 알람 편집<br>Edit alarm | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen, GroupEditorScreen |
| `edit.titleNew` | 새 알람<br>New alarm | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.toDial` | 다이얼로 고르기<br>Pick on the dial | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.toKeyboard` | 숫자로 직접 입력<br>Type the time | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.tz` | 시간대<br>Time zone | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `edit.tzConv` | {zone} {time} 기준 · 위 시각은 {here}(이 기기 시간대)로 바꾼 값이에요.<br>Set for {time} {zone} time · shown above in {here} (this device). | 짧게 | {zone} {time} 기준<br>위 시각은 {here} 기준<br>Scheduled for {time} in {zone}<br>Preview in {here} | EditorScreen |
| `edit.unit.h` | 시<br>Hour | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | TimeEntry |
| `edit.unit.m` | 분<br>Minute | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | TimeEntry |
| `edit.who` | 누구와 울릴까요<br>Who rings with you? | 짧게 | 알람 범위<br>Alarm type | EditorScreen, GroupEditorScreen |
| `privacy.smallGroup` | 소규모 그룹에서는 이름을 숨겨도 누구인지 짐작될 수 있어요.<br>In a small group, others may still guess who it was even when your name is hidden. | 짧게 | 작은 그룹에서는 이름을 숨겨도 추측할 수 있어요.<br>In small groups, others may still guess who it is. | ConsentSheet, GroupScreen |
| `res.addName` | 이름 붙이기<br>Add a name | 짧게 | 이름 추가<br>Add name | ResultScreen |
| `res.checkReady` | 울림 준비 확인하기<br>Check ring readiness | 짧게 | 울림 준비 확인<br>Check alarm readiness | ResultScreen |
| `res.created` | {days} {time} 알람을<br>예약했어요<br>{days} {time}<br>alarm is scheduled | 짧게 | {days} {time} 예약됨<br>Scheduled for {days} at {time} | ResultScreen |
| `res.foot` | 예약됐다고 꼭 울리는 건 아니에요.<br>Scheduled doesn’t guarantee it rings. | 삭제 | 편집 필드·선택 상태와 중복된다. | ResultScreen |
| `res.groupJoinOff` | 참여를 켜야 내 기기에서 울려요<br>Turn on participation to ring on your devices | 짧게 | 참여를 켜야 울려요.<br>Join the alarm to receive it. | ResultScreen |
| `res.myDevices` | 내 기기 {n}대에 보내는 중 · 아래 상태로 확인해요<br>Sending to {n} of my devices · track it below | 짧게 | 내 기기 {n}대에 전송 중<br>Sending to {n} of my devices | ResultScreen |
| `res.nameIs` | 이름 · {name}<br>Name · {name} | 삭제 | 편집 필드·선택 상태와 중복된다. | ResultScreen |
| `res.nextRing` | 다음 울림 · {day} {time} ({when})<br>Next · {day} {time} ({when}) | 짧게 | {day} {time} 다음 울림<br>Next alarm: {day} {time} | ResultScreen |
| `res.noNext` | 켜져 있지 않아 울리지 않아요<br>It’s off, so it won’t ring | 짧게 | 꺼짐<br>Off | ResultScreen |
| `res.risk` | 제때 울리지 않을 수 있어요. 준비 상태를 확인하세요.<br>It may not ring on time. Check readiness. | 짧게 | 울림 준비를 확인하세요.<br>Check alarm readiness. | ResultScreen |
| `res.snack` | 예약했어요 · {when}<br>Scheduled · {when} | 짧게 | {when} 예약됨<br>Scheduled for {when} | LarmuApp |
| `res.snackOff` | 저장했어요 · 예약 꺼짐<br>Saved · scheduling is off | 짧게 | 꺼진 채로 저장했어요.<br>Saved with the alarm off. | LarmuApp |
| `res.test` | 1분 시험 울림 해보기<br>Try a 1-minute test | 짧게 | 1분 시험 울림<br>Test alarm in 1 min | ResultScreen |
| `res.thisDevice` | 이 기기에서 울려요<br>It rings on this device | 짧게 | 이 기기에 예약됨<br>Scheduled on this device | ResultScreen |
| `res.undoStale` | 그 뒤에 변경돼 되돌릴 수 없어요. 일정을 다시 확인하세요.<br>The schedule changed again. Review it before editing. | 짧게 | 일정이 변경돼 되돌릴 수 없어요.<br>Can’t undo because the schedule changed. | LarmuApp |
| `res.undone` | 일정 저장을 되돌렸어요. 수신 동의는 유지돼요.<br>Schedule save undone. Receiving permissions are unchanged. | 짧게 | 저장을 되돌렸어요. 동의는 바뀌지 않았어요.<br>Save undone. Consent is unchanged. | LarmuApp |
| `res.updated` | {time}으로<br>바꿨어요<br>Changed to<br>{time} | 짧게 | {time}으로 변경<br>Changed to {time} | ResultScreen |
| `scope.desc` | 해제와 스누즈를 따로 정해요. 울림 화면에서 몰래 바뀌지 않아요.<br>Set dismiss and snooze separately. They never change silently on the ringing screen. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | GroupEditorScreen |
| `scope.dismiss` | 해제 범위<br>Dismiss reaches | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupEditorScreen |
| `scope.groupMeans` | 그룹 전체 = 같은 동의를 켠 참여 멤버만. 모두에게 즉시 전달된다고 보장하지 않아요.<br>Whole group = only participating members who also consented. Delivery to everyone isn’t guaranteed. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | GroupEditorScreen |
| `scope.groupShort` | 그룹 전체<br>Whole group | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupEditorScreen, HistoryScreen |
| `scope.needConsent` | ‘{what} 받기 허용’을 켜야 그룹 전체로 보낼 수 있어요.<br>Turn on “Allow {what} from others” to send to the whole group. | 짧게 | 그룹에 보내려면 {what} 받기를 허용하세요.<br>Allow remote {what} to send to the group. | GroupEditorScreen |
| `scope.selfMeans` | 내 폰·태블릿 등 내 기기만 멈춰요.<br>Stops only my own phone, tablet and other devices. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | GroupEditorScreen |
| `scope.selfShort` | 내 기기만<br>My devices | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupEditorScreen, HistoryScreen |
| `scope.snooze` | 스누즈 범위<br>Snooze reaches | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupEditorScreen |
| `scope.title` | 내가 누를 때 어디까지 멈출까요<br>When I press, what stops? | 짧게 | 조작 범위<br>Action scope | GroupEditorScreen |
| `sound.both` | 소리+진동<br>Sound+vibe | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen |
| `sound.sound` | 소리<br>Sound | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen |
| `sound.vibrate` | 진동<br>Vibrate | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | EditorScreen |
| `st.applied` | 적용됨<br>Applied | 유지 | 기기에 예약이 적용됐다는 적용 상태다. | ApplyStatusIcon, EditorScreen |
| `st.d.off` | 받지 않음·참여 안 함<br>not receiving or not joined | 짧게 | 수신 꺼짐<br>Receiving off | DevicesScreen, EditorScreen |
| `st.failedWhy` | 이 기기에서 예약하지 못했어요(오래된 버전·권한).<br>This device couldn’t schedule it (old version or permission). | 짧게 | 이 기기의 버전과 알람 권한을 확인하세요.<br>Check the app version and alarm permissions on this device. | EditorScreen |
| `st.notRing` | 적용됨 ≠ 울림<br>Applied ≠ rang | 도움말로 이동 | 예약과 실제 울림의 차이는 도움말과 시험에서 설명한다. | EditorScreen |
| `st.off` | 꺼짐<br>Off | 유지 | 수신 또는 적용이 비활성인 상태를 전달한다. | ApplyStatusIcon, EditorScreen |
| `time.am` | 오전<br>AM | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | Formats, TimeEntry |
| `time.pm` | 오후<br>PM | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | Formats, TimeEntry |
| `tz.alarmHelp` | 이 알람이 따를 시간대예요. 여행 중에도 같은 순간에 울리고 표시만 바뀌어요.<br>The zone this alarm follows. It rings at the same moment when you travel; only the display changes. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | TimeZoneSheet |
| `tz.hasDst` | 서머타임 있음<br>observes DST | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TimeZoneSheet |
| `tz.rule` | 서머타임으로 없는 시각은 그만큼 뒤로 미뤄 울리고(예: 02:30 → 03:30), 두 번 있는 시각은 먼저 오는 때 한 번만 울려요.<br>A time skipped by DST rings that much later (e.g. 2:30 → 3:30); a repeated time rings once, the first time. | 도움말로 이동 | 편집 조작과 구분해 해당 필드 도움말로 옮긴다. | TimeZoneSheet |
| `tz.title` | 시간대<br>Time zone | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TimeZoneSheet |

### 4.4 그룹·멤버·초대 (186키)

| 키 | 현재 ko / en | 판정 | 제안 ko / en 또는 근거 | 사용처 |
| --- | --- | --- | --- | --- |
| `a11y.back` | 뒤로<br>Back | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | AppBars, DataScreen, DeleteAccountScreen, DevicesScreen, GroupScreen, MembersScreen, SettingsScreen |
| `app.inv.reopen` | 초대 링크를 다시 열어 주세요. 앱이 다시 시작되면 링크 정보가 지워져요.<br>Open the invite link again. Link details are cleared when the app restarts. | 짧게 | 초대 링크를 다시 열어 주세요.<br>Open the invite link again. | InviteScreen |
| `ar.body` | 모든 멤버의 앞으로 울림이 취소되고 그룹은 읽기 전용이 돼요. 지금 울리는 알람은 각자 끌 때까지 유지돼요.<br>Upcoming alarms are cancelled for everyone and the group becomes read-only. Alarms ringing now continue until each person stops them. | 짧게 | 앞으로 그룹 알람이 취소돼요. 이미 울리는 알람은 각자 꺼요.<br>Future group alarms are canceled. Members dismiss alarms already ringing. | GroupScreen |
| `ar.confirm` | 보관하고 나가기<br>Archive and leave | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `ar.title` | {name} 그룹을 보관할까요?<br>Archive {name}? | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | GroupScreen |
| `common.apply` | 적용<br>Apply | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | MembersScreen |
| `common.done` | 완료<br>Done | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | InviteScreen |
| `common.meTag` | (나)<br>(me) | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | GroupNow, MembersScreen |
| `gn.color` | 구슬 색<br>Orb color | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNewScreen |
| `gn.colorN` | 색 {n}<br>Color {n} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNewScreen |
| `gn.create` | 그룹 만들기<br>Create group | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNewScreen |
| `gn.display` | 내 표시 이름 (계정)<br>Your display name (account) | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNewScreen |
| `gn.displayHint` | 모든 그룹에 같은 이름으로 보여요. 여기서 바꾸면 내가 속한 모든 그룹에서 바뀌어요.<br>It’s the same name in every group. Changing it here updates it in all your groups. | 짧게 | 모든 그룹에서 이 이름을 써요.<br>This name is used in all your groups. | GroupNewScreen, InviteScreen |
| `gn.name` | 그룹 이름<br>Group name | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNewScreen |
| `gn.namePh` | 예: 우리 가족<br>e.g. Our family | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNewScreen |
| `gn.rule1` | 나는 소유자 · 관리자를 지정할 수 있어요<br>You’re the owner and can appoint admins | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | GroupNewScreen |
| `gn.rule2` | 멤버의 알람 참여는 알람마다 기본 꺼짐<br>Members’ participation is off for each alarm by default | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupNewScreen |
| `gn.rule3` | 응답 공개는 멤버마다 기본 꺼짐<br>Sharing responses is off for everyone by default | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupNewScreen |
| `gn.rule4` | 원격 해제·스누즈 받기도 알람마다 기본 꺼짐<br>Remote dismiss/snooze is off per alarm by default | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupNewScreen |
| `gn.startsWith` | 만들면 이렇게 시작해요<br>It starts like this | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | GroupNewScreen |
| `gn.title` | 새 그룹<br>New group | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNewScreen |
| `grp.alarmA11y` | {time} {name} 설정<br>{time} {name} settings | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | GroupScreen |
| `grp.alarms` | 알람과 내 참여<br>Alarms & my participation | 짧게 | 그룹 알람<br>Group alarms | GroupScreen |
| `grp.archived` | 보관됨<br>Archived | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen, MembersScreen, TogetherScreen |
| `grp.hidden` | {n}명은 현황을 공개하지 않아요<br>{n} members don’t share their status | 짧게 | 비공개 {n}명<br>{n} members aren’t sharing | GroupNow |
| `grp.hidden.one` | {n}명은 현황을 공개하지 않아요<br>{n} member doesn’t share their status | 짧게 | 비공개 {n}명<br>{n} member isn’t sharing | GroupNow |
| `grp.hiddenSub` | 공개는 멤버마다 직접 켜요 · 기본 꺼짐<br>Each member chooses · off by default | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | GroupNow |
| `grp.inviteLink` | 초대 링크<br>Invite link | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen, MembersScreen |
| `grp.joinDefault` | 참여 기본 꺼짐<br>Off by default | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | GroupScreen |
| `grp.leave` | 그룹 나가기<br>Leave group | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `grp.noAlarms` | 아직 알람이 없어요.<br>No alarms yet. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | GroupScreen |
| `grp.noPublic` | 공개된 변화 없음<br>No public updates | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNow |
| `grp.notProof` | 해제는 기상 증명이 아니에요. 수면 상태·순위는 보여 주지 않아요.<br>A dismiss doesn’t prove anyone’s awake. No sleep status or rankings. | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupNow |
| `grp.now` | 지금 회차 응답<br>Current responses | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNow |
| `grp.occOf` | {day} {time} 회차<br>{day} {time} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNow |
| `grp.onlyMe` | 나만 보여요 · 그룹에는 비공개<br>Only you see this · private to the group | 짧게 | 나만 보기<br>Only me | GroupNow |
| `grp.publicOnly` | 공개한 멤버만<br>Public members only | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | GroupNow |
| `grp.scopes` | 해제 {d} · 스누즈 {s}<br>Dismiss: {d} · Snooze: {s} | 짧게 | 해제 {d}<br>스누즈 {s}<br>Dismiss: {d}<br>Snooze: {s} | GroupScreen |
| `grp.updated` | {time} 업데이트<br>Updated {time} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNow |
| `il.body` | 받은 사람은 미리보기에서 그룹 정보를 보고 직접 가입해요.<br>People see a preview and choose to join. | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | InviteLinkSheet |
| `il.copied` | 링크를 복사했어요<br>Link copied | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteLinkSheet |
| `il.copy` | 링크 복사<br>Copy link | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteLinkSheet |
| `il.create` | 초대 링크 만들기<br>Create invite link | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteLinkSheet |
| `il.fresh` | 새 초대 링크예요. 지금만 보여요 — 공유하거나 복사해 두세요.<br>Your new invite link. It’s shown only now — share or copy it. | 짧게 | 링크는 지금만 볼 수 있어요. 복사하거나 공유하세요.<br>Copy or share this link now. It’s only shown once. | InviteLinkSheet |
| `il.freshTitle` | {name} 그룹을 만들었어요 · 멤버를 초대해요<br>Created {name} · invite people | 짧게 | {name} 초대 링크<br>Invite link for {name} | InviteLinkSheet |
| `il.noSeats` | 그룹이 가득 찼어요(최대 20명). 초대 링크를 만들 자리가 없어요.<br>The group is full (20 max). There’s no seat left to invite anyone. | 짧게 | 그룹이 가득 찼어요 (20명).<br>Group full (20 members). | InviteLinkSheet |
| `il.r1` | 링크만으로는 가입되지 않고 알람도 켜지지 않아요<br>The link alone never joins anyone or turns on alarms | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | InviteLinkSheet |
| `il.r2` | 7일 뒤 만료 · 언제든 회수할 수 있어요<br>Expires in 7 days · revoke anytime | 짧게 | 7일 후 만료. 언제든 회수할 수 있어요.<br>Expires in 7 days. You can revoke it anytime. | InviteLinkSheet |
| `il.r3` | 가입하려면 로그인해야 해요<br>Joining needs an account | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | InviteLinkSheet |
| `il.revoke` | 링크 회수<br>Revoke link | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteLinkSheet |
| `il.revoked` | 링크를 회수했어요 · 이전 링크는 열리지 않아요<br>Link revoked · old links no longer open | 짧게 | 링크를 회수했어요.<br>Link revoked. | InviteLinkSheet |
| `il.share` | 공유…<br>Share… | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteLinkSheet |
| `il.title` | 초대 링크<br>Invite link | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteLinkSheet |
| `il.uses` | 사용 횟수<br>Uses | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteLinkSheet |
| `il.usesN` | {n}회<br>{n} uses | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteLinkSheet |
| `il.usesN.one` | {n}회<br>{n} use | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteLinkSheet |
| `inv.alarmsN` | 이 그룹의 알람 {n}개<br>{n} alarms in this group | 짧게 | 알람 {n}개<br>{n} alarms | InviteScreen |
| `inv.alarmsN.one` | 이 그룹의 알람 {n}개<br>{n} alarm in this group | 짧게 | 알람 {n}개<br>{n} alarm | InviteScreen |
| `inv.already` | 이미 이 그룹의 멤버예요.<br>You’re already a member of this group. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | InviteScreen |
| `inv.badLink` | 초대 링크가 올바르지 않아요. 받은 주소를 그대로 붙여 넣어 주세요.<br>That isn’t an invite link. Paste the address exactly as you got it. | 짧게 | 초대 링크를 다시 확인하세요.<br>Check the invite link. | OpenInviteSheet |
| `inv.chooseTitle` | 참여할 알람 고르기<br>Choose alarms to join | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.decline` | 거절<br>Decline | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.declined` | 초대를 거절했어요<br>Invite declined | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | LarmuApp |
| `inv.display` | 내 표시 이름 (계정)<br>Your display name (account) | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.displayPh` | 예: 지윤<br>e.g. Jiyun | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.full` | 그룹이 가득 차서 가입할 수 없어요.<br>The group is full, so you can’t join. | 짧게 | 그룹이 가득 찼어요.<br>Group full. | InviteScreen |
| `inv.gone` | 만료됐거나 회수됐거나 다 쓴 초대 링크예요. 새 링크를 받아 주세요.<br>This invite link expired, was revoked or is used up. Ask for a new link. | 짧게 | 사용할 수 없는 링크예요. 새 링크를 받으세요.<br>This link can’t be used. Ask for a new one. | InviteScreen |
| `inv.join` | 가입하기<br>Join | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.joined` | {name}에 가입했어요<br>You joined {name} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.joinedSub` | 모든 알람이 꺼진 채로 시작해요. 원하는 것만 켜세요.<br>Every alarm starts off. Turn on only the ones you want. | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | InviteScreen |
| `inv.link` | 초대 링크<br>Invite link | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | OpenInviteSheet |
| `inv.linkPh` | https://larmu.app/invite#…<br>https://larmu.app/invite#… | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | OpenInviteSheet |
| `inv.loginJoin` | 로그인하고 가입하기<br>Sign in and join | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.meta` | {name}님이 초대했어요 · 멤버 {n}명 · {d}일 후 만료<br>Invited by {name} · {n} members · expires in {d} days | 짧게 | {name}님의 초대<br>멤버 {n}명, {d}일 후 만료<br>Invited by {name}<br>{n} members, expires in {d} days | InviteScreen |
| `inv.metaAnon` | 멤버 {n}명 · {d}일 후 만료<br>{n} members · expires in {d} days | 짧게 | 멤버 {n}명, {d}일 후 만료<br>{n} members, expires in {d} days | InviteScreen |
| `inv.needName` | 표시 이름을 입력해 주세요<br>Please enter a display name | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.noRingYet` | 가입해도 울리지 않아요<br>Joining won’t ring them | 짧게 | 알람은 참여해야 울려요.<br>Join an alarm to receive it. | InviteScreen |
| `inv.notFound` | 초대 링크를 찾을 수 없어요. 주소를 다시 확인하거나 새 링크를 받아 주세요.<br>This invite link wasn’t found. Check the address or ask for a new link. | 짧게 | 링크를 찾을 수 없어요. 주소를 확인하세요.<br>Invite not found. Check the link. | InviteScreen |
| `inv.open` | 열기<br>Open | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | OpenInviteSheet |
| `inv.pasteBody` | 받은 초대 링크를 붙여 넣으세요. 링크만으로는 가입되지 않아요.<br>Paste the invite link you got. The link alone never joins you. | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | OpenInviteSheet |
| `inv.shared` | 가입하면 공유되는 것<br>What’s shared if you join | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.shared1` | 표시 이름 (계정 이름 · 모든 그룹에 같아요)<br>Your display name (account-wide, same in every group) | 짧게 | 계정 표시 이름<br>Account display name | InviteScreen |
| `inv.shared2` | 어떤 알람에 참여하는지<br>Which alarms you join | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.shared3` | 해제·스누즈 현황은 내가 공개를 켤 때만 · 기본 꺼짐<br>Dismiss/snooze status only if you share · off by default | 짧게 | 해제와 스누즈 현황은 공개할 때만 보여요.<br>Dismiss and snooze activity is visible only if you share it. | InviteScreen |
| `inv.shared4` | 다른 멤버가 내 알람을 멈추는 것은 알람마다 따로 동의 · 기본 꺼짐<br>Others stopping your alarm needs consent per alarm · off by default | 짧게 | 다른 멤버의 조작은 알람마다 따로 허용해요.<br>Allow actions from others for each alarm. | InviteScreen |
| `inv.signedOut` | 로그인하면 이 초대를 열어 그룹 정보를 보고 가입할 수 있어요. 처음이면 로그인하면서 계정을 만들어요.<br>Sign in to open this invitation, see the group and join. New here? You create an account as you sign in. | 짧게 | 초대를 보려면 로그인하세요.<br>Sign in to view the invite. | InviteScreen |
| `inv.title` | 초대<br>Invite | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | InviteScreen |
| `inv.willRing` | 내 기기에 예약<br>scheduled on my devices | 유지 | 선택된 참여 상태는 스위치로 전달하고 실제 예약이 필요한 경우만 평문으로 보인다. | InviteScreen |
| `inv.wontRing` | 울리지 않음<br>won’t ring | 유지 | 참여가 꺼졌을 때 울리지 않음을 알려 준다. | InviteScreen |
| `leave.archivedToast` | {name} 그룹을 보관하고 나왔어요<br>Archived {name} and left | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | GroupViewModel |
| `leave.toast` | {name}에서 나왔어요 · 이 기기 예약을 바로 취소했어요<br>Left {name} · cancelled here right away | 짧게 | {name}에서 나왔어요. 이 기기의 그룹 알람을 취소했어요.<br>Left {name}. Its alarms were canceled on this device. | GroupViewModel |
| `leave.toastHanded` | {name}에서 나왔어요 · 소유권은 {to}님에게 넘어갔어요<br>Left {name} · {to} is now the owner | 짧게 | {name}에서 나왔어요. 새 소유자는 {to}님이에요.<br>Left {name}. {to} is the new owner. | GroupViewModel |
| `lg.body` | 이 기기에서 이 그룹 알람 예약이 바로 취소돼요. 다른 기기는 연결된 뒤 정리돼요. 그룹에 공개한 내 응답도 숨겨져요.<br>This group’s alarms are cancelled on this device now; other devices update when they reconnect. Your shared responses are hidden. | 짧게 | 이 기기의 그룹 알람을 취소해요. 다른 기기는 연결 후 정리돼요. 공개 응답은 숨겨져요.<br>Your group alarms are canceled here. Other devices update when connected. Shared responses are hidden. | GroupScreen |
| `lg.confirm` | 나가기<br>Leave | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `lg.title` | {name}에서 나갈까요?<br>Leave {name}? | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | GroupScreen |
| `lg.toOwner` | 소유권은 {name}님에게 넘어가요.<br>Ownership goes to {name}. | 유지 | 나가기 전에 다음 소유자를 확인할 수 있다. | GroupScreen |
| `lim.grpBody` | 다른 그룹에서 나간 뒤 다시 시도해 주세요.<br>Leave another group and try again. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | GroupNewScreen, InviteScreen |
| `lim.grpTitle` | 그룹은 10개까지예요<br>Up to 10 groups | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupNewScreen, InviteScreen |
| `mem.callout` | 소유자·관리자여도 다른 멤버의 알람을 끌 수 없어요. 원격 해제·스누즈는 각 멤버가 알람마다 직접 허용했을 때만 적용돼요.<br>Owners and admins still can’t stop anyone’s alarm. Remote dismiss/snooze only applies when each member allows it per alarm. | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | MembersScreen |
| `mem.calloutB` | 역할은 일정 관리 권한이에요. <br>Roles are about managing schedules.  | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | MembersScreen |
| `mem.calloutShort` | 역할 ≠ 원격 제어 동의. 원격 해제·스누즈는 각자 알람마다 허용해요.<br>Role ≠ remote-control consent. Each member allows remote actions per alarm. | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | MembersScreen |
| `mem.changeRole` | {name} 역할: {role} — 바꾸기<br>{name}’s role: {role} — change | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | MembersScreen |
| `mem.counts` | 소유자 {o} · 관리자 {a} · 멤버 {m}<br>Owner {o} · Admins {a} · Members {m} | 짧게 | 소유자 {o}명, 관리자 {a}명, 멤버 {m}명<br>Owners {o}, admins {a}, members {m} | GroupScreen |
| `mem.memberNote` | 역할은 소유자만 바꿀 수 있어요.<br>Only the owner can change roles. | 짧게 | 소유자만 역할을 바꿀 수 있어요.<br>Only the owner can change roles. | MembersScreen |
| `mem.ownerNote` | 소유권은 고른 멤버에게 바로 넘어가요. 내가 나가면 관리자 → 멤버 가입 순으로 자동으로 넘어가요.<br>Ownership moves right away to the member you pick. If you leave, it passes to admins first, then members, by join date. | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | MembersScreen |
| `mem.title` | 멤버와 역할<br>Members & roles | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen, MembersScreen |
| `own.archiveLeave` | 그룹 보관하고 나가기<br>Archive group and leave | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `own.archiveLeaveSub` | 모든 멤버의 앞으로 울림이 취소돼요<br>Cancels upcoming alarms for every member | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | GroupScreen |
| `own.autoRule` | 자동 승계: 관리자 → 멤버 가입 순이에요. 30일 넘게 접속하지 않았거나 계정을 삭제하는 중인 멤버는 빠지고, 받을 사람이 없으면 그룹이 보관돼요.<br>Automatic handover goes to admins first, then members, by join date. Members inactive for over 30 days or deleting their account are skipped; with no one left, the group is archived. | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `own.autoTag` | 자동 승계 대상<br>Automatic successor | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DeleteAccountScreen, GroupScreen |
| `own.give` | 넘기기<br>Hand over | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen, MembersScreen |
| `own.giveNow` | 나는 관리자가 되고, 되돌리려면 {name}님이 다시 넘겨야 해요.<br>You become an admin. To undo it, {name} has to hand it back. | 짧게 | {name}님에게 소유권을 넘기면 나는 관리자가 돼요.<br>Once {name} takes ownership, you become an admin. | MembersScreen |
| `own.giveNowB` | 바로 넘어가요. <br>It moves right away.  | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | MembersScreen |
| `own.handOn` | 다른 멤버에게 넘기기<br>Hand to another member | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `own.leaveAuto` | 나가면 소유권이 {name}님에게 바로 넘어가요.<br>If you leave, ownership moves to {name} right away. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | GroupScreen |
| `own.leaveAutoRow` | 나가기 · {name}님이 소유자가 돼요<br>Leave · {name} becomes owner | 짧게 | {name}님에게 넘기고 나가기<br>Transfer to {name} and leave | GroupScreen |
| `own.leaveAutoSub` | {name}님에게 알림이 가고, 다른 멤버에게 다시 넘길 수 있어요<br>{name} is notified and can hand it on | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | GroupScreen |
| `own.leaveNoAuto` | 자동으로 넘겨받을 멤버가 없어요. 직접 고르지 않고 나가면 그룹이 보관돼요.<br>No one can take over automatically. If you leave without picking someone, the group is archived. | 짧게 | 새 소유자를 고르지 않고 나가면 그룹이 보관돼요.<br>The group will be archived if you leave without choosing a new owner. | GroupScreen |
| `own.leaveNone` | 넘겨받을 멤버가 없어요. 나가면 그룹이 보관돼요.<br>There’s no one to take over. Leaving archives the group. | 짧게 | 나가면 그룹이 보관돼요.<br>Leaving archives the group. | GroupScreen |
| `own.leaveTitle` | 소유자로 나가기<br>Leave as owner | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `own.leftAnon` | 이전 소유자가 나가서 가입 순서에 따라 소유권이 넘어왔어요. 원하면 다른 멤버에게 넘길 수 있어요.<br>The previous owner left, so ownership came to you by join order. You can hand it to another member. | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `own.newB` | 이 그룹의 소유자가 되었어요<br>You’re now the owner of this group | 짧게 | 새 그룹 소유자<br>New group owner | GroupScreen |
| `own.newBody` | {name}님이 나가서 가입 순서에 따라 소유권이 넘어왔어요. 역할·초대·그룹 일정을 관리할 수 있고, 원하면 다른 멤버에게 넘길 수 있어요.<br>{name} left, so ownership passed to you by join order. You can manage roles, invites and group schedules, or hand it to someone else. | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `own.newBodyAnon` | 이전 소유자가 계정을 삭제해서 가입 순서에 따라 소유권이 넘어왔어요. 원하면 다른 멤버에게 넘길 수 있어요.<br>The previous owner deleted their account, so ownership passed to you by join order. You can hand it to someone else. | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `own.next` | 다음<br>Next | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `own.noOne` | 넘길 멤버가 없어요<br>No one to hand over to | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `own.noOneSub` | 그룹을 보관하고 나갈 수 있어요<br>You can archive the group and leave | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | GroupScreen |
| `own.notAvailable` | 고른 사람에게 넘길 수 없어요(그사이 나갔거나 계정을 삭제하는 중). 다시 골라 주세요.<br>You can’t hand it to that person anymore (they left or are deleting their account). Pick again. | 짧게 | 넘길 수 없어요. 다른 사람을 고르세요.<br>Can’t transfer. Choose someone else. | DeleteAccountScreen, GroupViewModel |
| `own.transferAnon` | 이전 소유자가 소유권을 넘겨줬어요. 원하면 다른 멤버에게 넘길 수 있어요.<br>The previous owner handed ownership to you. You can hand it to another member. | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `own.transferBody` | 고른 사람에게 바로 넘어가요. 나는 관리자가 되고, 받은 사람도 다시 다른 멤버에게 넘길 수 있어요.<br>It moves to the person you pick right away. You become an admin, and they can hand it on too. | 짧게 | 즉시 넘기고 나는 관리자가 돼요.<br>Ownership transfers immediately and you become an admin. | GroupScreen |
| `own.transferBodyLeave` | 고른 사람에게 바로 넘어가고 나는 그룹에서 나가요.<br>It moves to the person you pick and you leave the group. | 짧게 | 소유권을 넘기고 그룹에서 나가요.<br>Transfers ownership and leaves the group. | GroupScreen |
| `own.transferBy` | {name}님이 소유권을 넘겨줬어요. 역할·초대·그룹 일정을 관리할 수 있고, 원하면 다른 멤버에게 넘길 수 있어요.<br>{name} handed ownership to you. You manage roles, invites and group schedules, and can hand it on. | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `own.transferLeave` | 다른 멤버에게 넘기고 나가기<br>Hand to someone else, then leave | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `own.transferLeaveSub` | 고른 사람에게 바로 넘어가요<br>It moves to the person you pick right away | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | GroupScreen |
| `own.transferTitle` | 누구에게 넘길까요?<br>Who should own it? | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | GroupScreen |
| `own.transferred` | {name}님이 이제 소유자예요 · 나는 관리자예요<br>{name} is now the owner · you’re an admin | 짧게 | {name}님에게 소유권을 넘겼어요.<br>Ownership transferred to {name}. | GroupViewModel |
| `resp.applied` | 그룹 명령 적용<br>Group command applied | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | GroupNow |
| `resp.dismiss` | 해제<br>Dismissed | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | GroupNow |
| `resp.expired` | 자동 종료<br>Ended on its own | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | GroupNow |
| `resp.missed` | 놓침<br>Missed | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | GroupNow |
| `resp.none` | 아직 응답 없음<br>No response yet | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | GroupNow |
| `resp.ringing` | 울리는 중<br>Ringing | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | GroupNow |
| `resp.self` | 본인<br>self | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | GroupNow |
| `resp.since` | {time}부터<br>since {time} | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | GroupNow |
| `resp.snoozed` | 스누즈<br>Snoozed | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | GroupNow |
| `role.admin` | 관리자<br>Admin | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TogetherScreen |
| `role.changed` | {name}님을 {role}(으)로 바꿨어요<br>{name} is now {role} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupViewModel |
| `role.desc.admin` | 그룹 알람 만들기·수정·삭제<br>Creates, edits and deletes group alarms | 짧게 | 그룹 알람 관리<br>Manage group alarms | MembersScreen |
| `role.desc.member` | 알람 참여와 내 설정만<br>Joins alarms and manages their own settings | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | MembersScreen |
| `role.desc.owner` | 일정·멤버·역할 관리. 소유권은 고른 멤버에게 바로 넘길 수 있어요<br>Manages schedules, members and roles. Can hand ownership to a member right away | 짧게 | 일정, 멤버, 역할 관리<br>Manage schedules, members and roles | MembersScreen |
| `role.member` | 멤버<br>Member | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TogetherScreen |
| `role.owner` | 소유자<br>Owner | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TogetherScreen |
| `role.title` | {name}님의 역할<br>{name}’s role | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | MembersScreen |
| `rules.1` | 그룹 전체 = 같은 동의를 켠 참여 멤버만<br>Whole group = only participating members who consented | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `rules.2` | 원격 스누즈는 지금 울리는 사람에게만, 회차당 최대 2회<br>Remote snooze only reaches people ringing now, up to 2 per alarm | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `rules.3` | 본인이 직접 쓸 스누즈 1회는 항상 남겨요<br>One snooze is always kept for the person themselves | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `rules.4` | 같은 사람에게 60초 안에 다시 보낼 수 없어요<br>You can’t resend to the same person within 60 seconds | 도움말로 이동 | 그룹 상세의 규칙·권한 도움말에 둔다. | GroupScreen |
| `rules.title` | 원격 해제·스누즈 규칙<br>Remote dismiss & snooze rules | 짧게 | 원격 조작 규칙<br>Remote action rules | GroupScreen |
| `share.body1` | 공개하면 이 그룹 멤버가 내 해제·스누즈 시각과 그룹 명령 적용 여부를 볼 수 있어요. 잠든 상태나 순위는 보여주지 않아요.<br>Members will see when you dismiss or snooze and whether a group command reached you. No sleep status or rankings. | 짧게 | 멤버가 내 해제, 스누즈, 그룹 명령 적용 기록을 봐요.<br>Members can see my dismissals, snoozes and applied group actions. | GroupScreen |
| `share.body2` | 언제든 끌 수 있고, 끄면 지난 기록도 그룹에서 숨겨요. 내 기록에는 그대로 남아요.<br>You can turn it off anytime; past records are hidden from the group but stay in your history. | 짧게 | 공개를 끄면 지난 기록도 그룹에서 숨겨요.<br>Turning sharing off hides past responses from the group. | GroupScreen |
| `share.no` | 비공개 유지<br>Keep private | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `share.offToast` | 공개를 껐어요 · 지난 기록도 그룹에서 숨겼어요<br>Sharing off · past records hidden from the group | 짧게 | 지난 기록까지 비공개로 바꿨어요.<br>Sharing off, including past responses. | GroupViewModel |
| `share.onToast` | 공개를 켰어요<br>Sharing on | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupViewModel |
| `share.title` | 내 응답을 {name}에 공개할까요?<br>Share your responses with {name}? | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | GroupScreen |
| `share.toggle` | 내 해제·스누즈를 그룹에 공개<br>Share my dismiss & snooze with the group | 짧게 | 내 응답 공개<br>Share my responses | GroupScreen |
| `share.toggleSub` | 꺼 두면 멤버에게 ‘현황 비공개’로만 보여요. 끄면 지난 기록도 그룹에서 숨겨요.<br>When off, members only see “private”. Turning it off also hides past records. | 짧게 | 끄면 지난 응답도 숨겨요.<br>Turning off hides past responses. | GroupScreen |
| `share.yes` | 공개하기<br>Share | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | GroupScreen |
| `tg.cardA11y` | {name}, 멤버 {n}명, 참여 {on}/{all}<br>{name}, {n} members, joined {on} of {all} | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | TogetherScreen |
| `tg.cardA11y.one` | {name}, 멤버 {n}명, 참여 {on}/{all}<br>{name}, {n} member, joined {on} of {all} | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | TogetherScreen |
| `tg.cardNext` | 다음 {day} {time}<br>next {day} {time} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TogetherScreen |
| `tg.inviteLink` | 초대 링크<br>Invite link | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TogetherScreen |
| `tg.joinN` | 내 참여 {on}/{all}<br>Joined {on}/{all} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TogetherScreen |
| `tg.kicker` | 그룹 {n}개<br>{n} groups | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | LarmuApp |
| `tg.kicker.one` | 그룹 {n}개<br>{n} group | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | LarmuApp |
| `tg.kickerOut` | 그룹 알람<br>Group alarms | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | LarmuApp |
| `tg.membersRole` | 멤버 {n}명 · 나는 {role}<br>{n} members · I’m {role} | 짧게 | 멤버 {n}명<br>{role}<br>{n} members<br>{role} | GroupScreen, TogetherScreen |
| `tg.membersRole.one` | 멤버 {n}명 · 나는 {role}<br>{n} member · I’m {role} | 짧게 | 멤버 {n}명<br>{role}<br>{n} member<br>{role} | GroupScreen, TogetherScreen |
| `tg.myGroups` | 내 그룹<br>My groups | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TogetherScreen |
| `tg.newGroup` | 그룹 만들기<br>New group | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | TogetherScreen |
| `tg.none` | 아직 그룹이 없어요. 초대 링크로 참여하거나 새로 만들어 보세요.<br>No groups yet. Join with an invite link or create one. | 짧게 | 그룹 없음<br>No groups | TogetherScreen |
| `tg.notSharing` | 내 응답 비공개<br>Not sharing my responses | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen, TogetherScreen |
| `tg.outBody` | 그룹은 계정이 있어야 해요. Google로 로그인해요. 이 기기의 알람은 로그인 없이도 계속 쓸 수 있어요.<br>Groups need an account. You’ll sign in with Google. Alarms on this device keep working without one. | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | TogetherScreen |
| `tg.outTitle` | 함께 깨우고, 각자 끄기<br>Wake together, stop on your own | 삭제 | 그룹 문맥과 상단 상태에서 확인할 수 있다. | TogetherScreen |
| `tg.sharing` | 내 응답 공개<br>Sharing my responses | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen, TogetherScreen |
| `tg.title` | 함께<br>Together | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | LarmuApp |
| `wl.invite` | 초대 링크로 열기<br>Open an invite link | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | OpenInviteSheet, TogetherScreen |

### 4.5 기록 (33키)

| 키 | 현재 ko / en | 판정 | 제안 ko / en 또는 근거 | 사용처 |
| --- | --- | --- | --- | --- |
| `deliv.accepted` | 그룹 전송: 서버 수락<br>group: accepted by server | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `deliv.pending` | 그룹 전송: 연결되면<br>group: sends when online | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.appliedDismiss` | {by}님의 해제 · 내 응답 아님<br>Dismissed by {by} · not your response | 짧게 | {by}님의 해제<br>Dismissed by {by} | HistoryScreen |
| `hist.appliedDismissAnon` | 다른 멤버의 해제 · 보낸 사람 비공개 · 내 응답 아님<br>Dismissed by another member · sender private · not your response | 짧게 | 다른 멤버가 해제<br>Dismissed by another member | HistoryScreen |
| `hist.appliedNote` | ‘그룹 명령 적용’은 다른 멤버가 보낸 해제·스누즈가 내 기기에 적용된 것이에요. 내 기상 응답으로 세지 않아요. 해제는 기상 증명이 아니에요.<br>“Group command applied” means another member’s dismiss or snooze reached your device. It isn’t counted as your response—and dismissing never proves anyone is awake. | 도움말로 이동 | 기록 화면의 정보 도움말에 둔다. | HistoryScreen |
| `hist.appliedSnooze` | {by}님의 스누즈 · 내 응답 아님<br>Snoozed by {by} · not your response | 짧게 | {by}님의 스누즈<br>Snoozed by {by} | HistoryScreen |
| `hist.appliedSnoozeAnon` | 다른 멤버의 스누즈 · 보낸 사람 비공개 · 내 응답 아님<br>Snoozed by another member · sender private · not your response | 짧게 | 다른 멤버가 스누즈<br>Snoozed by another member | HistoryScreen |
| `hist.empty` | 기록이 없어요<br>No history yet | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.emptySub` | 알람을 해제하거나 스누즈하면 여기에 남아요.<br>Dismisses and snoozes show up here. | 삭제 | 빈 기록에서 제목과 중복된다. | HistoryScreen |
| `hist.f.all` | 전체<br>All | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.f.applied` | 그룹 명령<br>Group | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.f.dismiss` | 해제<br>Dismissed | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.f.snooze` | 스누즈<br>Snoozed | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.f.test` | 시험<br>Tests | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.f.timeout` | 자동 종료<br>Timed out | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.filter` | 기록 필터<br>History filter | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.k.applied` | 그룹 명령 적용<br>Group command applied | 짧게 | 그룹 조작 적용<br>Group action applied | HistoryScreen |
| `hist.k.dismiss` | 해제<br>Dismissed | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.k.snooze` | 스누즈<br>Snoozed | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.k.test` | 시험 울림<br>Test | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.k.timeout` | 자동 종료<br>Timed out | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.k.unknown` | 결과 미확인<br>Result unknown | 유지 | 실패·자동 종료와 결과 미확인을 구분한다. | HistoryScreen |
| `hist.kicker` | 최근 7일 · 이 기기와 내 계정<br>Last 7 days · this device and my account | 짧게 | 최근 7일<br>이 기기와 내 계정<br>Last 7 days<br>This device and my account | LarmuApp |
| `hist.kickerLocal` | 최근 7일 · 이 기기<br>Last 7 days · this device | 짧게 | 최근 7일<br>이 기기<br>Last 7 days<br>This device | LarmuApp |
| `hist.otherDevice` | 다른 기기<br>another device | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.snoozeLine` | {n}회째 · {min}분 · {scope}<br>#{n} · {min} min · {scope} | 짧게 | {n}회째 {min}분 스누즈<br>{scope}<br>Snooze {n} for {min} min<br>{scope} | HistoryScreen |
| `hist.srcAccount` | 출처: 계정<br>Source: account | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.srcDevice` | 출처: 이 기기<br>Source: this device | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | HistoryScreen |
| `hist.testNo` | 소리가 안 들렸다고 답함<br>You said you didn’t hear it | 짧게 | 소리 안 들림<br>Sound not heard | HistoryScreen |
| `hist.testOk` | 소리 들림 확인<br>Confirmed you heard it | 짧게 | 소리 확인<br>Sound heard | HistoryScreen |
| `hist.timeoutLine` | 10분 동안 응답 없음<br>No response for 10 minutes | 유지 | 응답 없이 끝난 경우를 사용자 응답과 구분한다. | HistoryScreen |
| `hist.title` | 기록<br>History | 유지 | 기록 종류, 출처 또는 회차 결과의 구분에 필요하다. | LarmuApp |
| `hist.unknownLine` | {device}에서 결과를 받지 못했어요<br>No result from {device} | 짧게 | {device} 결과 미확인<br>Unconfirmed on {device} | HistoryScreen |

### 4.6 설정·계정·기기 (192키)

| 키 | 현재 ko / en | 판정 | 제안 ko / en 또는 근거 | 사용처 |
| --- | --- | --- | --- | --- |
| `app.data.reauthCounts` | 서버에 있는 내 데이터 수를 보려면 Google 계정으로 다시 확인해요.<br>To see how much of your data is on the server, confirm with your Google account again. | 짧게 | 서버 데이터를 보려면 Google로 다시 확인하세요.<br>Verify with Google to view server data. | DataScreen |
| `app.data.serverReauth` | 다시 확인하면 서버에 있는 내 데이터 수를 볼 수 있어요.<br>Confirm it’s you to see how much of your data is on the server. | 짧게 | 본인 확인 후 볼 수 있어요.<br>Verify your identity to view this data. | DataScreen |
| `app.data.serverReauthBtn` | 다시 확인하고 보기<br>Confirm and show | 짧게 | 본인 확인<br>Verify identity | DataScreen |
| `app.ended.accountDeleted` | 계정 삭제가 요청돼서 이 기기도 로그아웃됐어요.<br>Your account’s deletion was requested, so this device was signed out. | 짧게 | 계정 삭제를 시작했어요.<br>Account deletion started. | LarmuApp |
| `app.ended.deviceRemoved` | 다른 기기나 웹에서 이 기기를 계정에서 뺐어요.<br>This device was removed from your account on another device or the web. | 짧게 | 이 기기가 계정에서 제거됐어요.<br>This device was removed from your account. | LarmuApp |
| `app.ended.remote` | 다른 기기에서 모든 기기를 로그아웃해서 이 기기도 로그아웃됐어요.<br>All devices were signed out from another device, so this one was too. | 짧게 | 모든 기기에서 로그아웃됐어요.<br>Signed out on all devices. | LarmuApp |
| `app.ended.replaced` | 다른 곳에서 로그인해서 이 기기는 로그아웃됐어요.<br>You signed in somewhere else, so this device was signed out. | 짧게 | 다른 곳에서 로그인했어요.<br>You signed in somewhere else. | LarmuApp |
| `app.ended.signedOut` | 이 기기에서 로그아웃됐어요.<br>This device was signed out. | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | LarmuApp |
| `app.ended.tail` | 계정 알람은 이제 이 기기에서 울리지 않아요. 로그인 전에 만든 알람은 그대로 울려요.<br>Account alarms no longer ring on this device. Alarms made before signing in still ring. | 짧게 | 이 기기의 계정 알람은 꺼졌어요. 로컬 알람은 계속 울려요.<br>Account alarms are off here. Local alarms still ring. | LarmuApp |
| `app.ended.title` | 로그아웃됐어요<br>You’ve been signed out | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | LarmuApp |
| `app.ended.unknown` | 이 기기의 로그인이 끝났어요. 다시 로그인할 수 있어요.<br>This device’s sign-in ended. You can sign in again. | 짧게 | 다시 로그인하세요.<br>Sign in again. | LarmuApp |
| `app.exp.notSaved` | 저장하지 않았어요 · 링크가 유효한 동안 다시 받을 수 있어요<br>Not saved · you can download it again while the link lasts | 짧게 | 파일을 저장하지 않았어요. 다시 받을 수 있어요.<br>File not saved. Download it again. | DataScreen |
| `app.login.failed` | 로그인하지 못했어요. 잠시 뒤 다시 시도하세요.<br>Couldn’t sign in. Try again in a moment. | 짧게 | 로그인 실패. 다시 시도하세요.<br>Sign-in failed. Try again. | AccountSheets |
| `app.placeholder` | 이 화면은 준비 중이에요.<br>This screen isn’t ready yet. | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | AccountSheets, LarmuApp |
| `data.delete` | 삭제<br>Delete | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `data.deleteAccount` | 계정 삭제<br>Delete account | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `data.deleteAccountSub` | 다시 로그인해 확인한 뒤 삭제해요<br>Requires signing in again | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | DataScreen |
| `data.deleteLocal` | 이 기기 데이터 삭제<br>Delete data on this device | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `data.deleteLocalSub` | 로그인 전 알람과 이 기기 기록<br>Local alarms and this device’s history | 짧게 | 로컬 알람과 기록<br>Local alarms and history | DataScreen |
| `data.exc1` | 다른 멤버의 응답·푸시 토큰은 넣지 않아요<br>Other members’ responses and push tokens are excluded | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | DataScreen |
| `data.export` | 내 정보 내보내기<br>Export my data | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `data.exportBtn` | JSON으로 내보내기<br>Export as JSON | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `data.exportLocalBtn` | 이 기기 데이터 JSON으로 내보내기<br>Export this device’s data as JSON | 짧게 | 로컬 JSON 내보내기<br>Export local JSON | DataScreen |
| `data.exported` | 내보냈어요 · 내 정보만 담았어요<br>Exported · only your data | 짧게 | 내보냈어요<br>Exported | DataScreen |
| `data.exportedLocal` | 이 기기 데이터를 내보냈어요 · 서버를 거치지 않았어요<br>Exported this device’s data · no server involved | 짧게 | 로컬 데이터를 내보냈어요<br>Local data exported | DataScreen |
| `data.inc1` | 내 알람 정의·알람별 내 설정·동의 상태<br>My alarms, per-alarm settings and consents | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | DataScreen |
| `data.inc2` | 최근 30일 내 응답 기록<br>My responses from the last 30 days | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | DataScreen |
| `data.local` | 이 기기<br>This device | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `data.localBody` | 이 기기에만 있는 알람 {a}개 · 기록 {h}건. 서버로 보내지 않아요.<br>{a} local-only alarms · {h} records. Never sent to the server. | 짧게 | 알람 {a}개, 기록 {h}건<br>{a} alarms, {h} history entries | DataScreen |
| `data.retention` | 기록은 30일, 운영 로그는 14일 뒤 지워져요. 계정 삭제는 7일 안에 서버에서 지워요.<br>History is kept 30 days, ops logs 14 days. Account deletion completes on the server within 7 days. | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | DataScreen |
| `data.rowSub` | 열람 · JSON 내보내기 · 삭제<br>View · export JSON · delete | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | SettingsScreen |
| `data.server` | 계정(서버)<br>Account (server) | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `data.serverBody` | 알람 {a}개 · 그룹 {g}개 · 기기 {d}대 · 이 기기에 둔 계정 기록 {h}건(로그아웃하면 지워요)<br>{a} alarms · {g} groups · {d} devices · {h} account records cached here (removed on sign-out) | 짧게 | 알람 {a}개, 그룹 {g}개, 기기 {d}대<br>이 기기의 계정 기록 {h}건<br>{a} alarms, {g} groups, {d} devices<br>{h} account history entries on this device | DataScreen |
| `data.title` | 내 데이터<br>My data | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen, SettingsScreen |
| `del.archive` | 넘겨받을 멤버가 없어 보관되고 앞으로 울림이 취소돼요<br>No one to take over · archived, upcoming alarms cancelled | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DeleteAccountScreen |
| `del.archiveCanPick` | 자동으로 넘겨받을 멤버가 없어 그대로 두면 보관돼요. 직접 고를 수 있어요.<br>No one qualifies automatically, so it will be archived unless you pick someone. | 짧게 | 새 소유자를 고르지 않으면 그룹이 보관돼요.<br>Choose a new owner or the group will be archived. | DeleteAccountScreen |
| `del.change` | 바꾸기<br>Change | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DeleteAccountScreen |
| `del.doneToast` | 계정 삭제를 시작했어요 · 이 기기는 로그인 전 상태예요<br>Deletion started · this device is now signed out | 짧게 | 계정 삭제를 시작했어요.<br>Account deletion started. | DeleteAccountScreen |
| `del.exportFirst` | 먼저 내보내기<br>Export first | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DeleteAccountScreen |
| `del.failed` | 삭제 요청 접수 실패<br>Deletion request failed | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DeleteAccountScreen |
| `del.failedBody` | 접수되지 않았어요. 계정 접근과 데이터는 그대로예요. 연결 후 재인증하고 다시 요청하세요.<br>The request was not accepted. Account access and data are unchanged. Reconnect, verify your identity and try again. | 짧게 | 연결 후 Google로 확인하고 다시 요청하세요.<br>Reconnect, verify with Google and try again. | DeleteAccountScreen |
| `del.heroSub` | 다시 로그인해 본인인지 확인한 뒤 시작해요.<br>We’ll ask you to sign in again first. | 짧게 | Google로 본인 확인 후 삭제해요.<br>Verify with Google to delete the account. | DeleteAccountScreen |
| `del.heroTitle` | 계정을 삭제하면<br>If you delete your account | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | DeleteAccountScreen |
| `del.noBlock` | 고르지 않으면 관리자 → 멤버 가입 순으로 자동으로 넘어가요. 소유한 그룹 때문에 계정 삭제가 막히지는 않아요.<br>If you don’t pick, it passes to admins first, then members, by join date. Owning a group never blocks deletion. | 짧게 | 선택하지 않으면 가입 순으로 관리자, 멤버에게 넘겨요.<br>By default, ownership goes to the earliest eligible admin, then member. | DeleteAccountScreen |
| `del.ownedGroups` | 내가 소유한 그룹<br>Groups you own | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DeleteAccountScreen |
| `del.pick` | 고르기<br>Pick | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DeleteAccountScreen |
| `del.pickA11y` | {name} 새 소유자 고르기<br>Pick the new owner of {name} | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | DeleteAccountScreen |
| `del.reauthGo` | Google로 다시 확인하고 삭제<br>Confirm with Google and delete | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DeleteAccountScreen |
| `del.s1` | 삭제 요청 접수<br>Request received | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DeleteAccountScreen |
| `del.s1Sub` | 지금<br>just now | 삭제 | 접수 상태의 중복 보조 줄이다. | DeleteAccountScreen |
| `del.s2` | 로그인 세션·기기·그룹 접근 철회<br>Sessions, devices and group access revoked | 짧게 | 계정 접근 철회<br>Account access revoked | DeleteAccountScreen |
| `del.s2Sub` | 완료<br>done | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DeleteAccountScreen |
| `del.s3` | 서버 데이터 삭제<br>Server data deleted | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DeleteAccountScreen |
| `del.s3Sub` | 진행 중 · 7일 이내<br>in progress · within 7 days | 짧게 | 7일 이내 완료<br>Within 7 days | DeleteAccountScreen |
| `del.s4` | 꺼져 있던 기기의 예약 정리<br>Offline devices cleaned up | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DeleteAccountScreen |
| `del.s4Sub` | 연결되면 진행<br>when they reconnect | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DeleteAccountScreen |
| `del.split` | 꺼져 있는 기기의 예약은 원격으로 즉시 지울 수 없어 연결된 뒤에 지워져요.<br>Schedules on offline devices can’t be removed remotely right away; they go when the device reconnects. | 짧게 | 오프라인 기기의 예약은 연결된 뒤 지워요.<br>Alarms on offline devices are cleared when they reconnect. | DeleteAccountScreen |
| `del.splitB` | 서버 삭제와 기기 정리는 따로 진행돼요. <br>Server deletion and device cleanup are separate.  | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | DeleteAccountScreen |
| `del.statusTitle` | 계정 삭제 진행 상태<br>Account deletion status | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DeleteAccountScreen |
| `del.title` | 계정 삭제<br>Delete account | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DeleteAccountScreen |
| `del.toPicked` | 소유권이 {name}님에게 넘어가요 (내가 고름)<br>Ownership goes to {name} (your pick) | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DeleteAccountScreen |
| `del.toSuccessor` | 소유권이 {name}님에게 넘어가요. 다른 사람을 고를까요?<br>Ownership goes to {name}. Pick someone else? | 짧게 | 새 소유자: {name}<br>New owner: {name} | DeleteAccountScreen |
| `del.webToo` | 진행 상태는 이 화면에서만 볼 수 있어요. 삭제 중인 계정으로는 웹에서도 로그인할 수 없고, 화면을 닫아도 삭제는 계속 진행돼요. 문의 이메일은 출시 전 입력.<br>You can see the progress only on this screen. An account being deleted can’t sign in, on the web either, and deletion continues if you close it. Contact email added before launch. | 짧게 | 삭제를 시작하면 로그인할 수 없어요. 화면을 닫아도 삭제가 계속돼요.<br>Sign-in is blocked after deletion starts. Deletion continues if you close this screen. | DeleteAccountScreen |
| `del.what1` | 로그인·기기·그룹 접근이 바로 끊겨요<br>Sign-in, devices and group access end right away | 짧게 | 계정 접근을 즉시 끊어요.<br>Account access ends immediately. | DeleteAccountScreen |
| `del.what2` | 이 기기의 계정 알람 예약을 바로 지워요 · 로그인 전 알람은 남아요<br>Account alarms are removed from this device now · local alarms stay | 짧게 | 이 기기의 계정 알람만 즉시 취소해요.<br>Only account alarms on this device are canceled immediately. | DeleteAccountScreen |
| `del.what3` | 서버 데이터는 7일 안에 지워요 · 그룹 공동 일정은 남고 내 이름·응답만 지워요<br>Server data is deleted within 7 days · group schedules stay, your name and responses go | 짧게 | 서버 데이터는 7일 안에 삭제돼요. 내 이름과 응답은 지우고 공동 일정은 남겨요.<br>Server data is deleted within 7 days. Your name and responses are removed. Shared schedules stay. | DeleteAccountScreen |
| `del.what4` | 꺼져 있는 기기의 예약은 연결된 뒤에 정리돼요<br>Offline devices are cleaned up when they reconnect | 짧게 | 오프라인 기기는 연결되면 예약을 지워요.<br>Offline devices clear alarms when they reconnect. | DeleteAccountScreen |
| `dev.count` | 알람 받을 기기 {n}/{max}대<br>{n} of {max} alarm devices | 유지 | 플랜 한도와 현재 기기 수를 함께 알린다. | SettingsScreen |
| `dev.countLabel` | 알람 받을 기기<br>alarm devices | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DevicesScreen |
| `dev.failedN` | 실패 {n}개<br>{n} failed | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DevicesScreen |
| `dev.inactive90` | 90일 동안 접속하지 않은 기기는 알람 받기가 꺼져요.<br>Devices inactive for 90 days stop receiving alarms. | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | DevicesScreen |
| `dev.limitBody` | 알람 받을 기기는 지금 플랜에서 {n}대까지예요. 자동으로 빼지 않으니 아래에서 직접 하나를 꺼 주세요.<br>Your plan allows {n} alarm devices. Nothing is removed automatically—turn one off below. | 짧게 | 최대 {n}대예요. 다른 기기의 알람 받기를 끄세요.<br>Limit: {n}. Turn off alarms on another device. | DevicesScreen |
| `dev.limitTitle` | 이 기기에서 받으려면 하나를 꺼 주세요<br>Turn one off to use this device | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DevicesScreen |
| `dev.localOnly` | 이 설치의 정보만 보여요. 계정 기기 목록은 로그인 후 확인할 수 있어요.<br>Only this installation is shown. Sign in to view account devices. | 짧게 | 다른 기기를 보려면 로그인하세요.<br>Sign in to see other devices. | DevicesScreen |
| `dev.notAlarm` | {n}대에 안 셈<br>Not counted toward {n} | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DevicesScreen |
| `dev.offPending` | 연결되면 서버에 알려요<br>tells the server once connected | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DevicesScreen |
| `dev.offQueuedOther` | 연결되면 {name} 받기를 꺼요 · 그 전까지 {name}에서는 울릴 수 있어요<br>Receiving on {name} turns off once connected · it may still ring there until then | 짧게 | {name}은 연결될 때까지 울릴 수 있어요.<br>{name} may still ring until it reconnects. | DevicesScreen |
| `dev.offQueuedThis` | 이 기기는 바로 받지 않아요 · 연결되면 서버에 알려요<br>This device stops receiving now · the server is told once connected | 짧게 | 이 기기는 바로 꺼져요. 서버에는 연결 후 알려요.<br>Off here. The server updates when connected. | DevicesScreen |
| `dev.offToast` | {name}에서는 알람을 받지 않아요<br>{name} no longer receives alarms | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DevicesScreen |
| `dev.onToast` | {name}에서 알람을 받아요 · 예약을 보내는 중<br>{name} receives alarms · sending schedules | 짧게 | {name}에 예약을 보내는 중<br>Sending alarms to {name} | DevicesScreen |
| `dev.overBody` | 지금 {n}대가 알람을 받고 있어요(이 플랜은 {max}대). 그대로 두지만, 새 기기를 켜려면 {max}대보다 적게 줄여 주세요.<br>You have {n} devices receiving alarms (your plan allows {max}). They stay on, but to turn on a new one, go below {max} first. | 짧게 | 현재 {n}대예요. 추가하려면 {max}대보다 적게 줄이세요.<br>{n} devices receive alarms. Reduce to fewer than {max} before adding one. | DevicesScreen |
| `dev.readyThis` | 이 기기는 아직 알람을 받지 않아요.<br>This device doesn’t receive alarms yet. | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DevicesScreen |
| `dev.receiveA11y` | {name} 알람 받기<br>Receive alarms on {name} | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | DevicesScreen |
| `dev.ringerOff` | 울림 끄기<br>Stop ringing | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DevicesScreen |
| `dev.ringerOffA11y` | {name}에서 보조 울림 끄기<br>Stop backup ringing in {name} | 유지 | 보조 기술에서 조작이나 상태를 읽는 레이블이다. | DevicesScreen |
| `dev.ringerOffToast` | {name}에서는 연결돼 있으면 곧, 아니면 다음에 연결될 때부터 울리지 않아요<br>{name} stops ringing shortly if it’s connected, or once it next connects | 짧게 | {name}은 연결되면 울림을 꺼요.<br>Ringing turns off on {name} when connected. | DevicesScreen |
| `dev.ringerOn` | 보조 울림 켜짐<br>Backup ringing on | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DevicesScreen |
| `dev.this` | 이 기기<br>this device | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DevicesScreen, SettingsScreen |
| `dev.useThis` | 이 기기에서 알람 받기<br>Receive alarms on this device | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DevicesScreen |
| `dev.webNever` | 보조 알람 · 탭이 열려 있을 때만<br>Backup alarm · only while the tab is open | 짧게 | 열린 탭에서만 울림<br>Rings only while the tab is open | DevicesScreen |
| `dl.body` | 로그인 전에 만든 알람과 이 기기 기록을 지워요. 예약도 바로 취소돼요. 계정 데이터는 그대로예요.<br>Removes local alarms and this device’s history, and cancels their schedules. Account data stays. | 짧게 | 로컬 알람과 이 기기 기록을 지워요. 예약도 취소돼요.<br>Deletes local alarms and device history and cancels their alarms. | DataScreen |
| `dl.confirm` | 지우기<br>Delete | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `dl.title` | 이 기기 데이터를 지울까요?<br>Delete data on this device? | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | DataScreen |
| `dl.toast` | 이 기기 데이터를 지웠어요<br>Deleted data on this device | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `exp.again` | 다시 받기<br>Download again | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `exp.expired` | 링크가 만료됐어요. 다시 인증해 새 파일을 요청하세요.<br>This link has expired. Verify your identity to request a new file. | 짧게 | 링크 만료. 본인 확인 후 새로 받으세요.<br>Link expired. Verify your identity for a new download. | DataScreen |
| `exp.failed` | 실패 · 연결을 확인하고 다시 시도해 주세요<br>Failed · check your connection and try again | 짧게 | 내보내기 실패. 다시 시도하세요.<br>Export failed. Try again. | DataScreen |
| `exp.preparing` | 처리 중 · 내 정보만 모으는 중이에요<br>Processing · gathering only your data | 짧게 | 파일 준비 중<br>Preparing file | DataScreen |
| `exp.ready` | 완료 · 파일을 받았어요(링크 15분 유효)<br>Done · file downloaded (link valid 15 min) | 짧게 | 파일을 받았어요. 링크는 15분간 유효해요.<br>File downloaded. Link expires in 15 minutes. | DataScreen |
| `exp.readyLocal` | 완료 · 이 기기 데이터 파일을 받았어요<br>Done · this device’s data downloaded | 짧게 | 로컬 파일을 받았어요.<br>Local file downloaded. | DataScreen |
| `exp.reauth` | 다시 인증<br>Verify again | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `exp.retry` | 다시 시도<br>Try again | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `lang.native.en` | English (영어)<br>English | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `lang.native.ko` | 한국어<br>한국어 (Korean) | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `lang.note` | 추가 언어는 출시 후예요. 지원하지 않는 언어는 영어로 보여요.<br>More languages come after launch. Unsupported languages fall back to English. | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | SettingsScreen |
| `lim.devBody` | 새 기기를 켜기 전에 다른 기기를 꺼 주세요. 자동으로 빼지 않아요.<br>Turn another device off first. We never remove one automatically. | 짧게 | 새 기기를 켜려면 다른 기기를 끄세요.<br>Turn off another device to enable this one. | DevicesScreen |
| `lim.devTitle` | 알람 받을 기기는 {n}대까지예요<br>Up to {n} alarm devices | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DevicesScreen |
| `login.done` | 로그인했어요<br>Signed in | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | LarmuApp |
| `login.moved` | 로그인했어요 · 알람 {n}개를 계정으로 옮겼어요<br>Signed in · moved {n} alarms to your account | 짧게 | 알람 {n}개를 계정으로 옮겼어요.<br>Moved {n} alarms to your account. | LarmuApp |
| `login.moved.one` | 로그인했어요 · 알람 {n}개를 계정으로 옮겼어요<br>Signed in · moved {n} alarm to your account | 짧게 | 알람 {n}개를 계정으로 옮겼어요.<br>Moved {n} alarm to your account. | LarmuApp |
| `logout.confirm` | 초안 버리고 로그아웃<br>Discard drafts and sign out | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `logout.pendingBody` | 미전송 철회 {revokes}개 · 일정 초안 {drafts}개. 로그아웃하면 초안은 삭제돼요. 철회는 이 기기에 보관하고 같은 계정으로 다시 로그인하면 먼저 보내요. 서버와 다른 기기에는 아직 반영되지 않았어요.<br>Unsent: {revokes} revocation(s) · {drafts} schedule draft(s). Signing out discards drafts. Revocations stay on this device and send first when you sign in to the same account. They have not reached the server or other devices. | 짧게 | 미전송 초안 {drafts}개는 삭제돼요. 철회 {revokes}개는 같은 계정으로 다시 로그인하면 전송돼요.<br>{drafts} unsent drafts will be deleted. {revokes} revocations will send when you sign back in to this account. | SettingsScreen |
| `logout.pendingDrafts` | 미전송 일정 초안 {drafts}개. 로그아웃하면 초안은 삭제되고 멤버에게 공유되지 않아요.<br>Unsent: {drafts} schedule draft(s). Signing out deletes them and members never receive them. | 짧게 | 미전송 초안 {drafts}개가 삭제돼요.<br>{drafts} unsent drafts will be deleted. | SettingsScreen |
| `logout.pendingRevokes` | 미전송 철회 {revokes}개. 철회는 이 기기에 보관하고 같은 계정으로 다시 로그인하면 먼저 보내요. 서버와 다른 기기에는 아직 반영되지 않았어요.<br>Unsent: {revokes} revocation(s). They stay on this device and send first when you sign in to the same account. They have not reached the server or other devices. | 짧게 | 미전송 철회 {revokes}개는 같은 계정으로 다시 로그인하면 전송돼요.<br>{revokes} pending revocations will send when you sign back in to this account. | SettingsScreen |
| `logout.pendingTitle` | 아직 보내지 못한 변경이 있어요<br>Some changes have not been sent | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `mig.body` | 로그인 전에 만든 알람이 {n}개 있어요. 옮길 알람만 고르세요.<br>You have {n} alarms made before signing in. Pick the ones to move. | 짧게 | 계정으로 옮길 알람을 고르세요 ({n}개).<br>Choose which of the {n} alarms to move. | AccountSheets |
| `mig.do` | {n}개 옮기기<br>Move {n} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | AccountSheets |
| `mig.none` | 옮기지 않고 계속<br>Continue without moving | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | AccountSheets |
| `mig.note` | 옮긴 알람은 내 다른 기기에서도 울릴 수 있어요. 옮기지 않은 알람은 이 기기에만 남고 서버로 보내지 않아요.<br>Moved alarms can ring on your other devices. Others stay on this device and are never uploaded. | 짧게 | 선택한 알람은 계정과 동기화돼요. 나머지는 이 기기에만 남아요.<br>Selected alarms sync to your account. The rest stay on this device. | AccountSheets |
| `mig.skip` | 모두 이 기기에만 두기<br>Keep all on this device | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | AccountSheets |
| `mig.title` | 이 기기의 알람을 계정으로 옮길까요?<br>Move this device’s alarms to your account? | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | AccountSheets |
| `offline.login` | 로그인하려면 연결이 필요해요<br>Signing in needs a connection | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | AccountSheets, DataScreen |
| `own.pickLabel` | 새 소유자<br>New owner | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DeleteAccountScreen |
| `plan.freeLine` | 무료 플랜 · 알람 받을 기기 {devices}대 · 울리는 브라우저 {ringers}개 · 웹 로그인 {sessions}개<br>Free plan · alarm devices: {devices} · ringing browsers: {ringers} · web sign-ins: {sessions} | 짧게 | 무료 플랜<br>수신 기기 {devices}대, 울림 브라우저 {ringers}개, 웹 로그인 {sessions}개<br>Free plan<br>{devices} receiving devices, {ringers} ringing browsers, {sessions} web sessions | DevicesScreen |
| `reauth.acct` | 이 계정으로 확인<br>Confirm with this account | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `reauth.body` | 계정을 삭제하려면 Google 계정으로 다시 확인해요.<br>To delete your account, confirm with your Google account again. | 짧게 | 삭제하려면 Google로 확인하세요.<br>Verify with Google to delete your account. | DataScreen |
| `reauth.bodyExport` | 내 정보를 내보내려면 Google 계정으로 다시 확인해요. 파일은 내 정보만 담고, 다운로드 링크는 15분 동안만 유효해요.<br>To export your data, confirm with your Google account again. The file holds only your data, and the download link works for 15 minutes. | 짧게 | Google로 본인 확인 후 받으세요. 링크는 15분간 유효해요.<br>Verify with Google to download. The link lasts 15 minutes. | DataScreen |
| `reauth.busy` | 확인하는 중…<br>Confirming… | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `reauth.title` | 본인 확인<br>Confirm it’s you | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DataScreen |
| `rev.consent` | 원격 해제·스누즈 받기 철회<br>Remote dismiss/snooze withdrawn | 짧게 | 원격 수신 철회<br>Remote actions turned off | SettingsScreen |
| `rev.receive` | 알람 받기 끄기<br>Stopped receiving alarms | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | SettingsScreen |
| `rev.refused` | 서버가 받지 않았어요(HTTP {code}) · 앱을 업데이트하거나 문의해 주세요<br>The server refused it (HTTP {code}) · update the app or contact us | 짧게 | 전송 실패. 앱을 업데이트하거나 문의하세요.<br>Couldn’t send. Update the app or contact support. | SettingsScreen |
| `rev.retrying` | 다시 보내는 중 · {n}번 시도했어요<br>Sending again · tried {n} times | 짧게 | 전송 재시도 {n}회<br>Retrying (attempt {n}) | SettingsScreen |
| `rev.retrying.one` | 다시 보내는 중 · {n}번 시도했어요<br>Sending again · tried {n} time | 짧게 | 전송 재시도 {n}회<br>Retrying (attempt {n}) | SettingsScreen |
| `rev.sharing` | 응답 공개 끄기<br>Stopped sharing responses | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | SettingsScreen |
| `set.contact` | 문의 이메일<br>Contact email | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.data` | 내 데이터<br>My data | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.defaultOff` | 기본 꺼짐<br>Off by default | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.devRing` | 기기와 울림<br>Devices & ringing | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.devices` | 기기<br>Devices | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DevicesScreen, SettingsScreen |
| `set.display` | 언어와 표시<br>Language & display | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.h12` | 12시간<br>12-hour | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.h24` | 24시간<br>24-hour | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.lang` | 언어<br>Language | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.langNote` | 언어·시간 형식을 바꿔도 알람 시각과 회차는 바뀌지 않아요. 지역 형식(날짜·주 시작)은 시스템 설정을 따라요.<br>Changing language or format never changes alarm times. Regional formats follow system settings. | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | SettingsScreen |
| `set.loggedOut` | 로그아웃했어요 · 계정 알람 예약을 이 기기에서 지웠어요<br>Signed out · account alarms removed from this device | 짧게 | 로그아웃했어요. 이 기기의 계정 예약을 취소했어요.<br>Signed out. Account alarms were canceled on this device. | SettingsScreen |
| `set.logout` | 로그아웃<br>Sign out | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.operator` | 운영자<br>Operator | 유지 | 실제 운영자 정보가 있을 때만 쓴다. | SettingsScreen |
| `set.operatorVal` | 개인 개발자 운영 · 이름은 출시 전 입력<br>Run by an individual developer · name added before launch | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | SettingsScreen |
| `set.outBody` | 로그인하지 않아도 이 기기의 알람은 그대로 울려요. 여러 기기와 그룹을 쓰려면 계정이 필요해요.<br>Alarms on this device ring without signing in. An account is needed for multiple devices and groups. | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | SettingsScreen |
| `set.policy` | 개인정보 처리방침<br>Privacy policy | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.ready` | 울림 준비 상태<br>Ring readiness | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.remote` | 원격 해제·스누즈 받기<br>Remote dismiss & snooze I allow | 짧게 | 원격 조작 받기<br>Allow remote actions | SettingsScreen |
| `set.remoteFrom` | 다른 멤버에게서 받기<br>from other members | 짧게 | 보낸 멤버<br>Sender | SettingsScreen |
| `set.remoteNone` | 허용한 알람이 없어요<br>Not allowed on any alarm | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.remoteNoneSub` | 모든 알람이 ‘내 기기만’으로 동작해요<br>All alarms work on “my devices only” | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | SettingsScreen |
| `set.revokeNote` | 철회하면 이 기기는 바로 막아요. 꺼져 있는 기기에는 연결된 뒤에 전달되고, 그 전에 도착한 명령은 막을 수 없어요.<br>Revoking blocks it here right away. Offline devices learn when they reconnect; commands that arrived earlier can’t be undone. | 짧게 | 이 기기는 즉시 차단돼요. 다른 기기는 연결된 뒤 차단돼요.<br>Blocked here immediately. Other devices block actions after reconnecting. | SettingsScreen |
| `set.share` | 그룹 응답 공개<br>Sharing responses | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.shareIn` | {name}에 내 응답 공개<br>Share my responses in {name} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.support` | 운영자·문의<br>Operator & contact | 짧게 | 문의<br>Support | SettingsScreen |
| `set.tbd` | 출시 전 입력<br>Added before launch | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | SettingsScreen |
| `set.theme` | 테마<br>Theme | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.themeDark` | 항상 어둡게<br>Always dark | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.themeDarkSub` | 아침에도 어두운 하늘<br>A dark sky even in the morning | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | SettingsScreen |
| `set.themeSky` | 하늘 따라<br>Follow sky | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.themeSkySub` | 아침에는 밝게, 그 밖에는 어둡게<br>Light in the morning, dark otherwise | 삭제 | 상위 제목이나 해당 기능의 표시와 겹친다. | SettingsScreen |
| `set.timeFmt` | 시간 형식<br>Time format | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.title` | 계정·설정<br>Account & settings | 짧게 | 설정<br>Settings | SettingsScreen |
| `set.tz` | 기본 시간대<br>Default time zone | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.unsent` | 아직 서버에 보내지 못한 끄기<br>Turned off here, not sent yet | 짧게 | 철회 전송 대기<br>Revocations pending | SettingsScreen |
| `set.unsentNote` | 이 기기에서는 이미 꺼져 있어요. 서버와 다른 기기에는 아직 반영되지 않았어요.<br>Already off on this device. Not on the server or your other devices yet. | 짧게 | 이 기기는 꺼졌어요. 다른 기기는 연결 후 반영돼요.<br>Off here. Other devices update when connected. | SettingsScreen |
| `set.versionN` | 버전 {v}<br>Version {v} | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.volDismiss` | 해제<br>Dismiss | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.volKeys` | 울릴 때 볼륨 키<br>Volume keys while ringing | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.volNone` | 아무 동작 안 함<br>Nothing | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.volNote` | 기본은 아무 동작 안 함이에요. 주머니 속에서 눌려도 알람이 멈추지 않아요. 잠금 화면에서도 같아요.<br>Nothing by default, so a press in a pocket won’t stop an alarm. The same on the lock screen. | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | SettingsScreen |
| `set.volSnooze` | 스누즈<br>Snooze | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `set.week` | 주 시작 요일<br>First day of week | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `st.d.applied` | 기기에 예약을 마쳤어요<br>scheduled on the device | 유지 | OS 예약 결과를 설명하는 적용 상세다. | DevicesScreen |
| `st.d.delivered` | 기기가 받았어요<br>the device received it | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | DevicesScreen |
| `st.d.failed` | 예약하지 못했어요 · 다시 보내기<br>couldn’t schedule · resend | 짧게 | 예약 실패. 다시 보내세요.<br>Couldn’t schedule. Send again. | DevicesScreen |
| `st.d.queued` | 오프라인 · 연결되면 보내요<br>offline · sends on reconnect | 짧게 | 연결되면 전송<br>Sends when connected | DevicesScreen |
| `st.d.saved` | 서버가 받았어요<br>the server has it | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | DevicesScreen |
| `st.delivered` | 전달됨<br>Delivered | 유지 | 기기 수신과 적용을 구분한다. | ApplyStatusIcon |
| `st.failed` | 실패<br>Failed | 유지 | 기기 적용 실패를 확인할 상태다. | ApplyStatusIcon |
| `st.legend` | 적용 상태 읽는 법<br>Reading apply status | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | DevicesScreen |
| `st.notRingLong` | 적용됨은 그 기기에 예약을 마쳤다는 뜻이지 울렸다는 뜻이 아니에요. 실제로 들리는지는 시험 울림으로 확인해요.<br>Applied means the device scheduled it—not that it rang. Use a test to confirm you can hear it. | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | DevicesScreen |
| `st.queued` | 저장 대기<br>Queued | 유지 | 전송 대기 상태를 전달한다. | ApplyStatusIcon |
| `st.saved` | 서버 저장<br>Saved | 유지 | 서버 저장을 기기 적용과 구분한다. | ApplyStatusIcon |
| `st.unknown` | 확인 전<br>Not confirmed yet | 유지 | 아직 확인하지 못한 상태를 보존한다. | ApplyStatusIcon |
| `week.auto` | 지역 기본값 ({day})<br>Regional default ({day}) | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | SettingsScreen |
| `week.help` | 반복 요일·캘린더의 첫 칸이 바뀌어요. 알람이 울리는 요일은 그대로예요.<br>Changes the first column of repeat days and calendars. Ring days don’t change. | 도움말로 이동 | 해당 설정/데이터 도움말에서 조회한다. | SettingsScreen |

### 4.7 권한·온보딩 (39키)

| 키 | 현재 ko / en | 판정 | 제안 ko / en 또는 근거 | 사용처 |
| --- | --- | --- | --- | --- |
| `app.ready.noScreen` | 이 기기에서는 그 설정 화면을 열 수 없어요. 설정 앱에서 직접 확인해 주세요.<br>Couldn’t open that setting on this device. Check it in the Settings app. | 짧게 | 설정 앱에서 직접 확인하세요.<br>Check in your device settings. | LarmuApp |
| `app.test.failed` | 시험 울림을 예약하지 못했어요. 준비 상태를 확인해 주세요.<br>Couldn’t schedule the test. Check readiness. | 짧게 | 시험 예약 실패. 울림 준비를 확인하세요.<br>Couldn’t schedule the test. Check alarm readiness. | LarmuApp |
| `app.test.locked` | 기기 잠금을 한 번 푼 뒤 다시 시도해 주세요.<br>Unlock the device once, then try again. | 짧게 | 잠금을 풀고 다시 시도하세요.<br>Unlock your device and try again. | LarmuApp |
| `app.test.scheduled` | 1분 시험 울림 · {time}에 울려요<br>1-minute test · rings at {time} | 짧게 | {time} 시험 울림 예약<br>Test alarm scheduled for {time} | LarmuApp |
| `appName` | Larmu<br>Larmu | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | WelcomeScreen |
| `common.close` | 닫기<br>Close | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | ReadinessSheet |
| `heard.body` | 들렸다고 답한 경우에만 ‘시험 성공’으로 기록해요.<br>We only record a successful test if you say you heard it. | 짧게 | 들렸다고 답하면 시험 성공으로 기록해요.<br>A yes records a successful test. | ReadinessSheet |
| `heard.no` | 아니요, 안 들렸어요<br>No, I didn’t | 짧게 | 안 들렸어요<br>No | ReadinessSheet |
| `heard.noToast` | 음량·방해 금지·배터리 설정을 확인해 보세요<br>Check volume, Do Not Disturb and battery settings | 짧게 | 알람 음량과 방해 금지를 확인하세요.<br>Check alarm volume and Do Not Disturb. | LarmuApp |
| `heard.okToast` | 좋아요 · 실제로 들린 것을 기록했어요<br>Great · recorded that you heard it | 삭제 | 온보딩 조작에 필요 없는 소개 문구다. | LarmuApp |
| `heard.title` | 실제로 소리가 들렸나요?<br>Did you actually hear it? | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | ReadinessSheet |
| `heard.yes` | 네, 들렸어요<br>Yes, I heard it | 짧게 | 들렸어요<br>Yes | ReadinessSheet |
| `ready.a11yIssues` | 울림 준비 상태 · 확인 필요 {n}개<br>Ring readiness · {n} to check | 짧게 | 울림 준비 확인 {n}개<br>Alarm readiness: {n} items to check | LarmuApp |
| `ready.a11yOk` | 울림 준비 상태 · 모두 정상<br>Ring readiness · all good | 짧게 | 울림 준비 완료<br>Alarm readiness complete | LarmuApp |
| `ready.body` | 거부해도 알람은 편집할 수 있어요. 다만 아래 항목이 막히면 늦게 울리거나 소리가 안 날 수 있어요.<br>You can still edit alarms if you decline. But if these are blocked, alarms may be late or silent. | 짧게 | 제때 울리도록 권한과 음량을 확인하세요.<br>Check permissions and volume so alarms ring on time. | ReadinessSheet |
| `ready.firstTitle` | 저장했어요. 울림 준비를 확인할까요?<br>Saved. Check that it will ring? | 짧게 | 울림 준비 확인<br>Check alarm readiness | ReadinessSheet |
| `ready.fix` | 해결<br>Fix | 짧게 | 설정 열기<br>Open settings | ReadinessSheet |
| `ready.fixA11y` | {name} 해결<br>Fix {name} | 짧게 | {name} 설정 열기<br>Open {name} settings | ReadinessSheet |
| `ready.stripOk` | 울림 준비 완료<br>Ready to ring | 삭제 | 정상은 반복 배너 없이 준비 화면에서 확인할 수 있다. | SettingsScreen |
| `ready.testNote` | 예약에 성공해도 실제로 들렸는지는 시험 울림으로만 확인할 수 있어요.<br>A successful schedule doesn’t prove it rang—only a test can confirm you heard it. | 도움말로 이동 | 울림 준비의 항목별 도움말에서 연다. | ReadinessSheet |
| `ready.title` | 울림 준비 상태<br>Ring readiness | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ReadinessSheet |
| `ready.why.battery` | 일부 제조사는 앱을 멈춰 알람을 늦출 수 있어요<br>Some makers pause apps, which can delay alarms | 도움말로 이동 | 울림 준비의 항목별 도움말에서 연다. | ReadinessSheet |
| `ready.why.dnd` | 알람은 방해 금지 중에도 울리도록 설정돼 있어요<br>Alarms are set to ring during Do Not Disturb | 도움말로 이동 | 울림 준비의 항목별 도움말에서 연다. | ReadinessSheet |
| `ready.why.exact` | 정해진 시각에 바로 울리기 위해 필요해요<br>Needed to ring at the exact time | 짧게 | 제시간에 울리려면 허용하세요.<br>Allow exact alarms to ring on time. | ReadinessSheet |
| `ready.why.fullscreen` | 잠금화면 위에 울림 화면을 띄워요<br>Shows the alarm over the lock screen | 짧게 | 잠금 화면에 알람을 표시하려면 허용하세요.<br>Allow full-screen alarms on the lock screen. | ReadinessSheet |
| `ready.why.notif` | 울림 화면과 스누즈 알림을 보여줘요<br>Shows the alarm screen and snooze notice | 짧게 | 울림과 스누즈 알림을 받으려면 허용하세요.<br>Allow ringing and snooze notifications. | ReadinessSheet |
| `ready.why.volume` | 알람 음량이 0이면 소리가 나지 않아요<br>No sound if alarm volume is 0 | 짧게 | 알람 음량을 올리세요.<br>Turn up alarm volume. | ReadinessSheet |
| `rstate.ask` | 허용 필요<br>Needs permission | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ReadinessSheet |
| `rstate.check` | 확인 필요<br>Check | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ReadinessSheet |
| `rstate.limited` | 제한됨<br>Limited | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ReadinessSheet |
| `rstate.off` | 꺼짐<br>Off | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ReadinessSheet |
| `rstate.ok` | 정상<br>OK | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | ReadinessSheet |
| `wl.account` | 계정·그룹으로 시작<br>Start with account & groups | 짧게 | 계정으로 시작<br>Continue with an account | WelcomeScreen |
| `wl.dialSub` | 함께, 같은 아침<br>Together, same morning | 삭제 | 온보딩 조작에 필요 없는 소개 문구다. | WelcomeScreen |
| `wl.fine` | 계정은 그룹을 쓸 때만 필요해요.<br>An account is only needed for groups. | 삭제 | 온보딩 조작에 필요 없는 소개 문구다. | WelcomeScreen |
| `wl.lead` | 알람은 언제나 내 기기에서 울려요. 그룹과 맞춰 울려도, 누가 멈출 수 있는지는 내가 정해요.<br>Alarms always ring on your own device. Even with a group, you decide who can stop them. | 삭제 | 온보딩 조작에 필요 없는 소개 문구다. | WelcomeScreen |
| `wl.start` | 바로 알람 만들기<br>Create an alarm now | 짧게 | 알람 만들기<br>Create alarm | WelcomeScreen |
| `wl.title1` | 같이 깨우고,<br>Wake together, | 삭제 | 온보딩 조작에 필요 없는 소개 문구다. | WelcomeScreen |
| `wl.title2` | 각자 끄는 알람<br>stop on your own | 삭제 | 온보딩 조작에 필요 없는 소개 문구다. | WelcomeScreen |

### 4.8 공용 스낵바·대화상자 (17키)

| 키 | 현재 ko / en | 판정 | 제안 ko / en 또는 근거 | 사용처 |
| --- | --- | --- | --- | --- |
| `a11y.closeSheet` | 시트 닫기 · 아래로 끌어도 닫혀요<br>Close sheet · or drag down | 짧게 | 시트 닫기<br>Close sheet | BottomSheet |
| `app.entry.underOpen` | 열려 있던 화면은 그대로 두었어요. 닫으면 링크가 연 화면이 보여요.<br>The open screen stays. Close it to see where the link leads. | 삭제 | 별도의 다음 행동을 유도하지 않는 부연이다. | LarmuApp |
| `app.entry.unknown` | 이 링크는 열 수 없어서 오늘 화면을 열었어요.<br>That link can’t be opened here, so Today is open. | 짧게 | 링크를 열 수 없어요.<br>Can’t open this link. | LarmuApp |
| `app.entry.unknownKept` | 이 링크는 열 수 없어요. 열려 있던 화면은 그대로 두었어요.<br>That link can’t be opened here. The open screen stays. | 짧게 | 링크를 열 수 없어요.<br>Can’t open this link. | LarmuApp |
| `app.toast.unjoinedOnly` | 참여를 껐어요 · 끄기만 적용했어요(범위·스누즈 간격 변경은 적용하지 않았어요)<br>Left this alarm · only that was applied (scope and snooze changes were not) | 짧게 | 참여를 껐어요. 범위와 간격은 저장되지 않았어요.<br>Participation off. Scope and interval changes weren’t saved. | LarmuApp |
| `app.toast.unjoinedRevokedOnly` | 참여를 껐어요 · 원격 해제·스누즈 받기 허용도 철회했어요 · 끄기만 적용했어요(범위·간격 변경은 적용하지 않았어요)<br>Left this alarm · remote dismiss/snooze permission revoked · only that was applied (scope and snooze changes were not) | 짧게 | 참여와 원격 수신을 껐어요. 범위와 간격은 저장되지 않았어요.<br>Participation and remote actions off. Scope and interval changes weren’t saved. | LarmuApp |
| `app.when` | {day} {time}<br>{day} {time} | 유지 | 현재 처리 상태, 범위 또는 다음 행동을 명시한다. | LarmuApp |
| `common.view` | 보기<br>View | 유지 | 공용 조작, 선택값 또는 단위 레이블이다. | LarmuApp |
| `da.body` | 앞으로 울릴 회차가 모두 사라져요. 기록은 남아요.<br>All upcoming rings are removed. History stays. | 짧게 | 앞으로 울릴 알람을 취소해요. 기록은 남아요.<br>Cancels future alarms. History is kept. | EditorScreen |
| `da.confirm` | 삭제<br>Delete | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen |
| `da.title` | ‘{name}’을 삭제할까요?<br>Delete “{name}”? | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | EditorScreen |
| `da.toast` | 삭제했어요<br>Deleted | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | LarmuApp |
| `dc.body` | 저장하지 않은 변경은 사라져요.<br>Unsaved changes will be lost. | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | EditorScreen, GroupEditorScreen |
| `dc.discard` | 버리기<br>Discard | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen, GroupEditorScreen |
| `dc.keep` | 계속 편집<br>Keep editing | 유지 | 화면 제목, 필드·조작 이름 또는 핵심 상태다. | EditorScreen, GroupEditorScreen |
| `dc.title` | 변경 사항을 버릴까요?<br>Discard changes? | 유지 | 해당 확인 단계에서 사용자가 결과를 판단하는 데 필요하다. | EditorScreen, GroupEditorScreen |
| `toast.timeout` | 10분 동안 응답이 없어 자동으로 멈췄어요<br>Stopped after 10 minutes without a response | 짧게 | 10분 후 자동 종료됐어요.<br>Stopped automatically after 10 min. | LarmuApp |

## 5. Android 엔진·알림 문자열

`AlarmActivity`는 공통 울림 UI를 사용하고, `RingingNotifications`가 시스템 알림을 별도로 구성한다. 아래는 Android XML의 현재 런타임 참조와 앱 이름이다.

| 리소스 | 판정 | 제안 ko / en 또는 근거 |
| --- | --- | --- |
| `app_name` | 유지 | 시스템에 노출하는 앱 이름이다. |
| `alarm_generic` | 유지 | 사용자 지정 이름을 제공할 수 없을 때 쓰는 일반 이름이다. |
| `channel_ringing` | 유지 | 시스템 설정에서 울림 채널을 식별한다. |
| `channel_limited` | 짧게 | 제한 알림<br>Limited alarms. 상세 알림에서 정확한 알람 권한을 알린다. |
| `ringing_at` | 짧게 | %1$s<br>%1$s. 알림 제목과 채널이 맥락을 준다. |
| `ringing_count` | 유지 | 시스템 알림에서 동시 울림 회차 수를 알린다. |
| `limited_text` | 짧게 | %1$s 알람: 정확한 알람을 허용하세요.<br>%1$s alarm: allow exact alarms. 제한 알림은 기존 알람 열기 동작을 유지한다. |
| `dismiss` | 유지 | 알림에서 바로 해제하는 조작이다. |
| `snooze_minutes` | 유지 | 알림의 스누즈 조작과 간격이다. |
| `test_alarm_title` | 유지 | 알림과 기록에서 시험 알람을 식별한다. |

XML에 남은 시험·진단 리소스 중 런타임 직접 참조가 없는 `test_alarm_sound`, `test_alarm_vibrate`, `readiness`, `diag_ready_*`, `state_*`, `fix`는 삭제 후보로 둔다. 제거 전 XML 참조, 계측·디버그 사용처를 확인한다.

## 6. 화면 배치 확인 예

| 화면 | 표시 순서 |
| --- | --- |
| 울림 | 큰 07:00 → 출근 준비 → 스누즈 5분 / 해제 → 이 기기만 해제. 그룹 대상일 때만 조작 아래에 동의한 멤버와 전송 조건. |
| 오늘 | 큰 07:00 → 출근 준비 → 평일. 기본 개인 배지는 생략하고, 이 기기 예약 실패가 있으면 경고 아이콘 옆에 한 줄. |
| 편집 | 07:00 → 반복 → 이름 → 시간대. 서머타임이 실제 다음 회차에 영향을 주면 다음 울림에서 달라지는 날짜와 시각 표시. |
| 웹 일정 표 | 시각 및 이름, 반복, 다음 울림, 적용 상태를 별도 열에 표시. 예를 들어 적용 열에는 `전송 대기` 하나. |

## 7. 구현 순서와 검증

한 화면 단위로 로컬 커밋한다. 앱 공통 코드와 Android 리소스가 같은 동작을 구성하는 경우 같은 커밋에서 확인한다.

1. **울림 화면** — `RingScreen`의 불필요한 표시와 `RingFeedback`을 먼저 줄인다. `AlarmActivity`와 앱 내부 진입점의 같은 화면을 확인하고, Android 알림 리소스를 정리한다. 단일/동시/시험/제한/오프라인/그룹 범위/잠금과 200% 글자 크기를 확인한다.
2. **오늘** — 헤더, 히어로, 알람 목록, 준비 배너를 정리한다. 꺼짐, 미참여, 예약 실패, 충돌, 원격 미확인, 서머타임 표기를 검증한다.
3. **편집** — 다이얼, 반복, 시간대, 그룹 참여/동의, 적용 결과·409 비교와 초안. 저장과 로컬 적용, 서버 수락과 실패를 구분하고, consent 철회·대기·CAS 상태와 DST 경계의 의미를 보존한다.
4. **그룹** — 함께, 그룹 상세·응답, 멤버/역할, 초대·나가기·양도. 비공개 상태와 보관의 영향을 확인한다.
5. **기록** — 날짜와 출처, 회차·전송 상태 읽기 순서. 미확인, 자동 종료, 사용자 응답과 그룹 명령 적용을 구분한다.
6. **설정·계정·기기** — 기기별 수신·예약, 로그아웃, 내 데이터·삭제. 계정/로컬/원격 및 접속 대기 상태를 보존한다.
7. **권한·온보딩**, 이어서 **공용 스낵바·대화상자** — 문제별 다음 행동, 다시 시도, 확인과 취소, 다국어 대체 텍스트를 검증한다. 각 화면에 귀속된 예외 조작 피드백은 해당 화면 커밋에서 함께 검증한다.
8. **웹 가운데점·배지** — `web-simple` 담당과 대상 키 및 순서를 맞춘 후 웹 코드에 적용한다. 앱과 같이 쓰는 키는 앱 쪽에서 조정한다. 브라우저의 여기/내 기기 범위, 탭 조건과 예약·적용 상태를 확인한다. 쓰임을 모두 없앤 뒤 배지 구현·CSS·카탈로그를 정리한다.

[UI 계약 README](../../ui-contract/README.md)에 따라 `strings.json`의 ko/en 쌍, 키 정렬·한 줄 형식, 자리표시자 이름 집합과 `.one`을 맞춘다. 문구를 여러 UI 요소로 쪼갤 때는 필요한 키를 따로 만들고 기존 키를 쓰는 곳을 먼저 확인한다. `<br>`은 설계에서 줄이 갈리는 위치다. 생성 문자열에 마크업을 넣는 대신 Compose 레이아웃과 웹 DOM에서 분리한다. 삭제 판정은 해당 화면의 표시 제거부터다. `design/final/js/i18n.js`에 있는 계약 키를 고치거나 지울 경우 오케스트레이터 결정과 시안 스냅샷 변경을 같은 커밋으로 처리한다. Android 엔진·알림은 `androidApp/src/main/res/values*`가 원본이다.

| 검증 | 변경 시 확인할 내용 |
| --- | --- |
| `node ui-contract/scripts/strings.mjs --check` | ko/en, 플레이스홀더, 복수형, 시안 동기화, Android 엔진 키 충돌. |
| `/home/devuser/bin/larmu-heavy ./gradlew :shared:ui:desktopTest` | `RingScreenUiTest`, `TodayUiTest`, `EditorUiTest`, `GroupAlarmUiTest`, `GroupScheduleUiTest`, `HistoryUiTest`, `ConflictUiTest`, `ComponentsUiTest`, `TabBarUiTest` 등. 연결된 두 문구를 찾는 단정은 레이블·보조 줄의 개별 노드로 바꾸고 상태·버튼·동작 검증을 같이 유지한다. SDK 없는 환경은 `-PenableAndroid=false -PenableDesktop=true`. |
| `/home/devuser/bin/larmu-heavy ./gradlew :androidApp:assembleDebug`, Android 관련 단위 테스트 | 네이티브 리소스, 잠금 이름 보호, 알림 조작 레이블. PRD §9의 실기기 울림과 OS 알림 동작은 별도 검증. |
| `pnpm -C web test:gen`, `pnpm -C web test`, `pnpm -C web build` | 그룹·기기·울림·충돌·브라우저 기본 이름, 라이브 리전, 적용 상태. 토큰도 바꾸면 `node ui-contract/scripts/check-tokens.mjs` 추가. |
| 새 시각 증거 | 위 캡처 사례의 ko/en, 12/24시간, 200%, 어두운/밝은 하늘을 구현 뒤 캡처해 비교한다. 긴 그룹명과 좁은 카드에서도 터치 영역과 글자 줄바꿈을 검증한다. |

이 조사에서는 기존 캡처와 소스를 검토했다. Gradle, 웹 테스트, 새 스냅샷 생성 및 실기기 동작 확인은 구현 이후 검증 항목이다.

## 8. 구현 결정 (앱, 2026-12-01 `copy-diet`)

문서와 다르게 정했거나 문서가 정하지 않은 것만 적는다. 배지 대체는 사용자 결정(2026-12-01)대로 **보조 줄 + 상태 열**이다.

공통

- 웹과 같이 쓰는 키는 문구를 바꾸지 않는다. 앱에서 문구가 달라야 하면 앱 전용 `app.*` 키를 새로 만든다.
- 앱이 더는 쓰지 않아도 시안 스냅샷(`design/final/js/i18n.js`)에 있는 키는 계약에 남긴다(스냅샷 키 ⊂ 계약 검사). 문구를 바꾼 키는 스냅샷도 같은 커밋에서 같이 바꾼다.

울림(1절, 4.1, 5절)

- 그룹 범위 보조 줄은 앱 전용 `app.ring.scopeGroup`(동의한 멤버), 스누즈 한도 표시는 `app.ring.snoozeLimit`(스누즈 한도 도달)을 쓴다. `scope.group`·`ring.snoozeSpentShort`·`ring.snoozeSpent`(접근성 레이블)는 웹과 공용이라 그대로다.
- `ring.whenOnline`은 1절 문구 `연결되면 전송` / `Sends when connected`를 쓴다. 범위와 같은 보조 영역의 다음 줄에 둔다.
- `ring.groupOffline`은 줄이지 않고 화면에서 뺐다. 1절대로 2분 제한은 그룹 전송을 시도한 뒤의 피드백(`toast.groupOfflineStop`·`toast.snoozeGroupOffline`)에서만 알린다.
- 다른 회차 목록은 조작 아래로 옮기고 머리글 `ring.alsoRinging`은 웹 공용이라 그대로 둔다. `이 기기에서 {n}개 해제`는 그 목록 바로 아래다.
- 시험 울림의 해제 버튼에는 범위 보조 줄을 두지 않는다(시험은 이 기기 전용). 잠금 중에는 지금처럼 범위를 숨긴다.
- 자동 종료는 시각 표시 노드의 상태 설명(`{n}분 후 자동 종료`)으로만 읽힌다. 분 단위라 매초 바뀌지 않고 라이브 리전이 아니다.
- `app.ring.limited` 영문은 화면 제목과 같은 `Ring readiness`를 쓴다.
- 반복 요일을 더 표시하지 않으므로 `RingItem.days`와 엔진 `RingDetails.days`를 없앴다.
- 개인 알람을 그냥 해제하면 토스트를 띄우지 않는다(`toast.dismissed` 미사용). 그룹 전송, 이 기기만, 여러 개 해제, 스누즈만 알린다.
- 엔진 XML의 디버그 진단 문자열(`test_alarm_sound` 등)은 `src/debug`가 쓰므로 남긴다.

오늘(4.2)

- 배지 대신 공통 `MetaRow`·`MetaText`(보조 줄)와 `StateText`(예외 상태: 기존 적용 상태 아이콘 또는 경고 아이콘 + 짧은 평문)를 `components/MetaLine.kt`에 두었다.
- 카드 보조 줄은 반복 요일, 그룹 이름(사람 아이콘), 스위치로 알 수 없는 것만이다. 그룹이 끈 알람은 `꺼짐`, 참여하지 않은 그룹 알람은 `참여 안 함`을 평문으로 남기고, 개인 알람의 꺼짐은 지웠다. 히어로 보조 줄은 반복 요일과 그룹 이름이다.
- 예외 상태는 카드마다 하나만: 적용 실패 → 일정 충돌 → 재동의 미반영 → 원격 미확인 → 전송 대기 순이다.
- 서머타임 전환(14일 이내, 다른 시간대 알람)은 오늘에서 지우지 않고 시계 아이콘 평문으로 남겼다. 울리는 시각이 바뀌는 예외라 편집을 열기 전에도 보여야 한다고 봤다.
- 다른 시간대는 앱 전용 `app.today.tzZone`(`{zone} 기준`)과 `app.today.tzHere`(`{here} {time}`) 두 조각으로 나눴다. `badge.otherTz`는 시안 키라 계약에 남는다.
- `badge.syncWait`(저장 대기)는 웹 공용이라 문구를 바꾸지 않았다.
- `hero.nextOn` 영문은 `Next alarm: {day}`(요일 이름 대문자 때문에 콜론), `toast.onIn`은 `{when} 울려요` / `Rings {when}`(`{when}`이 남은 시간이라 `예약됨`과 맞지 않음), `toast.joined`는 `참여했어요` / `Joined`(참여는 이 기기만이 아니라 내 기기 전체라서)로 정했다.
- `ready.stripIssue`에 영문 단수형 `.one`을 더했다.
- 오늘 머리글의 하늘 이름은 `LarmuApp.kt`의 한 줄과 `phaseName` 함수를 지워 뺐다(모션 작업 파일, 최소 변경).

편집·결과·충돌·동의(4.3)

- 앱에는 도움말 화면이 없어서 "도움말로 이동" 판정 문구는 섹션 제목 옆 정보 버튼(`components/HelpButton.kt`, 48dp, `{제목} 도움말`로 읽힘)을 누르면 열리는 대화상자로 옮겼다. 편집: 알람 범위(개인 범위, 그룹 참여), 울림 방식(스누즈 규칙), 울릴 기기(`st.notRingLong`), 조작 범위(`scope.desc`·`scope.selfMeans`·`scope.groupMeans`·`cs.finalNote`), 원격 받기(`consent.desc`·`consent.dismissSub`·`consent.snoozeSub`), 시간대 시트(`tz.alarmHelp`·`tz.rule`), 충돌(`app.cf.rule`).
- 다이얼 아래 하늘 설명(`phase.desc.*`)과 `edit.personalScope`·`edit.locked`·`edit.onlyMe`·`res.foot`·`draft.resFoot`·`cs.mineOnly`·`cs.warnB`·`draft.editingB`·`draft.offlineB`를 화면에서 뺐다.
- 동의 시트의 필수 확인 항목(`cs.risk.*`)은 개수를 줄이지 않았다. 문서는 `cs.risk.dismiss.1` 삭제와 `cs.risk.snooze.3` 이동을 제안했지만 필수 확인은 수신 동의 계약(FR-025)이라 바꾸지 않고, 가운데점만 없앴다.
- 충돌 화면의 `409` 배지와 rev 표기를 지웠다. 웹 공용 `cf.*` 키는 그대로 두고 앱 전용 `app.cf.*`(who, mineBase, apply, keepLatest, keepTheirs, onlyMine, onlyTheirs, rule, kept)를 만들었다. 누가 바꿨는지는 `{name} ({ago})` 한 줄과 `편집 중 일정이 바뀌었어요.` 두 줄이다(이름 뒤 `님이`가 `다른 기기나 웹`에 어색해서). `app.cf.savedRev`는 지웠다.
- `draft.editing`·`draft.resKeep`·`draft.resKeepRejected`·`cf.mineDraft`·`res.nextRing`에서 `{rev}`·`{when}`을 뺐다(호출부 함께 수정). 반복 종료일은 값 다음 줄(`\n~날짜`)이다.
- 결과 화면 이름 칩은 `이름 · {name}` 대신 연필 아이콘과 이름만이다(`res.nameIs` 미사용). 초안 결과의 상태는 면 없는 `StateText`다.
- 다른 시간대 변환 문장(`edit.tzConv`)은 `app.edit.tzSet`·`app.edit.tzShown` 두 조각, 서머타임 안내와 바뀐 시각은 두 줄이다. 시간대 행은 도시와 UTC 오프셋 두 조각(IANA ID는 시트에)이다.
- 기기 적용 상태 행의 `받지 않음·참여 안 함`(`st.d.off`, 웹 공용)은 앱 전용 `app.st.notReceiving`(수신 꺼짐)으로 바꿨다. `ApplyStatusLine`은 상태와 상세를 두 텍스트로 나눴다.
- `app.days.join`은 쉼표(`월, 수, 금`)다.

그룹(4.4)

- 웹 공용이면서 가운데점이나 긴 문장이 있는 키는 앱 전용으로 나눴다: `app.grp.onlyMe`, `app.grp.dismissScope`·`app.grp.snoozeScope`, `app.il.r2`·`app.il.revoked`, `app.inv.by`·`app.inv.shared1/3/4`, `app.mem.callout`, `app.own.newLeft`·`app.own.transferred`, `app.role.desc.admin/owner`, `app.share.body1/body2/off/toggleSub`, `app.tg.members`(+`.one`). 공개 토글 이름은 기존 `tg.sharing`(내 응답 공개)을 쓴다.
- 원격 조작 규칙 카드(`rules.*`)는 `그룹 알람` 제목의 도움말, 새 소유자 안내 본문은 카드 제목의 도움말, 멤버 화면 상단 안내(`mem.callout`·`mem.ownerNote`)는 상단 바의 도움말, 새 그룹 시작 규칙(`gn.rule2~4`)은 상단 바의 도움말, 자동 승계 규칙(`own.autoRule`)은 나가기·넘기기 시트 제목의 도움말, `grp.notProof`는 지금 회차 응답 제목의 도움말이다.
- 함께 카드: 참여는 평문 `내 참여 n/m`, 공개는 켰을 때만(눈 아이콘), 보관은 아이콘과 평문. 비공개(기본값)는 카드에 쓰지 않는다. 다음 울림의 날짜와 알람 이름은 두 줄이다.
- 멤버 행의 읽기 전용 역할은 배경 없는 평문, 자동 승계 대상 표시는 괄호(`관리자 (자동 승계 대상)`)다.
- 로그인 전 함께 탭의 소개(`tg.outTitle`·`tg.outBody`)를 지웠다. 머리글 `tg.kickerOut`(그룹 알람)은 `LarmuApp.kt`를 건드리지 않으려고 남겼다.

기록(4.5)

- 행은 종류(굵게), 알람 이름, 상세 조각(스누즈 회차와 간격, 범위, 그룹 전송 상태)을 따로 둔다. `hist.kicker`·`hist.kickerLocal`은 한 줄 머리글이라 괄호(`최근 7일 (이 기기)`)로 바꿨다(`LarmuApp.kt` 변경 없음).
- `hist.appliedNote`는 필터 칩 오른쪽 도움말 버튼(`그룹 명령 적용 도움말`)으로 연다. `hist.k.applied`는 문서의 `그룹 조작 적용` 대신 원래 `그룹 명령 적용`을 유지해 필터 `그룹 명령`, 그룹 응답 `resp.applied`와 용어를 맞췄다(리뷰 반영).
- 보조 줄 조각(`MetaText`·`StateText`)은 스스로 의미 노드를 묶지 않는다. 행이나 카드가 묶을 때 TalkBack이 읽는 순서대로 함께 읽힌다.

설정·계정·기기(4.6)

- 설정: 로그인 전 카드는 `계정으로 시작` 버튼만, 시간 형식 예시는 하나(19:30), 기본 시간대는 `도시 (UTC±h)`(한 줄 행이라 괄호, IANA ID는 시트), 테마 보조 설명과 `울림 준비 완료` 보조 줄은 지웠다. 언어 노트(`set.langNote`)는 섹션 도움말이다. 볼륨 키 노트(`set.volNote`)는 지웠고 선택지 `set.volNone`은 `없음` / `None`이다(2026-12-02 사용자 결정). 원격 받기 행은 `해제, 스누즈`(쉼표)만, 미전송 철회 행은 대상과 상태를 두 줄로 둔다. `rev.refused`에서 HTTP 코드를 뺐다.
- 운영자 행은 운영자 이름이 정해질 때까지 숨겼고(`set.operator`는 실제 정보가 있을 때만), 문의·정책 행의 `출시 전 입력` 값은 지웠다. 브랜드와 버전은 두 조각이다.
- 기기: 적용 상태 범례(아이콘 포함), `st.notRingLong`, `dev.inactive90`은 상단 바 도움말로 옮겼다(`HelpButton`에 내용 슬롯 추가). 범례의 가운데점 있는 웹 공용 `st.d.*`는 앱 전용 `app.st.d.queued`·`app.st.d.failed`·`app.st.notReceiving`으로 바꿨다. 이 기기 표시는 `app.dev.this`(`이름 (이 기기)`), OS와 최근 접속은 두 줄, 무료 플랜 한도는 `app.plan.free`(콜론과 쉼표), 켜기 토스트는 `app.dev.onToast`다.
- 내 데이터: 내보내기 포함·제외·보존 기간은 섹션 도움말이다(`app.data.inc1`·`app.data.exc1` 앱 전용). 내보내기 상태는 `app.exp.preparing/ready/failed`다.
- 계정 삭제: 큰 제목(`del.heroTitle`)과 접수 줄의 `지금`, `del.splitB`를 지웠다. 실패 안내는 제목과 다음 행동 두 줄(`app.del.failedBody`), 진행 상태는 `app.del.s2`·`app.del.s3Sub`, 새 소유자 시트 제목은 `app.del.pickTitle`, 자동 승계 대상은 괄호다.
- 함께 영역의 `Note`도 굵은 첫 줄과 설명을 두 줄로 그린다.

권한·온보딩·스낵바(4.7, 4.8)

- 울림 준비 시트: 정상 항목은 이름과 ✓만, 확인이 필요한 항목만 상태 단어(경고색)와 이유 한 줄을 둔다. 이름과 상태는 두 텍스트다. `ready.testNote`는 시트 제목의 도움말이다. `해결` 버튼은 `설정 열기`다.
- 첫 시작: 큰 제목·설명·다이얼 부제·하단 안내를 지우고 로고와 앱 이름(제목으로 읽힘), 다이얼, 버튼 셋만 남겼다. `wl.start`는 오늘 빈 화면과 같은 `알람 만들기`다.
- 첫 시작은 2026-12-02 사용자 결정으로 다시 그렸다(design/welcome): 다이얼과 로고+이름 머리를 빼고 워드마크 `Larmu.`와 한 줄 대사 `app.wl.tagline`(같이 깨우고, 각자 끄는 알람)을 넣었다. `wl.title1/2`·`wl.lead`·`wl.dialSub`·`wl.fine`은 시안 키라 계약에 남는다.
- `LarmuApp.kt`가 쓰는 스낵바 문구는 값만 줄였다. `heard.okToast`(삭제 판정)와 `app.entry.underOpen`은 호출부를 지우는 대신 짧은 한 문장으로 남겼다.
- `a11y.closeSheet`는 `시트 닫기` / `Close sheet`다.

배지 정리(2절)

- `components/Badge.kt`를 지웠다. 컴포넌트 테스트와 디버그 카탈로그의 배지 예제는 `MetaRow`·`MetaText`·`StateText` 예제로 바꿨다.
- 앱이 참조하는 계약 키 중 값에 가운데점이 남은 키는 0개, 앱 코드(`shared/ui` commonMain·androidMain, `androidApp/src/main`)의 가운데점 조합도 0개다. 디버그 전용 진단·스파이크 화면(`androidApp/src/debug`의 EngineDiagnostics, AlarmSpike)은 사용자 화면이 아니라 손대지 않았다.
- 선택 조작(`LarmuSegmented`, 기록 필터 칩, 요일·반복 프리셋·그룹 칩)의 알약 모양은 이번에 바꾸지 않았다. 상태 배지가 아니라 선택 조작이고, 2절의 `굵기 + 밑줄` 대안은 제외된 TabBar 활성 탭과 같은 시각 언어라 함께 다루는 편이 맞다고 봤다(남은 이슈).

결과와 캡처

- 계약(`strings.json`): 기존 키 225개 문구 변경(그중 170개는 시안 스냅샷도 같이 변경), 앱 전용 키 55개 추가, 5개 삭제(`app.cf.savedRev`, `app.hero.nearest`, `edit.soundOnlyMutedB`, `inv.pasteBody`, `toast.snoozed.one`). 앱이 더는 쓰지 않는 키 132개 중 126개는 시안 스냅샷에 있어 계약에 남겼고 1개(`tg.membersRole.one`)는 웹이 쓴다. 앱이 참조하는 키는 808개에서 731개다.
- 전후 캡처: `shared/ui/src/desktopTest/.../CopyDietShots.kt`는 `LARMU_SHOTS=<디렉터리>`가 있을 때만 PNG를 남기는 테스트다(없으면 건너뜀). master에 같은 파일을 두고 돌리면 전, 이 브랜치에서 돌리면 후다.

리뷰 반영 (2026-12-01)

- `del.archive`는 웹과 시안 값으로 되돌리고 앱은 `app.del.archive`를 쓴다.
- `set.revokeNote`는 짧게 줄이되 오프라인 철회의 한계(`그 전에 도착한 명령은 막을 수 없어요`)를 남긴다(PRD §3.1, §9.1).
- 오늘 카드는 한 TalkBack 노드라 보조 줄(그룹, 스누즈 재울림 시각, 예외 상태, 다른 시간대)을 카드 이름에도 넣는다.
- 내 데이터의 내보내기 버튼 위 여백은 내보내기 상태 줄이 있을 때만, 기기 화면의 적용 상태 도움말은 로그인했을 때만 보인다.
- `app.ring.limited`는 두 줄(`알림으로만 울려요.` / 행동)로 나눠 360dp에서 한 글자 줄바꿈이 없게 했다. 다른 형태와 같던 `ready.a11yIssues.one`, `res.myDevices.one`은 지웠다.
