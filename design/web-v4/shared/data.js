/* Fake data for the web v4 prototypes. Korean user data; "now" is Wed 2026-12-09 16:40 (Seoul). */
window.LD = {
  now: { day: 3, time: '16:40', label: '12월 9일 수요일' },
  week: { label: '12월 7일 – 13일', days: [7, 8, 9, 10, 11, 12, 13], today: 3 },
  me: { id: 'u1', name: '김하늘', email: 'haneul.kim@example.com', initial: '하' },
  plan: { name: '무료', devices: { used: 3, max: 5 }, web: { used: 1, max: 1 } },
  groups: [
    { id: 'g1', name: '우리집', color: 'coral', role: 'owner', since: '2026년 10월' },
    { id: 'g2', name: '새벽 러닝', color: 'teal', role: 'member', since: '2026년 11월' },
    { id: 'g3', name: '7시 스터디', color: 'violet', role: 'admin', since: '2026년 11월' },
  ],
  members: {
    g1: [
      { id: 'u1', name: '김하늘', role: 'owner', joined: '10월 2일', seen: '지금', me: true },
      { id: 'u2', name: '박준', role: 'admin', joined: '10월 2일', seen: '1시간 전' },
      { id: 'u3', name: '김도윤', role: 'member', joined: '10월 5일', seen: '어제' },
      { id: 'u4', name: '이서연', role: 'member', joined: '11월 20일', seen: '3일 전' },
    ],
    g2: [
      { id: 'u5', name: '정민호', role: 'owner', joined: '11월 1일', seen: '방금' },
      { id: 'u1', name: '김하늘', role: 'member', joined: '11월 3일', seen: '지금', me: true },
      { id: 'u6', name: '한지우', role: 'member', joined: '11월 3일', seen: '어제' },
      { id: 'u7', name: '오세린', role: 'member', joined: '11월 9일', seen: '2일 전' },
    ],
    g3: [
      { id: 'u8', name: '최유나', role: 'owner', joined: '11월 12일', seen: '10분 전' },
      { id: 'u1', name: '김하늘', role: 'admin', joined: '11월 12일', seen: '지금', me: true },
      { id: 'u9', name: 'Tanaka Haruto', role: 'member', joined: '11월 14일', seen: '어제' },
    ],
  },
  invites: {
    g1: [
      { id: 'i1', tail: 'k3F9', created: '12월 8일', expires: '12월 15일', uses: 2 },
      { id: 'i2', tail: 'Qm7a', created: '12월 1일', expires: '12월 8일', uses: 1, expired: true },
    ],
    g2: [], g3: [{ id: 'i3', tail: 'Zx2P', created: '12월 6일', expires: '12월 13일', uses: 0 }],
  },
  /* days: 1=Mon..7=Sun; once: day of this week */
  alarms: [
    { id: 1, time: '05:50', name: '러닝 모임', group: 'g2', days: [2, 4, 6], repeat: 'custom', on: true, next: ['tomorrow', '05:50'], sound: '맑은 종', snooze: 5 },
    { id: 2, time: '06:30', name: '기상', group: null, days: [1, 2, 3, 4, 5], repeat: 'weekdays', on: true, browser: true, next: ['tomorrow', '06:30'], sound: '아침 새', snooze: 5 },
    { id: 3, time: '07:00', name: '아이 등교 준비', group: 'g1', days: [1, 2, 3, 4, 5], repeat: 'weekdays', on: true, next: ['tomorrow', '07:00'], sound: '윈드차임', snooze: 10 },
    { id: 4, time: '07:30', name: '약 먹기', group: null, days: [1, 2, 3, 4, 5, 6, 7], repeat: 'daily', on: true, next: ['tomorrow', '07:30'], sound: '부드러운 벨', snooze: 5 },
    { id: 5, time: '08:00', name: '스터디 출석', group: 'g3', days: [1, 2, 3, 4], repeat: 'custom', on: true, next: ['tomorrow', '08:00'], sound: '맑은 종', snooze: 5 },
    { id: 6, time: '10:00', name: '주말 장보기', group: 'g1', days: [6, 7], repeat: 'weekend', on: false, next: null, sound: '윈드차임', snooze: 10 },
    { id: 7, time: '15:00', name: '병원 예약', group: null, days: [6], repeat: 'once', on: true, next: ['sat', '15:00'], sound: '부드러운 벨', snooze: 5, date: '12월 12일' },
    { id: 8, time: '22:30', name: '잠자리 준비', group: 'g1', days: [1, 2, 3, 4, 5, 6, 7], repeat: 'daily', on: true, next: ['today', '22:30'], sound: '부드러운 벨', snooze: 5, inLabel: '5시간 50분 뒤' },
    { id: 9, time: '23:00', name: '뉴욕 팀 회의', group: null, days: [6], repeat: 'custom', on: true, next: ['sat', '23:00'], sound: '맑은 종', snooze: 5, zone: { name: '뉴욕', time: '09:00' } },
  ],
  devices: [
    { id: 'd1', name: 'Galaxy S24+', kind: 'phone', os: 'Android 17', seen: '방금', state: 'applied' },
    { id: 'd2', name: 'Chrome (Linux)', kind: 'browser', os: 'Linux', seen: '지금', current: true, ring: true },
    { id: 'd3', name: 'Larmu 데스크톱', kind: 'desktop', os: 'Ubuntu 24.04', seen: '어제', state: 'applied' },
    { id: 'd4', name: 'Galaxy A40', kind: 'phone', os: 'Android 11', seen: '2시간 전', state: 'pending' },
  ],
  sounds: ['아침 새', '맑은 종', '윈드차임', '부드러운 벨'],
  zones: ['서울', '도쿄', '뉴욕', '런던'],
};
