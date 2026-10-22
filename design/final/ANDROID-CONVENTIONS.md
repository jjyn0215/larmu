# Android 관례 대응표 — iOS 느낌 요소 → Android 동작

시안 A “새벽 그라데이션”은 TIDE·Bevel(iOS 앱) 참고에서 출발해 **모양**에 iOS 냄새가 있다. 최종 시안은 모양(하늘·링·가는 숫자·유리 알약)은 지키고
**동작**을 Android(M3·Android 13~15) 관례로 바꿨다. 아래 “최종 시안” 열은 `design/final/` 프로토타입에서 실제로 동작하는 것, “Compose 구현”은 M4 기준이다.

| # | iOS 느낌 요소(시안 A) | Android 관례 | 최종 시안 | Compose 구현 메모 |
|---|---|---|---|---|
| 1 | 왼쪽 가장자리를 끌면 페이지가 손가락을 따라 오른쪽으로 밀려나는 뒤로(iOS interactive pop) | **시스템 뒤로 / 예측형 뒤로**(Android 13+ 제스처, 양쪽 가장자리). 화면은 밀려나지 않고 **줄어들며(90%) 모서리가 둥글어지고 이전 화면이 뒤에서 보임**, 가장자리에 화살표 표식 | 양쪽 가장자리 20px에서 끌기 → 현재 화면 축소·이전 화면 미리보기·화살표, 42% 이상 또는 빠른 튕김이면 확정, 아니면 스프링 복귀. 시트·대화상자는 시트가 살짝 작아지며 내려감. 루트(오늘)는 홈으로 줄어드는 애니메이션 + 안내. 울림 화면은 가로챔(뒤로 무시). 변경 중 편집은 “버릴까요?” | `PredictiveBackHandler { progress -> }`(activity 1.8+) 또는 Navigation Compose 2.8의 기본 predictive back, `android:enableOnBackInvokedCallback="true"`. 울림 Activity는 `OnBackPressedCallback(enabled = true)`로 소비. 편집은 `BackHandler(enabled = dirty)` → 대화상자 |
| 2 | 꺾쇠 `<` 뒤로 아이콘, 가운데 정렬 제목 | **← 화살표**(arrow_back), 작은 상단 앱 바 **제목 시작 정렬** | 모든 하위 화면 ← + 시작 정렬 제목, 끝 쪽 동작 아이콘 | `TopAppBar(navigationIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack) })` — RTL에서 자동 반전 |
| 3 | 눌리면 줄어드는(scale .96) 버튼 반응 | **리플 + 상태 층**(누른 점에서 번짐, 크기 변화 없음) | 모든 버튼·카드·칩·탭·행에 리플(누른 점 → 가장 먼 모서리), 누르는 동안 상태 층. 모션 줄이기면 번짐 없이 색만 | `Modifier.clickable(indication = ripple())`(M3 `ripple()`), 유리 위에서는 `RippleConfiguration(color = ink)` |
| 4 | 상태 막대 아래에서 시작하는 내용, 안전 영역 여백 | **edge-to-edge**(Android 15 강제): 하늘이 상태 막대·내비게이션 바 밑까지, 조작 요소만 인셋 | 하늘은 휴대폰 전체, 상태 막대는 하늘색 그라디언트 스크림만, 내비게이션 바 영역까지 하늘. 탭 바·시트·스낵바·울림 버튼은 `--nav-h` 위로 | `enableEdgeToEdge()`, `Modifier.windowInsetsPadding(WindowInsets.systemBars)`는 조작 요소에만, 배경 `Box`는 인셋 무시 |
| 5 | 홈 인디케이터 위에 붙은 탭 바 | **제스처 내비게이션 영역(24dp)·3버튼 바(48dp)와 겹치지 않게** | 떠 있는 유리 알약 탭 바 유지, 바닥 = 내비게이션 높이 + 10px. 뷰어에서 제스처/3버튼 전환(◁ ○ □ 동작) | `Modifier.navigationBarsPadding().padding(bottom = 10.dp)`, 시스템 제스처 영역과 겹치는 드래그 금지(`systemGestureExclusion`은 다이얼에만 필요 시) |
| 6 | 화면에서 띄운(좌우·아래 8px) 둥근 시트(iOS 26 floating sheet) | **M3 하단 시트**: 화면 아래에 붙고 위 모서리만 둥금, **끌기 손잡이**(드래그·탭으로 닫기·접근성 동작) | 위 모서리 32px, 아래는 붙음, 내비게이션 인셋만큼 안쪽 여백. 손잡이 = 48px 터치 버튼(“시트 닫기”), 아래로 96px 또는 빠르게 끌면 닫힘, 아니면 스프링 복귀 | `ModalBottomSheet(dragHandle = { BottomSheetDefaults.DragHandle() })` 또는 `AnchoredDraggable` + 스프링. 손잡이 semantics `onClick(label = "닫기")` |
| 7 | 휠 피커(UIDatePicker) 감성의 시각 선택 | **M3 TimePicker: 다이얼 + 키보드 입력 전환** | 24시간 다이얼(손잡이 끌기·관성·5분 스냅·화살표 키) + ▲▼·숫자 칸, **키보드 아이콘으로 큰 시:분 입력 모드** 전환(12시간제면 오전/오후 세그먼트) | 다이얼은 커스텀 Canvas — M3 `TimePicker`도 `is24Hour = true`로 24시간제를 지원하지만, 시계판이 12칸 두 바퀴(안쪽·바깥쪽 링) 구조라 **하루를 한 바퀴로 보는 24시간 전체 링 형태(자정 위·정오 아래, 지금 → 다음 울림 호, 해·달 표식)를 유지하기 위해** 커스텀으로 그린다([Compose Time pickers](https://developer.android.com/develop/ui/compose/components/time-pickers)). 숫자 입력은 M3 `TimeInput`(`is24Hour`는 사용자 12/24 설정)으로 전환. 다이얼 semantics `progressBarRangeInfo` + `setProgress`, 칸은 `KeyboardType.Number` |
| 8 | 가운데 알약 토스트 | **스낵바**: 시작 정렬 문장 + 끝 쪽 동작(실행 취소), 탭 바 위 | 알람 켜기/끄기와 일반 저장(“예약했어요 · 내일 07:30”) 스낵바에 “실행 취소”, 동작 있는 것은 5.2초·없는 것 3.4초. 결과 화면은 첫 저장·울림 위험·그룹 미적용/실패만 | `SnackbarHost` + `showSnackbar(actionLabel = "실행 취소", duration = Short/Long)` |
| 9 | 확인을 모두 시트로(iOS action sheet) | 위험한 확인은 **M3 대화상자**(제목 시작 정렬, 끝 정렬 텍스트 버튼) | 알람 삭제·변경 버리기·그룹 나가기·보관·이 기기 데이터 삭제·5대 초과(422)는 대화상자. 선택·설명이 필요한 것(동의·준비 상태·시간대·역할)은 시트 | `AlertDialog(confirmButton = TextButton)`. 파괴적 버튼 색은 `error` |
| 10 | iOS 권한 알림(가운데 시스템 알림) | **Android 시스템 권한 대화상자**(POST_NOTIFICATIONS) — 앱이 꾸미지 않음 | 준비 상태 “알림 → 해결”이 시스템 대화상자 모사(유리 대신 시스템 색, 허용/허용 안함 세로) | `rememberLauncherForActivityResult(RequestPermission())`. 거부 2회 후에는 설정 이동 안내 |
| 11 | iOS 세그먼트 컨트롤(미끄러지는 thumb) | 의미는 **SegmentedButton(단일 선택)** | 알약 모양·thumb 이동은 유지, 의미는 `radiogroup`/`radio`(화살표 이동) | `SingleChoiceSegmentedButtonRow` 의미로 커스텀 모양(`Modifier.selectableGroup()` + `selectable(role = Role.RadioButton)`) |
| 12 | iOS 스위치 | **M3 Switch**(켜지면 손잡이가 커짐) | 52×32 트랙, 손잡이 18→24px, 터치 56×48 | `Switch(thumbContent = null)` + 색만 토큰 |
| 13 | 시트 위로 튀는 바운스 스크롤 | **오버스크롤 늘이기**(Android 12+ stretch), 바운스 없음 | 웹 시안이라 표현 불가 → `overscroll-behavior: contain`만 | Compose 기본(`LocalOverscrollConfiguration`) 그대로 |
| 14 | 공유 버튼 → iOS 공유 시트 | **Android 공유 시트**(ACTION_SEND, Sharesheet) | 초대 링크 “공유…” = 시스템 공유 시트(시연 스낵바), 복사는 따로 | `Intent.createChooser(ACTION_SEND)`, 복사는 `ClipboardManager` + Android 13+ 시스템 복사 확인이 뜨므로 자체 토스트 생략 |
| 15 | 블러 유리 전제 | **Android 10~11(API 29~30)에는 RenderEffect 블러 없음**, 저사양도 비용 큼 | 뷰어 “Android 10~11(블러 없음)” 토글 = 모든 유리를 반투명 단색 토큰(`--glass-solid` 등)으로 바꿈(대비는 같거나 좋아짐) | API 31+ `Modifier.graphicsLayer { renderEffect = BlurEffect(...) }`/Haze류, 그 미만·`isLowRamDevice()`는 단색 토큰. 하늘 위 유리라 블러가 없어도 형태가 유지됨 |
| 16 | 다크 모드 무시(시각에 따라서만) | **시스템 어두운 테마 존중** | 설정 “테마: 하늘 따라 / 항상 어둡게”. 항상 어둡게면 모든 시간대 밤 하늘(대비는 밤과 같음), 해제 직후 빛 번짐 최대 0.14 | `isSystemInDarkTheme()`가 true면 기본값을 ‘항상 어둡게’로 |
| 17 | 언어는 기기 설정만 | **앱별 언어**(Android 13+ per-app language) | 설정 > 언어(한국어/English), 시각·회차는 바뀌지 않음 | `AppCompatDelegate.setApplicationLocales()` + `locales_config.xml` |
| 18 | 글자 확대 시 선형 확대 | **Android 14 비선형 글꼴 확대(최대 200%)** — 큰 글자는 덜 커짐 | 큰 숫자는 `min(rem, px)` 상한, 150% 이상이면 다이얼 가운데에는 시각만 두고 설명은 링 밖으로(앱 바·행·버튼은 줄바꿈) | `LocalDensity.current.fontScale >= 1.5f` 분기, 숫자는 `TextUnit` 상한(`fontSize = min(64.sp, ...)` 대신 `nonScaledSp` 보정) |
| 19 | 울림이 앱 안 화면 | **잠금화면 위 전용 Activity + 전체 화면 알림(FSI)** | 울림 화면은 뒤로 무시, 잠금화면이면 일반 이름 ‘알람’만 | `showWhenLocked`/`turnScreenOn`, `excludeFromRecents`, `USE_FULL_SCREEN_INTENT`(Android 14+ `canUseFullScreenIntent()`) |
| 20 | Google 로그인 웹 시트 | **Credential Manager 계정 선택기** | 모사 시트(공식 버튼·선택기는 실제 앱에서) | `CredentialManager.getCredential(GetGoogleIdOption)` |
| 21 | 파일 저장 = 공유 | **Storage Access Framework**(CreateDocument)로 JSON 저장 | 시안은 브라우저 다운로드 | `rememberLauncherForActivityResult(CreateDocument("application/json"))` |

## 하지 않은 것(의도)

- 하단 고정 M3 `NavigationBar`로 바꾸지 않았다 — 떠 있는 유리 알약은 시안 A 정체성이라 유지하고, 제스처 영역과 겹치지 않게만 했다(기존 시안의 “확인 필요 2”와 같은 결정).
- 글꼴은 Pretendard를 유지했다(Roboto/시스템 글꼴 아님). 한국어 가독성과 가는 숫자(200)의 정체성 때문. 시스템 대화상자 모사만 시스템 글꼴.
- 햅틱(울림 버튼 `HapticFeedbackConstants.CONFIRM`, 다이얼 5분 눈금 `CLOCK_TICK`)은 웹 시안에서 표현하지 않았다 — Compose에서 추가.
