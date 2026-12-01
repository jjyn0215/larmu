# Larmu 알람음

앱에 넣는 알람음 7개(모두 CC0)와 그 원본, 가공 방법이다. 채택은 사용자 결정(2026-12-01): 기본음과 대체음은 풍경. 계획은 [docs/sound-plan.md](../../docs/sound-plan.md), 출처와 표기 문구는 [LICENSES.md](LICENSES.md).

## 미리 듣기

```
python3 -m http.server -d design/sound 8766   # http://127.0.0.1:8766
```

`index.html`은 상대 경로만 쓴다. 종류별로 묶여 있고 항목마다 재생, 점점 크게 20초, 파형, 라이선스와 출처 한 줄, 원본 링크가 있다. file://로 열면 반복 이음새가 끊길 수 있다(`<audio loop>` 대체).

## 파일

```
design/sound/
  index.html, manifest.js   미리 듣기(manifest.js는 ui-contract/sound/manifest.json과 같은 내용)
  wav/<id>.wav, wave/       미리 듣기용 사본(ui-contract와 같은 바이트, git에는 한 번만 저장)과 파형
  sources/                  받은 원본(데이터로만 다룸). 긴 녹음은 쓰는 구간만 무손실로 잘라 보존
  LICENSES.md               소리별 출처, 해시, 가공, 앱 표기 문구, 쓰지 않은 출처
ui-contract/sound/          앱이 넣는 <id>.wav와 manifest.json(이름, 기본, 램프, 측정값, credit, provenance)
tools/sound/
  sounds.json               명세: id, 이름, 종류, 램프, 출처, 구간, 가공
  prep.py, dsp.py           가공과 측정(결정적, --check)
  decode.cjs                headless Chrome 디코더(이 컨테이너에 ffmpeg, oggdec, sox가 없음)
  excerpt.py                긴 WAV의 무손실 구간 자르기
```

## 다시 만들기

```
python3 -E -P tools/sound/prep.py           # ui-contract/sound와 design/sound 사본 쓰기
python3 -E -P tools/sound/prep.py --check   # 커밋된 파일과 바이트 단위 비교
```

- `decode.cjs`는 `web/node_modules`의 Playwright와 Chrome이 필요하다. 같은 Chrome 버전에서 결과가 같다.
- 가공은 길이 정리, 루프 이음새, 라우드니스 정규화(-16 LUFS 목표, 트루 피크 -1 dBTP 이하, 리미터 최대 3 dB)가 기본이고, 명세가 요구하면 부드러운 노이즈 게이트(전자 알람)와 고역 기울기(태엽 자명종)를 더한다. 리미터 한도로 풍경은 -17.8, 새벽 새소리는 -16.8 LUFS다.
- 받은 파일은 실행하지 않는다. 스크립트는 `tools/sound/`에 두고 경로 인자로 넘기며, Python은 `-E -P`로 돌려 현재 디렉터리와 환경 변수가 import 경로에 끼지 않게 한다.

## 압축본

이 컨테이너에는 오디오 인코더(oggenc, ffmpeg)가 없어 지금은 WAV다. `vorbis-tools`가 설치되면 OGG(Android, 웹)를 마지막 단계로 만든다(계획 14절 D6).
