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

## 압축본 (OGG Vorbis)

`prep.py`가 WAV와 같은 소리를 `ui-contract/sound/<id>.ogg`로도 쓴다(libsndfile Vorbis, 압축 0.3 = 품질 약 7, 7개 합계 약 1.4 MB, WAV는 9.3 MB). Android(`res/raw`)와 웹(재생 가능한 브라우저)은 OGG, 데스크톱은 WAV를 쓴다. 인코더는 사용자 범위 venv의 `soundfile`(`python3 -m venv --system-site-packages ~/.local/share/larmu-sound-venv`, `pip install soundfile`)이고, 이 venv의 python으로 `prep.py`를 돌린다. 인코더가 넣는 무작위 Ogg 일련번호를 고정값으로 바꾸고 CRC를 다시 계산해 결과가 매번 같다(`--check`).

손실 확인(생성 때마다 검사, 어기면 실패): 디코드 길이가 원본과 샘플 단위로 같음(루프 이음새 유지), 라우드니스 변화 ±0.3 LU 이내(실측 -0.17~+0.06), 트루 피크 -1 dBTP 이하(실측 최대 -1.01), 250 Hz~8 kHz 옥타브 대역 변화(실측 최대 0.31 dB).
