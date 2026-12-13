# 0017. 알람음은 사람별 참여 설정

- 상태: 채택
- 날짜: 2026-12-01(소리 선택), 2026-12-02(PRD 개정 11)

## 맥락

알람마다 소리를 고르고 싶지만 그룹 알람은 여러 사람이 함께 쓴다. 한 사람이 소리를 바꿨다고 그룹 정의가 바뀌면 안 된다.

## 결정

- 소리는 Larmu가 넣은 CC0 녹음 7개(풍경이 기본이자 대체음)와 Android의 “휴대폰 기본 알람음”(`system_default`), “휴대폰 소리 고르기”(그 기기의 그 알람만, URI).
- 소리는 사람 × 알람 참여 설정(`Participation.sound`, 스누즈 분과 같은 자리)이다. 그룹 알람은 멤버마다 자기 소리이고, 소리만 바꿔도 그룹 정의 revision과 409가 생기지 않는다.
- 모르는 소리 id는 보존하고 울릴 때만 대체음을 쓴다. 잠금 해제 전(Direct Boot)에는 기기 소리를 열지 않고 대체음이다.
- 자산 원본은 `ui-contract/sound/`(WAV와 OGG Vorbis). Android는 OGG, 웹은 재생 가능한 형식, 데스크톱은 WAV. 데스크톱에는 그 PC의 소리 고르기가 없다.

## 결과

- 서버 Flyway V12(`participations.sound`). 출처 표기는 앱 설정 > 정보 > 오픈소스 라이선스와 design/sound/LICENSES.md.

## 출처

- PRD 개정 11, docs/sound-plan.md, [worklog](../worklog.md) 「M2 Android 알람 엔진」의 “알람음”
- 커밋 `923b7291`(sound)
