/* Direction B2, live. Every flow runs on fake data held in memory (reload resets it). Layout as before (sidebar 240 + main +
   inspector 360 from 1024, rail + overlay 600-1023, one column under 600); rendering goes through morph.js so transitions run.
   The clock is today's real time of day on Wed 9 Dec 2026 (frozen at 16:40 in captures); the simulator can run it x60. */
(function () {
  const { t, fmt, fmtStr, esc, icon, google, logo, qr, D } = Proto;
  const S = Proto.S; const M = Proto.minutes;
  const capture = Proto.capture;

  /* ---------------- strings for this prototype ---------------- */
  const X = {
    ko: { inHM: '{h}시간 {m}분 뒤', inM: '{m}분 뒤', inD: '{d}일 뒤', 'discard.t': '변경을 버릴까요?', 'discard.keep': '계속 편집', 'discard.go': '버리기',
      sim: '시뮬레이션', 'sim.ring': '울림 시작', 'sim.missed': '놓친 알람 띠', 'sim.offline': '오프라인 띠', 'sim.state': '일정 화면 상태', 'sim.normal': '보통', 'sim.empty': '빈 상태', 'sim.error': '오류', 'sim.fast': '시간 ×60', 'sim.reduce': '모션 줄이기', 'sim.reset': '처음으로', 'sim.logout': '로그인 화면', 'sim.system': '디자인 시스템',
      missed: '놓친 알람 {n}개', 'missed.view': '보기', 'offline.t': '오프라인이에요', 'offline.b': '다시 연결되면 저장돼요', palette: '명령', 'help.t': '단축키', 'palette.hint': '찾거나 실행할 것',
      'g.closed': '닫힌 그룹', 'g.closedNote': '닫힌 그룹이라 일정이 울리지 않아요', 'g.transfer': '소유권 넘기기', 'g.transferT': '{n}님에게 소유권을 넘길까요?', 'g.transferB': '바로 넘어가고 나는 관리자가 돼요.',
      'g.leaveSucc': '나가면 {n}님이 소유자가 돼요.', 'g.leaveHand': '넘기고 나가기', 'g.pickOther': '넘겨받을 사람', 'g.leaveClose': '넘겨받을 수 있는 멤버가 없어 나가면 그룹이 닫혀요.', 'g.closeLeave': '그룹 닫고 나가기',
      'g.delete': '그룹 삭제', 'g.deleteT': '그룹을 삭제할까요?', 'g.deleteB': '일정과 초대 링크가 함께 지워지고 되돌릴 수 없어요.', 'g.leftT': '그룹에서 나왔어요', 'g.deleted': '그룹을 삭제했어요', 'g.transferred': '{n}님이 소유자가 됐어요',
      'g.revoked': '링크를 회수했어요', 'g.created': '링크를 만들었어요', 'g.inactive': '30일 넘게 접속 안 함', 'g.none': '그룹이 없어요', 'g.noneB': '받은 초대 링크를 열어 주세요', 'g.memberLeaveB': '이 그룹 일정이 더 울리지 않아요.', 'g.roleSet': '{n}님 역할을 바꿨어요',
      'g.tabMembers': '멤버', 'g.tabInvites': '초대 링크', 'g.tabAlarms': '일정', 'g.back': '그룹 목록', 'g.nextRing': '다음 울림',
      'd.step1': '탭이 열려 있을 때만 울려요', 'd.step1b': '휴대폰 알람을 대신하지 않아요. 브라우저를 닫거나 컴퓨터가 잠들면 울리지 않아요.', 'd.step2': '알림을 허용해 주세요', 'd.step2b': '울릴 때 알림으로도 알려 드려요.', 'd.allow': '허용', 'd.allowed': '허용했어요',
      'd.step3': '소리를 들어 보세요', 'd.step3b': '들리면 켜기를 누르세요.', 'd.next': '다음', 'd.finish': '켜기', 'd.ringOnT': '이 브라우저에서 울려요', 'd.ringOffT': '이 브라우저 울림을 껐어요', 'd.signoutT': '{n}에서 로그아웃할까요?', 'd.signoutB': '그 기기의 알람이 멈춰요.', 'd.signedOut': '{n}에서 로그아웃했어요', 'd.step': '{i}/3',
      'a.themeSys': '시스템', 'a.theme': '테마', 'a.exported': '내보냈어요', 'a.exporting': '내보내는 중', 'a.delSucc': '{g}: {n}님에게 넘어가요', 'a.delNone': '{g}: 닫혀요', 'a.delAlone': '{g}: 삭제돼요', 'a.continue': '계속', 'a.delT2': '정말 삭제할까요?', 'a.delType': '확인하려면 “삭제”를 입력하세요', 'a.delWord': '삭제', 'a.deleted': '계정을 삭제했어요',
      'login.chooser': 'larmu.app에 로그인', 'login.with': 'Google 계정 사용', 'login.other': '다른 계정 사용', 'login.signing': '로그인 중', 'login.done': '로그인했어요', 'login.simScan': '휴대폰에서 스캔', 'login.scanned': '휴대폰에서 {c}를 고르세요', 'login.simApprove': '휴대폰에서 승인',
      'login.approved': '휴대폰에서 승인됐어요', 'login.expire': '만료시키기', 'login.newQr': '새 QR을 만들었어요', 'login.left': '{s}초 남음', 'login.cancel': '취소',
      'ring.next': '이어서 {t} {n}', 'ring.hold': '{s}초 뒤 {g}의 동의한 멤버에게도 보내요', 'ring.onlyMe': '나만 끄기', 'ring.sent': '{g}에 보냈어요', 'ring.mine': '나만 껐어요', 'ring.snoozed': '{n}분 뒤 다시 울려요', 'ring.done': '울림을 모두 마쳤어요', 'ring.stopped': '껐어요', 'week.create': '클릭해서 만들기', 'today.list': '오늘',
      'k.new': '새 일정', 'k.palette': '명령 팔레트', 'k.views': '목록 / 주간', 'k.help': '단축키 보기', 'k.save': '저장', 'k.close': '닫기, 취소', 'k.ring': '울림: 끄기 / 다시', 'k.note': 'Ctrl+N은 브라우저가 새 창으로 쓰므로 N 또는 Alt+N' },
    en: { inHM: 'in {h} h {m} min', inM: 'in {m} min', inD: 'in {d} days', 'discard.t': 'Discard changes?', 'discard.keep': 'Keep editing', 'discard.go': 'Discard',
      sim: 'Simulate', 'sim.ring': 'Start ringing', 'sim.missed': 'Missed alarm banner', 'sim.offline': 'Offline banner', 'sim.state': 'Schedule screen', 'sim.normal': 'Normal', 'sim.empty': 'Empty', 'sim.error': 'Error', 'sim.fast': 'Time ×60', 'sim.reduce': 'Reduce motion', 'sim.reset': 'Reset', 'sim.logout': 'Sign-in screen', 'sim.system': 'Design system',
      missed: '{n} missed alarm', 'missed.view': 'View', 'offline.t': 'You’re offline', 'offline.b': 'Changes save when you reconnect', palette: 'Commands', 'help.t': 'Keyboard shortcuts', 'palette.hint': 'Find or run',
      'g.closed': 'Closed group', 'g.closedNote': 'This group is closed, its alarms don’t ring', 'g.transfer': 'Transfer ownership', 'g.transferT': 'Make {n} the owner?', 'g.transferB': 'It happens right away and you become an admin.',
      'g.leaveSucc': '{n} becomes the owner when you leave.', 'g.leaveHand': 'Hand over and leave', 'g.pickOther': 'New owner', 'g.leaveClose': 'No one can take over, so the group closes when you leave.', 'g.closeLeave': 'Close group and leave',
      'g.delete': 'Delete group', 'g.deleteT': 'Delete this group?', 'g.deleteB': 'Its alarms and invite links go too. This can’t be undone.', 'g.leftT': 'You left the group', 'g.deleted': 'Group deleted', 'g.transferred': '{n} is now the owner',
      'g.revoked': 'Link revoked', 'g.created': 'Link created', 'g.inactive': 'Away over 30 days', 'g.none': 'No groups', 'g.noneB': 'Open an invite link you received', 'g.memberLeaveB': 'This group’s alarms stop ringing for you.', 'g.roleSet': 'Changed {n}’s role',
      'g.tabMembers': 'Members', 'g.tabInvites': 'Invite links', 'g.tabAlarms': 'Alarms', 'g.back': 'Groups', 'g.nextRing': 'Next ring',
      'd.step1': 'It rings only while this tab is open', 'd.step1b': 'It doesn’t replace your phone. A closed browser or a sleeping computer means no ring.', 'd.step2': 'Allow notifications', 'd.step2b': 'You also get a notification when it rings.', 'd.allow': 'Allow', 'd.allowed': 'Allowed',
      'd.step3': 'Check the sound', 'd.step3b': 'If you hear it, turn it on.', 'd.next': 'Next', 'd.finish': 'Turn on', 'd.ringOnT': 'This browser rings now', 'd.ringOffT': 'Ringing here is off', 'd.signoutT': 'Sign out of {n}?', 'd.signoutB': 'Alarms stop on that device.', 'd.signedOut': 'Signed out of {n}', 'd.step': '{i}/3',
      'a.themeSys': 'System', 'a.theme': 'Theme', 'a.exported': 'Exported', 'a.exporting': 'Exporting', 'a.delSucc': '{g}: goes to {n}', 'a.delNone': '{g}: closes', 'a.delAlone': '{g}: deleted', 'a.continue': 'Continue', 'a.delT2': 'Delete for good?', 'a.delType': 'Type “delete” to confirm', 'a.delWord': 'delete', 'a.deleted': 'Account deleted',
      'login.chooser': 'Sign in to larmu.app', 'login.with': 'with Google', 'login.other': 'Use another account', 'login.signing': 'Signing in', 'login.done': 'Signed in', 'login.simScan': 'Scan on phone', 'login.scanned': 'Pick {c} on your phone', 'login.simApprove': 'Approve on phone',
      'login.approved': 'Approved on your phone', 'login.expire': 'Expire now', 'login.newQr': 'New QR code', 'login.left': '{s}s left', 'login.cancel': 'Cancel',
      'ring.next': 'Next: {t} {n}', 'ring.hold': 'Sending to agreed members of {g} in {s}s', 'ring.onlyMe': 'Only me', 'ring.sent': 'Sent to {g}', 'ring.mine': 'Stopped for you only', 'ring.snoozed': 'Rings again in {n} min', 'ring.done': 'All alarms handled', 'ring.stopped': 'Stopped', 'week.create': 'Click to add', 'today.list': 'Today',
      'k.new': 'New alarm', 'k.palette': 'Command palette', 'k.views': 'List / week', 'k.help': 'Shortcuts', 'k.save': 'Save', 'k.close': 'Close, cancel', 'k.ring': 'Ringing: stop / again', 'k.note': 'Ctrl+N opens a browser window, so N or Alt+N' },
    ja: { inHM: '{h}時間{m}分後', inM: '{m}分後', inD: '{d}日後', 'discard.t': '変更を破棄しますか?', 'discard.keep': '編集を続ける', 'discard.go': '破棄',
      sim: 'シミュレーション', 'sim.ring': 'アラームを鳴らす', 'sim.missed': '見逃しの帯', 'sim.offline': 'オフラインの帯', 'sim.state': '予定画面の状態', 'sim.normal': '通常', 'sim.empty': '空', 'sim.error': 'エラー', 'sim.fast': '時間 ×60', 'sim.reduce': '動きを減らす', 'sim.reset': 'リセット', 'sim.logout': 'ログイン画面', 'sim.system': 'デザインシステム',
      missed: '見逃したアラーム {n}件', 'missed.view': '見る', 'offline.t': 'オフラインです', 'offline.b': '再接続すると保存されます', palette: 'コマンド', 'help.t': 'キーボードショートカット', 'palette.hint': '検索または実行',
      'g.closed': '閉じたグループ', 'g.closedNote': '閉じたグループのため、アラームは鳴りません', 'g.transfer': 'オーナー権限を譲る', 'g.transferT': '{n}さんをオーナーにしますか?', 'g.transferB': 'すぐに移り、あなたは管理者になります。',
      'g.leaveSucc': '退出すると{n}さんがオーナーになります。', 'g.leaveHand': '譲って退出', 'g.pickOther': '新しいオーナー', 'g.leaveClose': '引き継げるメンバーがいないため、退出するとグループが閉じます。', 'g.closeLeave': 'グループを閉じて退出',
      'g.delete': 'グループを削除', 'g.deleteT': 'グループを削除しますか?', 'g.deleteB': 'アラームと招待リンクも削除され、元に戻せません。', 'g.leftT': 'グループを退出しました', 'g.deleted': 'グループを削除しました', 'g.transferred': '{n}さんがオーナーになりました',
      'g.revoked': 'リンクを取り消しました', 'g.created': 'リンクを作成しました', 'g.inactive': '30日以上未接続', 'g.none': 'グループはありません', 'g.noneB': '受け取った招待リンクを開いてください', 'g.memberLeaveB': 'このグループのアラームは鳴らなくなります。', 'g.roleSet': '{n}さんの役割を変更しました',
      'g.tabMembers': 'メンバー', 'g.tabInvites': '招待リンク', 'g.tabAlarms': 'アラーム', 'g.back': 'グループ一覧', 'g.nextRing': '次のアラーム',
      'd.step1': 'タブが開いている間だけ鳴ります', 'd.step1b': 'スマホの代わりにはなりません。ブラウザを閉じたりPCがスリープすると鳴りません。', 'd.step2': '通知を許可してください', 'd.step2b': '鳴るときに通知でもお知らせします。', 'd.allow': '許可', 'd.allowed': '許可しました',
      'd.step3': 'サウンドを確認', 'd.step3b': '聞こえたらオンにしてください。', 'd.next': '次へ', 'd.finish': 'オンにする', 'd.ringOnT': 'このブラウザで鳴ります', 'd.ringOffT': 'このブラウザでは鳴りません', 'd.signoutT': '{n}からログアウトしますか?', 'd.signoutB': 'そのデバイスのアラームは止まります。', 'd.signedOut': '{n}からログアウトしました', 'd.step': '{i}/3',
      'a.themeSys': 'システム', 'a.theme': 'テーマ', 'a.exported': '書き出しました', 'a.exporting': '書き出し中', 'a.delSucc': '{g}: {n}さんに移ります', 'a.delNone': '{g}: 閉じます', 'a.delAlone': '{g}: 削除されます', 'a.continue': '続ける', 'a.delT2': '本当に削除しますか?', 'a.delType': '確認のため「削除」と入力してください', 'a.delWord': '削除', 'a.deleted': 'アカウントを削除しました',
      'login.chooser': 'larmu.app にログイン', 'login.with': 'Googleアカウントで', 'login.other': '別のアカウントを使用', 'login.signing': 'ログイン中', 'login.done': 'ログインしました', 'login.simScan': 'スマホでスキャン', 'login.scanned': 'スマホで {c} を選んでください', 'login.simApprove': 'スマホで承認',
      'login.approved': 'スマホで承認されました', 'login.expire': '期限切れにする', 'login.newQr': '新しいQRコード', 'login.left': '残り{s}秒', 'login.cancel': 'キャンセル',
      'ring.next': '続いて {t} {n}', 'ring.hold': '{s}秒後に{g}の同意したメンバーにも送信', 'ring.onlyMe': '自分だけ停止', 'ring.sent': '{g}に送信しました', 'ring.mine': '自分だけ停止しました', 'ring.snoozed': '{n}分後にもう一度鳴ります', 'ring.done': 'すべてのアラームを止めました', 'ring.stopped': '止めました', 'week.create': 'クリックして追加', 'today.list': '今日',
      'k.new': '新しいアラーム', 'k.palette': 'コマンドパレット', 'k.views': 'リスト / 週', 'k.help': 'ショートカット', 'k.save': '保存', 'k.close': '閉じる、キャンセル', 'k.ring': '鳴動中: 停止 / もう一度', 'k.note': 'Ctrl+N はブラウザの新規ウィンドウなので N または Alt+N' },
  };
  for (const l in X) Object.assign(window.LSTR[l], X[l]);

  /* ---------------- data for this prototype (fresh on reload) ---------------- */
  const DB = {
    groups: [
      { id: 'g1', name: '우리집', color: 'coral', role: 'owner' }, { id: 'g2', name: '새벽 러닝', color: 'teal', role: 'member' },
      { id: 'g3', name: '7시 스터디', color: 'violet', role: 'owner' }, { id: 'g5', name: '혼자 쓰는 알람', color: 'teal', role: 'owner' },
      { id: 'g4', name: '가족 여행', color: 'coral', role: 'member', closed: true },
    ],
    members: {
      g1: [{ id: 'u1', name: '김하늘', role: 'owner', joined: '10월 2일', seen: '지금', days: 0, me: true }, { id: 'u2', name: '박준', role: 'admin', joined: '10월 2일', seen: '1시간 전', days: 0 }, { id: 'u3', name: '김도윤', role: 'member', joined: '10월 5일', seen: '어제', days: 1 }, { id: 'u4', name: '이서연', role: 'member', joined: '11월 20일', seen: '3일 전', days: 3 }],
      g2: [{ id: 'u5', name: '정민호', role: 'owner', joined: '11월 1일', seen: '방금', days: 0 }, { id: 'u1', name: '김하늘', role: 'member', joined: '11월 3일', seen: '지금', days: 0, me: true }, { id: 'u6', name: '한지우', role: 'member', joined: '11월 3일', seen: '어제', days: 1 }],
      g3: [{ id: 'u1', name: '김하늘', role: 'owner', joined: '9월 12일', seen: '지금', days: 0, me: true }, { id: 'u8', name: '최유나', role: 'admin', joined: '9월 12일', seen: '45일 전', days: 45 }, { id: 'u9', name: 'Tanaka Haruto', role: 'member', joined: '9월 14일', seen: '31일 전', days: 31 }],
      g4: [{ id: 'u7', name: '오세린', role: 'owner', joined: '8월 1일', seen: '2달 전', days: 60 }, { id: 'u1', name: '김하늘', role: 'member', joined: '8월 2일', seen: '지금', days: 0, me: true }],
      g5: [{ id: 'u1', name: '김하늘', role: 'owner', joined: '12월 1일', seen: '지금', days: 0, me: true }],
    },
    invites: { g1: [{ id: 'i1', tail: 'k3F9', expires: '12월 15일', uses: 2 }, { id: 'i2', tail: 'Qm7a', expires: '12월 8일', uses: 1, expired: true }], g2: [], g3: [{ id: 'i3', tail: 'Zx2P', expires: '12월 13일', uses: 0 }], g4: [], g5: [] },
    devices: [
      { id: 'd1', name: 'Galaxy S24+', kind: 'phone', os: 'Android 17', seen: '방금', state: 'applied' }, { id: 'd2', name: 'Chrome (Linux)', kind: 'browser', os: 'Linux', seen: '지금', current: true, ring: true },
      { id: 'd3', name: 'Larmu 데스크톱', kind: 'desktop', os: 'Ubuntu 24.04', seen: '어제', state: 'applied' }, { id: 'd4', name: 'Galaxy A40', kind: 'phone', os: 'Android 11', seen: '2시간 전', state: 'pending' },
    ],
  };
  D.groups = DB.groups; D.members = DB.members; S.invites = DB.invites; S.devices = DB.devices;
  Object.assign(S, { themePref: new URLSearchParams(location.search).get('theme') || localStorage.getItem('v4-themepref') || 'system', modal: null, palette: false, pq: '', pi: 0, plist: [], bands: { missed: false, offline: false },
    sim: { open: false, state: null }, ring: null, ringMore: false, qr: { seed: 3, born: Date.now(), state: 'wait' }, chooser: null, gtab: 'members', gview: null, exporting: false, authed: true, zone: '서울', draftDate: { y: 2026, m: 12, d: 12 }, hidden: {} });

  /* ---------------- clock ---------------- */
  const now0 = new Date();
  const clock = { t0: Date.now(), m0: capture ? 16 * 60 + 40 : now0.getHours() * 60 + now0.getMinutes() + now0.getSeconds() / 60, speed: 1 };
  const nowMin = () => (clock.m0 + ((Date.now() - clock.t0) / 60000) * clock.speed) % 1440;
  const setSpeed = (x) => { clock.m0 = nowMin(); clock.t0 = Date.now(); clock.speed = x; };
  const TODAY = 3; // Wednesday 9 Dec
  const hhmm = (m) => String(Math.floor(m / 60)).padStart(2, '0') + ':' + String(Math.floor(m) % 60).padStart(2, '0');
  function nextOcc(a) {
    if (!a.on) return null; const nm = nowMin();
    for (let d = 0; d < 8; d++) { const dow = ((TODAY - 1 + d) % 7) + 1; if (a.days.includes(dow) && (d > 0 || M(a.time) > nm)) return { d, delta: d * 1440 + M(a.time) - nm }; }
    return null;
  }
  const dayWord = (d) => (d === 0 ? t('today') : d === 1 ? t('tomorrow') : new Intl.DateTimeFormat(S.lang, { weekday: 'long' }).format(new Date(2026, 11, 9 + d)));
  const nextLabel = (a) => { const o = nextOcc(a); return o ? dayWord(o.d) + ' ' + fmtStr(a.time) : t('off'); };
  const inLabel = (delta) => { const m = Math.round(delta); if (m >= 2880) return t('inD', { d: Math.floor(m / 1440) }); const h = Math.floor(m / 60); return h ? t('inHM', { h, m: m % 60 }) : t('inM', { m: Math.max(1, m) }); };
  const rep = (a) => (a.repeat === 'once' ? t('rep.once') : Proto.rep(a));

  /* ---------------- helpers ---------------- */
  const NAV = [['schedules', '#/list', 'week'], ['groups', '#/groups', 'users'], ['devices', '#/devices', 'devices'], ['account', '#/account', 'user']];
  const section = (r) => (['list', 'week', 'empty', 'error', 'loading'].includes(r.name) ? 'schedules' : r.name);
  const orb = (color, cls = '') => `<i class="orb o-${color || 'me'} ${cls}" aria-hidden="true"></i>`;
  const group = (id) => DB.groups.find((g) => g.id === id);
  const isClosed = (id) => { const g = id && group(id); return !!(g && g.closed); };
  const visible = () => S.alarms.filter((a) => !S.hidden[a.group || 'me'] && (!a.group || group(a.group)));
  const nextAlarm = () => visible().filter((a) => !isClosed(a.group)).map((a) => ({ a, o: nextOcc(a) })).filter((x) => x.o).sort((p, q) => p.o.delta - q.o.delta)[0];
  const kbd = (k) => `<kbd>${k}</kbd>`;
  const segInd = '<i class="ind" data-morph-skip aria-hidden="true"></i>';
  const tip = (label) => `aria-label="${esc(label)}" data-tip="${esc(label)}"`;
  const render = () => Proto.render();
  const focusId = (id) => { const n = id && document.getElementById(id); if (n) n.focus(); };
  const modal = (m) => { S.modal = m; render(); setTimeout(() => focusId(m.focus || 'm-yes'), 0); };
  const closeModal = () => { const back = S.modal && S.modal.back; S.modal = null; render(); focusId(back); };
  const groupHash = () => (location.hash.match(/^#\/groups\/(\w+)/) || [])[1];

  /* ---------------- frame ---------------- */
  function side(r) {
    const cur = section(r); const ringOn = S.devices.some((d) => d.current && d.ring);
    return `<aside class="side" aria-label="${t('menu')}">
      <a class="brand" href="#/list" data-go="#/list">${logo(28)}<span>Larmu</span></a>
      <a class="btn primary new" href="#/new" data-go="#/new" ${tip(t('new') + ' (N)')}>${icon('plus', 18)}<span>${t('new')}</span></a>
      <nav class="nav">${NAV.map(([k, h, ic]) => `<a href="${h}" data-go="${h}" ${cur === k ? 'aria-current="page"' : ''}>${icon(ic, 20)}<span class="l-full">${t('nav.' + k)}</span><span class="l-short">${t('navS.' + k)}</span></a>`).join('')}</nav>
      ${cur === 'schedules' ? `<fieldset class="filters"><legend>${t('shown')}</legend>
        ${[{ id: 'me', name: t('personal'), color: 'me' }, ...DB.groups.filter((g) => !g.closed)].map((g) => UI.check({ label: esc(g.name), checked: !S.hidden[g.id], attrs: `data-act="hide" data-id="${g.id}"`, before: orb(g.color) })).join('')}</fieldset>` : ''}
      <div class="side-end">
        ${ringOn ? `<a class="ringon" href="#/devices" data-go="#/devices" aria-label="${t('ringOn')}">${icon('bell', 16)}<span>${t('ringOn')}</span></a>` : ''}
        <div class="me"><a class="av me sm" href="#/account" data-go="#/account" aria-label="${t('nav.account')}">${D.me.initial}</a><span class="me-name">${esc(D.me.name)}</span>
          <button type="button" class="icon-btn" data-act="palette" ${tip(t('palette') + ' (Ctrl K)')}>${icon('search', 18)}</button>
          <button type="button" class="icon-btn" id="theme-btn" data-act="theme" ${tip(t('theme'))}>${icon(S.theme === 'dark' ? 'moon' : 'sun', 18)}</button></div>
      </div></aside>`;
  }
  function frame(r, main, insp) {
    const cur = section(r); const ringOn = S.devices.some((d) => d.current && d.ring);
    return `<div class="sky" aria-hidden="true"></div>
    <header class="mtop"><a class="brand" href="#/list" data-go="#/list">${logo(26)}<span>Larmu</span></a>
      ${ringOn ? `<a class="icon-btn bell" href="#/devices" data-go="#/devices" aria-label="${t('ringOn')}">${icon('bell')}</a>` : ''}
      <button type="button" class="icon-btn" data-act="palette" ${tip(t('palette'))}>${icon('search')}</button>
      <button type="button" class="icon-btn" data-act="theme" ${tip(t('theme'))}>${icon(S.theme === 'dark' ? 'moon' : 'sun')}</button></header>
    <div class="app ${insp ? 'has-insp' : ''} ${insp && insp.includes('data-editing') ? 'editing' : ''}">
      ${side(r)}
      <main id="main" tabindex="-1" class="panel main">${bands()}<div class="view" data-key="view-${cur}${cur === 'groups' ? '-' + (groupHash() || 'list') : ''}" data-anim="view">${main}</div></main>
      ${insp || ''}
    </div>
    <nav class="tabbar" aria-label="${t('menu')}">${NAV.map(([k, h, ic]) => `<a href="${h}" data-go="${h}" ${cur === k ? 'aria-current="page"' : ''}>${icon(ic, 22)}<span>${t('navS.' + k)}</span></a>`).join('')}</nav>`;
  }
  function bands() { // always in the DOM so they can open and fold
    return `<div class="bands">
      <div class="band-wrap" data-open="${S.bands.offline}" ${S.bands.offline ? '' : 'inert'}><div class="band-in"><div class="banner req" role="status">${icon('offline', 20)}<p><strong>${t('offline.t')}</strong><span class="sep"></span>${t('offline.b')}</p><button type="button" class="btn sm" data-act="band-retry">${t('error.retry')}</button></div></div></div>
      <div class="band-wrap" data-open="${S.bands.missed}" ${S.bands.missed ? '' : 'inert'}><div class="band-in"><div class="banner aux" role="status">${icon('bell', 20)}<p><strong>${t('missed', { n: 1 })}</strong><span class="sep"></span>${fmtStr('06:30')} 기상</p><button type="button" class="btn sm" data-go="#/edit/2">${t('missed.view')}</button><button type="button" class="icon-btn" data-act="band-x" data-id="missed" ${tip(t('close'))}>${icon('x', 18)}</button></div></div></div>
    </div>`;
  }

  /* ---------------- today band: next ring + orbit ---------------- */
  const OW = 560, OH = 104, OCX = OW / 2, OCY = 84, ORX = 252, ORY = 70;
  const opt = (m) => { const a = Math.PI * (1 - m / 1440); return [OCX + ORX * Math.cos(a), OCY - ORY * Math.sin(a)]; };
  function band(empty) {
    const nm = nowMin();
    const today = empty ? [] : visible().filter((a) => a.days.includes(TODAY) && a.repeat !== 'once' && !isClosed(a.group));
    const [sx, sy] = opt(nm);
    const stars = today.map((a) => { const [x, y] = opt(M(a.time)); const g = group(a.group); const done = M(a.time) < nm;
      return `<g class="star ${done ? 'done' : ''} ${a.on ? '' : 'off'}" data-key="st-${a.id}"><circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="${done ? 3.5 : 6}" class="s-${g ? g.color : 'me'}"/>${done ? '' : `<text x="${(x - 10).toFixed(1)}" y="${(y - 10).toFixed(1)}" text-anchor="end">${fmtStr(a.time)}</text>`}</g>`; }).join('');
    const ticks = [0, 6, 12, 18, 24].map((h) => { const [x] = opt(h * 60); return `<text class="hl" x="${x.toFixed(1)}" y="${OCY + 18}" text-anchor="${h === 0 ? 'start' : h === 24 ? 'end' : 'middle'}">${String(h).padStart(2, '0')}</text>`; }).join('');
    const n = empty ? null : nextAlarm(); const a = n && n.a; const g = a && group(a.group); const f = a && fmt(a.time);
    return `<section class="band" aria-label="${t('today')}">
      <div class="band-txt">${a ? `<p class="eyebrow">${t('next')}</p>
        <p class="band-time"><span class="num">${f.t}</span>${f.ap ? `<span class="ap">${f.ap}</span>` : ''}</p>
        <p class="band-name">${orb(g && g.color)}<strong>${esc(a.name)}</strong><span class="band-in">${dayWord(n.o.d)} ${inLabel(n.o.delta)}</span></p>`
        : `<p class="eyebrow">${t('next')}</p><p class="band-none">${t('noNext')}</p>`}</div>
      <svg class="orbit" viewBox="0 0 ${OW} ${OH + 8}" role="img" aria-label="${t('today')} ${today.length}">
        <defs><radialGradient id="sunb2"><stop offset="0" class="sun-g0"/><stop offset=".45" class="sun-g1"/><stop offset="1" class="sun-g2"/></radialGradient></defs>
        <path d="M ${OCX - ORX} ${OCY} A ${ORX} ${ORY} 0 0 1 ${OCX + ORX} ${OCY}" class="o-line"/>
        <path d="M ${OCX - ORX} ${OCY} A ${ORX} ${ORY} 0 0 1 ${sx.toFixed(1)} ${sy.toFixed(1)}" class="o-past"/>
        <line x1="${OCX - ORX - 8}" x2="${OCX + ORX + 8}" y1="${OCY}" y2="${OCY}" class="o-hz"/>
        ${ticks}${stars}
        <g class="sun" style="transform:translate(${sx.toFixed(2)}px, ${sy.toFixed(2)}px)"><circle r="18" fill="url(#sunb2)"/><circle r="6" class="sun-core"/></g>
      </svg></section>`;
  }

  /* ---------------- schedules ---------------- */
  function views(r) {
    return `<div class="seg" data-ind role="group" aria-label="${t('view.list')} / ${t('view.week')}">${segInd}<a href="#/list" data-go="#/list" ${r.name !== 'week' ? 'aria-current="page"' : ''}>${icon('list', 18)}<span>${t('view.list')}</span></a><a href="#/week" data-go="#/week" ${r.name === 'week' ? 'aria-current="page"' : ''}>${icon('week', 18)}<span>${t('view.week')}</span></a></div>`;
  }
  function list(r) {
    const sel = r.peek && r.peek.id; const items = visible();
    const tods = [['dawn', 0, 360], ['morning', 360, 720], ['day', 720, 1080], ['night', 1080, 1440]];
    const rows = tods.map(([k, a0, a1]) => {
      const its = items.filter((a) => M(a.time) >= a0 && M(a.time) < a1).sort((x, y) => M(x.time) - M(y.time));
      if (!its.length) return '';
      return `<li class="div" data-key="div-${k}" aria-hidden="true"><span>${t('tod.' + k)}</span></li>` + its.map((a) => {
        const f = fmt(a.time); const g = group(a.group);
        return `<li class="row ${a.on ? '' : 'is-off'} ${sel === a.id ? 'sel' : ''}" data-key="a-${a.id}" data-anim="row">
          <span class="c-time"><span class="num">${f.t}</span>${f.ap ? `<span class="ap">${f.ap}</span>` : ''}</span>
          <span class="c-name"><a href="#/edit/${a.id}" data-go="#/edit/${a.id}" class="stretch" ${sel === a.id ? 'aria-current="true"' : ''}>${esc(a.name)}</a>
            <small class="c-sub"><span class="c-rep2">${esc(rep(a))}</span>${a.zone ? `<span class="c-zone">${icon('globe', 12)}${esc(a.zone.name)}</span>` : ''}<span class="c-grp2">${orb(g && g.color)}${g ? esc(g.name) : t('personal')}</span></small></span>
          <span class="c-rep">${esc(rep(a))}</span><span class="c-grp">${orb(g && g.color)}${g ? esc(g.name) : t('personal')}</span><span class="c-next">${nextLabel(a)}</span>
          <span class="c-sw"><button type="button" class="switch" role="switch" aria-checked="${a.on}" data-act="toggle" data-id="${a.id}" aria-label="${esc(a.name)}"><i></i></button></span></li>`; }).join('');
    }).join('');
    return `<div class="lhead" aria-hidden="true"><span>${t('f.time')}</span><span>${t('f.name')}</span><span class="c-rep">${t('f.days')}</span><span class="c-grp">${t('f.group')}</span><span class="c-next">${t('next')}</span><span></span></div><ul class="rows">${rows}</ul>`;
  }
  const HOUR = 44;
  function week(r) {
    const days = t('days'); const sel = r.peek && r.peek.id; const items = visible(); const nm = nowMin();
    const head = D.week.days.map((date, i) => `<div class="wh ${i + 1 === TODAY ? 'today' : ''}"><span>${days[i]}</span><b class="num">${date}</b></div>`).join('');
    const cols = D.week.days.map((date, i) => {
      const d = i + 1; const its = items.filter((a) => a.days.includes(d)).sort((p, q) => M(p.time) - M(q.time)); let last = -99;
      const flags = its.map((a) => { const y = M(a.time) / 60 * HOUR; const ly = Math.max(y - 11, last + 24); last = ly; const g = group(a.group);
        return `<a class="flag ${a.on ? '' : 'is-off'} ${sel === a.id ? 'sel' : ''}" data-key="f-${a.id}" href="#/edit/${a.id}" data-go="#/edit/${a.id}" style="top:${ly}px">${orb(g && g.color, 'sm')}<b class="num">${fmt(a.time).t}</b><span>${esc(a.name)}</span></a>`; }).join('');
      return `<div class="wc ${d === TODAY ? 'today' : ''}" data-day="${d}" role="group" aria-label="${days[i]} ${date}">${d === TODAY ? `<span class="nowl" data-key="nowl" style="transform:translateY(${(nm / 60 * HOUR).toFixed(1)}px)"><i></i><b class="num">${fmtStr(hhmm(nm))}</b></span>` : ''}${flags}</div>`;
    }).join('');
    const hours = Array.from({ length: 24 }, (_, h) => `<span style="top:${h * HOUR}px">${h ? String(h).padStart(2, '0') : ''}</span>`).join('');
    const dayItems = items.filter((a) => a.days.includes(TODAY)).sort((p, q) => M(p.time) - M(q.time));
    return `<div class="wk"><div class="wk-grid"><div class="wk-head"><span></span>${head}</div>
        <div class="wk-scroll" id="wks" data-morph-keep-scroll><div class="wk-body" style="height:${24 * HOUR}px" title="${esc(t('week.create'))}"><div class="hrs" aria-hidden="true">${hours}</div>${cols}</div></div></div>
      <div class="wk-day"><div class="strip" role="tablist">${D.week.days.map((date, i) => `<button type="button" role="tab" aria-selected="${i + 1 === TODAY}"><span>${days[i]}</span><b class="num">${date}</b></button>`).join('')}</div>
        <ol class="tl">${dayItems.map((a) => { const g = group(a.group); return `<li class="${M(a.time) < nm ? 'past' : ''} ${a.on ? '' : 'is-off'}" data-key="tl-${a.id}"><span class="num">${fmtStr(a.time)}</span><a href="#/edit/${a.id}" data-go="#/edit/${a.id}">${orb(g && g.color)}<span>${esc(a.name)}</span></a></li>`; }).join('')}</ol></div></div>`;
  }
  function overview() {
    const today = visible().filter((a) => a.days.includes(TODAY)).sort((p, q) => M(p.time) - M(q.time)); const n = nextAlarm(); const nm = nowMin();
    return `<aside class="panel insp" data-key="insp-today" data-anim="panel" aria-label="${t('today')}"><div class="insp-b">
      <h2 class="ih">${t('today.list')}<small>${D.now.label}</small></h2>
      <ol class="agenda">${today.map((a) => { const g = group(a.group); const past = M(a.time) < nm; const isNext = n && n.a.id === a.id && n.o.d === 0;
        return `<li class="${past ? 'past' : ''} ${isNext ? 'nx' : ''}" data-key="ag-${a.id}"><a href="#/edit/${a.id}" data-go="#/edit/${a.id}"><span class="num">${fmtStr(a.time)}</span>${orb(g && g.color)}<span class="ag-n">${esc(a.name)}</span>${isNext ? `<small>${t('upNext')}</small>` : ''}</a></li>`; }).join('') || `<li class="muted">—</li>`}</ol>
      <h2 class="ih">${t('kbd')}</h2>
      <dl class="keys"><div><dt>${kbd('N')}</dt><dd>${t('k.new')}</dd></div><div><dt>${kbd('Ctrl K')}</dt><dd>${t('k.palette')}</dd></div><div><dt>${kbd('?')}</dt><dd>${t('k.help')}</dd></div></dl>
    </div></aside>`;
  }
  function editor(r) {
    const a = S.draft; const isNew = r.peek.mode === 'new'; const days = t('days');
    const once = a.repeat === 'once' || !a.days.length; const zone = a.zone ? a.zone.name : '서울';
    return `<div class="insp-scrim" data-key="insp-scrim" data-anim="fade" data-act="close"></div><aside class="panel insp edit" data-key="insp-edit" data-anim="panel" role="dialog" aria-labelledby="ed-t" data-editing>
      <header class="ed-h"><h2 id="ed-t">${isNew ? t('new.title') : t('edit.title')}</h2><button type="button" class="icon-btn" data-act="close" ${tip(t('close') + ' (Esc)')}>${icon('x', 18)}</button></header>
      <div class="insp-b">
        ${UI.time({ id: 'f-time', time: a.time, h12: S.h12, bind: 'draft.time' })}
        <label class="field"><span class="field-l">${t('f.name')}</span><input id="f-name" class="input lg" value="${esc(a.name)}" placeholder="알람" data-autofocus></label>
        <fieldset class="fl"><legend class="field-l">${t('f.days')}</legend><div class="days">${days.map((d, i) => `<button type="button" class="day" aria-pressed="${!once && a.days.includes(i + 1)}" data-act="day" data-v="${i + 1}">${d}</button>`).join('')}</div>
          <p class="rep">${once ? t('rep.once') : esc(rep(a))}</p></fieldset>
        <div class="frs">
          ${once ? `<div class="fr" data-key="fr-date" data-anim="up"><span class="fr-l" id="f-date-l">${icon('week', 18)}<span>${t('f.date')}</span></span>${UI.date({ id: 'f-date', label: t('f.date'), labelledBy: 'f-date-l', value: S.draftDate, bind: 'draft.date' })}</div>` : ''}
          <div class="fr"><span class="fr-l" id="f-group-l">${icon('users', 18)}<span>${t('f.group')}</span></span>${UI.select({ id: 'f-group', label: t('f.group'), labelledBy: 'f-group-l', value: a.group || '', bind: 'draft.group', options: [['', t('personal')], ...DB.groups.filter((g) => !g.closed && (g.role !== 'member' || g.id === a.group)).map((g) => [g.id, g.name])] })}</div>
          <div class="fr"><span class="fr-l" id="f-zone-l">${icon('globe', 18)}<span>${t('f.zone')}</span></span>${UI.combo({ id: 'f-zone', label: t('f.zone'), labelledBy: 'f-zone-l', value: zone, bind: 'draft.zone', options: UI.ZONES })}</div>
          <div class="fr"><span class="fr-l" id="f-sound-l">${icon('volume', 18)}<span>${t('f.sound')}</span></span>${UI.sound({ id: 'f-sound', label: t('f.sound'), labelledBy: 'f-sound-l', value: a.sound, bind: 'draft.sound', options: D.sounds })}</div>
          <div class="fr col">${UI.slider({ id: 'f-snooze', label: t('f.snooze'), min: 1, max: 30, value: a.snooze, bind: 'draft.snooze', fmt: (n) => t('min', { n }) })}</div>
          <div class="fr"><span class="fr-l">${icon('browser', 18)}<span>${t('f.browser')}<small>${t('d.ringNote')}</small></span></span><button type="button" class="switch" role="switch" aria-checked="${!!a.browser}" data-act="draftBrowser" aria-label="${t('f.browser')}"><i></i></button></div>
        </div></div>
      <footer class="ed-f">${isNew ? '<span></span>' : `<button type="button" class="btn danger text" data-act="del" data-id="${a.id}">${icon('trash', 18)}<span>${t('delete')}</span></button>`}
        <span class="ed-fe"><button type="button" class="btn" data-act="close">${t('cancel')}</button><button type="button" class="btn primary" data-act="save" ${tip(t('save') + ' (Ctrl Enter)')}>${t('save')}</button></span></footer>
    </aside>`;
  }
  function schedules(r) {
    const st = S.sim.state && ['list', 'week'].includes(r.name) ? S.sim.state : r.name;
    const tools = `<div class="mh-end">${views(r)}<a class="btn primary sm new-inline" href="#/new" data-go="#/new">${icon('plus', 16)}<span>${t('new')}</span></a></div>`;
    const wnav = r.name === 'week' ? `<div class="wnav"><button type="button" class="icon-btn" ${tip(t('prevWeek'))}>${icon('left', 18)}</button><h2>${D.week.label}</h2><button type="button" class="icon-btn" ${tip(t('nextWeek'))}>${icon('right', 18)}</button><button type="button" class="btn sm">${t('today')}</button></div>` : '';
    let body;
    if (st === 'error') body = stateBlock('offline', t('error.title'), t('error.body'), `<button type="button" class="btn primary" data-act="retry">${icon('refresh', 18)}<span>${t('error.retry')}</span></button>`);
    else if (st === 'empty') body = band(true) + stateBlock('empty', t('empty.title'), t('empty.body'), `<a class="btn primary" href="#/new" data-go="#/new">${icon('plus', 18)}<span>${t('new')}</span></a>`);
    else if (st === 'loading') body = skeleton();
    else if (r.name === 'week') body = week(r);
    else body = band() + list(r);
    const insp = r.peek ? editor(r) : ['empty', 'error', 'loading'].includes(st) ? '' : overview();
    return frame(r, `<header class="mh"><h1>${t('nav.schedules')}</h1>${wnav}${tools}</header><div data-key="st-${st === 'week' || st === 'list' ? 'ok' : st}" class="sbody">${body}</div>`, insp);
  }
  function skeleton() {
    const bar = (w, h = 14) => `<span class="skel" style="width:${w};height:${h}px"></span>`;
    return `<div aria-busy="true"><span class="vh">${t('loading')}</span><div class="sk-band"><div class="sk-col">${bar('64px', 12)}${bar('160px', 40)}${bar('200px', 16)}</div>${bar('100%', 88)}</div>
      ${Array.from({ length: 6 }, () => `<div class="sk-row">${bar('64px', 24)}<span class="sk-col">${bar('60%', 16)}${bar('40%', 12)}</span>${bar('100%', 14)}${bar('48px', 28)}</div>`).join('')}</div>`;
  }
  function stateBlock(kind, title, body, action) {
    const art = kind === 'empty'
      ? `<svg width="120" height="56" viewBox="0 0 120 56" aria-hidden="true"><defs><radialGradient id="sunb2e"><stop offset="0" class="sun-g0"/><stop offset=".5" class="sun-g1"/><stop offset="1" class="sun-g2"/></radialGradient></defs><path d="M8 48 A52 40 0 0 1 112 48" class="o-line"/><line x1="0" x2="120" y1="48" y2="48" class="o-hz"/><circle cx="96" cy="26" r="12" fill="url(#sunb2e)" class="empty-sun"/></svg>`
      : `<span class="st-ic ${kind === 'offline' ? 'danger' : ''}">${icon(kind === 'offline' ? 'offline' : 'users', 26)}</span>`;
    return `<div class="state" ${kind === 'offline' ? 'role="alert"' : ''} data-anim="up" data-key="state-${kind}">${art}<h2>${title}</h2><p>${body}</p>${action}</div>`;
  }

  /* ---------------- groups ---------------- */
  const eligible = (gid) => (DB.members[gid] || []).filter((m) => !m.me && m.days < 30);
  const successor = (gid) => { const e = eligible(gid); return e.find((m) => m.role === 'admin') || e[0]; };
  function groupList(r) {
    const rows = DB.groups.map((g) => {
      const mem = DB.members[g.id]; const nx = S.alarms.filter((a) => a.group === g.id).map((a) => ({ a, o: nextOcc(a) })).filter((x) => x.o).sort((p, q) => p.o.delta - q.o.delta)[0];
      return `<li class="li g-row" data-key="g-${g.id}" data-anim="row"><a class="li-link" href="#/groups/${g.id}" data-go="#/groups/${g.id}">${orb(g.color, g.closed ? 'closed' : '')}<span class="li-t"><strong>${esc(g.name)}</strong><small>${t('role.' + g.role)}<span class="sep"></span>${t('g.count', { n: mem.length })}</small></span>
        ${g.closed ? `<span class="status off">${icon('lock', 16)}${t('g.closed')}</span>` : nx ? `<span class="g-next"><small>${t('g.nextRing')}</small><span>${dayWord(nx.o.d)} ${fmtStr(nx.a.time)}</span></span>` : ''}${icon('right', 16)}</a></li>`;
    }).join('');
    return frame(r, `<header class="mh"><h1>${t('nav.groups')}</h1></header>${DB.groups.length ? `<ul>${rows}</ul>` : stateBlock('groups', t('g.none'), t('g.noneB'), '')}`);
  }
  function groupDetail(r, gid) {
    const g = group(gid); if (!g) return groupList(r);
    if (S.gview !== gid) { S.gview = gid; S.gtab = 'members'; }
    const mem = DB.members[g.id]; const inv = S.invites[g.id] || []; const owner = g.role === 'owner' && !g.closed; const canManage = g.role !== 'member' && !g.closed;
    const alarms = S.alarms.filter((a) => a.group === g.id); const tab = S.gtab;
    const tabs = [['members', t('g.tabMembers'), mem.length], ['invites', t('g.tabInvites'), inv.length], ['alarms', t('g.tabAlarms'), alarms.length]];
    const leaveBtn = owner && mem.length === 1 ? `<button type="button" class="btn danger" id="g-leave" data-act="g-delete" data-id="${g.id}">${icon('trash', 18)}<span>${t('g.delete')}</span></button>`
      : `<button type="button" class="btn danger" id="g-leave" data-act="g-leave" data-id="${g.id}">${icon('logout', 18)}<span>${t('g.leave')}</span></button>`;
    const memberRow = (m) => `<li class="li" data-key="m-${g.id}-${m.id}" data-anim="row"><span class="av g-${g.color}">${esc(m.name[0])}</span><span class="li-t"><strong>${esc(m.name)}${m.me ? `<span class="tag-me">${t('me')}</span>` : ''}</strong><small>${t('g.joined', { d: m.joined })}<span class="sep"></span>${esc(m.seen)}${m.days >= 30 && !m.me ? `<span class="sep"></span>${t('g.inactive')}` : ''}</small></span>
      ${owner && !m.me && m.role !== 'owner' ? UI.select({ id: `role-${m.id}`, label: `${m.name} ${t('col.role')}`, value: m.role, bind: `role:${g.id}:${m.id}`, size: 'sm', options: [['admin', t('role.admin')], ['member', t('role.member')]] }) + UI.menu({ id: `mm-${m.id}`, label: `${m.name} ${t('more')}`, items: [{ label: t('g.transfer'), icon: 'arrow', ui: `transfer:${g.id}:${m.id}` }] }) : `<span class="li-r">${t('role.' + m.role)}</span>`}</li>`;
    const panels = {
      members: `<ul>${mem.map(memberRow).join('')}</ul><div class="g-leave">${leaveBtn}</div>`,
      invites: `${canManage ? `<div class="sh-row"><button type="button" class="btn primary sm" id="g-invite" data-act="invite" data-id="${g.id}">${icon('plus', 16)}<span>${t('g.newInvite')}</span></button></div>` : ''}
        ${S.fresh && S.fresh.g === g.id ? `<div class="fresh" data-anim="up" data-key="fresh-${S.fresh.url}"><code>${esc(S.fresh.url)}</code><div class="fresh-a"><button type="button" class="btn primary sm" id="g-copy" data-act="copy">${icon('copy', 16)}<span>${t('g.copy')}</span></button><small>${icon('lock', 14)}${t('g.fresh')}</small></div></div>` : ''}
        <ul>${inv.map((i) => `<li class="li ${i.expired ? 'is-off' : ''}" data-key="i-${i.id}" data-anim="row"><span class="li-ic">${icon('link', 18)}</span><span class="li-t"><code>…${esc(i.tail)}</code><small>${i.expired ? t('g.expired') : t('g.expires', { d: i.expires })}<span class="sep"></span>${t('g.uses', { n: i.uses })}</small></span>${i.expired || !canManage ? '' : `<button type="button" class="btn sm" data-act="revoke" data-id="${i.id}">${t('g.revoke')}</button>`}</li>`).join('') || `<li class="li muted" data-key="i-none">—</li>`}</ul>`,
      alarms: `<ul>${alarms.map((a) => `<li class="li ${a.on && !g.closed ? '' : 'is-off'}" data-key="ga-${a.id}"><a class="li-link" href="#/edit/${a.id}" data-go="#/edit/${a.id}"><span class="num">${fmtStr(a.time)}</span><span class="li-t"><strong>${esc(a.name)}</strong><small>${esc(rep(a))}</small></span>${icon('right', 16)}</a></li>`).join('') || `<li class="li muted">—</li>`}</ul>`,
    };
    const main = `<header class="mh"><a class="btn text sm back" href="#/groups" data-go="#/groups">${icon('left', 16)}<span>${t('g.back')}</span></a></header>
      <header class="gh">${orb(g.color, 'big' + (g.closed ? ' closed' : ''))}<div class="gh-t"><h1>${esc(g.name)}</h1><p>${g.closed ? `<span class="status off">${icon('lock', 14)}${t('g.closed')}</span><span class="sep"></span>` : ''}${t('role.' + g.role)}<span class="sep"></span>${t('g.count', { n: mem.length })}</p></div></header>
      ${g.closed ? `<div class="banner aux g-note">${icon('lock', 20)}<p>${t('g.closedNote')}</p></div>` : ''}
      <div class="tabs ul" role="tablist" data-ind aria-label="${esc(g.name)}">${segInd}${tabs.map(([k, l, n]) => `<button type="button" role="tab" class="tab" id="gt-${k}" aria-controls="gp" aria-selected="${tab === k}" tabindex="${tab === k ? 0 : -1}" data-act="gtab" data-id="${k}">${l}<span class="count">${n}</span></button>`).join('')}</div>
      <div id="gp" role="tabpanel" aria-labelledby="gt-${tab}" class="gpanel" data-key="gp-${g.id}-${tab}" data-anim="up">${panels[tab]}</div>`;
    return frame(r, main);
  }

  /* ---------------- devices ---------------- */
  function devices(r) {
    const ic = { phone: 'phone', browser: 'browser', desktop: 'desktop' };
    const alarmDev = S.devices.filter((d) => d.kind !== 'browser').length; const webDev = S.devices.filter((d) => d.kind === 'browser').length;
    const meter = (id, label, u, m) => { const c = 2 * Math.PI * 16; return `<div class="um"><svg width="40" height="40" viewBox="0 0 40 40" aria-hidden="true"><circle cx="20" cy="20" r="16" class="um-bg"/><circle cx="20" cy="20" r="16" class="um-fg" data-key="${id}" stroke-dasharray="${c.toFixed(1)}" style="stroke-dashoffset:${(c * (1 - u / m)).toFixed(1)}"/></svg><span><b class="num">${u}<small>/${m}</small></b><small>${label}</small></span></div>`; };
    const st = (d) => d.state === 'applied' ? `<span class="status ok">${icon('check', 16)}${t('d.applied')}</span>` : `<span class="status warn">${icon('clock', 16)}${t('d.pending')}</span>`;
    const cur = S.devices.find((d) => d.current); const others = S.devices.filter((d) => !d.current);
    return frame(r, `<header class="mh"><h1>${t('d.title')}</h1><div class="mh-end meters">${meter('um1', t('d.alarmDevices'), alarmDev, D.plan.devices.max)}${meter('um2', t('d.webLogins'), webDev, D.plan.web.max)}</div></header>
      ${cur ? `<section class="sec"><h2 class="sh">${t('d.thisBrowser')}</h2><div class="here">
        <span class="li-ic big">${icon('browser', 24)}</span><span class="li-t"><strong>${esc(cur.name)}</strong><small>${esc(cur.os)}</small></span>
        <div class="here-ring"><span class="li-t"><strong>${t('d.ringHere')}</strong><small>${t('d.ringNote')}</small></span>
          <button type="button" class="btn sm" id="test-ring" data-act="test-ring" ${cur.ring ? '' : 'disabled'}>${icon('volume', 16)}<span>${t('d.test')}</span></button>
          <button type="button" class="switch" id="ring-sw" role="switch" aria-checked="${!!cur.ring}" data-act="browser" data-id="${cur.id}" aria-label="${t('d.ringHere')}"><i></i></button></div></div></section>` : ''}
      <section class="sec"><h2 class="sh">${t('others')}<span class="count">${others.length}</span></h2>
        <ul>${others.map((d) => `<li class="li dev" data-key="d-${d.id}" data-anim="row"><span class="li-ic">${icon(ic[d.kind], 20)}</span><span class="li-t"><strong>${esc(d.name)}</strong><small>${esc(d.os)}<span class="sep"></span>${t('d.seen', { t: d.seen })}</small><small class="dst-n">${st(d)}</small></span>
          ${st(d)}<button type="button" class="btn sm" id="so-${d.id}" data-act="signout" data-id="${d.id}">${t('d.signout')}</button></li>`).join('')}</ul></section>`);
  }

  /* ---------------- account ---------------- */
  function account(r) {
    const row = (label, ctl, id) => `<div class="srow"><span class="s-l" id="${id}-l">${label}</span><div class="s-c">${ctl}</div></div>`;
    const seg = (id, items, cur, act) => `<span class="seg" data-ind role="radiogroup" aria-labelledby="${id}-l">${segInd}${items.map(([v, l]) => `<button type="button" role="radio" id="${id}-${v}" data-act="${act}" data-v="${v}" aria-checked="${cur === v}">${l}</button>`).join('')}</span>`;
    return frame(r, `<header class="mh"><h1>${t('a.title')}</h1></header><div class="narrow">
      <section class="sec"><div class="me-card"><span class="av me lg">${D.me.initial}</span><span class="li-t"><strong>${esc(D.me.name)}</strong><small>${esc(D.me.email)}</small></span><span class="plan">${t('a.plan')} ${t('a.free')}</span></div></section>
      <section class="sec"><h2 class="sh">${t('a.format')}</h2>
        ${row(t('a.lang'), UI.select({ id: 's-lang', label: t('a.lang'), labelledBy: 's-lang-l', value: S.lang, bind: 'lang', options: [['ko', '한국어'], ['en', 'English'], ['ja', '日本語']] }), 's-lang')}
        ${row(t('a.theme'), seg('s-theme', [['light', t('light')], ['dark', t('dark')], ['system', t('a.themeSys')]], S.themePref, 'theme-pref'), 's-theme')}
        ${row(t('a.format'), seg('s-fmt', [['0', t('a.h24')], ['1', t('a.h12')]], S.h12 ? '1' : '0', 'h12'), 's-fmt')}
        ${row(t('a.zone'), UI.combo({ id: 's-zone', label: t('a.zone'), labelledBy: 's-zone-l', value: S.zone, bind: 'zone', options: UI.ZONES }), 's-zone')}</section>
      <section class="sec"><h2 class="sh">${t('a.data')}</h2>
        ${row(t('a.export'), `<button type="button" class="btn sm ${S.exporting ? 'is-loading' : ''}" id="exp" data-act="export" ${S.exporting ? 'aria-busy="true"' : ''}>${icon(S.exporting ? 'refresh' : 'download', 16, S.exporting ? 'spin-ic' : '')}<span>${S.exporting ? t('a.exporting') : t('a.exportNote')}</span></button>`, 's-exp')}
        ${row(t('a.signout'), `<button type="button" class="btn sm" data-act="logout">${icon('logout', 16)}<span>${t('a.signout')}</span></button>`, 's-out')}</section>
      <section class="sec danger"><h2 class="sh">${t('a.delete')}</h2>${row(t('a.delete'), `<button type="button" class="btn danger sm" id="del-acc" data-act="ask-delete">${t('a.delete')}</button>`, 's-del')}</section></div>`);
  }

  /* ---------------- ringing ---------------- */
  function ring() {
    if (!S.ring) S.ring = { queue: [3, 4], i: 0, phase: 'ringing', from: S.ringFrom || '#/list' };
    const R = S.ring; const a = Proto.alarm(R.queue[R.i]); const f = fmt(a.time); const g = group(a.group);
    const nextA = R.queue[R.i + 1] && Proto.alarm(R.queue[R.i + 1]);
    const hold = R.phase === 'hold'; const left = hold ? Math.max(0, Math.ceil((R.holdEnd - Date.now()) / 1000)) : 0;
    return `<div class="ring ${R.phase}" data-key="ring-${R.i}" role="alertdialog" aria-labelledby="ring-name" aria-describedby="ring-time">
      <div class="ring-sky" aria-hidden="true"><i class="ring-dawn"></i><i class="ring-sun"></i></div>
      <div class="ring-in">
        ${nextA ? `<p class="ring-next">${t('ring.next', { t: fmtStr(nextA.time), n: esc(nextA.name) })}</p>` : ''}
        <div class="ring-head"><p class="ring-date">12월 10일 목요일</p><p class="ring-time" id="ring-time"><span class="num">${f.t}</span>${f.ap ? `<span class="ap">${f.ap}</span>` : ''}</p>
          <h1 id="ring-name">${esc(a.name)}</h1>${g ? `<p class="ring-group">${orb(g.color)}${esc(g.name)}</p>` : ''}</div>
        ${hold ? `<div class="hold" data-anim="up" data-key="hold"><div class="hold-dial"><svg class="hold-ring" viewBox="0 0 120 120" aria-hidden="true"><circle cx="60" cy="60" r="54" class="hold-bg"/><circle cx="60" cy="60" r="54" class="hold-fg" style="animation-delay:${-Math.max(0, 5000 - (R.holdEnd - Date.now()))}ms"/></svg><span class="hold-n num" aria-live="polite">${left}</span></div>
            <p class="hold-t">${t('ring.hold', { s: left, g: esc(g ? g.name : '') })}</p><button type="button" class="btn ring-allb" id="only-me" data-act="ring-only">${t('ring.onlyMe')}</button></div>`
          : `<button type="button" class="ring-stop" id="ring-stop" data-act="ring-stop" data-autofocus>${t('ring.stop')}</button>
        <div class="ring-ctl">
          <div class="ring-sn"><button type="button" class="icon-btn" data-act="snooze-dec" aria-label="−1">${icon('minus')}</button><button type="button" class="ring-again" id="ring-snooze" data-act="ring-snooze">${t('ring.snooze', { n: S.snooze })}</button><button type="button" class="icon-btn" data-act="snooze-inc" aria-label="+1">${icon('plus')}</button></div>
          <div class="ring-foot"><span>${icon('browser', 16)}${t('ring.scope')}</span><button type="button" class="ring-link" data-act="ring-more" aria-expanded="${S.ringMore}">${t('ring.more')}${icon('down', 16)}</button></div>
          <div class="band-wrap" data-open="${!!S.ringMore}" ${S.ringMore ? '' : 'inert'}><div class="band-in"><div class="ring-all"><button type="button" class="btn ring-allb" data-act="ring-all">${t('ring.all')}</button><small>${t('ring.allNote')}</small></div></div></div>
        </div>`}
      </div></div>`;
  }

  /* ---------------- login ---------------- */
  const QR_LIFE = 120;
  const qrLeftS = () => Math.max(0, QR_LIFE - Math.floor((Date.now() - S.qr.born) / 1000));
  function login() {
    const left = qrLeftS(); const ch = S.chooser;
    return `<div class="sky" aria-hidden="true"></div><div class="login"><main id="main" tabindex="-1" class="panel lcard">
      <div class="lc-a"><span class="brand">${logo(32)}<span>Larmu</span></span><h1>${t('login.title')}</h1>
        <button type="button" class="btn google" id="g-btn" data-act="google">${google(20)}<span>${t('login.google')}</span></button>
        <p class="limit">${icon('alert', 16)}<span>${t('login.limit')}</span></p></div>
      <div class="lc-or" aria-hidden="true"><span>${t('login.or')}</span></div>
      <section class="lc-b" aria-labelledby="qr-t">
        <div class="qr-wrap ${S.qr.state}" data-key="qr-${S.qr.seed}" data-anim="fade">${qr(S.qr.seed, 168)}${S.qr.state !== 'wait' ? `<div class="qr-over" data-anim="fade" data-key="qo-${S.qr.state}">${S.qr.state === 'approved' ? `<span class="st-ic ok">${icon('check', 28)}</span>` : '<b class="qr-code num">47</b>'}</div>` : ''}</div>
        <h2 id="qr-t">${t('login.qr')}</h2><p aria-live="polite">${S.qr.state === 'scanned' ? t('login.scanned', { c: '47' }) : S.qr.state === 'approved' ? t('login.approved') : t('login.qrHint')}</p>
        <div class="qr-life" aria-hidden="true"><i data-key="ql-${S.qr.seed}" style="animation-delay:-${QR_LIFE - left}s"></i></div>
        <p class="qr-left"><span id="qr-left">${t('login.left', { s: left })}</span><button type="button" class="icon-btn" data-act="qr-new" ${tip(t('login.qrRefresh'))}>${icon('refresh', 18)}</button></p>
        ${capture ? '' : `<div class="qr-sim"><button type="button" class="btn sm" id="qr-scan" data-act="qr-scan" ${S.qr.state !== 'wait' ? 'disabled' : ''}>${t('login.simScan')}</button><button type="button" class="btn sm" id="qr-approve" data-act="qr-approve" ${S.qr.state !== 'scanned' ? 'disabled' : ''}>${t('login.simApprove')}</button><button type="button" class="btn text sm" data-act="qr-expire">${t('login.expire')}</button></div>`}</section>
      <footer class="lc-f">${UI.select({ id: 'l-lang', label: t('a.lang'), value: S.lang, bind: 'lang', size: 'sm', icon: 'globe', options: [['ko', '한국어'], ['en', 'English'], ['ja', '日本語']] })}<button type="button" class="icon-btn" data-act="theme" ${tip(t('theme'))}>${icon(S.theme === 'dark' ? 'moon' : 'sun', 18)}</button></footer>
    </main>
    ${ch ? `<div class="chooser-layer" data-key="chooser" data-anim="fade"><div class="chooser" role="dialog" aria-modal="true" aria-labelledby="ch-t">
      <header class="ch-h"><span class="gmark">${google(18)}</span><span>${t('login.with')}</span></header><h2 id="ch-t">${t('login.chooser')}</h2>
      ${ch === 'open' ? `<button type="button" class="ch-acc" id="ch-acc" data-act="google-pick"><span class="av me sm">${D.me.initial}</span><span class="li-t"><strong>${esc(D.me.name)}</strong><small>${esc(D.me.email)}</small></span>${icon('right', 16)}</button>
        <button type="button" class="btn text sm" data-act="google-pick">${t('login.other')}</button><div class="ch-f"><button type="button" class="btn sm" data-act="google-x">${t('login.cancel')}</button></div>`
        : `<p class="ch-wait" data-anim="fade" data-key="chw-${ch}">${ch === 'done' ? `<span class="status ok">${icon('check', 18)}${t('login.done')}</span>` : `<span class="status info">${icon('refresh', 18, 'spin-ic')}${t('login.signing')}</span>`}</p>`}
    </div></div>` : ''}</div>`;
  }

  /* ---------------- modal, palette, simulator ---------------- */
  function modalHtml() {
    const m = S.modal; if (!m) return '';
    const btn = (l, act, cls = '', extra = '') => `<button type="button" class="btn ${cls}" data-act="${act}" ${extra}>${l}</button>`;
    let body = ''; let actions = '';
    if (m.type === 'confirm') { body = (m.body ? `<p>${m.body}</p>` : '') + (m.html || ''); actions = btn(m.no || t('cancel'), 'modal-x') + btn(m.yes, 'modal-yes', m.danger ? 'danger' : 'primary', 'id="m-yes"'); }
    if (m.type === 'help') {
      const rows = [['N', t('k.new')], ['Ctrl K|/', t('k.palette')], ['W|L', t('k.views')], ['Ctrl Enter', t('k.save')], ['Esc', t('k.close')], ['Enter|S', t('k.ring')], ['?', t('k.help')]];
      body = `<dl class="keys help">${rows.map(([k, l]) => `<div><dt>${k.split('|').map(kbd).join(' ')}</dt><dd>${l}</dd></div>`).join('')}</dl><p class="field-h">${t('k.note')}</p>`; actions = btn(t('close'), 'modal-x', 'primary', 'id="m-yes"');
    }
    if (m.type === 'ringsetup') {
      const s = m.step; const steps = [[t('d.step1'), t('d.step1b'), 'bell'], [t('d.step2'), t('d.step2b'), 'alert'], [t('d.step3'), t('d.step3b'), 'volume']];
      m.title = steps[s - 1][0];
      body = `<ol class="steps" aria-label="${t('d.step', { i: s })}">${steps.map((x, i) => `<li class="${i + 1 < s ? 'done' : i + 1 === s ? 'cur' : ''}"><span class="st-n">${i + 1 < s ? icon('check', 14) : i + 1}</span></li>`).join('')}</ol>
        <div class="step-b" data-key="step-${s}" data-anim="up"><span class="st-ic">${icon(steps[s - 1][2], 24)}</span><p>${steps[s - 1][1]}</p>
        ${s === 2 ? (m.allowed ? `<span class="status ok">${icon('check', 16)}${t('d.allowed')}</span>` : btn(t('d.allow'), 'rs-allow', 'sm', 'id="rs-allow"')) : ''}
        ${s === 3 ? btn(`${icon('play', 16)}<span>${t('d.test')}</span>`, 'test-ring', 'sm', 'id="rs-test"') : ''}</div>`;
      actions = btn(t('cancel'), 'modal-x') + (s < 3 ? btn(t('d.next'), 'rs-next', 'primary', `id="m-yes" ${s === 2 && !m.allowed ? 'disabled' : ''}`) : btn(t('d.finish'), 'rs-finish', 'primary', 'id="m-yes"'));
    }
    if (m.type === 'delacc2') {
      body = `<label class="field"><span class="field-l">${t('a.delType')}</span><input class="input" id="del-word" value="${esc(m.word || '')}" autocomplete="off"></label>`;
      actions = btn(t('cancel'), 'modal-x') + btn(t('a.delete'), 'delacc-go', 'danger', `id="m-yes" ${(m.word || '').trim() === t('a.delWord') ? '' : 'disabled'}`);
    }
    return `<div class="mlayer" data-key="m-${m.type}-${m.title}" data-anim="fade"><div class="scrim" data-act="modal-x"></div>
      <div class="dlg" role="dialog" aria-modal="true" aria-labelledby="m-t"><h2 id="m-t">${m.title}</h2><div class="dlg-body">${body}</div><div class="dlg-a">${actions}</div></div></div>`;
  }
  function commands() {
    const go = (l, h, ic, k) => ({ label: l, icon: ic, go: h, k });
    return [go(t('k.new'), '#/new', 'plus', 'N'), go(t('view.list'), '#/list', 'list', 'L'), go(t('view.week'), '#/week', 'week', 'W'), go(t('nav.groups'), '#/groups', 'users'), go(t('nav.devices'), '#/devices', 'devices'), go(t('nav.account'), '#/account', 'user'),
      ...S.alarms.map((a) => go(fmtStr(a.time) + '  ' + a.name, '#/edit/' + a.id, 'clock')), ...DB.groups.map((g) => go(g.name, '#/groups/' + g.id, 'users')),
      { label: t('sim.ring'), icon: 'bell', act: 'sim-ring' }, { label: t('theme') + ': ' + (S.theme === 'dark' ? t('light') : t('dark')), icon: S.theme === 'dark' ? 'sun' : 'moon', act: 'theme' }, { label: t('k.help'), icon: 'alert', act: 'help', k: '?' }];
  }
  function paletteHtml() {
    if (!S.palette) return '';
    const q = S.pq.trim().toLowerCase(); const list = commands().filter((c) => !q || c.label.toLowerCase().includes(q)).slice(0, 8);
    S.pi = Math.min(S.pi, Math.max(0, list.length - 1)); S.plist = list;
    return `<div class="mlayer pal-layer" data-key="pal" data-anim="fade"><div class="scrim" data-act="palette-x"></div><div class="pal" role="dialog" aria-modal="true" aria-label="${t('palette')}">
      <div class="pal-in">${icon('search', 18)}<input id="pal-q" value="${esc(S.pq)}" placeholder="${t('palette.hint')}" role="combobox" aria-expanded="true" aria-controls="pal-l" aria-activedescendant="pal-o${S.pi}" autocomplete="off">${kbd('Esc')}</div>
      <ul id="pal-l" role="listbox" class="listbox pal-l" aria-label="${t('palette')}">${list.map((c, i) => `<li role="option" id="pal-o${i}" class="opt ${i === S.pi ? 'active' : ''}" aria-selected="${i === S.pi}" data-pi="${i}">${icon(c.icon, 16)}<span>${esc(c.label)}</span>${c.k ? kbd(c.k) : ''}</li>`).join('') || '<li class="opt-empty">—</li>'}</ul></div></div>`;
  }
  function simHtml() {
    if (capture) return '';
    const st = S.sim.state || 'normal';
    return `<div class="sim" data-key="sim"><button type="button" class="btn sm sim-btn" id="sim-btn" data-act="sim" aria-expanded="${S.sim.open}">${icon('bell', 16)}<span>${t('sim')}</span></button>
      ${S.sim.open ? `<div class="sim-p" data-anim="up" data-key="simp" role="group" aria-label="${t('sim')}">
        <button type="button" class="btn primary sm" id="sim-ring" data-act="sim-ring">${icon('bell', 16)}<span>${t('sim.ring')}</span></button>
        ${UI.check({ label: t('sim.missed'), checked: S.bands.missed, attrs: 'id="sim-missed" data-act="sim-band" data-id="missed"' })}
        ${UI.check({ label: t('sim.offline'), checked: S.bands.offline, attrs: 'id="sim-offline" data-act="sim-band" data-id="offline"' })}
        <fieldset class="sim-st"><legend class="field-l">${t('sim.state')}</legend>${[['normal', t('sim.normal')], ['empty', t('sim.empty')], ['error', t('sim.error')], ['loading', t('loading')]].map(([v, l]) => `<label class="chk"><input type="radio" class="radio" name="sim-st" id="sim-st-${v}" value="${v}" data-act="sim-state" data-v="${v}" ${st === v ? 'checked' : ''}>${esc(l)}</label>`).join('')}</fieldset>
        ${UI.check({ label: t('sim.fast'), checked: clock.speed > 1, attrs: 'id="sim-fast" data-act="sim-fast"' })}
        ${UI.check({ label: t('sim.reduce'), checked: document.documentElement.classList.contains('reduce-motion'), attrs: 'id="sim-reduce" data-act="sim-reduce"' })}
        <div class="sim-row"><button type="button" class="btn sm" data-act="logout">${t('sim.logout')}</button><a class="btn sm" href="system.html">${t('sim.system')}</a><button type="button" class="btn text sm" data-act="sim-reset">${t('sim.reset')}</button></div>
      </div>` : ''}</div>`;
  }

  /* ---------------- render entry ---------------- */
  function render0(r) {
    if (r.name === 'login' || !S.authed) return login();
    if (r.name === 'ring') return ring();
    if (r.name === 'groups') { const gid = groupHash(); return gid ? groupDetail(r, gid) : groupList(r); }
    if (r.name === 'devices') return devices(r);
    if (r.name === 'account') return account(r);
    return schedules(r);
  }
  const rootKey = (r) => (r.name === 'login' || !S.authed ? 'login' : r.name === 'ring' ? 'ring' : 'app');
  function renderAll(r) { return `<div class="root" data-key="root-${rootKey(r)}" data-anim="view">${render0(r)}</div>${modalHtml()}${paletteHtml()}${simHtml()}`; }
  /* idle: the glass blur comes back 1.2 s after the last input or render */
  let idleT = null;
  const busy = () => { if (capture) return; const root = document.documentElement; if (root.classList.contains('idle')) root.classList.remove('idle'); clearTimeout(idleT); idleT = setTimeout(() => root.classList.add('idle'), 1200); };
  if (capture) document.documentElement.classList.add('idle');
  ['pointermove', 'pointerdown', 'keydown', 'wheel', 'scroll'].forEach((ev) => addEventListener(ev, busy, { passive: true, capture: true }));
  /* the phone's top bar stays on top and turns solid once the page has scrolled under it (U4) */
  const barState = () => { const m = document.querySelector('.mtop'); if (m) m.toggleAttribute('data-scrolled', scrollY > 0); };
  addEventListener('scroll', barState, { passive: true });
  function mount(html, r) {
    busy();
    const ws = document.getElementById('wks'); const keep = ws ? ws.scrollTop : null;
    Morph.morph(document.getElementById('app'), html);
    const ws2 = document.getElementById('wks'); if (ws2 && keep !== null) ws2.scrollTop = keep;
    document.querySelectorAll('.panel.enter-from, .panel.leaving').forEach((p) => { p.classList.add('is-moving'); setTimeout(() => p.classList.remove('is-moving'), Morph.durOf(p, '--dur-slow') + 60); });
    barState();
  }

  /* ---------------- toasts ---------------- */
  let toastTimer = null;
  function toast(msg, undo) {
    const box = document.getElementById('toast');
    box.querySelectorAll('.toast:not(.leaving)').forEach((x) => Morph.leave(x));
    const el = document.createElement('div');
    el.className = 'toast'; el.setAttribute('role', 'status'); el.setAttribute('data-anim', 'toast');
    el.innerHTML = `<span>${esc(msg)}</span>${undo ? `<button type="button" class="toast-act" data-act="undo">${t('undo')}</button>` : ''}<button type="button" class="toast-x" data-act="toast-x" aria-label="${t('close')}">${icon('x', 16)}</button>`;
    box.appendChild(el); Morph.enter(el);
    clearTimeout(toastTimer);
    if (!capture) toastTimer = setTimeout(() => Morph.leave(el), Morph.durOf(document.documentElement, '--dur-toast') || 6000);
  }

  /* ---------------- theme ---------------- */
  const sysDark = matchMedia('(prefers-color-scheme: dark)');
  const resolveTheme = () => (S.themePref === 'system' ? (sysDark.matches ? 'dark' : 'light') : S.themePref);
  function applyTheme(pref) {
    S.themePref = pref; localStorage.setItem('v4-themepref', pref);
    const next = resolveTheme();
    const go = () => { S.theme = next; localStorage.setItem('v4-theme', next); render(); };
    if (next !== S.theme && document.startViewTransition && !Morph.reduced()) document.startViewTransition(go); else go();
  }
  sysDark.addEventListener('change', () => { if (S.themePref === 'system') applyTheme('system'); });
  S.theme = resolveTheme();

  /* ---------------- actions ---------------- */
  const snap = () => JSON.stringify({ ...S.draft, name: (document.getElementById('f-name') || { value: S.draft.name }).value, _date: S.draftDate });
  const dirty = () => S.draft && S.draftBase && S.draftBase !== snap();
  function closeEditor(force) {
    if (!force && dirty()) return modal({ type: 'confirm', title: t('discard.t'), yes: t('discard.go'), no: t('discard.keep'), danger: true, run: () => { S.modal = null; closeEditor(true); }, back: 'f-name' });
    S.draft = null; location.hash = '#/' + S.base;
  }
  function leaveGroup(gid, kind) {
    const g = group(gid);
    if (kind === 'hand') { const pick = S.modal && S.modal.pick; const m = DB.members[gid].find((x) => x.id === pick) || successor(gid); m.role = 'owner'; }
    DB.groups.splice(DB.groups.indexOf(g), 1); S.alarms = S.alarms.filter((a) => a.group !== gid);
    S.modal = null; location.hash = '#/groups'; render();
    toast(kind === 'delete' ? t('g.deleted') : `${t('g.leftT')} (${g.name})`);
  }
  const dowOf = (d) => ((new Date(d.y, d.m - 1, d.d).getDay() + 6) % 7) + 1;
  const ACTS = {
    theme: () => applyTheme(S.theme === 'dark' ? 'light' : 'dark'),
    'theme-pref': (el) => applyTheme(el.dataset.v),
    h12: (el) => { S.h12 = el.dataset.v === '1'; localStorage.setItem('v4-h12', S.h12 ? '1' : '0'); render(); },
    toggle: (el) => { const a = Proto.alarm(el.dataset.id); a.on = !a.on; render(); },
    day: (el) => { const d = Number(el.dataset.v); const a = S.draft; if (a.repeat === 'once') { a.days = [d]; a.repeat = 'custom'; } else { const i = a.days.indexOf(d); if (i >= 0) a.days.splice(i, 1); else a.days.push(d); a.days.sort(); a.repeat = 'custom'; } render(); },
    save: () => {
      const d = S.draft; const nameEl = document.getElementById('f-name'); d.name = (nameEl && nameEl.value.trim()) || '알람';
      if (!d.days.length || d.repeat === 'once') { d.repeat = 'once'; d.days = [dowOf(S.draftDate)]; d.date = UI.fmtDate(S.draftDate); }
      if (d._for.startsWith('new')) { const id = Math.max(0, ...S.alarms.map((a) => a.id)) + 1; const { _for, ...rest } = d; S.alarms.push({ ...rest, id, on: true }); }
      else { const { _for, ...rest } = d; Object.assign(Proto.alarm(d.id), rest); }
      S.draft = null; S.draftBase = null; location.hash = '#/' + S.base; toast(t('saved'));
    },
    del: (el) => { const i = S.alarms.findIndex((a) => a.id === Number(el.dataset.id)); if (i < 0) return; S.removed = { a: S.alarms[i], i }; S.alarms.splice(i, 1); S.draft = null; S.draftBase = null; location.hash = '#/' + S.base; toast(t('deleted'), true); },
    undo: () => { if (S.removed) { S.alarms.splice(S.removed.i, 0, S.removed.a); S.removed = null; render(); } document.querySelectorAll('#toast .toast').forEach((x) => Morph.leave(x)); },
    'toast-x': (el) => Morph.leave(el.closest('.toast')),
    close: () => closeEditor(false),
    hide: (el) => { S.hidden[el.dataset.id] = !el.checked; render(); },
    'band-x': (el) => { S.bands[el.dataset.id] = false; render(); },
    'band-retry': () => { S.bands.offline = false; render(); toast(t('saved')); },
    retry: () => { S.sim.state = 'loading'; render(); setTimeout(() => { S.sim.state = null; render(); }, 1200); },
    gtab: (el) => { S.gtab = el.dataset.id; render(); focusId('gt-' + el.dataset.id); },
    invite: (el) => { const g = el.dataset.id; const tail = Math.random().toString(36).slice(2, 6); S.invites[g].unshift({ id: 'n' + tail, tail, expires: '12월 16일', uses: 0 }); S.fresh = { g, url: 'https://larmu.app/i#' + tail + 'Hq82LmZ0' + tail }; S.gtab = 'invites'; render(); toast(t('g.created')); },
    copy: () => { try { navigator.clipboard.writeText(S.fresh ? S.fresh.url : ''); } catch (e) { /* clipboard may be blocked */ } toast(t('g.copied')); },
    revoke: (el) => { for (const g in S.invites) S.invites[g] = S.invites[g].filter((i) => i.id !== el.dataset.id); S.fresh = null; render(); toast(t('g.revoked')); },
    'g-leave': (el) => {
      const gid = el.dataset.id; const g = group(gid);
      if (g.role !== 'owner' || g.closed) return modal({ type: 'confirm', title: t('confirmLeave'), body: t('g.memberLeaveB'), yes: t('g.leave'), danger: true, run: () => leaveGroup(gid, 'member'), back: 'g-leave' });
      const succ = successor(gid);
      if (succ) {
        const el2 = eligible(gid);
        return modal({ type: 'confirm', title: t('confirmLeave'), body: t('g.leaveSucc', { n: esc(succ.name) }), pick: succ.id, gid,
          html: el2.length > 1 ? `<fieldset class="fl pick-list"><legend class="field-l">${t('g.pickOther')}</legend>${el2.map((m) => `<label class="chk"><input type="radio" class="radio" name="succ" value="${m.id}" data-act="pick-succ" ${m.id === succ.id ? 'checked' : ''}>${esc(m.name)}<small class="muted">${t('role.' + m.role)}</small></label>`).join('')}</fieldset>` : '',
          yes: t('g.leaveHand'), danger: true, run: () => leaveGroup(gid, 'hand'), back: 'g-leave' });
      }
      return modal({ type: 'confirm', title: t('confirmLeave'), body: t('g.leaveClose'), yes: t('g.closeLeave'), danger: true, run: () => leaveGroup(gid, 'close'), back: 'g-leave' });
    },
    'pick-succ': (el) => { const m = S.modal; if (!m) return; m.pick = el.value; const mm = DB.members[m.gid].find((x) => x.id === el.value); m.body = t('g.leaveSucc', { n: esc(mm.name) }); m.html = m.html.replace(/ checked/g, '').replace(`value="${el.value}"`, `value="${el.value}" checked`); render(); },
    'g-delete': (el) => modal({ type: 'confirm', title: t('g.deleteT'), body: t('g.deleteB'), yes: t('g.delete'), danger: true, run: () => leaveGroup(el.dataset.id, 'delete'), back: 'g-leave' }),
    browser: (el) => { const d = S.devices.find((x) => x.id === el.dataset.id); if (d.ring) { d.ring = false; render(); toast(t('d.ringOffT')); } else modal({ type: 'ringsetup', step: 1, allowed: false, back: 'ring-sw' }); },
    'rs-next': () => { S.modal.step++; render(); setTimeout(() => focusId(S.modal && S.modal.step === 2 && !S.modal.allowed ? 'rs-allow' : 'm-yes'), 0); },
    'rs-allow': () => { S.modal.allowed = true; render(); focusId('m-yes'); },
    'rs-finish': () => { S.devices.find((x) => x.current).ring = true; closeModal(); toast(t('d.ringOnT')); },
    'test-ring': (el) => { UI.preview(el); },
    signout: (el) => { const d = S.devices.find((x) => x.id === el.dataset.id); modal({ type: 'confirm', title: t('d.signoutT', { n: esc(d.name) }), body: t('d.signoutB'), yes: t('d.signout'), danger: true, back: 'so-' + d.id, run: () => { S.devices.splice(S.devices.indexOf(d), 1); S.modal = null; render(); toast(t('d.signedOut', { n: d.name })); } }); },
    export: () => { if (S.exporting) return; S.exporting = true; render(); setTimeout(() => {
      S.exporting = false; render();
      try { if (!capture && !navigator.webdriver) { const blob = new Blob([JSON.stringify({ account: D.me, alarms: S.alarms, groups: DB.groups }, null, 2)], { type: 'application/json' }); const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = 'larmu-export.json'; a.click(); } } catch (e) { /* ignore */ }
      toast(t('a.exported')); }, 1200); },
    'ask-delete': () => {
      const owned = DB.groups.filter((g) => g.role === 'owner' && !g.closed);
      const lines = owned.map((g) => { const s = successor(g.id); return DB.members[g.id].length === 1 ? t('a.delAlone', { g: esc(g.name) }) : s ? t('a.delSucc', { g: esc(g.name), n: esc(s.name) }) : t('a.delNone', { g: esc(g.name) }); });
      modal({ type: 'confirm', title: t('confirmDelete'), body: t('confirmDeleteBody'), html: lines.length ? `<ul class="del-list">${lines.map((l) => `<li>${icon('users', 16)}<span>${l}</span></li>`).join('')}</ul>` : '', yes: t('a.continue'), danger: true, back: 'del-acc',
        run: () => { S.modal = { type: 'delacc2', title: t('a.delT2'), word: '', back: 'del-acc' }; render(); setTimeout(() => focusId('del-word'), 0); } });
    },
    'delacc-go': () => { S.modal = null; S.authed = false; location.hash = '#/login'; render(); toast(t('a.deleted')); },
    logout: () => { S.authed = false; S.modal = null; S.sim.open = false; S.chooser = null; S.qr = { seed: S.qr.seed + 1, born: Date.now(), state: 'wait' }; location.hash = '#/login'; render(); },
    'modal-x': () => closeModal(),
    'modal-yes': () => { const m = S.modal; if (m && m.run) m.run(); else closeModal(); },
    help: () => { S.palette = false; modal({ type: 'help', title: t('help.t') }); },
    palette: () => { S.palette = true; S.pq = ''; S.pi = 0; render(); focusId('pal-q'); },
    'palette-x': () => { S.palette = false; render(); },
    sim: () => { S.sim.open = !S.sim.open; render(); },
    'sim-ring': () => { S.palette = false; S.sim.open = false; S.ring = null; S.ringMore = false; S.ringFrom = location.hash && location.hash !== '#/ring' ? location.hash : '#/list'; location.hash = '#/ring'; setTimeout(() => focusId('ring-stop'), 50); },
    'sim-band': (el) => { S.bands[el.dataset.id] = el.checked; render(); },
    'sim-state': (el) => { S.sim.state = el.dataset.v === 'normal' ? null : el.dataset.v; if (!['#/list', '#/week'].includes(location.hash)) location.hash = '#/list'; else render(); },
    'sim-fast': (el) => { setSpeed(el.checked ? 60 : 1); render(); },
    'sim-reduce': (el) => { document.documentElement.classList.toggle('reduce-motion', el.checked); render(); },
    'sim-reset': () => { location.hash = '#/list'; location.reload(); },
    google: () => { S.chooser = 'open'; render(); focusId('ch-acc'); },
    'google-x': () => { S.chooser = null; render(); focusId('g-btn'); },
    'google-pick': () => { S.chooser = 'loading'; render(); setTimeout(() => { S.chooser = 'done'; render(); setTimeout(signedIn, 700); }, 1100); },
    'qr-new': () => { S.qr = { seed: S.qr.seed + 1, born: Date.now(), state: 'wait' }; render(); },
    'qr-expire': () => { S.qr.born = Date.now() - QR_LIFE * 1000; tickQr(); },
    'qr-scan': () => { S.qr.state = 'scanned'; render(); focusId('qr-approve'); },
    'qr-approve': () => { S.qr.state = 'approved'; render(); setTimeout(signedIn, 1100); },
    'snooze-dec': () => { S.snooze = Math.max(1, S.snooze - 1); render(); },
    'snooze-inc': () => { S.snooze = Math.min(30, S.snooze + 1); render(); },
    'ring-more': () => { S.ringMore = !S.ringMore; render(); },
    'ring-stop': () => { const a = Proto.alarm(S.ring.queue[S.ring.i]); if (a.group) { S.ring.phase = 'hold'; S.ring.holdEnd = Date.now() + (Morph.durOf(document.documentElement, '--dur-hold') || 5000); render(); focusId('only-me'); } else ringNext(t('ring.stopped')); },
    'ring-only': () => ringNext(t('ring.mine')),
    'ring-snooze': () => ringNext(t('ring.snoozed', { n: S.snooze })),
    'ring-all': () => ringNext(t('ring.all')),
  };
  function signedIn() { S.authed = true; S.chooser = null; S.qr = { seed: S.qr.seed + 1, born: Date.now(), state: 'wait' }; location.hash = '#/list'; render(); toast(t('login.done')); }
  function ringNext(msg) {
    const R = S.ring; toast(msg);
    if (R.i + 1 < R.queue.length) { R.i++; R.phase = 'ringing'; S.ringMore = false; render(); focusId('ring-stop'); }
    else { const back = R.from; S.ring = null; location.hash = back; setTimeout(() => toast(t('ring.done')), 400); }
  }

  /* ---------------- events ---------------- */
  function onAct(act, el) { if (ACTS[act]) { ACTS[act](el); return true; } return false; }
  document.addEventListener('input', (e) => {
    if (e.target.id === 'pal-q') { S.pq = e.target.value; S.pi = 0; render(); }
    if (e.target.id === 'del-word' && S.modal) { S.modal.word = e.target.value; render(); }
  });
  const slotMin = (col, e) => { const body = col.closest('.wk-body'); const y = e.clientY - body.getBoundingClientRect().top; return Math.max(0, Math.min(1425, Math.round((y / HOUR) * 60 / 15) * 15)); };
  document.addEventListener('click', (e) => {
    const o = e.target.closest('[data-pi]'); if (o) { runCmd(S.plist[Number(o.dataset.pi)]); return; }
    const col = e.target.closest('.wc'); if (col && !e.target.closest('.flag')) { const m = slotMin(col, e); S.newSeed = { time: hhmm(m), days: [Number(col.dataset.day)], repeat: 'custom' }; location.hash = '#/new'; }
  });
  document.addEventListener('mousemove', (e) => {
    const col = e.target.closest && e.target.closest('.wc');
    document.querySelectorAll('.ghost').forEach((g) => { if (!col || g.parentNode !== col || e.target.closest('.flag')) g.remove(); });
    if (!col || e.target.closest('.flag')) return;
    const m = slotMin(col, e); let g = col.querySelector('.ghost');
    if (!g) { g = document.createElement('span'); g.className = 'ghost'; g.setAttribute('aria-hidden', 'true'); col.appendChild(g); }
    g.style.transform = `translateY(${(m / 60) * HOUR}px)`; g.textContent = '+ ' + fmtStr(hhmm(m));
  });
  function runCmd(c) { if (!c) return; S.palette = false; if (c.go) { location.hash = c.go; render(); } else if (c.act && ACTS[c.act]) ACTS[c.act](); }
  const typing = (e) => /INPUT|SELECT|TEXTAREA/.test(e.target.tagName) || e.target.isContentEditable;
  function onKey(e) {
    const k = e.key;
    if (S.palette) {
      if (k === 'Escape') { e.preventDefault(); ACTS['palette-x'](); return true; }
      if (k === 'ArrowDown' || k === 'ArrowUp') { e.preventDefault(); S.pi = Math.max(0, Math.min(S.plist.length - 1, S.pi + (k === 'ArrowDown' ? 1 : -1))); render(); return true; }
      if (k === 'Enter') { e.preventDefault(); runCmd(S.plist[S.pi]); return true; }
      return false;
    }
    if (S.modal) {
      if (k === 'Escape') { e.preventDefault(); closeModal(); return true; }
      if (k === 'Tab') { const f = [...document.querySelectorAll('.mlayer .dlg button:not([disabled]), .mlayer .dlg input')]; const i = f.indexOf(document.activeElement); if (e.shiftKey && i <= 0) { e.preventDefault(); f[f.length - 1].focus(); } else if (!e.shiftKey && i === f.length - 1) { e.preventDefault(); f[0].focus(); } return true; }
      if (k === 'Enter' && e.target.id === 'del-word') { const b = document.getElementById('m-yes'); if (b && !b.disabled) b.click(); return true; }
      return false;
    }
    if (S.chooser && k === 'Escape') { ACTS['google-x'](); return true; }
    if ((k === 'k' && (e.ctrlKey || e.metaKey)) || (k === '/' && !typing(e))) { e.preventDefault(); if (S.authed) ACTS.palette(); return true; }
    if (k === 'Enter' && (e.ctrlKey || e.metaKey) && S.draft) { e.preventDefault(); ACTS.save(); return true; }
    if (k === 'Escape' && S.draft) { e.preventDefault(); closeEditor(false); return true; }
    if (typing(e) || e.metaKey) return false;
    if (location.hash.startsWith('#/ring')) { if ((k === 's' || k === 'S') && S.ring && S.ring.phase === 'ringing') { ACTS['ring-snooze'](); return true; } return false; }
    if (!S.authed) return false;
    if (k === '?') { ACTS.help(); return true; }
    if (k.toLowerCase() === 'n' || e.code === 'KeyN') { e.preventDefault(); location.hash = '#/new'; return true; }
    if (e.ctrlKey || e.altKey) return false;
    if (k === 'w' || k === 'W') { location.hash = '#/week'; return true; }
    if (k === 'l' || k === 'L') { location.hash = '#/list'; return true; }
    return false;
  }

  /* ---------------- bindings ---------------- */
  Object.assign(UI.binds, {
    'draft.time': { get: () => S.draft.time, set: (v) => { S.draft.time = v; } },
    'draft.group': (v) => { S.draft.group = v || null; }, 'draft.zone': (v) => { S.draft.zone = v === '서울' ? null : { name: v, time: S.draft.time }; },
    'draft.sound': (v) => { S.draft.sound = v; }, 'draft.snooze': (v) => { S.draft.snooze = v; }, 'draft.snooze:fmt': (n) => t('min', { n }),
    'draft.date': { get: () => S.draftDate, set: (v) => { S.draftDate = v; } },
    lang: (v) => { S.lang = v; localStorage.setItem('v4-lang', v); }, zone: (v) => { S.zone = v; },
  });
  const dyn = (name) => {
    if (name.startsWith('role:')) return (v) => { const [, g, u] = name.split(':'); const m = DB.members[g].find((x) => x.id === u); m.role = v; setTimeout(() => toast(t('g.roleSet', { n: m.name })), 0); };
    if (name.startsWith('transfer:')) return () => { const [, g, u] = name.split(':'); const m = DB.members[g].find((x) => x.id === u);
      modal({ type: 'confirm', title: t('g.transferT', { n: esc(m.name) }), body: t('g.transferB'), yes: t('g.transfer'), back: 'role-' + u,
        run: () => { DB.members[g].forEach((x) => { if (x.role === 'owner') x.role = 'admin'; }); m.role = 'owner'; group(g).role = 'admin'; S.modal = null; render(); toast(t('g.transferred', { n: m.name })); } }); };
    return undefined;
  };
  UI.binds = new Proxy(UI.binds, { get: (o, name) => o[name] || (typeof name === 'string' ? dyn(name) : undefined) });

  /* ---------------- ticks ---------------- */
  let lastMinute = Math.floor(nowMin());
  function lightTick() {
    const nm = nowMin();
    const nl = document.querySelector('.nowl'); if (nl) nl.style.transform = `translateY(${(nm / 60 * HOUR).toFixed(1)}px)`;
    const sun = document.querySelector('.orbit .sun'); if (sun) { const [x, y] = opt(nm); sun.style.transform = `translate(${x.toFixed(2)}px, ${y.toFixed(2)}px)`; }
  }
  function tickQr() {
    if (S.authed) return;
    const left = qrLeftS();
    if (left <= 0 && S.qr.state === 'wait') { S.qr = { seed: S.qr.seed + 1, born: Date.now(), state: 'wait' }; render(); toast(t('login.newQr')); return; }
    const el = document.getElementById('qr-left'); if (el) el.textContent = t('login.left', { s: left });
  }
  if (!capture) {
    setInterval(() => {
      tickQr();
      if (S.ring && S.ring.phase === 'hold') { if (Date.now() >= S.ring.holdEnd) { const g = group(Proto.alarm(S.ring.queue[S.ring.i]).group); ringNext(t('ring.sent', { g: g ? g.name : '' })); } else render(); return; }
      if (!S.authed || S.modal || S.palette || document.querySelector('#pop-root .pop, #pop-root .sheet-layer')) return;
      const minute = Math.floor(nowMin());
      if (minute !== lastMinute) { lastMinute = minute; render(); return; } // labels and lists change once a minute
      lightTick();                                                          // between minutes only the now line and the sun move (blur stays)
    }, 1000);
  }

  /* ---------------- start ---------------- */
  window.addEventListener('hashchange', () => {
    if (location.hash.startsWith('#/new') && S.newSeed) { const sd = S.newSeed; S.newSeed = null; setTimeout(() => { if (S.draft) { Object.assign(S.draft, sd); S.draftBase = snap(); render(); } }, 0); }
  });
  Proto.start({ code: 'B2', render: renderAll, mount, onAct, onKey, toast, noTool: true, noQrTimer: true,
    mounted: (r) => {
      UI.afterRender();
      if (r.peek && S.draft) { if (S.draftFor !== S.draft._for) { S.draftFor = S.draft._for; S.draftBase = snap(); } } else S.draftFor = null;
      const s = document.getElementById('wks'); if (s && !s.dataset.scrolled) { s.scrollTop = 5 * HOUR; s.dataset.scrolled = '1'; }
    } });
})();
