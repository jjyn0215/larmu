# Larmu 알람음

**지금은 라이선스가 분명한 기존 음원에서 고른 후보 11개를 듣고 고르는 단계다**(사용자 결정 2026-12-01, 합성 톤은 보류). 계획은 [docs/sound-plan.md](../../docs/sound-plan.md), 출처와 표기 문구는 [LICENSES.md](LICENSES.md).

## 미리 듣기

```
python3 -m http.server -d design/sound 8766   # http://127.0.0.1:8766
```

`index.html`은 상대 경로만 쓴다. 후보는 종류별(부드러운, 벨과 종, 전통 자명종, 디지털, 자연, 경쾌한)로 묶여 있고 항목마다 재생, 점점 크게 20초, 파형, 라이선스와 출처 한 줄, 원본 링크가 있다. 아래 '보류한 합성 톤'을 펼치면 이전 합성 톤도 들을 수 있다. file://로 열면 반복 이음새가 끊길 수 있다(`<audio loop>` 대체).

## 파일

```
design/sound/
  index.html             미리 듣기
  LICENSES.md            후보별 라이선스, 작성자, 원본 URL, 해시, 앱 표기 문구, 제외한 출처
  candidates/
    sources/             받은 원본(데이터로만 다룸). 긴 녹음 3개는 쓰는 구간만 무손실로 잘라 보존
    prepared/            가공본: 48 kHz, 16 bit, 모노 WAV, 끊김 없는 루프, 라우드니스 정규화
    wave/                파형 SVG
    manifest.json(.js)   출처, 라이선스, 해시, 가공 내용, 측정값
  synth/                 보류한 합성 톤(tools/sound/gen.py)
```

## 다시 만들기

```
python3 -E -P tools/sound/prep.py           # candidates/{prepared,wave,manifest.*} 쓰기
python3 -E -P tools/sound/prep.py --check   # 커밋된 파일과 바이트 단위 비교
python3 tools/sound/gen.py --check          # 보류한 합성 톤 확인
```

- 후보 명세는 `tools/sound/candidates.json`(출처, 구간, 가공 방식). 디코딩은 `tools/sound/decode.cjs`가 headless Chrome으로 한다(이 컨테이너에 ffmpeg, oggdec, sox가 없음). `web/node_modules`의 Playwright와 Chrome이 필요하다. 같은 Chrome 버전에서 결과가 같다.
- 가공은 길이 정리, 루프 이음새, 라우드니스 정규화만 한다(-16 LUFS 목표, 트루 피크 -1 dBTP 이하, 리미터 최대 3 dB, EQ와 잡음 제거 없음). 리미터 한도 때문에 목표까지 못 올린 후보는 그보다 작다(Gallop -23.1, 풍경 -17.8, Helium -17.0, 새벽 새소리 -16.8 LUFS).
- 긴 원본 구간은 `tools/sound/excerpt.py`로 잘랐다. 전체 파일은 저장소에 없고 해시와 구간 위치가 manifest에 있다.
- 받은 파일은 실행하지 않는다. 스크립트는 `tools/sound/`에 두고 경로 인자로 넘기며, Python은 `-E -P`로 돌려 현재 디렉터리와 환경 변수가 import 경로에 끼지 않게 한다.

## 압축본

이 컨테이너에는 오디오 인코더(oggenc, ffmpeg)가 없어 WAV만 있다(Playwright 동봉 ffmpeg는 WebM 영상만). 채택 뒤 압축은 계획 문서 14절 D6.
