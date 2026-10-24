/* 알람 앱 최종 시안 — 문자열 사전(ko/en)과 형식화(12/24시간·날짜·남은 시간·시간대).
   ★ 앱 이름은 Larmu로 확정(2026-10-22, 영문 표기만). 화면·문구의 앱 이름은 모두 아래 appName 한 곳에서 온다({app} 자리표시자).
     이름이 정해지면 appName만 바꾸면 된다(Compose: strings.xml의 app_name, React: messages의 appName).
   문자열 조합 금지 원칙: 문장은 통째로 키 하나, 바뀌는 값은 {자리표시자}. 사용자 입력은 번역하지 않는다. */
(function () {
  'use strict';
  const LA = window.LA;
  const STR = {
    appName: ['Larmu', 'Larmu'],

    'logout.pendingTitle': ['아직 보내지 못한 변경이 있어요', 'Some changes have not been sent'],
    'logout.pendingBody': ['미전송 철회 {revokes}개 · 일정 초안 {drafts}개. 로그아웃하면 초안은 삭제돼요. 철회는 이 기기에 보관하고 같은 계정으로 다시 로그인하면 먼저 보내요. 서버와 다른 기기에는 아직 반영되지 않았어요.', 'Unsent: {revokes} revocation(s) · {drafts} schedule draft(s). Signing out discards drafts. Revocations stay on this device and send first when you sign in to the same account. They have not reached the server or other devices.'],
    'logout.pendingRevokes': ['미전송 철회 {revokes}개. 철회는 이 기기에 보관하고 같은 계정으로 다시 로그인하면 먼저 보내요. 서버와 다른 기기에는 아직 반영되지 않았어요.', 'Unsent: {revokes} revocation(s). They stay on this device and send first when you sign in to the same account. They have not reached the server or other devices.'],
    'logout.pendingDrafts': ['미전송 일정 초안 {drafts}개. 로그아웃하면 초안은 삭제되고 멤버에게 공유되지 않아요.', 'Unsent: {drafts} schedule draft(s). Signing out deletes them and members never receive them.'],
    'logout.confirm': ['초안 버리고 로그아웃', 'Discard drafts and sign out'],
    'consent.casRejected': ['최신 동의와 달라 재동의가 반영되지 않았어요. 꺼짐을 확인하고 다시 동의하세요.', 'Consent changed, so your new permission was not applied. Check that it is off and consent again.'],
    'consent.provisional': ['오프라인에서 켠 허용은 확인 대기 중이에요. 연결 후 승인돼야 다른 기기에 반영돼요.', 'Offline permission is awaiting confirmation. It reaches other devices only after acceptance online.'],
    'draft.rejected': ['일정 관리 권한이 없어 전송이 거절됐어요. 초안은 보관했어요.', 'Sending was rejected because you no longer manage this schedule. Your draft was kept.'],
    'draft.rejectedShort': ['전송 거절', 'Rejected'], 'badge.draftRejected': ['전송 거절 · 초안 보관', 'Rejected · draft kept'],
    'draft.resRejected': ['그룹 일정 변경({time})을\n보내지 못했어요', 'Group change ({time})\nwas not sent'], 'draft.resNewRejected': ['새 그룹 알람({time})을\n보내지 못했어요', 'New group alarm ({time})\nwas not sent'],
    'draft.resKeepRejected': ['확정 일정 {time} (rev {rev})으로 계속 울려요', 'It keeps ringing at the confirmed {time} (rev {rev})'],
    'draft.resNewSubRejected': ['그룹에 만들지 않았어요 · 울리지 않아요', 'Not created in the group · it won’t ring'],
    'draft.droppedNew': ['초안을 버렸어요 · 그룹에 만들지 않았어요', 'Draft discarded · not created in the group'],
    'cf.same': ['둘 다 같은 값으로 바꿈', 'Both changed to the same value'],
    'web.offlineWrite': ['오프라인에서는 변경할 수 없어요. 연결 후 다시 시도하세요.', 'Changes require a connection. Reconnect and try again.'],
    'res.snack': ['예약했어요 · {when}', 'Scheduled · {when}'],
    'res.snackOff': ['저장했어요 · 예약 꺼짐', 'Saved · scheduling is off'],
    'res.undoStale': ['그 뒤에 변경돼 되돌릴 수 없어요. 일정을 다시 확인하세요.', 'The schedule changed again. Review it before editing.'],
    'res.undone': ['일정 저장을 되돌렸어요. 수신 동의는 유지돼요.', 'Schedule save undone. Receiving permissions are unchanged.'],
    'res.risk': ['제때 울리지 않을 수 있어요. 준비 상태를 확인하세요.', 'It may not ring on time. Check readiness.'],
    'res.lagging': ['{names}에는 아직 적용되지 않았어요. 연결되면 적용돼요.', 'Not applied on {names} yet. It applies once connected.'],
    'offline.write': ['연결된 뒤 다시 시도하세요 · 서버가 확정해야 하는 변경이에요', 'Try again once connected · the server has to confirm this change'],
    'offline.groupDelete': ['연결된 뒤 삭제할 수 있어요 · 그룹 알람 삭제는 모든 멤버에게 적용돼요', 'Delete once connected · deleting a group alarm applies to all members'],
    'offline.login': ['로그인하려면 연결이 필요해요', 'Signing in needs a connection'],
    'dev.offQueuedThis': ['이 기기는 바로 받지 않아요 · 연결되면 서버에 알려요', 'This device stops receiving now · the server is told once connected'],
    'dev.offQueuedOther': ['연결되면 {name} 받기를 꺼요 · 그 전까지 {name}에서는 울릴 수 있어요', 'Receiving on {name} turns off once connected · it may still ring there until then'],
    'dev.offPending': ['연결되면 서버에 알려요', 'tells the server once connected'],
    'share.offQueued': ['이 기기에서 바로 비공개로 바꿨어요 · 연결되면 그룹에 알려요', 'Now private on this device · the group is told once connected'],
    'badge.consentRejected': ['재동의 미반영', 'Consent not applied'], 'badge.lagging': ['기기 {n}대 미적용', '{n} device(s) not applied'],
    'consent.casRejectedOne': ['‘{name}’ 재동의가 반영되지 않았어요', 'Consent for “{name}” wasn’t applied'], 'consent.casRejectedN': ['재동의 {n}건이 반영되지 않았어요', '{n} consents weren’t applied'],
    'consent.retry': ['저장하면 다시 요청해요', 'Saving sends the request again'],
    'privacy.smallGroup': ['소규모 그룹에서는 이름을 숨겨도 누구인지 짐작될 수 있어요.', 'In a small group, others may still guess who it was even when your name is hidden.'],

    /* 공통 */
    'common.save': ['저장', 'Save'], 'common.cancel': ['취소', 'Cancel'], 'common.close': ['닫기', 'Close'], 'common.ok': ['확인', 'OK'], 'common.done': ['완료', 'Done'],
    'common.later': ['나중에 할게요', 'Later'], 'common.view': ['보기', 'View'], 'common.apply': ['적용', 'Apply'], 'common.meTag': ['(나)', '(me)'],
    'common.min': ['{n}분', '{n} min'], 'common.startAccount': ['계정으로 시작 (만 16세 이상)', 'Start with an account (16+)'],
    'a11y.back': ['뒤로', 'Back'], 'a11y.close': ['닫기', 'Close'], 'a11y.closeSheet': ['시트 닫기 · 아래로 끌어도 닫혀요', 'Close sheet · or drag down'],
    'alarm.default': ['알람', 'Alarm'], 'alarm.groupDefault': ['그룹 알람', 'Group alarm'],
    'act.dismiss': ['해제', 'dismiss'], 'act.snooze': ['스누즈', 'snooze'],
    'snack.undo': ['실행 취소', 'Undo'],
    'sys.back': ['뒤로', 'Back'], 'sys.home': ['홈', 'Home'], 'sys.recents': ['최근 앱', 'Recents'],
    'nav.homeDemo': ['시연: 홈으로 나가요 · 예약한 알람은 그대로 울려요', 'Demo: leaving to Home · scheduled alarms still ring'],
    'nav.recentDemo': ['시연: 최근 앱 화면 · 목록에서 밀어도 예약은 남아요', 'Demo: Recents · swiping away keeps your alarms'],
    'tabs.label': ['주요 탭', 'Main tabs'], 'tabs.today': ['오늘', 'Today'], 'tabs.together': ['함께', 'Together'], 'tabs.history': ['기록', 'History'],
    'fab.add': ['알람 추가', 'Add alarm'],
    'time.am': ['오전', 'AM'], 'time.pm': ['오후', 'PM'],
    'phase.dawn': ['새벽', 'Dawn'], 'phase.day': ['아침', 'Morning'], 'phase.dusk': ['황혼', 'Dusk'], 'phase.night': ['밤', 'Night'],
    'phase.desc.dawn': ['새벽 하늘 · 해 뜨기 전', 'Dawn sky · before sunrise'], 'phase.desc.day': ['아침 하늘 · 해가 뜬 뒤', 'Morning sky · after sunrise'],
    'phase.desc.dusk': ['황혼 하늘 · 해 질 무렵', 'Dusk sky · around sunset'], 'phase.desc.night': ['밤하늘 · 잠든 시간', 'Night sky · while you sleep'],
    'days.every': ['매일', 'Every day'], 'days.weekdays': ['평일', 'Weekdays'], 'days.weekend': ['주말', 'Weekends'], 'days.once': ['한 번', 'Once'],
    'sw.on': ['켜기', 'on'], 'sw.join': ['내 참여', 'my participation'],
    'scope.self': ['내 기기만', 'My devices only'], 'scope.group': ['그룹 전체(동의한 멤버)', 'Whole group (consenting members)'], 'scope.device': ['이 기기만', 'This device only'],
    'scope.selfShort': ['내 기기만', 'My devices'], 'scope.groupShort': ['그룹 전체', 'Whole group'],
    'scope.title': ['내가 누를 때 어디까지 멈출까요', 'When I press, what stops?'], 'scope.desc': ['해제와 스누즈를 따로 정해요. 울림 화면에서 몰래 바뀌지 않아요.', 'Set dismiss and snooze separately. They never change silently on the ringing screen.'],
    'scope.dismiss': ['해제 범위', 'Dismiss reaches'], 'scope.snooze': ['스누즈 범위', 'Snooze reaches'],
    'scope.needConsent': ['‘{what} 받기 허용’을 켜야 그룹 전체로 보낼 수 있어요.', 'Turn on “Allow {what} from others” to send to the whole group.'],
    'scope.groupMeans': ['그룹 전체 = 같은 동의를 켠 참여 멤버만. 모두에게 즉시 전달된다고 보장하지 않아요.', 'Whole group = only participating members who also consented. Delivery to everyone isn’t guaranteed.'],
    'scope.selfMeans': ['내 폰·태블릿 등 내 기기만 멈춰요.', 'Stops only my own phone, tablet and other devices.'],

    /* 헤더·오늘 */
    'head.meIn': ['계정·기기·설정 ({name})', 'Account, devices & settings ({name})'], 'head.meOut': ['계정·설정 (로그인 전)', 'Account & settings (signed out)'],
    'today.title': ['오늘', 'Today'], 'today.now': ['지금', 'Now'], 'today.filter': ['알람 종류 필터', 'Alarm type filter'], 'today.list': ['알람 목록', 'Alarms'],
    'today.noneOfKind': ['이 종류의 알람이 없어요.', 'No alarms of this type.'],
    'filter.all': ['전체', 'All'], 'filter.personal': ['개인', 'Personal'], 'filter.group': ['그룹', 'Group'],
    'empty.title': ['첫 알람을 만들어 보세요', 'Make your first alarm'], 'empty.body': ['계정 없이 이 기기에서 바로 울려요.', 'It rings on this device right away—no account needed.'], 'empty.cta': ['알람 만들기', 'Create alarm'],
    'hero.next': ['다음 울림', 'Next alarm'], 'hero.nextOn': ['다음 울림 · {day}', 'Next · {day}'], 'hero.snoozed': ['스누즈 후 다시', 'Again after snooze'],
    'hero.none': ['없음', 'None'], 'hero.noneSub': ['켜진 알람이 없어요', 'No alarms are on'],
    'hero.snzLine': ['스누즈 {n}/3회 사용 · {time}에 다시 울려요', 'Snooze {n}/3 used · rings again at {time}'], 'hero.ringAgain': ['지금 다시 울리기 (시연)', 'Ring again now (demo)'],
    'badge.personal': ['개인', 'Personal'], 'badge.groupOf': ['그룹 · {name}', 'Group · {name}'], 'badge.thisDevice': ['이 기기', 'This device'], 'badge.myDevices': ['내 기기 {n}대', '{n} of my devices'],
    'badge.off': ['꺼짐', 'Off'], 'badge.notJoined': ['참여 안 함', 'Not joined'], 'badge.snoozing': ['스누즈 중 · {time}', 'Snoozing · {time}'],
    'badge.syncWait': ['저장 대기', 'Waiting to sync'], 'badge.applyFail': ['적용 실패', 'Not applied'], 'badge.remoteUnconfirmed': ['원격 미확인', 'Remote unconfirmed'],
    'badge.otherTz': ['{zone} 기준 · {here} {time}', '{zone} time · {time} in {here}'], 'badge.dstStart': ['서머타임 시작 {date}', 'DST starts {date}'], 'badge.dstEnd': ['서머타임 종료 {date}', 'DST ends {date}'],
    'badge.test': ['시험', 'Test'], 'badge.offline': ['오프라인', 'Offline'],
    'card.a11y': ['{time}, {name}, {days}{state}. 편집', '{time}, {name}, {days}{state}. Edit'], 'card.a11yOff': [', 울리지 않음', ', won’t ring'],
    'ready.a11yIssues': ['울림 준비 상태 · 확인 필요 {n}개', 'Ring readiness · {n} to check'], 'ready.a11yOk': ['울림 준비 상태 · 모두 정상', 'Ring readiness · all good'],
    'ready.stripIssue': ['울림 준비 · 확인 필요 {n}개', 'Readiness · {n} to check'], 'ready.stripOk': ['울림 준비 완료', 'Ready to ring'],
    'ready.stripOkSub': ['1분 시험 울림으로 실제 소리를 확인해 보세요', 'Try a 1-minute test to hear it for real'], 'ready.tapFix': ['눌러서 해결', 'tap to fix'],
    'ready.exact': ['정확한 알람', 'Exact alarms'], 'ready.notif': ['알림', 'Notifications'], 'ready.fullscreen': ['전체 화면 알림', 'Full-screen alerts'],
    'ready.volume': ['알람 음량', 'Alarm volume'], 'ready.battery': ['배터리 최적화', 'Battery optimization'], 'ready.dnd': ['방해 금지', 'Do Not Disturb'],
    'ready.why.exact': ['정해진 시각에 바로 울리기 위해 필요해요', 'Needed to ring at the exact time'], 'ready.why.notif': ['울림 화면과 스누즈 알림을 보여줘요', 'Shows the alarm screen and snooze notice'],
    'ready.why.fullscreen': ['잠금화면 위에 울림 화면을 띄워요', 'Shows the alarm over the lock screen'], 'ready.why.volume': ['알람 음량이 0이면 소리가 나지 않아요', 'No sound if alarm volume is 0'],
    'ready.why.battery': ['일부 제조사는 앱을 멈춰 알람을 늦출 수 있어요', 'Some makers pause apps, which can delay alarms'], 'ready.why.dnd': ['알람은 방해 금지 중에도 울리도록 설정돼 있어요', 'Alarms are set to ring during Do Not Disturb'],
    'rstate.ok': ['정상', 'OK'], 'rstate.ask': ['허용 필요', 'Needs permission'], 'rstate.check': ['확인 필요', 'Check'], 'rstate.limited': ['제한됨', 'Limited'], 'rstate.off': ['꺼짐', 'Off'],
    'ready.title': ['울림 준비 상태', 'Ring readiness'], 'ready.firstTitle': ['저장했어요. 울림 준비를 확인할까요?', 'Saved. Check that it will ring?'],
    'ready.body': ['거부해도 알람은 편집할 수 있어요. 다만 아래 항목이 막히면 늦게 울리거나 소리가 안 날 수 있어요.', 'You can still edit alarms if you decline. But if these are blocked, alarms may be late or silent.'],
    'ready.fix': ['해결', 'Fix'], 'ready.fixA11y': ['{name} 해결', 'Fix {name}'], 'ready.fixed': ['{name} · 설정에서 허용한 것으로 표시했어요 (시연)', '{name} · marked as allowed in Settings (demo)'],
    'ready.devTitle': ['기기별 적용 상태', 'Applied on each device'], 'ready.devAll': ['기기 관리', 'Manage devices'],
    'ready.testNote': ['예약에 성공해도 실제로 들렸는지는 시험 울림으로만 확인할 수 있어요.', 'A successful schedule doesn’t prove it rang—only a test can confirm you heard it.'],
    'ready.test': ['1분 시험 울림 (시안은 바로)', '1-minute test (instant in demo)'],
    'toast.joined': ['참여했어요 · 내 기기에 예약했어요', 'Joined · scheduled on my devices'], 'toast.unjoined': ['참여를 껐어요 · 이 기기에서 바로 취소했어요', 'Left · cancelled on this device now'],
    'toast.onIn': ['켰어요 · {when} 울려요', 'On · rings {when}'], 'toast.off': ['껐어요', 'Turned off'],

    /* 편집 */
    'edit.title': ['알람 편집', 'Edit alarm'], 'edit.titleNew': ['새 알람', 'New alarm'], 'edit.ringAt': ['울릴 시각', 'Rings at'], 'edit.ringsIn': ['{when} 울려요', 'Rings {when}'],
    'edit.dialA11y': ['울릴 시각 (화살표 5분, Page Up/Down 1시간)', 'Alarm time (arrows 5 min, Page Up/Down 1 hour)'],
    'edit.toKeyboard': ['숫자로 직접 입력', 'Type the time'], 'edit.toDial': ['다이얼로 고르기', 'Pick on the dial'],
    'edit.unit.h': ['시', 'Hour'], 'edit.unit.m': ['분', 'Minute'], 'edit.dec': ['{unit} 줄이기', 'Decrease {unit}'], 'edit.inc': ['{unit} 늘리기', 'Increase {unit}'], 'edit.ampm': ['오전·오후', 'AM/PM'],
    'edit.lockedB': ['일정은 그룹 관리자만 바꿀 수 있어요. ', 'Only group admins can change the schedule. '], 'edit.locked': ['아래의 내 참여·소리·스누즈·범위·수신 동의만 바꿀 수 있어요.', 'You can change your participation, sound, snooze, scopes and consents below.'],
    'edit.repeat': ['반복', 'Repeat'], 'edit.repeatDays': ['반복 요일', 'Repeat days'], 'edit.name': ['이름', 'Name'], 'edit.namePh': ['예: 출근 준비', 'e.g. Get ready for work'],
    'edit.tz': ['시간대', 'Time zone'], 'edit.who': ['누구와 울릴까요', 'Who rings with you?'], 'edit.kind': ['알람 종류', 'Alarm type'],
    'edit.kindFixed': ['저장된 알람의 종류는 바꿀 수 없어요', 'A saved alarm’s type can’t change'],
    'edit.groupNeedLogin': ['그룹 알람은 로그인(만 16세 이상) 후 만들 수 있어요.', 'Group alarms need an account (16+).'], 'edit.groupNoAdmin': ['관리자인 그룹이 없어요.', 'You’re not an admin of any group.'],
    'edit.pickGroup': ['그룹 선택', 'Choose group'], 'edit.groupHint': ['참여는 멤버마다 따로 켜요. 만든 사람도 기본은 꺼짐이에요.', 'Each member opts in separately. Even the creator starts off.'],
    'edit.groupRev': ['그룹 · {name} · 일정 rev {rev}', 'Group · {name} · schedule rev {rev}'],
    'edit.next': ['다음 울림', 'Next rings'], 'edit.noDays': ['울릴 날이 없어요.', 'No days selected.'],
    'edit.tzConv': ['{zone} {time} 기준 · 위 시각은 {here}(이 기기 시간대)로 바꾼 값이에요.', 'Set for {time} {zone} time · shown above in {here} (this device).'],
    'edit.how': ['이 기기에서 울리는 방식', 'How it rings here'], 'edit.mine': ['내 설정', 'Just mine'], 'edit.sound': ['소리와 진동', 'Sound & vibration'],
    'sound.both': ['소리+진동', 'Sound+vibe'], 'sound.sound': ['소리', 'Sound'], 'sound.vibrate': ['진동', 'Vibrate'],
    'edit.snoozeGap': ['스누즈 간격', 'Snooze length'], 'edit.snoozeRule': ['스누즈는 회차당 최대 3회 · 10분 동안 응답이 없으면 자동으로 멈춰요.', 'Up to 3 snoozes per alarm · stops by itself after 10 minutes without a response.'],
    'edit.personalScopeB': ['개인 알람의 해제·스누즈는 내 기기에만 적용돼요. ', 'Personal alarms only affect your devices. '], 'edit.personalScope': ['그룹에는 보이지 않아요.', 'Groups never see them.'],
    'edit.groupMine': ['그룹에서 나의 설정', 'My settings in this group'], 'edit.onlyMe': ['나만 바꿀 수 있어요', 'Only you can change these'],
    'edit.join': ['이 알람에 참여', 'Join this alarm'], 'edit.joinSub': ['켜야 내 기기에서 울려요. 가입만으로는 켜지지 않아요.', 'Turn on to ring on your devices. Joining the group doesn’t do it.'],
    'edit.devices': ['울릴 기기', 'Rings on'], 'edit.devOnSave': ['저장하면 바로 이 기기에 예약', 'Scheduled here as soon as you save'], 'edit.delete': ['알람 삭제', 'Delete alarm'],
    'consent.title': ['다른 멤버가 내 알람을 멈추는 것', 'Letting others stop my alarm'], 'consent.desc': ['기본은 꺼짐이에요. 켜면 늦잠 위험이 생겨요.', 'Off by default. Turning it on adds oversleep risk.'],
    'consent.dismiss': ['해제 받기 허용', 'Allow dismiss from others'], 'consent.dismissSub': ['동의한 멤버의 그룹 해제가 내 기기에서도 울림을 멈춰요.', 'A consenting member’s group dismiss also stops mine.'],
    'consent.snooze': ['스누즈 받기 허용', 'Allow snooze from others'], 'consent.snoozeSub': ['지금 울리는 중일 때만 · 회차당 원격 최대 2회 · 내가 직접 쓸 1회는 항상 남겨요.', 'Only while ringing · up to 2 remote snoozes · 1 is always kept for you.'],
    'consent.dismissA11y': ['다른 멤버가 내 알람을 해제하는 것 허용', 'Allow other members to dismiss my alarm'], 'consent.snoozeA11y': ['다른 멤버가 내 알람을 스누즈하는 것 허용', 'Allow other members to snooze my alarm'],
    'consent.revoked': ['철회했어요 · 이 기기는 바로 막고, 꺼져 있는 기기는 연결되면 반영돼요', 'Revoked · blocked here now; offline devices update when they reconnect'],
    'cs.step1': ['1/2 · 위험 확인', '1 of 2 · Risks'], 'cs.step2': ['2/2 · 최종 확인', '2 of 2 · Confirm'],
    'cs.riskTitle': ['다른 멤버가 내 알람을 {what}해도 될까요?', 'Let other members {what} your alarm?'], 'cs.only': ['‘{name}’에만 적용돼요.', 'Applies only to “{name}”.'],
    'cs.warnB': ['늦잠 위험이 있어요. ', 'You could oversleep. '],
    'cs.warn.dismiss': ['동의한 멤버가 그룹 해제를 누르면 내가 일어나지 않았어도 내 기기의 울림이 멈춰요.', 'If a consenting member presses group dismiss, your alarm stops even if you’re not up.'],
    'cs.warn.snooze': ['동의한 멤버가 그룹 스누즈를 누르면 내 울림이 미뤄져요.', 'If a consenting member presses group snooze, your alarm is pushed back.'],
    'cs.riskGroup': ['확인할 내용', 'Please confirm'], 'cs.req': ['[필수] ', '[Required] '],
    'cs.risk.dismiss.1': ['동의한 멤버가 ‘그룹 전체’로 해제하면 내 알람도 꺼져요', 'A “whole group” dismiss from a consenting member turns mine off too'],
    'cs.risk.dismiss.2': ['누군가 껐다고 내가 일어난 건 아니에요', 'Someone else turning it off doesn’t mean you’re awake'],
    'cs.risk.dismiss.3': ['오프라인이면 늦게 적용되거나 결과를 모를 수 있어요', 'Offline devices may apply it late or never confirm'],
    'cs.risk.snooze.1': ['지금 울리고 있을 때만 적용돼요 · 스누즈 중엔 안 받아요', 'Applies only while ringing · not while already snoozed'],
    'cs.risk.snooze.2': ['다른 멤버는 최대 2번, 내가 직접 쓰는 1번은 남겨 둬요', 'Others get at most 2; one is always kept for you'],
    'cs.risk.snooze.3': ['같은 사람은 이 회차에 60초에 한 번만 보낼 수 있어요', 'The same person can send once per 60 seconds'],
    'cs.mineOnly': ['동의는 나만 바꿀 수 있고 언제든 바로 끌 수 있어요.', 'Only you can change this, and you can turn it off anytime.'],
    'cs.checkAll': ['모두 확인했어요', 'I’ve read all of these'], 'cs.next': ['다음', 'Next'], 'cs.no': ['동의하지 않을래요', 'Don’t allow'],
    'cs.finalTitle': ['‘{name}’에서만 원격 {what}를 받을게요', 'Receive remote {what} only for “{name}”'],
    'cs.f.alarm': ['알람', 'Alarm'], 'cs.f.allow': ['허용', 'Allowing'], 'cs.f.allowV.dismiss': ['다른 멤버의 해제', 'Dismiss from other members'], 'cs.f.allowV.snooze': ['다른 멤버의 스누즈 · 최대 2번', 'Snooze from others · up to 2'],
    'cs.f.off': ['끄는 법', 'To turn off'], 'cs.f.offV': ['알람 편집에서 바로 · 이 기기는 즉시 차단', 'Anytime in Edit · blocked here instantly'], 'cs.f.when': ['적용', 'Takes effect'], 'cs.f.whenV': ['저장한 뒤부터', 'After you save'],
    'cs.finalNote': ['이 동의는 ‘그룹 전체’ 범위를 고를 수 있게도 해 줘요. 받기만 하고 보내지 않을 수도 있어요.', 'This also lets you choose “Whole group” for your own presses. You can receive without sending.'],
    'cs.allow': ['허용하기', 'Allow'], 'cs.prev': ['이전으로', 'Back'], 'cs.allowed': ['{what} 받기를 허용했어요 · 저장해야 적용돼요', 'Allowed remote {what} · save to apply'],

    /* 시간대·DST */
    'tz.title': ['시간대', 'Time zone'], 'tz.alarmHelp': ['이 알람이 따를 시간대예요. 여행 중에도 같은 순간에 울리고 표시만 바뀌어요.', 'The zone this alarm follows. It rings at the same moment when you travel; only the display changes.'],
    'tz.defaultHelp': ['새 알람의 기본 시간대예요. 기존 알람은 바뀌지 않아요.', 'Used for new alarms. Existing alarms don’t change.'], 'tz.hasDst': ['서머타임 있음', 'observes DST'],
    'tz.rule': ['서머타임으로 없는 시각은 그만큼 뒤로 미뤄 울리고(예: 02:30 → 03:30), 두 번 있는 시각은 먼저 오는 때 한 번만 울려요.', 'A time skipped by DST rings that much later (e.g. 2:30 → 3:30); a repeated time rings once, the first time.'],
    'dst.gapRow': ['서머타임으로 1시간 뒤에', 'shifted 1 h by DST'], 'dst.overlapRow': ['두 번 있는 시각 · 먼저 한 번', 'repeated time · first only'],
    'dst.endNote': ['{zone} 서머타임이 {date}에 끝나요.', '{zone} DST ends on {date}.'], 'dst.startNote': ['{zone} 서머타임이 {date}에 시작해요.', '{zone} DST starts on {date}.'],
    'dst.after': ['{date}부터는 {here} 기준 {time}에 울려요.', 'From {date} it rings at {time} in {here}.'],

    /* 저장 결과 */
    'res.created': ['{days} {time} 알람을\n예약했어요', '{days} {time}\nalarm is scheduled'], 'res.updated': ['{time}으로\n바꿨어요', 'Changed to\n{time}'],
    'res.nextRing': ['다음 울림 · {day} {time} ({when})', 'Next · {day} {time} ({when})'], 'res.noNext': ['켜져 있지 않아 울리지 않아요', 'It’s off, so it won’t ring'],
    'res.thisDevice': ['이 기기에서 울려요', 'It rings on this device'], 'res.myDevices': ['내 기기 {n}대에 보내는 중 · 아래 상태로 확인해요', 'Sending to {n} of my devices · track it below'],
    'res.groupJoinOff': ['참여를 켜야 내 기기에서 울려요', 'Turn on participation to ring on your devices'],
    'res.addName': ['이름 붙이기', 'Add a name'], 'res.nameIs': ['이름 · {name}', 'Name · {name}'], 'res.checkReady': ['울림 준비 확인하기', 'Check ring readiness'],
    'res.foot': ['예약됐다고 꼭 울리는 건 아니에요.', 'Scheduled doesn’t guarantee it rings.'], 'res.test': ['1분 시험 울림 해보기', 'Try a 1-minute test'],
    'name.title': ['알람 이름', 'Alarm name'], 'name.note': ['잠금화면에는 이름 대신 ‘알람’만 보여요. 민감한 내용은 넣지 마세요.', 'The lock screen shows just “Alarm”. Avoid sensitive details.'],

    /* 충돌 409 */
    'cf.title': ['일정이 먼저 바뀌었어요', 'Someone changed it first'], 'cf.reedit': ['다시 편집', 'Edit again'], 'cf.someone': ['다른 관리자', 'Another admin'],
    'cf.who': ['{name}님이 {ago} rev {rev}로 저장했어요', '{name} saved rev {rev} {ago}'], 'cf.mineBase': ['내 편집은 rev {rev}에서 시작했어요 · 서버 응답 409', 'Your edit started from rev {rev} · server replied 409'],
    'cf.compare': ['무엇이 바뀌었나요', 'What changed'], 'cf.nConflicts': ['겹친 항목 {n}개', '{n} overlapping'], 'cf.base': ['원래 {v}', 'was {v}'],
    'cf.f.time': ['시각', 'Time'], 'cf.f.days': ['반복', 'Repeat'], 'cf.f.name': ['이름', 'Name'], 'cf.f.tz': ['시간대', 'Time zone'],
    'cf.keepTheirs': ['최신 유지 · {name}', 'Keep latest · {name}'], 'cf.useMine': ['내 변경', 'My change'],
    'cf.onlyTheirs': ['{name}님만 바꿈 · 최신 유지', 'Only {name} changed · kept'], 'cf.onlyMine': ['나만 바꿈 · 내 변경 적용', 'Only you changed · applied'],
    'cf.ruleB': ['자동으로 합치지 않아요. ', 'Nothing is merged automatically. '], 'cf.rule': ['고른 값만 최신(rev {rev}) 위에 다시 적용해 rev {next}로 저장하고, 멤버 기기에는 저장 뒤에 전달돼요.', 'Only what you pick is reapplied on top of rev {rev} and saved as rev {next}, then delivered to members.'],
    'cf.apply': ['고른 대로 저장 (rev {rev})', 'Save my picks (rev {rev})'], 'cf.discardMine': ['최신 그대로 두기 (내 변경 버리기)', 'Keep latest (discard mine)'], 'cf.keptToast': ['최신 rev {rev}을 그대로 두었어요', 'Kept latest rev {rev}'],
    'demo.famRename': ['가족 아침 (주말 늦게)', 'Family breakfast (late weekends)'],

    /* 울림 */
    'ring.ringing': ['울리는 중', 'Ringing'], 'ring.generic': ['알람', 'Alarm'], 'ring.unlockForMore': ['자세한 내용은 잠금 해제 후 보여요', 'Unlock to see details'],
    'ring.snzUsed': ['스누즈 {n}/3회 사용', 'Snooze {n}/3 used'], 'ring.alsoRinging': ['같이 울리는 알람 {n}개', '{n} more ringing'],
    'ring.groupNote': ['그룹 전체는 같은 동의를 켠 참여 멤버에게만 보내요. 받은 기기만 멈추고, 결과는 늦게 확인될 수 있어요.', '“Whole group” goes only to consenting members. Only devices that receive it stop, and results may come late.'],
    'ring.groupOffline': ['오프라인이에요. 이 기기의 해제·스누즈는 바로 되고, 그룹에는 연결되면 보내요. 2분 안에 연결되지 않으면 그룹에는 보내지 않아요.', 'You’re offline. Dismiss and snooze work on this device now; the group is told when you reconnect. If that takes over 2 minutes, nothing is sent to the group.'],
    'ring.offline': ['오프라인이어도 이 기기의 해제·스누즈는 바로 돼요.', 'Dismiss and snooze work on this device even offline.'],
    'ring.snooze': ['스누즈 {min}분', 'Snooze {min} min'], 'ring.snoozeSpentShort': ['스누즈를 모두 썼어요', 'No snoozes left'], 'ring.snoozeSpent': ['스누즈 3회를 모두 사용했어요', 'All 3 snoozes used'],
    'ring.snoozeA11y': ['스누즈 {min}분, {scope}, 남은 {n}회', 'Snooze {min} minutes, {scope}, {n} left'], 'ring.left': ['남은 {n}회', '{n} left'],
    'ring.dismiss': ['해제', 'Dismiss'], 'ring.deviceOnly': ['이 기기만 해제', 'Dismiss on this device only'],
    'ring.dismissAll': ['내 현재 알람 모두 해제 (이 기기만 · {n}개)', 'Dismiss all my ringing alarms (this device · {n})'], 'ring.dismissAllSub': ['그룹에는 보내지 않아요', 'Nothing is sent to groups'],
    'ring.autoStop': ['{time} 후 자동 종료', 'Stops by itself in {time}'], 'ring.backBlocked': ['울림 화면은 해제나 스누즈로만 닫혀요', 'Close the alarm with Dismiss or Snooze'],
    'ring.noneToRing': ['울릴 알람이 없어요 · 먼저 알람을 만들어 주세요', 'No alarm to ring · create one first'],
    'test.name': ['1분 시험 울림', '1-minute test'], 'test.meta': ['실제 소리가 들리는지 확인하세요', 'Check that you can actually hear it'],
    'toast.groupOfflineStop': ['이 기기는 멈췄어요 · 그룹에는 연결되면 보내요(2분 지나면 보내지 않음)', 'Stopped here · the group is told when you reconnect (not after 2 minutes)'],
    'toast.groupSending': ['해제했어요 · 그룹 해제를 서버에 보냈어요(받을 수 있는 동의 멤버에게만)', 'Dismissed · group dismiss sent to the server (consenting members only)'],
    'toast.groupSent': ['보냈어요 · 공개한 멤버의 결과만 그룹에 보여요', 'Sent · only public members’ results show in the group'],
    'toast.allDismissed': ['이 기기의 현재 알람 {n}개를 해제했어요', 'Dismissed {n} ringing alarms on this device'],
    'toast.deviceOnly': ['이 기기만 해제했어요 · 그룹에는 보내지 않았어요', 'Dismissed on this device only · nothing sent to the group'],
    'toast.dismissed': ['해제했어요 · 기록에 남겼어요', 'Dismissed · saved to history'],
    'toast.snoozeGroup': ['{min}분 스누즈 · 지금 울리는 동의 멤버에게만 보내요', 'Snoozed {min} min · sent only to consenting members who are ringing'],
    'toast.snoozed': ['{min}분 뒤에 다시 울려요 · 남은 스누즈 {n}회', 'Rings again in {min} min · {n} snoozes left'],
    'toast.timeout': ['10분 동안 응답이 없어 자동으로 멈췄어요', 'Stopped after 10 minutes without a response'],

    /* 기록 */
    'hist.kicker': ['최근 7일 · 이 기기와 내 계정', 'Last 7 days · this device and my account'], 'hist.title': ['기록', 'History'], 'hist.filter': ['기록 필터', 'History filter'],
    'hist.f.all': ['전체', 'All'], 'hist.f.dismiss': ['해제', 'Dismissed'], 'hist.f.snooze': ['스누즈', 'Snoozed'], 'hist.f.timeout': ['자동 종료', 'Timed out'], 'hist.f.applied': ['그룹 명령', 'Group'], 'hist.f.test': ['시험', 'Tests'],
    'hist.k.dismiss': ['해제', 'Dismissed'], 'hist.k.snooze': ['스누즈', 'Snoozed'], 'hist.k.timeout': ['자동 종료', 'Timed out'], 'hist.k.unknown': ['결과 미확인', 'Result unknown'], 'hist.k.applied': ['그룹 명령 적용', 'Group command applied'], 'hist.k.test': ['시험 울림', 'Test'],
    'hist.allDevice': ['모두 해제 · 이 기기만', 'Dismiss all · this device only'], 'hist.snoozeLine': ['{n}회째 · {min}분 · {scope}', '#{n} · {min} min · {scope}'],
    'hist.timeoutLine': ['10분 동안 응답 없음', 'No response for 10 minutes'], 'hist.unknownLine': ['{device}에서 결과를 받지 못했어요', 'No result from {device}'], 'hist.otherDevice': ['다른 기기', 'another device'],
    'hist.appliedDismiss': ['{by}님의 해제 · 내 응답 아님', 'Dismissed by {by} · not your response'], 'hist.appliedSnooze': ['{by}님의 스누즈 · 내 응답 아님', 'Snoozed by {by} · not your response'],
    'hist.appliedDismissAnon': ['다른 멤버의 해제 · 보낸 사람 비공개 · 내 응답 아님', 'Dismissed by another member · sender private · not your response'], 'hist.appliedSnoozeAnon': ['다른 멤버의 스누즈 · 보낸 사람 비공개 · 내 응답 아님', 'Snoozed by another member · sender private · not your response'],
    'hist.testOk': ['소리 들림 확인', 'Confirmed you heard it'], 'hist.testNo': ['소리가 안 들렸다고 답함', 'You said you didn’t hear it'],
    'hist.srcDevice': ['출처: 이 기기', 'Source: this device'], 'hist.srcAccount': ['출처: 계정', 'Source: account'],
    'hist.empty': ['기록이 없어요', 'No history yet'], 'hist.emptySub': ['알람을 해제하거나 스누즈하면 여기에 남아요.', 'Dismisses and snoozes show up here.'],
    'hist.appliedNote': ['‘그룹 명령 적용’은 다른 멤버가 보낸 해제·스누즈가 내 기기에 적용된 것이에요. 내 기상 응답으로 세지 않아요. 해제는 기상 증명이 아니에요.', '“Group command applied” means another member’s dismiss or snooze reached your device. It isn’t counted as your response—and dismissing never proves anyone is awake.'],

    /* 첫 시작 */
    'wl.dialSub': ['함께, 같은 아침', 'Together, same morning'], 'wl.title1': ['같이 깨우고,', 'Wake together,'], 'wl.title2': ['각자 끄는 알람', 'stop on your own'],
    'wl.lead': ['알람은 언제나 내 기기에서 울려요. 그룹과 맞춰 울려도, 누가 멈출 수 있는지는 내가 정해요.', 'Alarms always ring on your own device. Even with a group, you decide who can stop them.'],
    'wl.start': ['바로 알람 만들기', 'Create an alarm now'], 'wl.account': ['계정·그룹으로 시작 (만 16세 이상)', 'Start with account & groups (16+)'], 'wl.invite': ['초대 링크로 열기', 'Open an invite link'],
    'wl.fine': ['나이·생년월일은 묻지 않아요. 계정은 그룹을 쓸 때만 필요해요.', 'We never ask your birthday. An account is only needed for groups.'],

    /* 16+ · 로그인 · 이전 */
    'age.title': ['만 16세 이상인가요?', 'Are you 16 or older?'], 'age.body': ['계정과 그룹은 만 16세 이상만 쓸 수 있어요. 알람은 나이와 상관없이 로그인 없이 쓸 수 있어요.', 'Accounts and groups are for people 16 and older. Alarms work for everyone without signing in.'],
    'age.b1': ['생년월일이나 신분증은 받지 않아요', 'We never ask for your birthday or ID'], 'age.b2': ['Google 계정으로 나이를 추정하지 않아요', 'We don’t infer age from your Google account'], 'age.b3': ['확인했다는 기록만 저장해요', 'We only store that you confirmed'],
    'age.yes': ['네, 만 16세 이상이에요', 'Yes, I’m 16 or older'], 'age.no': ['아니요', 'No'],
    'u16.title': ['이 기기에서 계속 쓸 수 있어요', 'You can keep using this device'], 'u16.body': ['계정·그룹은 만들지 않았어요. 지금 있는 알람은 이 기기에 그대로 남고, 평소처럼 울려요.', 'No account or group was created. Your alarms stay on this device and ring as usual.'], 'u16.ok': ['알람으로 돌아가기', 'Back to alarms'],
    'google.title': ['Google 계정 선택', 'Choose a Google account'], 'google.body': ['이름·이메일만 받아요(프로필 사진 제외).', 'We only receive your name and email (no profile photo).'],
    'google.note': ['시안용 모사 화면이에요. 실제 앱은 Android 계정 선택기(Credential Manager)와 공식 버튼을 써요.', 'Mock for the prototype. The app uses the Android account picker (Credential Manager) and official button.'],
    'mig.title': ['이 기기의 알람을 계정으로 옮길까요?', 'Move this device’s alarms to your account?'], 'mig.body': ['로그인 전에 만든 알람이 {n}개 있어요. 옮길 알람만 고르세요.', 'You have {n} alarms made before signing in. Pick the ones to move.'],
    'mig.note': ['옮긴 알람은 내 다른 기기에서도 울릴 수 있어요. 옮기지 않은 알람은 이 기기에만 남고 서버로 보내지 않아요.', 'Moved alarms can ring on your other devices. Others stay on this device and are never uploaded.'],
    'mig.do': ['{n}개 옮기기', 'Move {n}'], 'mig.none': ['옮기지 않고 계속', 'Continue without moving'], 'mig.skip': ['모두 이 기기에만 두기', 'Keep all on this device'],
    'login.done': ['로그인했어요', 'Signed in'], 'login.moved': ['로그인했어요 · 알람 {n}개를 계정으로 옮겼어요', 'Signed in · moved {n} alarms to your account'], 'login.joined': ['로그인했어요 · 가입했어요', 'Signed in · joined'],

    /* 함께 */
    'tg.title': ['함께', 'Together'], 'tg.kicker': ['그룹 {n}개', '{n} groups'], 'tg.kickerOut': ['그룹 알람', 'Group alarms'], 'tg.myGroups': ['내 그룹', 'My groups'],
    'tg.outTitle': ['함께 깨우고, 각자 끄기', 'Wake together, stop on your own'],
    'tg.outBody': ['그룹은 계정이 있어야 해요. 만 16세 이상인지 묻고 Google로 로그인해요. 이 기기의 알람은 로그인 없이도 계속 쓸 수 있어요.', 'Groups need an account. We’ll ask if you’re 16+ and sign you in with Google. Alarms on this device keep working without one.'],
    'tg.openLink': ['초대 링크로 열기 (시연)', 'Open an invite link (demo)'], 'tg.inviteFrom': ['{name}님의 초대 · {group}', 'Invite from {name} · {group}'], 'tg.inviteMeta': ['멤버 {n}명 · {d}일 후 만료', '{n} members · expires in {d} days'],
    'tg.cardA11y': ['{name}, 멤버 {n}명, 참여 {on}/{all}', '{name}, {n} members, joined {on} of {all}'], 'tg.cardNext': ['다음 {day} {time}', 'next {day} {time}'],
    'tg.membersRole': ['멤버 {n}명 · 나는 {role}', '{n} members · I’m {role}'], 'tg.joinN': ['내 참여 {on}/{all}', 'Joined {on}/{all}'],
    'tg.sharing': ['내 응답 공개', 'Sharing my responses'], 'tg.notSharing': ['내 응답 비공개', 'Not sharing my responses'],
    'tg.none': ['아직 그룹이 없어요. 초대 링크로 참여하거나 새로 만들어 보세요.', 'No groups yet. Join with an invite link or create one.'],
    'tg.newGroup': ['그룹 만들기', 'New group'], 'tg.inviteLink': ['초대 링크', 'Invite link'],
    'role.owner': ['소유자', 'Owner'], 'role.admin': ['관리자', 'Admin'], 'role.member': ['멤버', 'Member'],
    'role.desc.owner': ['일정·멤버·역할 관리. 소유권은 고른 멤버에게 바로 넘길 수 있어요', 'Manages schedules, members and roles. Can hand ownership to a member right away'],
    'role.desc.admin': ['그룹 알람 만들기·수정·삭제', 'Creates, edits and deletes group alarms'], 'role.desc.member': ['알람 참여와 내 설정만', 'Joins alarms and manages their own settings'],
    'role.title': ['{name}님의 역할', '{name}’s role'], 'role.changed': ['{name}님을 {role}(으)로 바꿨어요', '{name} is now {role}'],
    'grp.inviteLink': ['초대 링크', 'Invite link'], 'grp.occOf': ['{day} {time} 회차', '{day} {time}'],
    'grp.updated': ['{time} 업데이트', 'Updated {time}'], 'grp.noPublic': ['공개된 변화 없음', 'No public updates'],
    'grp.onlyMe': ['나만 보여요 · 그룹에는 비공개', 'Only you see this · private to the group'],
    'grp.hidden': ['{n}명은 현황을 공개하지 않아요', '{n} members don’t share their status'], 'grp.hiddenSub': ['공개는 멤버마다 직접 켜요 · 기본 꺼짐', 'Each member chooses · off by default'],
    'grp.notProof': ['해제는 기상 증명이 아니에요. 수면 상태·순위는 보여 주지 않아요.', 'A dismiss doesn’t prove anyone’s awake. No sleep status or rankings.'],
    'grp.now': ['지금 회차 응답', 'Current responses'], 'grp.publicOnly': ['공개한 멤버만', 'Public members only'],
    'grp.alarms': ['알람과 내 참여', 'Alarms & my participation'], 'grp.joinDefault': ['참여 기본 꺼짐', 'Off by default'], 'grp.noAlarms': ['아직 알람이 없어요.', 'No alarms yet.'],
    'grp.alarmA11y': ['{time} {name} 설정', '{time} {name} settings'], 'grp.scopes': ['해제 {d} · 스누즈 {s}', 'Dismiss: {d} · Snooze: {s}'],
    'grp.leave': ['그룹 나가기', 'Leave group'], 'grp.archived': ['보관됨', 'Archived'],
    'resp.none': ['아직 응답 없음', 'No response yet'], 'resp.dismiss': ['해제', 'Dismissed'], 'resp.snooze': ['스누즈 {n}회', 'Snoozed ×{n}'], 'resp.ringing': ['울리는 중', 'Ringing'],
    'resp.applied': ['그룹 명령 적용', 'Group command applied'], 'resp.self': ['본인', 'self'], 'resp.since': ['{time}부터', 'since {time}'],
    'resp.byMe': ['내가 보낸 해제', 'my dismiss'], 'resp.byName': ['{name}님의 해제', 'dismiss by {name}'], 'resp.byHidden': ['다른 멤버의 해제', 'another member’s dismiss'],
    'share.toggle': ['내 해제·스누즈를 그룹에 공개', 'Share my dismiss & snooze with the group'], 'share.toggleSub': ['꺼 두면 멤버에게 ‘현황 비공개’로만 보여요. 끄면 지난 기록도 그룹에서 숨겨요.', 'When off, members only see “private”. Turning it off also hides past records.'],
    'share.title': ['내 응답을 {name}에 공개할까요?', 'Share your responses with {name}?'],
    'share.body1': ['공개하면 이 그룹 멤버가 내 해제·스누즈 시각과 그룹 명령 적용 여부를 볼 수 있어요. 잠든 상태나 순위는 보여주지 않아요.', 'Members will see when you dismiss or snooze and whether a group command reached you. No sleep status or rankings.'],
    'share.body2': ['언제든 끌 수 있고, 끄면 지난 기록도 그룹에서 숨겨요. 내 기록에는 그대로 남아요.', 'You can turn it off anytime; past records are hidden from the group but stay in your history.'],
    'share.yes': ['공개하기', 'Share'], 'share.no': ['비공개 유지', 'Keep private'], 'share.onToast': ['공개를 켰어요', 'Sharing on'], 'share.offToast': ['공개를 껐어요 · 지난 기록도 그룹에서 숨겼어요', 'Sharing off · past records hidden from the group'],
    'rules.title': ['원격 해제·스누즈 규칙', 'Remote dismiss & snooze rules'], 'rules.1': ['그룹 전체 = 같은 동의를 켠 참여 멤버만', 'Whole group = only participating members who consented'],
    'rules.2': ['원격 스누즈는 지금 울리는 사람에게만, 회차당 최대 2회', 'Remote snooze only reaches people ringing now, up to 2 per alarm'], 'rules.3': ['본인이 직접 쓸 스누즈 1회는 항상 남겨요', 'One snooze is always kept for the person themselves'],
    'rules.4': ['같은 사람에게 60초 안에 다시 보낼 수 없어요', 'You can’t resend to the same person within 60 seconds'],
    'mem.title': ['멤버와 역할', 'Members & roles'], 'mem.counts': ['소유자 {o} · 관리자 {a} · 멤버 {m}', 'Owner {o} · Admins {a} · Members {m}'],
    'mem.calloutB': ['역할은 일정 관리 권한이에요. ', 'Roles are about managing schedules. '],
    'mem.callout': ['소유자·관리자여도 다른 멤버의 알람을 끌 수 없어요. 원격 해제·스누즈는 각 멤버가 알람마다 직접 허용했을 때만 적용돼요.', 'Owners and admins still can’t stop anyone’s alarm. Remote dismiss/snooze only applies when each member allows it per alarm.'],
    'mem.calloutShort': ['역할 ≠ 원격 제어 동의. 원격 해제·스누즈는 각자 알람마다 허용해요.', 'Role ≠ remote-control consent. Each member allows remote actions per alarm.'],
    'mem.changeRole': ['{name} 역할: {role} — 바꾸기', '{name}’s role: {role} — change'], 'mem.ownerNote': ['소유권은 고른 멤버에게 바로 넘어가요. 내가 나가면 관리자 → 멤버 가입 순으로 자동으로 넘어가요.', 'Ownership moves right away to the member you pick. If you leave, it passes to admins first, then members, by join date.'],
    'mem.memberNote': ['역할은 소유자만 바꿀 수 있어요.', 'Only the owner can change roles.'],
    'own.leaveTitle': ['소유자로 나가기', 'Leave as owner'],
    'own.leaveAuto': ['나가면 소유권이 {name}님에게 바로 넘어가요.', 'If you leave, ownership moves to {name} right away.'],
    'own.leaveNoAuto': ['자동으로 넘겨받을 멤버가 없어요. 직접 고르지 않고 나가면 그룹이 보관돼요.', 'No one can take over automatically. If you leave without picking someone, the group is archived.'],
    'own.leaveNone': ['넘겨받을 멤버가 없어요. 나가면 그룹이 보관돼요.', 'There’s no one to take over. Leaving archives the group.'],
    'own.leaveAutoRow': ['나가기 · {name}님이 소유자가 돼요', 'Leave · {name} becomes owner'], 'own.leaveAutoSub': ['{name}님에게 알림이 가고, 다른 멤버에게 다시 넘길 수 있어요', '{name} is notified and can hand it on'],
    'own.transferLeave': ['다른 멤버에게 넘기고 나가기', 'Hand to someone else, then leave'], 'own.transferLeaveSub': ['고른 사람에게 바로 넘어가요', 'It moves to the person you pick right away'],
    'own.archiveLeave': ['그룹 보관하고 나가기', 'Archive group and leave'], 'own.archiveLeaveSub': ['모든 멤버의 앞으로 울림이 취소돼요', 'Cancels upcoming alarms for every member'],
    'own.transferTitle': ['누구에게 넘길까요?', 'Who should own it?'],
    'own.transferBody': ['고른 사람에게 바로 넘어가요. 나는 관리자가 되고, 받은 사람도 다시 다른 멤버에게 넘길 수 있어요.', 'It moves to the person you pick right away. You become an admin, and they can hand it on too.'],
    'own.transferBodyLeave': ['고른 사람에게 바로 넘어가고 나는 그룹에서 나가요.', 'It moves to the person you pick and you leave the group.'],
    'own.transferBodyDelete': ['계정을 삭제하면 고른 사람에게 넘어가요. 고르지 않으면 자동 규칙을 따라요.', 'When your account is deleted, it goes to the person you pick. If you don’t pick, the automatic rule applies.'],
    'own.autoRule': ['자동 승계: 관리자 → 멤버 가입 순이에요. 30일 넘게 접속하지 않았거나 계정을 삭제하는 중인 멤버는 빠지고, 받을 사람이 없으면 그룹이 보관돼요.', 'Automatic handover goes to admins first, then members, by join date. Members inactive for over 30 days or deleting their account are skipped; with no one left, the group is archived.'],
    'own.autoTag': ['자동 승계 대상', 'Automatic successor'], 'own.pickLabel': ['새 소유자', 'New owner'],
    'own.noOne': ['넘길 멤버가 없어요', 'No one to hand over to'], 'own.noOneSub': ['그룹을 보관하고 나갈 수 있어요', 'You can archive the group and leave'],
    'own.give': ['넘기기', 'Hand over'], 'own.next': ['다음', 'Next'], 'own.pickThis': ['이 사람에게 넘기기', 'Give it to this person'], 'own.keepAuto': ['자동으로 두기', 'Keep it automatic'],
    'own.giveNowB': ['바로 넘어가요. ', 'It moves right away. '], 'own.giveNow': ['나는 관리자가 되고, 되돌리려면 {name}님이 다시 넘겨야 해요.', 'You become an admin. To undo it, {name} has to hand it back.'],
    'own.transferred': ['{name}님이 이제 소유자예요 · 나는 관리자예요', '{name} is now the owner · you’re an admin'],
    'own.transferTo': ['{name}님에게 소유권을 넘길까요?', 'Hand ownership to {name}?'],
    'own.transferToBody': ['바로 넘어가고 나는 관리자가 돼요. {name}님도 다시 다른 멤버에게 넘길 수 있어요.', 'It moves right away and you become an admin. {name} can hand it on too.'],
    'own.newB': ['이 그룹의 소유자가 되었어요', 'You’re now the owner of this group'],
    'own.newBody': ['{name}님이 나가서 가입 순서에 따라 소유권이 넘어왔어요. 역할·초대·그룹 일정을 관리할 수 있고, 원하면 다른 멤버에게 넘길 수 있어요.', '{name} left, so ownership passed to you by join order. You can manage roles, invites and group schedules, or hand it to someone else.'],
    'own.newBodyAnon': ['이전 소유자가 계정을 삭제해서 가입 순서에 따라 소유권이 넘어왔어요. 원하면 다른 멤버에게 넘길 수 있어요.', 'The previous owner deleted their account, so ownership passed to you by join order. You can hand it to someone else.'],
    'own.notAvailable': ['고른 사람에게 넘길 수 없어요(그사이 나갔거나 계정을 삭제하는 중). 다시 골라 주세요.', 'You can’t hand it to that person anymore (they left or are deleting their account). Pick again.'],
    'own.newToast': ['{group}의 소유자가 되었어요', 'You’re now the owner of {group}'], 'own.handOn': ['다른 멤버에게 넘기기', 'Hand to another member'],
    'lg.title': ['{name}에서 나갈까요?', 'Leave {name}?'], 'lg.body': ['이 기기에서 이 그룹 알람 예약이 바로 취소돼요. 다른 기기는 연결된 뒤 정리돼요. 그룹에 공개한 내 응답도 숨겨져요.', 'This group’s alarms are cancelled on this device now; other devices update when they reconnect. Your shared responses are hidden.'],
    'lg.confirm': ['나가기', 'Leave'], 'leave.toast': ['{name}에서 나왔어요 · 이 기기 예약을 바로 취소했어요', 'Left {name} · cancelled here right away'],
    'lg.toOwner': ['소유권은 {name}님에게 넘어가요.', 'Ownership goes to {name}.'], 'leave.toastHanded': ['{name}에서 나왔어요 · 소유권은 {to}님에게 넘어갔어요', 'Left {name} · {to} is now the owner'],
    'ar.title': ['{name} 그룹을 보관할까요?', 'Archive {name}?'], 'ar.body': ['모든 멤버의 앞으로 울림이 취소되고 그룹은 읽기 전용이 돼요. 지금 울리는 알람은 각자 끌 때까지 유지돼요.', 'Upcoming alarms are cancelled for everyone and the group becomes read-only. Alarms ringing now continue until each person stops them.'],
    'ar.confirm': ['보관하고 나가기', 'Archive and leave'], 'leave.archivedToast': ['{name} 그룹을 보관하고 나왔어요', 'Archived {name} and left'],
    'il.title': ['초대 링크', 'Invite link'], 'il.freshTitle': ['{name} 그룹을 만들었어요 · 멤버를 초대해요', 'Created {name} · invite people'],
    'il.body': ['받은 사람은 미리보기에서 그룹 정보를 보고 직접 가입해요.', 'People see a preview and choose to join.'],
    'il.r1': ['링크만으로는 가입되지 않고 알람도 켜지지 않아요', 'The link alone never joins anyone or turns on alarms'], 'il.r2': ['7일 뒤 만료 · 언제든 회수할 수 있어요', 'Expires in 7 days · revoke anytime'], 'il.r3': ['만 16세 이상만 가입할 수 있어요', 'Only people 16+ can join'],
    'il.share': ['공유…', 'Share…'], 'il.copy': ['링크 복사', 'Copy link'], 'il.revoke': ['링크 회수', 'Revoke link'],
    'il.shareToast': ['시연: Android 공유 시트가 열려요', 'Demo: the Android share sheet opens'], 'il.copied': ['링크를 복사했어요', 'Link copied'], 'il.revoked': ['링크를 회수했어요 · 이전 링크는 열리지 않아요', 'Link revoked · old links no longer open'],
    'gn.title': ['새 그룹', 'New group'], 'gn.name': ['그룹 이름', 'Group name'], 'gn.namePh': ['예: 우리 가족', 'e.g. Our family'], 'gn.color': ['구슬 색', 'Orb color'], 'gn.colorN': ['색 {n}', 'Color {n}'],
    'toast.unjoinedRevoked': ['참여를 껐어요 · 이 알람의 원격 해제·스누즈 받기 허용도 철회했어요', 'Left this alarm · remote dismiss/snooze permission revoked too'],
    'edit.optOutRevokes': ['참여를 끄고 저장하면 이 알람의 원격 해제·스누즈 받기 허용도 철회돼요. 다시 참여해도 되살아나지 않아요.', 'Saving with participation off also revokes remote dismiss/snooze permission for this alarm. Rejoining won’t restore it.'],
    'web.joinOffRevoked': ['참여를 껐어요 · 원격 받기 허용도 철회했어요', 'Participation off · remote permission revoked too'],
    'gn.display': ['내 표시 이름 (계정)', 'Your display name (account)'], 'gn.displayHint': ['모든 그룹에 같은 이름으로 보여요. 여기서 바꾸면 내가 속한 모든 그룹에서 바뀌어요.', 'It’s the same name in every group. Changing it here updates it in all your groups.'], 'gn.startsWith': ['만들면 이렇게 시작해요', 'It starts like this'],
    'gn.rule1': ['나는 소유자 · 관리자를 지정할 수 있어요', 'You’re the owner and can appoint admins'], 'gn.rule2': ['멤버의 알람 참여는 알람마다 기본 꺼짐', 'Members’ participation is off for each alarm by default'],
    'gn.rule3': ['응답 공개는 멤버마다 기본 꺼짐', 'Sharing responses is off for everyone by default'], 'gn.rule4': ['원격 해제·스누즈 받기도 알람마다 기본 꺼짐', 'Remote dismiss/snooze is off per alarm by default'],
    'gn.create': ['그룹 만들기', 'Create group'],
    'inv.title': ['초대', 'Invite'], 'inv.meta': ['{name}님이 초대했어요 · 멤버 {n}명 · {d}일 후 만료', 'Invited by {name} · {n} members · expires in {d} days'],
    'inv.shared': ['가입하면 공유되는 것', 'What’s shared if you join'], 'inv.shared1': ['표시 이름 (계정 이름 · 모든 그룹에 같아요)', 'Your display name (account-wide, same in every group)'], 'inv.shared2': ['어떤 알람에 참여하는지', 'Which alarms you join'],
    'inv.shared3': ['해제·스누즈 현황은 내가 공개를 켤 때만 · 기본 꺼짐', 'Dismiss/snooze status only if you share · off by default'], 'inv.shared4': ['다른 멤버가 내 알람을 멈추는 것은 알람마다 따로 동의 · 기본 꺼짐', 'Others stopping your alarm needs consent per alarm · off by default'],
    'inv.display': ['내 표시 이름 (계정)', 'Your display name (account)'], 'inv.displayPh': ['예: 지윤', 'e.g. Jiyun'], 'inv.alarmsN': ['이 그룹의 알람 {n}개', '{n} alarms in this group'],
    'inv.noRingYet': ['가입해도 울리지 않아요', 'Joining won’t ring them'], 'inv.startsOff': ['꺼진 채 시작', 'Starts off'], 'inv.join': ['가입하기', 'Join'], 'inv.loginJoin': ['로그인하고 가입하기 (만 16세 이상)', 'Sign in and join (16+)'],
    'inv.decline': ['거절', 'Decline'], 'inv.declined': ['초대를 거절했어요', 'Invite declined'], 'inv.needName': ['표시 이름을 입력해 주세요', 'Please enter a display name'],
    'inv.chooseTitle': ['참여할 알람 고르기', 'Choose alarms to join'], 'inv.joined': ['{name}에 가입했어요', 'You joined {name}'], 'inv.joinedSub': ['모든 알람이 꺼진 채로 시작해요. 원하는 것만 켜세요.', 'Every alarm starts off. Turn on only the ones you want.'],
    'inv.willRing': ['내 기기에 예약', 'scheduled on my devices'], 'inv.wontRing': ['울리지 않음', 'won’t ring'],

    /* 설정 */
    'set.title': ['계정·설정', 'Account & settings'], 'set.outBody': ['로그인하지 않아도 이 기기의 알람은 그대로 울려요. 여러 기기와 그룹을 쓰려면 계정이 필요해요.', 'Alarms on this device ring without signing in. An account is needed for multiple devices and groups.'],
    'set.display': ['언어와 표시', 'Language & display'], 'set.lang': ['언어', 'Language'], 'set.timeFmt': ['시간 형식', 'Time format'], 'set.h24': ['24시간', '24-hour'], 'set.h12': ['12시간', '12-hour'],
    'set.tz': ['기본 시간대', 'Default time zone'], 'set.theme': ['테마', 'Theme'], 'set.themeSky': ['하늘 따라', 'Follow sky'], 'set.themeDark': ['항상 어둡게', 'Always dark'],
    'set.themeSkySub': ['아침에는 밝게, 그 밖에는 어둡게', 'Light in the morning, dark otherwise'], 'set.themeDarkSub': ['아침에도 어두운 하늘', 'A dark sky even in the morning'],
    'set.langNote': ['언어·시간 형식을 바꿔도 알람 시각과 회차는 바뀌지 않아요. 지역 형식(날짜·주 시작)은 시스템 설정을 따라요.', 'Changing language or format never changes alarm times. Regional formats follow system settings.'],
    'set.devRing': ['기기와 울림', 'Devices & ringing'], 'set.devices': ['기기', 'Devices'], 'set.ready': ['울림 준비 상태', 'Ring readiness'],
    'set.share': ['그룹 응답 공개', 'Sharing responses'], 'set.shareIn': ['{name}에 내 응답 공개', 'Share my responses in {name}'], 'set.defaultOff': ['기본 꺼짐', 'Off by default'],
    'set.remote': ['원격 해제·스누즈 받기', 'Remote dismiss & snooze I allow'], 'set.remoteFrom': ['다른 멤버에게서 받기', 'from other members'],
    'set.remoteNone': ['허용한 알람이 없어요', 'Not allowed on any alarm'], 'set.remoteNoneSub': ['모든 알람이 ‘내 기기만’으로 동작해요', 'All alarms work on “my devices only”'],
    'set.revokeNote': ['철회하면 이 기기는 바로 막아요. 꺼져 있는 기기에는 연결된 뒤에 전달되고, 그 전에 도착한 명령은 막을 수 없어요.', 'Revoking blocks it here right away. Offline devices learn when they reconnect; commands that arrived earlier can’t be undone.'],
    'set.data': ['내 데이터', 'My data'], 'set.support': ['운영자·문의', 'Operator & contact'], 'set.operator': ['운영자', 'Operator'], 'set.operatorVal': ['개인 개발자 운영 · 이름은 출시 전 입력', 'Run by an individual developer · name added before launch'],
    'set.contact': ['문의 이메일', 'Contact email'], 'set.policy': ['개인정보 처리방침', 'Privacy policy'], 'set.tbd': ['출시 전 입력', 'Added before launch'],
    'set.logout': ['로그아웃', 'Sign out'], 'set.loggedOut': ['로그아웃했어요 · 계정 알람 예약을 이 기기에서 지웠어요', 'Signed out · account alarms removed from this device'], 'set.version': ['디자인 최종 시안', 'final design prototype'],
    'lang.ko': ['한국어', 'Korean'], 'lang.en': ['English', 'English'], 'lang.native.ko': ['한국어', '한국어 (Korean)'], 'lang.native.en': ['English (영어)', 'English'],
    'lang.note': ['추가 언어는 출시 후예요. 지원하지 않는 언어는 영어로 보여요.', 'More languages come after launch. Unsupported languages fall back to English.'],

    /* 내 데이터·삭제 */
    'data.title': ['내 데이터', 'My data'], 'data.rowSub': ['열람 · JSON 내보내기 · 삭제', 'View · export JSON · delete'],
    'data.local': ['이 기기', 'This device'], 'data.localBody': ['이 기기에만 있는 알람 {a}개 · 기록 {h}건. 서버로 보내지 않아요.', '{a} local-only alarms · {h} records. Never sent to the server.'],
    'data.server': ['계정(서버)', 'Account (server)'], 'data.serverBody': ['알람 {a}개 · 그룹 {g}개 · 기기 {d}대 · 이 기기에 둔 계정 기록 {h}건(로그아웃하면 지워요)', '{a} alarms · {g} groups · {d} devices · {h} account records cached here (removed on sign-out)'],
    'data.export': ['내 정보 내보내기', 'Export my data'], 'data.exportBtn': ['JSON으로 내보내기', 'Export as JSON'],
    'data.inc1': ['내 알람 정의·알람별 내 설정·동의 상태', 'My alarms, per-alarm settings and consents'], 'data.inc2': ['최근 30일 내 응답 기록', 'My responses from the last 30 days'],
    'data.exc1': ['다른 멤버의 응답·푸시 토큰은 넣지 않아요', 'Other members’ responses and push tokens are excluded'], 'data.exported': ['내보냈어요 · 내 정보만 담았어요', 'Exported · only your data'],
    'data.retention': ['기록은 30일, 운영 로그는 14일 뒤 지워져요. 계정 삭제는 7일 안에 서버에서 지워요.', 'History is kept 30 days, ops logs 14 days. Account deletion completes on the server within 7 days.'],
    'data.delete': ['삭제', 'Delete'], 'data.deleteLocal': ['이 기기 데이터 삭제', 'Delete data on this device'], 'data.deleteLocalSub': ['로그인 전 알람과 이 기기 기록', 'Local alarms and this device’s history'],
    'data.deleteAccount': ['계정 삭제', 'Delete account'], 'data.deleteAccountSub': ['다시 로그인해 확인한 뒤 삭제해요', 'Requires signing in again'],
    'dl.title': ['이 기기 데이터를 지울까요?', 'Delete data on this device?'], 'dl.body': ['로그인 전에 만든 알람과 이 기기 기록을 지워요. 예약도 바로 취소돼요. 계정 데이터는 그대로예요.', 'Removes local alarms and this device’s history, and cancels their schedules. Account data stays.'],
    'dl.confirm': ['지우기', 'Delete'], 'dl.toast': ['이 기기 데이터를 지웠어요', 'Deleted data on this device'],
    'del.title': ['계정 삭제', 'Delete account'], 'del.heroTitle': ['계정을 삭제하면', 'If you delete your account'], 'del.heroSub': ['다시 로그인해 본인인지 확인한 뒤 시작해요.', 'We’ll ask you to sign in again first.'],
    'del.what1': ['로그인·기기·그룹 접근이 바로 끊겨요', 'Sign-in, devices and group access end right away'], 'del.what2': ['이 기기의 계정 알람 예약을 바로 지워요 · 로그인 전 알람은 남아요', 'Account alarms are removed from this device now · local alarms stay'],
    'del.what3': ['서버 데이터는 7일 안에 지워요 · 그룹 공동 일정은 남고 내 이름·응답만 지워요', 'Server data is deleted within 7 days · group schedules stay, your name and responses go'],
    'del.what4': ['꺼져 있는 기기의 예약은 연결된 뒤에 정리돼요', 'Offline devices are cleaned up when they reconnect'],
    'del.ownedGroups': ['내가 소유한 그룹', 'Groups you own'], 'del.toSuccessor': ['소유권이 {name}님에게 넘어가요. 다른 사람을 고를까요?', 'Ownership goes to {name}. Pick someone else?'],
    'del.toPicked': ['소유권이 {name}님에게 넘어가요 (내가 고름)', 'Ownership goes to {name} (your pick)'],
    'del.archive': ['넘겨받을 멤버가 없어 보관되고 앞으로 울림이 취소돼요', 'No one to take over · archived, upcoming alarms cancelled'],
    'del.archiveCanPick': ['자동으로 넘겨받을 멤버가 없어 그대로 두면 보관돼요. 직접 고를 수 있어요.', 'No one qualifies automatically, so it will be archived unless you pick someone.'],
    'del.pick': ['고르기', 'Pick'], 'del.change': ['바꾸기', 'Change'], 'del.pickA11y': ['{name} 새 소유자 고르기', 'Pick the new owner of {name}'],
    'del.picked': ['{group} 그룹은 {name}님에게 넘어가요', '{group} goes to {name}'],
    'del.noBlock': ['고르지 않으면 관리자 → 멤버 가입 순으로 자동으로 넘어가요. 소유한 그룹 때문에 계정 삭제가 막히지는 않아요.', 'If you don’t pick, it passes to admins first, then members, by join date. Owning a group never blocks deletion.'], 'del.exportFirst': ['먼저 내보내기', 'Export first'], 'del.reauthGo': ['Google로 다시 확인하고 삭제', 'Confirm with Google and delete'],
    'reauth.title': ['본인 확인', 'Confirm it’s you'], 'reauth.body': ['계정을 삭제하려면 Google 계정으로 다시 확인해요.', 'To delete your account, confirm with your Google account again.'],
    'del.statusTitle': ['계정 삭제 진행 상태', 'Account deletion status'],
    'del.s1': ['삭제 요청 접수', 'Request received'], 'del.s1Sub': ['지금', 'just now'], 'del.s2': ['로그인 세션·기기·그룹 접근 철회', 'Sessions, devices and group access revoked'], 'del.s2Sub': ['완료', 'done'],
    'del.s3': ['서버 데이터 삭제', 'Server data deleted'], 'del.s3Sub': ['진행 중 · 7일 이내', 'in progress · within 7 days'], 'del.s4': ['꺼져 있던 기기의 예약 정리', 'Offline devices cleaned up'], 'del.s4Sub': ['연결되면 진행', 'when they reconnect'],
    'del.splitB': ['서버 삭제와 기기 정리는 따로 진행돼요. ', 'Server deletion and device cleanup are separate. '], 'del.split': ['꺼져 있는 기기의 예약은 원격으로 즉시 지울 수 없어 연결된 뒤에 지워져요.', 'Schedules on offline devices can’t be removed remotely right away; they go when the device reconnects.'],
    'del.webToo': ['진행 상태는 이 화면에서만 볼 수 있어요. 삭제 중인 계정으로는 웹에서도 로그인할 수 없고, 화면을 닫아도 삭제는 계속 진행돼요. 문의 이메일은 출시 전 입력.', 'You can see the progress only on this screen. An account being deleted can’t sign in, on the web either, and deletion continues if you close it. Contact email added before launch.'],
    'del.doneToast': ['계정 삭제를 시작했어요 · 이 기기는 로그인 전 상태예요', 'Deletion started · this device is now signed out'],

    /* 기기 */
    'dev.this': ['이 기기', 'this device'], 'dev.count': ['알람 받을 기기 {n}/{max}대', '{n} of {max} alarm devices'], 'dev.countLabel': ['알람 받을 기기', 'alarm devices'],
    'dev.webName': ['웹 브라우저', 'Web browser'], 'dev.webNever': ['보조 알람 · 탭이 열려 있을 때만', 'Backup alarm · only while the tab is open'], 'dev.notAlarm': ['{n}대에 안 셈', 'Not counted toward {n}'],
    'dev.limitTitle': ['이 기기에서 받으려면 하나를 꺼 주세요', 'Turn one off to use this device'],
    'dev.limitBody': ['알람 받을 기기는 지금 플랜에서 {n}대까지예요. 자동으로 빼지 않으니 아래에서 직접 하나를 꺼 주세요.', 'Your plan allows {n} alarm devices. Nothing is removed automatically—turn one off below.'],
    'dev.useThis': ['이 기기에서 알람 받기', 'Receive alarms on this device'], 'dev.readyThis': ['이 기기는 아직 알람을 받지 않아요.', 'This device doesn’t receive alarms yet.'],
    'dev.thisOn': ['{name}에서 알람을 받아요', '{name} now receives alarms'], 'dev.receiveA11y': ['{name} 알람 받기', 'Receive alarms on {name}'],
    'dev.onToast': ['{name}에서 알람을 받아요 · 예약을 보내는 중', '{name} receives alarms · sending schedules'], 'dev.offToast': ['{name}에서는 알람을 받지 않아요', '{name} no longer receives alarms'],
    'plan.freeLine': ['무료 플랜 · 알람 받을 기기 {devices}대 · 울리는 브라우저 {ringers}개 · 웹 로그인 {sessions}개', 'Free plan · alarm devices: {devices} · ringing browsers: {ringers} · web sign-ins: {sessions}'],
    'dev.overBody': ['지금 {n}대가 알람을 받고 있어요(이 플랜은 {max}대). 그대로 두지만, 새 기기를 켜려면 {max}대보다 적게 줄여 주세요.', 'You have {n} devices receiving alarms (your plan allows {max}). They stay on, but to turn on a new one, go below {max} first.'],
    'dev.ringerOn': ['보조 울림 켜짐', 'Backup ringing on'], 'dev.ringerOff': ['울림 끄기', 'Stop ringing'], 'dev.ringerOffA11y': ['{name}에서 보조 울림 끄기', 'Stop backup ringing in {name}'],
    'dev.ringerOffToast': ['{name}에서는 연결돼 있으면 곧, 아니면 다음에 연결될 때부터 울리지 않아요', '{name} stops ringing shortly if it’s connected, or once it next connects'],
    'dev.failedN': ['실패 {n}개', '{n} failed'], 'dev.inactive90': ['90일 동안 접속하지 않은 기기는 알람 받기가 꺼져요.', 'Devices inactive for 90 days stop receiving alarms.'],
    'lim.devTitle': ['알람 받을 기기는 {n}대까지예요', 'Up to {n} alarm devices'], 'lim.devBody': ['새 기기를 켜기 전에 다른 기기를 꺼 주세요. 자동으로 빼지 않아요.', 'Turn another device off first. We never remove one automatically.'],
    'lim.grpTitle': ['그룹은 10개까지예요', 'Up to 10 groups'], 'lim.grpBody': ['다른 그룹에서 나간 뒤 다시 시도해 주세요.', 'Leave another group and try again.'],
    'st.queued': ['저장 대기', 'Queued'], 'st.saved': ['서버 저장', 'Saved'], 'st.delivered': ['전달됨', 'Delivered'], 'st.applied': ['적용됨', 'Applied'], 'st.failed': ['실패', 'Failed'], 'st.off': ['꺼짐', 'Off'],
    'st.d.queued': ['오프라인 · 연결되면 보내요', 'offline · sends on reconnect'], 'st.d.saved': ['서버가 받았어요', 'the server has it'], 'st.d.delivered': ['기기가 받았어요', 'the device received it'],
    'st.d.applied': ['기기에 예약을 마쳤어요', 'scheduled on the device'], 'st.d.failed': ['예약하지 못했어요 · 다시 보내기', 'couldn’t schedule · resend'], 'st.d.off': ['받지 않음·참여 안 함', 'not receiving or not joined'],
    'st.legend': ['적용 상태 읽는 법', 'Reading apply status'], 'st.notRing': ['적용됨 ≠ 울림', 'Applied ≠ rang'],
    'st.notRingLong': ['적용됨은 그 기기에 예약을 마쳤다는 뜻이지 울렸다는 뜻이 아니에요. 실제로 들리는지는 시험 울림으로 확인해요.', 'Applied means the device scheduled it—not that it rang. Use a test to confirm you can hear it.'],
    'st.failedWhy': ['이 기기에서 예약하지 못했어요(오래된 버전·권한).', 'This device couldn’t schedule it (old version or permission).'], 'st.resend': ['다시 보내기', 'Resend'],
    'notif.title': ['{app}에서 알림을 보내도록 허용할까요?', 'Allow {app} to send you notifications?'], 'notif.body': ['울림 화면과 스누즈 알림에 필요해요. (Android 시스템 대화상자 모사)', 'Needed for the alarm screen and snooze notices. (Android system dialog mock)'],
    'notif.allow': ['허용', 'Allow'], 'notif.deny': ['허용 안함', 'Don’t allow'], 'notif.okToast': ['알림을 허용했어요', 'Notifications allowed'], 'notif.noToast': ['알림이 꺼져 있어요 · 울림 화면이 안 보일 수 있어요', 'Notifications off · the alarm screen may not show'],
    'heard.title': ['실제로 소리가 들렸나요?', 'Did you actually hear it?'], 'heard.body': ['들렸다고 답한 경우에만 ‘시험 성공’으로 기록해요.', 'We only record a successful test if you say you heard it.'],
    'heard.yes': ['네, 들렸어요', 'Yes, I heard it'], 'heard.no': ['아니요, 안 들렸어요', 'No, I didn’t'], 'heard.okToast': ['좋아요 · 실제로 들린 것을 기록했어요', 'Great · recorded that you heard it'], 'heard.noToast': ['음량·방해 금지·배터리 설정을 확인해 보세요', 'Check volume, Do Not Disturb and battery settings'],
    'da.title': ['‘{name}’을 삭제할까요?', 'Delete “{name}”?'], 'da.body': ['앞으로 울릴 회차가 모두 사라져요. 기록은 남아요.', 'All upcoming rings are removed. History stays.'],
    'da.bodyGroup': ['그룹 알람을 삭제하면 모든 멤버의 다음 회차부터 사라져요. 지금 울리는 알람은 각자 직접 멈춰요.', 'Deleting a group alarm removes it for every member from the next ring. Alarms ringing now are stopped by each person.'],
    'da.confirm': ['삭제', 'Delete'], 'da.toast': ['삭제했어요', 'Deleted'],
    'dc.title': ['변경 사항을 버릴까요?', 'Discard changes?'], 'dc.body': ['저장하지 않은 변경은 사라져요.', 'Unsaved changes will be lost.'], 'dc.keep': ['계속 편집', 'Keep editing'], 'dc.discard': ['버리기', 'Discard'],

    /* 웹 */
    'web.bannerB': ['이 브라우저는 탭이 열려 있을 때만 보조로 울려요. ', 'This browser rings only while its tab is open — as a backup. '],
    'web.banner': ['탭을 닫거나 브라우저가 탭을 잠재우거나 PC가 잠들면 울리지 않아요 · 휴대폰 알람을 함께 쓰세요.', 'Closing the tab, tab sleeping or PC sleep stops it · keep your phone alarm on too.'],
    'web.menu': ['관리 메뉴', 'Admin menu'], 'web.nav.schedules': ['일정', 'Schedules'], 'web.nav.groups': ['그룹', 'Groups'], 'web.nav.devices': ['기기', 'Devices'], 'web.nav.account': ['계정·데이터', 'Account & data'],
    'web.loginTitle': ['{app} 웹 관리', '{app} web admin'], 'web.loginBody': ['계정은 만 16세 이상만 쓸 수 있어요. 생년월일이나 신분증은 묻지 않아요.', 'Accounts are for people 16+. We never ask your birthday or ID.'],
    'web.sessionReplaced': ['다른 브라우저에서 로그인해서 이 브라우저는 로그아웃됐어요. 여기서 다시 로그인하면 그 브라우저가 로그아웃돼요.', 'You signed in on another browser, so this one was signed out. Signing in here again signs that browser out.'],
    'wso.loginNote': ['무료 플랜은 웹 로그인이 {n}곳까지예요. 넘으면 먼저 로그인한 다른 브라우저가 로그아웃돼요.', 'Free plan web sign-ins: {n}. Beyond that, the browser that signed in first is signed out.'],
    'wso.replaced': ['이전 브라우저({name})에서 로그아웃됐어요.', 'Your previous browser ({name}) was signed out.'],
    'wso.replacedAnon': ['다른 브라우저에서 로그아웃됐어요.', 'Another browser was signed out.'],
    'wso.replacedRinger': ['그 브라우저의 보조 울림도 꺼졌어요.', 'Its backup ringing is off too.'],
    'wso.body': ['지금 플랜은 웹 로그인이 {n}개예요. 새 브라우저에서 로그인하면 이전 브라우저는 로그아웃되고, 그 브라우저의 보조 울림도 꺼져요.', 'Your plan limits web sign-ins to {n}. Signing in on a new browser signs out the previous one and turns off its backup ringing.'],
    'web.signup.title': ['이 Google 계정으로 {app} 계정을 만들까요?', 'Create a {app} account with this Google account?'],
    'web.signup.body': ['이 Google 계정으로 만든 계정이 아직 없어요. 여기서 만들면 휴대폰 앱에서도 같은 Google 계정으로 로그인할 수 있어요.', 'There’s no account for this Google account yet. Create it here, then sign in with the same Google account in the phone app.'],
    'web.signup.policy': ['계정을 만들면 이용약관과 개인정보처리방침에 동의하는 거예요.', 'By creating an account, you agree to the Terms and the Privacy Policy.'],
    'web.signup.create': ['계정 만들기', 'Create account'], 'web.signup.done': ['계정을 만들었어요', 'Account created'],
    'web.age': ['만 16세 이상이에요', 'I’m 16 or older'], 'web.google': ['Google로 계속 (시안)', 'Continue with Google (mock)'], 'web.googleNote': ['실제 서비스는 공식 Google 로그인 버튼을 써요.', 'The real service uses the official Google button.'],
    'web.sched': ['일정', 'Schedules'], 'web.schedSub': ['다음 울림은 서버가 계산한 값이에요 · 표시 {zone} · {fmtName}', 'Next rings are calculated by the server · shown in {zone} · {fmtName}'],
    'web.viewLabel': ['보기', 'View'], 'web.viewTable': ['표', 'Table'], 'web.viewCal': ['캘린더', 'Calendar'], 'web.newPersonal': ['새 개인 일정', 'New personal alarm'],
    'web.col.time': ['시각', 'Time'], 'web.col.name': ['이름', 'Name'], 'web.col.next': ['다음 울림', 'Next ring'], 'web.col.apply': ['기기 적용', 'Device status'], 'web.col.onJoin': ['켜기 · 내 참여', 'On · joined'],
    'web.col.open': ['열기', 'Open'], 'web.col.device': ['기기', 'Device'], 'web.col.receive': ['알람 받기', 'Receives'], 'web.col.seen': ['마지막 접속', 'Last seen'],
    'web.open': ['열기', 'Open'], 'web.openA11y': ['{name} 사이드 피크로 열기', 'Open {name} in side peek'],
    'web.on': ['켰어요 · Android 기기에 보내는 중', 'On · sending to Android devices'], 'web.off': ['껐어요 · Android 기기에 보내는 중', 'Off · sending to Android devices'],
    'web.joinOn': ['참여를 켰어요 · Android 기기에 보내는 중', 'Joined · sending to Android devices'], 'web.joinOff': ['참여를 껐어요 · Android 기기에 보내는 중', 'Left · sending to Android devices'],
    'web.localHidden': ['이 기기에만 저장된 로컬 알람 {n}개는 서버에 없어 웹에 보이지 않아요.', '{n} local-only alarms aren’t on the server, so the web can’t show them.'],
    'web.can': ['웹에서 할 수 있는 것', 'What the web can do'], 'web.can1': ['일정 만들기·수정, 켜기와 그룹 알람 참여', 'Create and edit schedules, turn on, join group alarms'],
    'web.can2': ['그룹 응답 현황 보기(공개한 멤버만)', 'See group status (public members only)'], 'web.can3': ['기기 수신 설정, 계정·데이터 관리, 이 브라우저에서 보조 울림(내 해제·스누즈 포함)', 'Device settings, account & data, backup ringing here (with my own dismiss/snooze)'],
    'web.cannot': ['웹에서 할 수 없는 것', 'What the web can’t do'], 'web.cannot1': ['그룹 전체 해제·스누즈 — Android 앱에서만', 'Group-wide dismiss/snooze — Android app only'], 'web.cannot2': ['정시 보장 — 탭을 닫거나 PC가 잠들면 울리지 않아요', 'On-time guarantee — no ringing once the tab closes or the PC sleeps'],
    'web.calA11y': ['이번 주 일정', 'This week'], 'web.weekOf': ['{from} – {to}', '{from} – {to}'], 'web.showOff': ['꺼진 일정도 보기', 'Show alarms that are off'],
    'web.calNote': ['{zone} 시간 기준 · 다른 시간대 알람은 날짜가 넘어갈 수 있어요(서버 계산).', 'Shown in {zone} time · alarms in other zones can land on another day (server-calculated).'],
    'web.peekA11y': ['일정 사이드 피크', 'Schedule side peek'], 'web.peekClose': ['사이드 피크 닫기', 'Close side peek'],
    'web.p.time': ['시각', 'Time'], 'web.p.repeat': ['반복', 'Repeat'], 'web.p.remoteNone': ['받지 않음', 'None'],
    'web.p.next': ['다음 울림', 'Next rings'], 'web.p.devices': ['기기별 적용', 'On each device'], 'web.p.name': ['표시 이름', 'Display name'], 'web.p.email': ['이메일', 'Email'],
    'web.onlyAdmin': ['일정은 그룹 관리자만 바꿀 수 있어요', 'Only group admins can change the schedule'], 'web.appOnly': ['범위는 Android 앱에서 바꿔요. 원격 받기는 여기서 끄기만 할 수 있고, 켜기는 Android 앱에서 위험 설명을 확인한 뒤에 해요.', 'Change scopes in the Android app. Here you can only turn remote control off; turning it on happens in the Android app after the risk notice.'],
    'web.p.remoteOf': ['원격 {what} 받기', 'Receive remote {what}'], 'web.p.allowed': ['허용함', 'Allowed'], 'web.onInApp': ['켜기는 앱에서', 'turn on in the app'],
    'web.revoke': ['끄기', 'Turn off'], 'web.revokeA11y': ['원격 {what} 받기 허용 끄기', 'Turn off receiving remote {what}'],
    'web.revokedToast': ['원격 {what} 받기를 껐어요 · 대기 중 원격 {what} {n}건 무효 · 내 기기에 알려요', 'Remote {what} turned off · {n} waiting voided · your devices are notified'],
    'web.delAuto': ['자동 · {name}', 'Automatic · {name}'], 'web.delAutoNone': ['자동 · 받을 사람 없음(보관)', 'Automatic · no one (archived)'],
    'web.serverCalc': ['서버가 계산한 값이에요. 웹은 회차를 계산하지 않아요.', 'Calculated by the server; the web never computes alarms.'],
    'web.saveHint': ['저장하면 rev {rev}로 내 기기에 보내요', 'Saving sends rev {rev} to your devices'], 'web.saveHintNew': ['저장하면 내 Android 기기에 보내요', 'Saving sends it to your Android devices'],
    'web.savedToast': ['저장했어요 · Android 기기에 보내는 중', 'Saved · sending to Android devices'],
    'web.groups': ['그룹', 'Groups'], 'web.groupsSub': ['응답 현황은 조회 전용이에요. 공개를 켠 멤버만 보여요.', 'Status is read-only and shows only members who share.'],
    'web.noGroups': ['가입한 그룹이 없어요. 받은 초대 링크를 열면 여기서도 가입할 수 있어요.', 'No groups yet. Open an invite link you received to join here too.'], 'web.groupTabs': ['그룹 보기', 'Group views'],
    'web.gt.status': ['현황', 'Status'], 'web.gt.members': ['멤버와 권한', 'Members & roles'], 'web.gt.alarms': ['알람', 'Alarms'],
    'web.noOcc': ['아직 회차 기록이 없어요.', 'No occurrences yet.'], 'web.readOnly': ['조회 전용', 'read-only'], 'web.noActions': ['웹에서는 그룹 해제·스누즈를 보낼 수 없어요.', 'You can’t send group dismiss or snooze from the web.'],
    'web.mc.member': ['멤버', 'Member'], 'web.mc.role': ['역할', 'Role'], 'web.mc.joined': ['내 참여', 'My participation'],
    'web.joinPrivate': ['다른 멤버의 참여 여부는 표에 넣지 않아요(그룹 현황에서 공개 멤버만).', 'Other members’ participation isn’t listed here (status shows public members only).'],
    'web.thisBrowser': ['이 브라우저', 'this browser'], 'web.accountSub': ['웹에서도 열람·내보내기·계정 삭제를 할 수 있어요(앱 없이도).', 'View, export and delete your account on the web too—no app needed.'],
    'web.delPath': ['다시 로그인해 확인한 뒤 삭제를 시작하고, 진행 상태를 이 페이지에서 볼 수 있어요.', 'Sign in again to start deletion, then follow its progress here.'],
    'web.delBody': ['Google로 다시 확인한 뒤 삭제가 시작돼요. 서버 데이터는 7일 안에 지워지고, 꺼져 있는 기기는 연결된 뒤 정리돼요.', 'Deletion starts after you confirm with Google. Server data is deleted within 7 days; offline devices clean up when they reconnect.'],
    'web.delToast': ['시연: 재인증 단계로 이동해요', 'Demo: moving to re-authentication'],
    /* 리뷰 반영: 동의 철회 즉시·오프라인 초안·동시 울림·전달 상태·지역 형식·내보내기 작업 */
    'consent.pendingLine': ['나를 대상으로 대기 중인 원격 {what} {n}건 — 끄면 바로 무효화돼요', '{n} remote {what} waiting for you — turning this off voids it now'],
    'consent.revokedLine': ['철회됨 · 이 기기는 즉시 차단 · 대기 중 원격 {what} {n}건 무효화', 'Revoked · blocked here now · {n} waiting remote {what} voided'],
    'consent.revokeSync.queued': ['오프라인 · 서버와 내 다른 기기에는 연결되면 반영(그 전에 도착한 명령은 막을 수 없어요)', 'Offline · server and your other devices update when you reconnect (commands that arrived earlier can’t be stopped)'],
    'consent.revokeSync.saved': ['서버 반영 · 내 다른 기기에 보내는 중', 'Saved on the server · sending to your other devices'],
    'consent.revokeSync.applied': ['서버·내 다른 기기에 반영됨', 'Applied on the server and your devices'],
    'consent.revokeRule': ['허용은 위험 확인 뒤 저장해야 적용돼요. 끄기(철회)는 저장하지 않아도 바로 적용되고, 편집을 버려도 되돌아가지 않아요.', 'Allowing takes effect after the risk check and Save. Turning it off (revoking) applies at once, even if you discard the edit.'],
    'consent.revokedNow': ['철회했어요 · 이 기기는 바로 막았고 대기 중 원격 {what} {n}건을 무효화했어요', 'Revoked · blocked here now and voided {n} waiting remote {what}'],
    'consent.revokedOffline': ['철회했어요 · 이 기기는 바로 막았어요(원격 {what} {n}건 무효화) · 다른 기기는 연결되면 반영', 'Revoked · blocked here ({n} remote {what} voided) · other devices update on reconnect'],
    'consent.draftOff': ['꺼 두었어요 · 아직 허용한 적이 없어 바뀐 것은 없어요', 'Turned off · it was never allowed, so nothing changed'],
    'draft.editingB': ['보내기 대기 초안을 편집 중이에요. ', 'Editing an unsent draft. '], 'draft.editing': ['확정 일정은 {time} (rev {rev})이고, 연결될 때까지 그대로 울려요.', 'The confirmed schedule is {time} (rev {rev}) and keeps ringing until you reconnect.'],
    'draft.drop': ['초안 버리기', 'Discard draft'], 'draft.dropped': ['초안을 버렸어요 · 확정 일정 그대로예요', 'Draft discarded · the confirmed schedule stays'],
    'draft.offlineB': ['오프라인이에요. ', 'You’re offline. '], 'draft.offline': ['그룹 일정을 바꿔 저장하면 ‘보내기 대기 초안’으로만 보관하고, 확정 일정은 그대로 울려요(멤버에게 공유되지 않음).', 'Saving a group schedule change keeps it as an unsent draft; the confirmed schedule keeps ringing (not shared).'],
    'draft.res': ['그룹 일정 변경({time})을\n보내기 대기 중이에요', 'Group change ({time})\nis waiting to send'], 'draft.resNew': ['새 그룹 알람({time})을\n보내기 대기 중이에요', 'New group alarm ({time})\nis waiting to send'],
    'draft.resKeep': ['연결될 때까지 확정 일정 {time} (rev {rev})으로 울려요', 'Until then it rings at the confirmed {time} (rev {rev})'],
    'draft.resNewSub': ['연결되면 그룹에 만들어요 · 그 전에는 울리지 않아요', 'It’s created in the group when you reconnect · it won’t ring before then'],
    'draft.resNotShared': ['멤버에게는 아직 공유되지 않았어요', 'Members haven’t received it yet'], 'draft.whenOnline': ['연결되면 보내요', 'sends when online'],
    'draft.resFoot': ['서버가 그 사이 바뀌었으면 보내기 전에 비교 화면이 떠요.', 'If the server changed meanwhile, you’ll compare before sending.'],
    'draft.sent': ['보내기 대기 초안 {n}개를 보냈어요', 'Sent {n} waiting draft(s)'],
    'badge.draftDef': ['보내기 대기 초안 · {time}', 'Unsent draft · {time}'], 'badge.draftNew': ['보내기 대기 · 아직 울리지 않음', 'Waiting to send · not ringing yet'],
    'cf.mineDraft': ['내 오프라인 초안은 rev {rev}에서 시작했어요 · 서버 응답 409', 'Your offline draft started from rev {rev} · server replied 409'],
    'ring.groupSnzLimit': ['원격 스누즈는 받는 사람마다 회차당 최대 2번이고, 이미 다 받았거나 스누즈 중인 사람에겐 적용되지 않아요. 결과는 공개한 멤버 것만 보여요.', 'Remote snooze reaches each person at most 2 times per alarm and skips anyone already snoozed or out of remote snoozes. Only public members’ results are shown.'],
    'ring.whenOnline': ['연결되면 그룹에', 'group when online'], 'ring.nextStill': ['‘{name}’은 아직 울리고 있어요', '“{name}” is still ringing'],
    'toast.snoozeGroupOnline': ['{min}분 뒤 다시 울려요 · 그룹 스누즈를 서버에 보냈어요(받을 수 있는 동의 멤버에게만)', 'Rings again in {min} min · group snooze sent to the server (eligible consenting members only)'],
    'toast.snoozeGroupOffline': ['이 기기는 {min}분 뒤 다시 울려요 · 그룹에는 연결되면 보내요(2분 지나면 보내지 않음)', 'Rings again here in {min} min · the group is told when you reconnect (not after 2 minutes)'],
    'hist.kickerLocal': ['최근 7일 · 이 기기', 'Last 7 days · this device'],
    'deliv.accepted': ['그룹 전송: 서버 수락', 'group: accepted by server'], 'deliv.pending': ['그룹 전송: 연결되면', 'group: sends when online'], 'deliv.expired': ['그룹 전송: 2분이 지나 보내지 않음', 'group: not sent (over 2 minutes)'],
    'set.region': ['지역 형식', 'Regional format'], 'set.week': ['주 시작 요일', 'First day of week'],
    'region.auto': ['언어 기본값', 'Language default'], 'region.ko-KR': ['대한민국', 'South Korea'], 'region.en-US': ['미국', 'United States'], 'region.en-GB': ['영국', 'United Kingdom'], 'region.de-DE': ['독일', 'Germany'],
    'region.help': ['날짜 표기와 지역 기본 주 시작 요일만 바뀌어요. 언어·알람 시각·시간대는 그대로예요.', 'Only date style and the region’s default first day change. Language, alarm times and time zones stay the same.'],
    'week.auto': ['지역 기본값 ({day})', 'Regional default ({day})'], 'week.help': ['반복 요일·캘린더의 첫 칸이 바뀌어요. 알람이 울리는 요일은 그대로예요.', 'Changes the first column of repeat days and calendars. Ring days don’t change.'],
    'week.startsOn': ['{day} 시작', 'starts {day}'],
    'reauth.bodyExport': ['내 정보를 내보내려면 Google 계정으로 다시 확인해요. 파일은 내 정보만 담고, 다운로드 링크는 15분 동안만 유효해요.', 'To export your data, confirm with your Google account again. The file holds only your data, and the download link works for 15 minutes.'],
    'data.exportLocalBtn': ['이 기기 데이터 JSON으로 내보내기', 'Export this device’s data as JSON'], 'data.exportedLocal': ['이 기기 데이터를 내보냈어요 · 서버를 거치지 않았어요', 'Exported this device’s data · no server involved'],
    'exp.preparing': ['처리 중 · 내 정보만 모으는 중이에요', 'Processing · gathering only your data'],
    'exp.ready': ['완료 · 파일을 받았어요(링크 15분 유효)', 'Done · file downloaded (link valid 15 min)'], 'exp.readyLocal': ['완료 · 이 기기 데이터 파일을 받았어요', 'Done · this device’s data downloaded'],
    'exp.failed': ['실패 · 연결을 확인하고 다시 시도해 주세요', 'Failed · check your connection and try again'], 'exp.again': ['다시 받기', 'Download again'], 'exp.retry': ['다시 시도', 'Try again'],
    'web.delSession': ['이 브라우저의 계정 접근을 종료하고 캐시를 지웠어요. 서버 데이터 삭제와 오프라인 기기 정리는 아직 진행 중이에요.', 'Account access in this browser has ended and its cache is cleared. Server deletion and offline device cleanup are still in progress.'],
    'web.offlineSave': ['오프라인에서는 웹 일정을 저장할 수 없어요. 입력은 이 편집기에 남아 있어요. 연결 후 다시 저장하세요.', 'Web schedules cannot be saved offline. Your input remains in this editor. Reconnect and save again.'],
    'save.needConnection': ['연결 후 최신 일정과 다시 비교해 저장하세요.', 'Reconnect to compare with the latest schedule and save.'],
    'del.failed': ['삭제 요청 접수 실패', 'Deletion request failed'],
    'del.failedBody': ['접수되지 않았어요. 계정 접근과 데이터는 그대로예요. 연결 후 재인증하고 다시 요청하세요.', 'The request was not accepted. Account access and data are unchanged. Reconnect, verify your identity and try again.'],
    'dev.localOnly': ['이 설치의 정보만 보여요. 계정 기기 목록은 로그인 후 확인할 수 있어요.', 'Only this installation is shown. Sign in to view account devices.'],
    'exp.expired': ['링크가 만료됐어요. 다시 인증해 새 파일을 요청하세요.', 'This link has expired. Verify your identity to request a new file.'],
    'exp.reauth': ['다시 인증', 'Verify again'],
    'web.delSignOut': ['확인 · 로그아웃', 'OK · sign out'],

    /* 웹 보조 울림(PRD 개정 7, W-D1~W-D10) */
    'web.bannerOut': ['로그인하고 이 브라우저에서 울리기를 켜면 탭이 열려 있는 동안 보조로 울려요.', 'Sign in and turn on ringing here to get a backup alarm while this tab is open.'],
    'web.bannerOffB': ['이 브라우저에서 울리기가 꺼져 있어요. ', 'Ringing in this browser is off. '],
    'web.bannerOff': ['켜면 탭이 열려 있을 때만 보조 알람으로 울려요(기본 꺼짐).', 'Turn it on for a backup alarm while this tab is open (off by default).'],
    'web.bannerDeniedB': ['알림이 차단돼 있어요. ', 'Notifications are blocked. '],
    'web.bannerDenied': ['허용하기 전에는 이 브라우저에서 울리지 않아요.', 'This browser won’t ring until you allow notifications.'],
    'web.bannerMobileB': ['휴대폰 브라우저에서는 울리지 않아요. ', 'Phone browsers don’t ring. '],
    'web.bannerMobile': ['여기서는 관리만 할 수 있어요 · 알람은 {app} 앱에서 받으세요.', 'You can manage things here · get alarms in the {app} app.'],
    'web.ringTurnOn': ['켜기', 'Turn on'], 'wr.howFix': ['고치는 법', 'How to fix'],
    'dev.webAssist': ['보조 알람 · 탭이 열려 있을 때만', 'Backup alarm · only while the tab is open'],
    'dev.webNotCounted': ['웹 브라우저는 보조 알람이라 {n}대에 세지 않아요', 'Web browsers are backup alarms and don’t count toward the {n}'],
    'wr.assist': ['보조 알람', 'Backup alarm'],
    'wr.late': ['{n}분 늦게 울려요 · 브라우저나 PC 상태에 따라 탭이 늦게 깨어날 수 있어요', 'Ringing {n} min late · tabs can wake late depending on the browser or PC'],
    'wr.resumed': ['울리던 다른 탭이 닫혀 이 탭이 이어서 울려요', 'The tab that was ringing closed, so this tab carries on'],
    'wr.again': ['스누즈 뒤 다시 울려요 · {n}번째', 'Ringing again after snooze · #{n}'],
    'wr.snzLeftHere': ['이 브라우저 스누즈 {n}번 남음', '{n} snoozes left in this browser'], 'wr.leftHere': ['{n}번 남음', '{n} left'],
    'wr.soundLockedB': ['소리가 꺼져 있어요. ', 'Sound is off. '],
    'wr.soundLocked': ['눌러서 소리 켜기 — 새로고침할 때마다 한 번 눌러야 해요', 'Click to turn sound on — needed once after every reload'],
    'wr.snoozeA11y': ['스누즈 {min}분, 이 브라우저만, 이 브라우저에서 {n}번 남음', 'Snooze {min} min, this browser only, {n} left in this browser'],
    'wr.scopeHere': ['이 브라우저만', 'This browser only'],
    'wr.phoneStill': ['휴대폰은 따로 울려요 · 휴대폰까지 멈추려면 ‘내 기기 모두’', 'Your phone rings separately · use “All my devices” to stop it too'],
    'wr.phoneMaybe': ['휴대폰도 울리고 있다면 따로 꺼야 해요 · 한 번에 멈추려면 ‘내 기기 모두’', 'If your phone is ringing too, stop it separately · or use “All my devices”'],
    'wr.dismissAllHere': ['모두 해제(이 브라우저만 · {n}개)', 'Dismiss all ({n}, this browser only)'],
    'wr.snoozeAll': ['내 기기 모두 스누즈 {min}분', 'Snooze all my devices · {min} min'],
    'wr.dismissAll': ['내 기기 모두 해제', 'Dismiss on all my devices'],
    'wr.allNote': ['‘내 기기 모두’는 서버를 거쳐 휴대폰도 멈추고 스누즈 횟수(최대 3번)도 서버에서 세요. ‘이 브라우저만’ 스누즈 횟수는 이 브라우저에서만 세요. 그룹 전체 해제·스누즈는 Android 앱에서만 해요.', '“All my devices” goes through the server, stops your phone too and uses the server snooze count (max 3). “This browser only” snoozes are counted in this browser only. Group-wide dismiss/snooze is Android-only.'],
    'wr.allOffline': ['오프라인이라 ‘내 기기 모두’는 보낼 수 없어요(이 브라우저만은 돼요).', 'Offline: “All my devices” can’t be sent (this browser only still works).'],
    'wr.autoStopIn': ['{n}분 뒤 저절로 멈춰요.', 'Stops by itself in {n} min.'],
    'wr.needOnline': ['연결된 뒤에 ‘내 기기 모두’를 보낼 수 있어요 · 이 브라우저만 해제는 지금도 돼요', 'Reconnect to send “All my devices” · dismissing here still works'],
    'wr.dismissedHere': ['이 브라우저에서 해제했어요 · 이번 알람은 여기서 다시 울리지 않아요 · 휴대폰은 따로 울려요', 'Dismissed in this browser · it won’t ring here again this time · your phone rings separately'],
    'wr.dismissedHereMaybe': ['이 브라우저에서 해제했어요 · 이번 알람은 여기서 다시 울리지 않아요 · 휴대폰도 울리고 있다면 따로 꺼야 해요', 'Dismissed in this browser · it won’t ring here again this time · if your phone is ringing too, stop it separately'],
    'wr.dismissedAll': ['이 브라우저에서 {n}개 모두 해제했어요 · 이번 알람은 여기서 다시 울리지 않아요', 'Dismissed all {n} in this browser · they won’t ring here again this time'],
    'wr.snoozedHere': ['이 브라우저만 {min}분 뒤 다시 울려요', 'This browser rings again in {min} min'],
    'wr.snoozedAll': ['내 기기 모두 {min}분 스누즈했어요', 'Snoozed on all my devices for {min} min'],
    'wr.dismissedAllDevices': ['내 기기 모두 해제했어요 · 휴대폰에도 보냈어요', 'Dismissed on all my devices · sent to your phone'],
    'wr.stoppedPhone': ['휴대폰에서 해제해서 이 브라우저도 멈췄어요', 'Dismissed on your phone, so this browser stopped too'],
    'wr.snoozedPhone': ['휴대폰에서 스누즈해서 이 브라우저도 함께 기다려요', 'Snoozed on your phone, so this browser waits too'],
    'wr.stoppedGroup': ['그룹 명령으로 해제돼 이 브라우저도 멈췄어요', 'A group command dismissed it, so this browser stopped too'],
    'wr.snoozedGroup': ['그룹 명령으로 스누즈돼 이 브라우저도 멈췄어요', 'A group command snoozed it, so this browser paused too'],
    'wn.ringA11y': ['알림: {time} {name}. 누르면 이 탭으로 와요', 'Notification: {time} {name}. Click to return to this tab'],
    'wn.missedA11y': ['알림: 이 브라우저에서 놓친 알람 · {time} {name}', 'Notification: missed {time} {name} in this browser'],
    'wn.ringBody': ['알람이 울리고 있어요 · 누르면 이 탭으로 와요', 'Alarm ringing · click to return to this tab'],
    'wn.missedBody': ['이 브라우저에서 놓친 알람이에요(소리 없음)', 'Missed in this browser (silent)'],
    'wr.soundBand': ['이 페이지를 한 번 눌러야 소리가 나요 — 새로고침할 때마다 필요해요. 그 전에는 알림만 떠요.', 'Click this page once to allow sound — needed after every reload. Until then only the notification shows.'],
    'wr.soundOn': ['소리 켜기', 'Turn on sound'],
    'wr.snzBandB': ['{name} · {time}에 다시 울려요.', '{name} · rings again at {time}.'],
    'wr.snzByHere': [' 이 브라우저만 스누즈했어요.', ' Snoozed in this browser only.'],
    'wr.snzByAll': [' 내 기기 모두 스누즈했어요.', ' Snoozed on all my devices.'],
    'wr.snzByPhone': [' 휴대폰에서 스누즈해서 이 브라우저도 함께 기다려요.', ' Snoozed on your phone; this browser waits too.'],
    'wr.snzByGroup': [' 그룹 명령으로 스누즈돼서 이 브라우저도 함께 기다려요.', ' A group command snoozed it; this browser waits too.'],
    'wr.endSnooze': ['스누즈 끝내기', 'End snooze'],
    'wr.missedB': ['이 브라우저에서 놓친 알람 · {time} {name}. ', 'Missed {time} {name} in this browser. '],
    'wr.missed': ['탭이 멈춰 있었거나 PC가 잠들었을 수 있어요. 휴대폰에서 이미 해제한 알람은 여기 뜨지 않아요.', 'The tab may have been paused or the PC asleep. Alarms you already dismissed on your phone don’t show here.'],
    'wrp.title': ['이 브라우저에서 울리기', 'Ring in this browser'],
    'wrp.sub': ['보조 알람 · 탭이 열려 있을 때만(뒤에 있는 탭 포함) · 기본 꺼짐 · 켜면 계정에 등록돼요(울리는 브라우저 수는 플랜별)', 'Backup alarm · only while the tab is open (background tabs too) · off by default · turning it on registers this browser to your account (the number of ringing browsers depends on your plan)'],
    'wrp.mobile': ['휴대폰 브라우저는 뒤로 간 탭을 바로 멈춰서 울림 설정을 두지 않아요. 휴대폰에서는 {app} 앱을 쓰세요.', 'Phone browsers freeze background tabs, so ringing isn’t offered here. Use the {app} app on your phone.'],
    'wrp.offToast': ['이 브라우저에서 울리기를 껐어요', 'Ringing in this browser is off'],
    'wrp.permOk': ['알림 허용됨', 'Notifications allowed'],
    'wrp.soundOk': ['소리 허용됨(이 페이지)', 'Sound allowed (this page)'],
    'wrp.soundLocked': ['소리 대기 · 페이지를 한 번 누르면 켜져요', 'Sound waiting · click the page once'],
    'wrp.count': ['울릴 알람 {n}개', '{n} alarms ring here'],
    'wrp.perAlarm': ['알람별로 끄기: 일정 > 열기', 'Turn off per alarm: Schedules > Open'],
    'wrp.hereOn': ['이 브라우저에서 켜짐', 'on in this browser'], 'wrp.hereOff': ['이 브라우저에서 꺼짐', 'off in this browser'],
    'wrp.peekLabel': ['이 브라우저에서 울리기', 'Ring in this browser'],
    'wrp.peekOff': ['꺼짐(이 브라우저)', 'Off (this browser)'],
    'wrp.peekNotArmed': ['알람이 꺼졌거나 참여하지 않아 울리지 않아요', 'Not ringing: alarm off or not joined'],
    'wrp.alarmOn': ['이 알람은 이 브라우저에서도 울려요', 'This alarm rings in this browser too'],
    'wrp.alarmOff': ['이 알람은 이 브라우저에서 울리지 않아요 · 휴대폰은 그대로', 'This alarm won’t ring in this browser · your phone is unchanged'],
    'wrs.limitsT': ['보조 알람이에요', 'It’s a backup alarm'],
    'wrs.limit1': ['탭이 열려 있을 때만 울려요(뒤에 있는 탭도 울려요)', 'Rings only while the tab is open (background tabs too)'],
    'wrs.limit2': ['탭을 닫거나, 브라우저가 탭을 잠재우거나, PC가 잠들면 울리지 않아요', 'Won’t ring if the tab closes, the browser puts it to sleep, or the PC sleeps'],
    'wrs.limit3': ['정시보다 1분 넘게 늦을 수도 있어요 · 놓치면 탭으로 돌아왔을 때 알려 드려요', 'May be more than a minute late · if missed, you’re told when you come back'],
    'wrs.limit4': ['휴대폰 알람을 끄지 말고 함께 쓰세요', 'Keep your phone alarm on too'],
    'wrs.sleepTip': ['탭 잠재우기 예외: Chrome 설정 > 성능 > 메모리 절약 > ‘항상 활성 상태로 유지할 사이트’에 larmu.app 추가 · Edge는 절전 탭 예외에 추가 · Firefox·Safari는 탭을 닫지 마세요.', 'Keep the tab awake: Chrome Settings > Performance > Memory Saver > “Always keep these sites active” → add larmu.app · Edge: add it to sleeping-tab exceptions · Firefox/Safari: keep the tab open.'],
    'wrs.permT': ['알림 허용', 'Allow notifications'],
    'wrs.perm': ['알림을 허용하면 탭이 뒤에 있어도 알람을 알려 드려요. 버튼을 누르면 브라우저가 물어요.', 'With notifications allowed, alarms show even when the tab is in the background. The browser asks when you click the button.'],
    'wrs.permNote': ['알림에는 알람 이름만 보여요(그룹·멤버 정보 없음).', 'Notifications show only the alarm name (no group or member info).'],
    'wrs.ask': ['알림 허용하기', 'Allow notifications'],
    'wrs.promptA11y': ['브라우저 권한 요청', 'Browser permission request'],
    'wrs.prompt': ['larmu.app에서 알림을 표시하려고 합니다', 'larmu.app wants to show notifications'],
    'wrs.allow': ['허용', 'Allow'], 'wrs.block': ['차단', 'Block'],
    'wrs.deniedT': ['알림이 차단돼 있어요', 'Notifications are blocked'],
    'wrs.deniedB': ['알림이 차단돼 있어요. ', 'Notifications are blocked. '],
    'wrs.denied': ['차단된 동안에는 이 브라우저에서 울리지 않아요. 브라우저 설정에서 허용으로 바꾼 뒤 다시 확인해 주세요.', 'While blocked, this browser won’t ring. Allow notifications in the browser settings, then check again.'],
    'wrs.fix1': ['Chrome·Edge: 주소창 왼쪽 사이트 정보 > 알림 > 허용', 'Chrome/Edge: site info left of the address bar > Notifications > Allow'],
    'wrs.fix2': ['Firefox: 주소창 왼쪽 권한 아이콘 > 알림 차단 해제', 'Firefox: permissions icon left of the address bar > unblock notifications'],
    'wrs.fix3': ['Safari: 설정 > 웹사이트 > 알림 > larmu.app 허용', 'Safari: Settings > Websites > Notifications > allow larmu.app'],
    'wrs.recheck': ['다시 확인', 'Check again'],
    'wrs.stillDenied': ['아직 차단돼 있어요 · 브라우저 설정을 바꾼 뒤 다시 확인해 주세요', 'Still blocked · change the browser setting, then check again'],
    'wrs.soundT': ['소리 시험', 'Sound test'],
    'wrs.sound': ['버튼을 누르면 2초 동안 알람 소리를 내요. 이 클릭으로 이 페이지의 소리가 허용돼요.', 'The button plays the alarm sound for 2 seconds. That click allows sound on this page.'],
    'wrs.play': ['소리 들어보기', 'Play sound'], 'wrs.heardQ': ['들렸나요?', 'Did you hear it?'],
    'wrs.yes': ['들렸어요 · 켜기', 'Yes · turn on'], 'wrs.no': ['안 들렸어요', 'No'],
    'wrs.notHeard': ['음량·출력 장치·탭 음소거를 확인하고 다시 들어 보세요.', 'Check the volume, output device and tab mute, then try again.'],
    'wrl.title': ['울리는 브라우저는 {n}개까지예요', 'Ringing browsers: up to {n}'],
    'wrl.body': ['지금 다른 브라우저에서 울리고 있어요. 그 브라우저를 끄고 이 브라우저에서 울릴까요? 그 브라우저는 더 울리지 않아요.', 'Another browser is ringing now. Turn it off and ring in this browser instead? That browser won’t ring anymore.'],
    'wrl.row': ['{name} · 마지막 접속 {when}', '{name} · last seen {when}'], 'wrl.switch': ['그 브라우저 끄고 여기서 울리기', 'Turn that one off and ring here'],
    'wrl.switched': ['{name}의 울림을 끄고 이 브라우저에서 울려요', 'Turned off {name}; this browser rings now'],
    'wrl.count': ['울리는 브라우저 {n}/{max}개', 'Ringing browsers: {n} of {max}'],
    'wrs.onToast': ['이 브라우저에서 울리기를 켰어요 · 참여 중인 알람 {n}개', 'Ringing here is on · {n} joined alarms']
  };
  LA.STR = STR;
  LA.missing = new Set();
  LA.lang = 'ko';
  LA.syncLang = function () { LA.lang = LA.store && LA.store.s.settings ? LA.store.s.settings.lang : 'ko'; };
  LA.setLang = function (l) { LA.store.s.settings.lang = l === 'en' ? 'en' : 'ko'; LA.store.save(); LA.syncLang(); LA.app.render(); };
  LA.setAppName = function (v) { const s = String(v || '').trim().slice(0, 24); if (s) STR.appName = [s, s]; };
  LA.h12 = () => !!(LA.store && LA.store.s.settings.h12);
  LA.t = function (k, vars) {
    const e = STR[k];
    if (!e) { LA.missing.add(k); return k; }
    let s = e[LA.lang === 'en' ? 1 : 0];
    if (s.indexOf('{app}') >= 0) s = s.split('{app}').join(STR.appName[LA.lang === 'en' ? 1 : 0]);
    if (vars) s = s.replace(/\{(\w+)\}/g, (m, n) => (vars[n] == null ? m : String(vars[n])));
    return s;
  };
  const t = LA.t;

  /* ---------- 형식화(언어·12/24시간). 시각·회차 계산은 바꾸지 않는다 ---------- */
  const DOW = { ko: ['일', '월', '화', '수', '목', '금', '토'], en: ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'] };
  const DOW_FULL = { ko: ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'], en: ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'] };
  const MON = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  const ZONE = { 'Asia/Seoul': ['서울', 'Seoul'], 'America/Los_Angeles': ['LA', 'Los Angeles'], 'Europe/London': ['런던', 'London'], 'Asia/Kolkata': ['콜카타', 'Kolkata'], 'Australia/Adelaide': ['애들레이드', 'Adelaide'] };
  const en = () => LA.lang === 'en';
  const fmt = (LA.fmt = {});
  fmt.timeParts = function (h, m) {
    if (!LA.h12()) return { main: LA.pad(h) + ':' + LA.pad(m), ap: null };
    return { main: ((h % 12) || 12) + ':' + LA.pad(m), ap: t(h < 12 ? 'time.am' : 'time.pm'), apFirst: !en() };
  };
  fmt.time = function (h, m) { const p = fmt.timeParts(h, m); return p.ap ? (p.apFirst ? p.ap + ' ' + p.main : p.main + ' ' + p.ap) : p.main; };
  fmt.spoken = function (h, m) {
    if (en()) return ((h % 12) || 12) + ':' + LA.pad(m) + ' ' + (h < 12 ? 'AM' : 'PM');
    return (h < 12 ? '오전 ' : '오후 ') + ((h % 12) || 12) + '시' + (m ? ' ' + m + '분' : '');
  };
  fmt.msTime = function (ms) { const z = LA.zoned(LA.TZ, ms); return fmt.time(z.h, z.mi); };
  fmt.dow = (i) => DOW[en() ? 'en' : 'ko'][i];
  fmt.dowFull = (i) => DOW_FULL[en() ? 'en' : 'ko'][i];
  /* 지역 형식(언어와 독립): 날짜 순서·구분자·지역 기본 주 시작. ‘언어 기본값’이면 ko → 대한민국, en → 미국 */
  const cfg = () => (LA.store && LA.store.s.settings) || {};
  fmt.regionLocale = (r) => { const v = r || cfg().region || 'auto'; return v === 'auto' ? (en() ? 'en-US' : 'ko-KR') : v; };
  const FIRST = { KR: 0, US: 0, GB: 1, DE: 1 };
  fmt.regionFirstDay = function (r) {
    const loc = fmt.regionLocale(r);
    try { const L = new Intl.Locale(loc); const wi = L.getWeekInfo ? L.getWeekInfo() : L.weekInfo; if (wi && wi.firstDay) return wi.firstDay % 7; } catch (e) { /* 미지원 */ }
    const c = loc.split('-')[1]; return c in FIRST ? FIRST[c] : 1;
  };
  fmt.weekOrder = function () {
    const w = cfg().weekStart;
    const start = w === 'auto' || w == null ? fmt.regionFirstDay() : +w;
    return [0, 1, 2, 3, 4, 5, 6].map((i) => (start + i) % 7);
  };
  const dtfCache = {};
  const dtf = (loc, o) => { const k = loc + JSON.stringify(o); return dtfCache[k] || (dtfCache[k] = new Intl.DateTimeFormat(loc, Object.assign({ timeZone: LA.TZ }, o))); };
  fmt.numDate = (ms, r) => dtf(fmt.regionLocale(r), { month: 'numeric', day: 'numeric' }).format(ms);
  const enLoc = () => 'en-' + (fmt.regionLocale().split('-')[1] || 'US');
  fmt.sampleFor = (r) => fmt.numDate(Date.UTC(2026, 9, 24, 3), r) + ' · ' + t('week.startsOn', { day: fmt.dowFull(fmt.regionFirstDay(r)) });
  fmt.days = function (days) {
    const d = days.slice().sort();
    if (!d.length) return t('days.once');
    if (d.length === 7) return t('days.every');
    if (d.join() === '1,2,3,4,5') return t('days.weekdays');
    if (d.join() === '0,6') return t('days.weekend');
    return fmt.weekOrder().filter((x) => d.indexOf(x) >= 0).map(fmt.dow).join(en() ? ', ' : '·');
  };
  function dayDiff(ms) {
    const z = LA.zoned(LA.TZ, ms), n = LA.zoned(LA.TZ, LA.nowMs());
    return (Date.UTC(z.y, z.m - 1, z.d) - Date.UTC(n.y, n.m - 1, n.d)) / 86400000;
  }
  fmt.date = function (ms) {
    const diff = dayDiff(ms);
    if (diff === 0) return en() ? 'Today' : '오늘';
    if (diff === 1) return en() ? 'Tomorrow' : '내일';
    if (diff === -1) return en() ? 'Yesterday' : '어제';
    const z = LA.zoned(LA.TZ, ms);
    return en() ? dtf(enLoc(), { weekday: 'short', month: 'short', day: 'numeric' }).format(ms) : z.m + '월 ' + z.d + '일 ' + DOW_FULL.ko[z.dow];
  };
  fmt.dateLong = function (ms) { const z = LA.zoned(LA.TZ, ms); return en() ? dtf(enLoc(), { weekday: 'long', month: 'short', day: 'numeric' }).format(ms) : z.m + '월 ' + z.d + '일 ' + DOW_FULL.ko[z.dow]; };
  fmt.mdDow = function (ms) { const z = LA.zoned(LA.TZ, ms); return en() ? DOW.en[z.dow] + ' ' + fmt.numDate(ms) : fmt.numDate(ms) + ' (' + DOW.ko[z.dow] + ')'; };
  fmt.shortDate = function (ms) {
    const diff = dayDiff(ms);
    if (diff >= -1 && diff <= 1) return fmt.date(ms);
    return fmt.mdDow(ms);
  };
  fmt.remain = function (ms) {
    const mins = Math.max(0, Math.round((ms - LA.nowMs()) / 60000));
    if (mins < 1) return en() ? 'soon' : '곧';
    const d = Math.floor(mins / 1440), h = Math.floor((mins % 1440) / 60), m = mins % 60;
    if (en()) {
      if (mins < 60) return 'in ' + mins + ' min';
      if (d >= 1) return 'in ' + d + (d === 1 ? ' day' : ' days') + (h ? ' ' + h + ' hr' : '');
      return 'in ' + h + ' hr' + (m ? ' ' + m + ' min' : '');
    }
    if (mins < 60) return mins + '분 후';
    if (d >= 1) return d + '일 ' + (h ? h + '시간 ' : '') + '후';
    return h + '시간' + (m ? ' ' + m + '분' : '') + ' 후';
  };
  fmt.ago = function (min) {
    if (min < 2) return en() ? 'now' : '지금';
    if (min < 60) return en() ? min + ' min ago' : min + '분 전';
    if (min < 1440) { const h = Math.round(min / 60); return en() ? h + ' hr ago' : h + '시간 전'; }
    const d = Math.round(min / 1440);
    return en() ? (d === 1 ? 'yesterday' : d + ' days ago') : (d === 1 ? '어제' : d + '일 전');
  };
  fmt.zone = (tz) => (ZONE[tz] ? ZONE[tz][en() ? 1 : 0] : tz);
  fmt.utcOffset = function (tz) {
    const o = LA.offsetMin(tz, LA.nowMs());
    const s = o >= 0 ? '+' : '−', a = Math.abs(o);
    return 'UTC' + s + Math.floor(a / 60) + (a % 60 ? ':' + LA.pad(a % 60) : '');
  };
  fmt.zoneLong = (tz) => fmt.zone(tz) + ' (' + tz + ') · ' + fmt.utcOffset(tz);
})();
