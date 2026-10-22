/* 뷰어 오른쪽 디자인 노트 — 화면별로 차용한 Toss 패턴과 근거(Mobbin 링크), 정책 메모.
   링크는 클릭할 때만 열리며 페이지 로드 중 외부 요청은 없다. */
'use strict';
window.LA = window.LA || {};

(function (LA) {
  const { h } = LA;
  const MB = 'https://mobbin.com/screens/';
  const MF = 'https://mobbin.com/flows/';
  const R = {
    home: [MB + 'b5315413-f78c-4e36-9d05-316633c10e7c', '홈(라이트)'],
    homeD: [MB + 'd8af309c-6543-4750-9acc-77215f009c69', '홈(다크)'],
    account: [MB + '3e4a4c98-b628-431e-8a87-302aed048230', '통장 상세'],
    where: [MB + '42b7aa22-e185-4ec7-b002-d992644efe48', '어디로 돈을 보낼까요?'],
    whereC: [MB + '5fb51030-aa4c-4696-a0bf-be84b296c2b5', '연락처 탭'],
    which: [MB + 'bb17bf31-062b-4b19-94e4-08f8c8d2d615', '어떤 계좌로 보낼까요?'],
    bankSheet: [MB + 'f2bd0ee9-452f-475c-807b-e2294b399bd6', '은행 선택 시트'],
    amount0: [MB + '0d42136e-eeb5-4849-99bf-8f89219f9b66', '얼마나 옮길까요?'],
    amountChip: [MB + 'd5ad007b-bc8c-40a4-b494-dd388aab5fd7', '잔액 입력 칩'],
    amount: [MB + 'c2f8f217-d509-4b2c-9298-75215838634c', '금액 키패드 + 다음'],
    confirm: [MB + '0e4591f1-0fe0-44d3-ae46-46aae3b3e1a3', '…채울까요? 확인'],
    result: [MB + '5faf70d5-f007-4bfa-86ff-55802a53c121', '…채웠어요 결과'],
    friend: [MB + 'd10986c7-7112-432f-9220-a4fb78ab0fd1', '친구 선택(체크 원)'],
    dutch: [MB + 'e1d3565f-6cb0-4d51-9594-a0d73a2e1cb4', '더치페이 내역 선택'],
    expense: [MB + '4ced706c-962f-4fbe-bafd-d45e6516eb95', '상세 내역(✎ 금액)'],
    cal: [MB + '310d0c76-fe0c-4502-8435-a926b4d3b40e', '월 달력 + 날짜별 목록'],
    consentCredit: [MB + '6f7b0ced-596d-4511-95a2-d90f33b85e50', '[필수]/[선택] 동의 시트'],
    consentNotif: [MB + '280b81aa-61ec-45f3-9761-61d79670fac8', '알림 동의 시트'],
    settings: [MB + '01b538a7-41b2-4a7a-a85d-abd8af9f931d', '설정(굵은 띠 구분)'],
    settings2: [MB + 'aa5f853e-b80b-457b-8bfe-15eae0b191a0', '설정(값 강조)'],
    themeL: [MB + 'a3041fb4-090e-4064-b33e-bc530ffe35fb', '화면 설정 체크'],
    themeD: [MB + '712828d2-d1dc-44c1-8b69-59d81ac70ff0', '화면 설정(다크)'],
    editList: [MB + '69779f14-6d33-4871-8530-24e38eaa359d', '+ 추가하기 행'],
    benefits: [MB + 'fd918402-6e06-4328-9aef-2ea45dd70805', '아이콘 원 + 2줄 행'],
    spendSeg: [MB + '3fb9a382-48aa-48d3-a972-03b224d1daf5', '세그먼트 + 카드 추가'],
    cardRec: [MB + 'fee5ef80-0773-4dae-ae42-90f52ebd2fce', '세그먼트·알림 받기 행'],
    stock: [MB + '7246cf36-40f3-4140-843c-b5978a73fd4e', '증권 홈 목록'],
    sendFlow: [MF + '5a28c237-b949-4839-bf39-feb14caf9569', '송금 플로우'],
    addFlow: [MF + '4593772d-fb4c-42bd-ab91-dc6c8238f0e0', '채우기 플로우'],
    splitFlow: [MF + '8af8d49d-a1c9-4651-8f03-f45a30f7e02c', '더치페이 플로우']
  };
  const L = (...ks) => ks.map(k => R[k]);

  const N = {
    today: { title: '오늘 — 회색 바탕 위 흰 카드', items: [
      ['홈의 카드 묶음: 큰 숫자 + 짧은 설명 + 오른쪽 작은 회색 버튼(송금 → ‘편집’)', L('home', 'homeD')],
      ['맨 위 프로모 카드 → 받은 초대 카드(제안)', L('home')],
      ['신용점수 카드의 3칸 동작 줄 → 시험 울림 · 권한 확인 · 기기 관리', L('home')],
      ['목록 맨 끝 ‘+ 추가하기’ 행', L('editList', 'spendSeg')],
      ['하단 탭 바(아이콘 + 짧은 라벨), 5탭 → PRD 3탭', L('home', 'stock')]],
      policy: ['스위치: 개인 = 켜기, 그룹 = 내 참여(기본 꺼짐)', '배지: 꺼짐 · 참여 안 함 · 스누즈 중 · 동기화 대기 · 원격 미확인', '남은 시간은 숫자 롤링(모션 1)'] },
    newAlarm: { title: '새 알람 — 한 화면 한 질문', items: [
      ['큰 굵은 질문 문장(“어디로 돈을 보낼까요?” → “몇 시에 깨워드릴까요?”)', L('where', 'which')],
      ['숫자 키패드 + 키패드 위에 붙은 전체 폭 CTA “다음”, 숫자 아래 보조 설명(“20만원” → “오전 7시 · 8시간 뒤”)', L('amount', 'amount0')],
      ['입력 아래 빠른 입력 칩(잔액 입력 → 최근 시각, 제안)', L('amountChip')],
      ['앞 단계 답을 위에 쌓아 보여 주기(“…계좌에서 / 내 통장으로”)', L('amount', 'addFlow')],
      ['선택형 질문은 큰 옵션 + 체크 원', L('friend')]],
      policy: ['그룹 선택 시 해제·스누즈 범위를 따로 묻는다(기본 내 기기만)', '그룹 전체를 고르면 원격 받기 동의 시트가 먼저 뜬다', '마지막은 단계형 확인 시트(모션 2·3)'] },
    timeEdit: { title: '시각 바꾸기', items: [['상세 내역의 ✎ 금액 → 시각 탭 → 키패드', L('expense', 'amount')]], policy: ['그룹 알람은 관리자만'] },
    alarm: { title: '알람 상세 — 상세 내역 패턴', items: [
      ['큰 값 + 연필 아이콘(탭하면 수정)', L('expense')],
      ['라벨 왼쪽 · 값 오른쪽(강조색) · 셰브런 행, 토글 행', L('expense', 'settings2')],
      ['굵은 회색 띠로 섹션 구분', L('settings', 'account')]],
      policy: ['원격 해제/스누즈 받기: 각각 기본 꺼짐, 켤 때 2단계 위험 시트', '끄면 즉시 철회 + 범위 ‘내 기기만’ 복귀', '‘해제는 기상 증명이 아니에요’ 고정 문구'] },
    ring: { title: '울림 — Toss에 없는 화면, 원리만 적용', items: [
      ['한 문장 헤드라인 + 하단 큰 CTA 묶음(주 = 해제, 톤 = 스누즈)', L('result', 'confirm')],
      ['요약 행(라벨/값) → 범위·남은 스누즈·자동 종료', L('confirm')]],
      policy: ['해제·스누즈 각각 아래에 현재 범위', '그룹 범위일 때 항상 ‘이 기기만 해제’', '남은 스누즈 점 3개, 10분 자동 종료 롤링 카운트다운', '잠금 화면 토글: 이름 대신 ‘알람’', '오프라인이면 그룹 전달 한계 안내'] },
    result: { title: '결과 화면 — 체크 + 한 문장 + 확인', items: [
      ['파란 체크 원 → 자체 비취색 체크, 3줄 결과 문장, 가운데 칩(메모 남기기 → 이름 붙이기), 하단 확인 + 각주', L('result', 'addFlow')]],
      policy: ['‘예약했어요’ — 울림 성공으로 보고하지 않음, 시험 울림 유도', '첫 저장이면 준비 상태 확인을 주 버튼으로(FR-002)', '체크 그리기 모션(모션 4)'] },
    together: { title: '함께 — 그룹 목록', items: [
      ['탭 큰 제목 + 아이콘 원 2줄 행', L('benefits')],
      ['받은 초대 카드 / ‘+ 새로 만들기’ 행', L('home', 'editList')],
      ['모임통장 화면은 Mobbin에 없어 더치페이·친구 선택으로 대체 근거', L('splitFlow', 'friend')]],
      policy: ['비로그인: 빈 상태 + 16+ 확인 후 시작, 로컬 알람은 계속 사용'] },
    group: { title: '그룹 상세 — 통장 상세 패턴', items: [
      ['머리: 작은 라벨 + 큰 제목 + 2버튼(채우기/보내기 → 초대하기/알람 추가)', L('account')],
      ['오른쪽 ‘발급 전 ⟳’ → ‘업데이트 06:36 ⟳’', L('account')],
      ['구성원 행(아바타 + 이름 + 오른쪽 상태 값)', L('friend', 'dutch')]],
      policy: ['비공개 멤버는 ‘비공개’로만, 순위·미응답 비난 없음', '본인 행동과 ‘명령 적용’ 구분', '응답 공개 기본 꺼짐, 켤 때 설명 시트'] },
    invite: { title: '받은 초대 → 참여 고르기', items: [
      ['질문 헤드라인 + 요약 행 + 하단 CTA', L('confirm')],
      ['밑줄 입력란(표시 이름)', L('which')],
      ['체크 원 다중 선택 + “N개 …하기” CTA', L('friend', 'dutch')]],
      policy: ['링크만으로 가입 안 됨, 들어가도 모든 알람 꺼짐', '비로그인이면 16+ 확인 → Google 로그인 먼저'] },
    login: { title: '16+ 확인 · Google 로그인 · 이전', items: [
      ['한 질문 + 2버튼(아니요/네)', L('where')],
      ['옮길 알람 체크 목록', L('friend')]],
      policy: ['생년월일·신분증 미수집, 아니요여도 로컬 알람 유지', '로컬 알람은 고른 것만 계정으로 이전(FR-003)'] },
    history: { title: '기록 — 날짜별 목록', items: [
      ['달력 칸 아래 작은 합계 → 최근 7일 띠 + 건수(제안)', L('cal', 'dutch')],
      ['날짜 머리 + 아이콘 원 + 굵은 금액 → 시각·종류', L('cal')],
      ['세그먼트 필터', L('spendSeg', 'cardRec')]],
      policy: ['해제/스누즈/자동 종료(응답 없음)/결과 미확인/그룹 명령 적용/시험 울림', '타인 명령을 내 기상으로 세지 않음'] },
    ready: { title: '기기·준비 상태', items: [
      ['질문형 헤드라인으로 상태 요약', L('where')],
      ['행 오른쪽 작은 강조 버튼(열기 → 허용하기)', L('benefits')]],
      policy: ['권한을 거부해도 편집 가능(FR-002)', '시험 울림은 “들렸나요?” 확인으로만 성공 기록', '웹은 알람 기기 아님, 5대 제한'] },
    settings: { title: '설정', items: [
      ['프로필 행 + 굵은 띠 구분 + 값 오른쪽 강조', L('settings', 'settings2')],
      ['화면 테마: 체크 표시 단일 선택(시트로)', L('themeL', 'themeD')]],
      policy: ['원격 허용 목록에서 한 번에 철회', '로그아웃은 계정·그룹 예약을 로컬 즉시 취소'] },
    web: { title: '웹 관리', items: [
      ['큰 굵은 문장 헤드라인(“다음 알람은 … 이에요”)', L('where')],
      ['회색 바탕 흰 카드 + 오른쪽 값 강조', L('home')]],
      policy: ['고정 배너 “이 브라우저는 알람을 울리지 않아요”', '해제·스누즈 버튼 없음(403 WEB_ACTION_NOT_SUPPORTED)', '저장 → 적용 대기 → 적용됨 r13'] },
    'sheet:confirmAlarm': { title: '단계형 확인 시트', items: [
      ['“…채울까요?” 확인 화면의 요약 행 + 큰 CTA를 떠 있는 시트로', L('confirm', 'bankSheet')]],
      policy: ['만든 사람도 그룹 참여 기본 꺼짐', '오프라인이면 그룹은 초안·공유 완료 미표시(FR-015)'] },
    'sheet:consent': { title: '원격 받기 동의 — 2단계 시트', items: [
      ['[필수] 체크 행 + “필수 동의하기” + 아래 텍스트 버튼', L('consentCredit', 'consentNotif')]],
      policy: ['기본 꺼짐, 1단계 위험 이해 → 2단계 최종 확인', '해제와 스누즈 동의는 따로', '시트 높이 스프링 전환(모션 3)'] },
    'sheet:share': { title: '응답 공개 시트', items: [['요약 행 + 주/보조 버튼', L('consentNotif', 'confirm')]], policy: ['공개 ≠ 원격 동의', '끄면 지난 기록도 숨김'] },
    'sheet:inviteSend': { title: '초대 보내기', items: [['떠 있는 시트 + 큰 CTA + 텍스트 버튼', L('consentCredit')]], policy: ['링크만으로 가입되지 않음', '링크 회수'] },
    'sheet:choice': { title: '단일 선택 시트', items: [['화면 설정의 체크 목록', L('themeL', 'themeD')]], policy: [] },
    'sheet:heard': { title: '실제로 들렸나요?', items: [['한 질문 + 2버튼', L('where')]], policy: ['예약 성공 ≠ 울림 성공'] }
  };

  function render(n) {
    return [
      h('h3', null, n.title),
      h('p', { style: { margin: '0 0 4px' } }, h('span.tag', null, '차용한 Toss 패턴')),
      h('ul', null, n.items.map(([t, links]) => h('li', null, t, ' ', links.filter(Boolean).map((l, i) =>
        [i ? ' · ' : '', h('a', { href: l[0], target: '_blank', rel: 'noopener noreferrer' }, l[1])])))),
      n.policy && n.policy.length ? [h('p', { style: { margin: '0 0 4px' } }, h('span.tag', null, 'PRD 정책')), h('ul', null, n.policy.map(p => h('li', null, p)))] : null,
      h('p', { style: { fontSize: '12px', color: 'var(--ink-3)' } }, '근거 링크는 Mobbin(로그인 필요할 수 있음). 이미지는 저장소에 넣지 않았다.')
    ];
  }

  LA.notes = N;
  LA.notesRender = render;
})(window.LA);
