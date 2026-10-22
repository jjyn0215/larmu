# 시안 C 이미지·글꼴 출처

모션 판(`c-editorial-motion/`)은 원본 시안 C의 자산을 그대로 복사해 쓴다. 새 이미지·글꼴을 받거나 만들지 않았고, 모션은 모두 CSS·JS 코드다.

## 이미지 (`assets/textures/`)

Wikimedia Commons 파일 페이지의 라이선스 메타데이터(`LicenseShortName`)를 확인하고 받았다(2026-10-18).
**CC0 / 퍼블릭 도메인만** 썼다(출처 표기 의무 없음, 상업 이용 가능). 실존 인물 얼굴 사진은 쓰지 않았다(추상화·풍경·옛 그림).
받은 파일은 새 빈 임시 디렉터리에서 형식(JPEG/PNG)을 검증한 뒤 Pillow로 잘라(물감 부분) 최대 960px로 줄이고
JPEG로 다시 인코딩해 메타데이터를 지웠다. 화면에서는 그룹·멤버 단색과 곱하기(`mix-blend-mode: multiply`)로 섞고
어두운 그라디언트를 얹어 글자 대비를 확보한다.

| 파일 | 쓰는 곳 | 원본 / 작가 | 라이선스 | 출처 |
|---|---|---|---|---|
| `wc-carnival.jpg` | 우리 가족 그룹 카드 | ‘Colored Proposal’ (2008) · Fons Heijnsbroek | CC0 1.0 | https://commons.wikimedia.org/wiki/File:%27Colored_Proposal%27_-_abstract_watercolor_painting_a_mixture_of_colors_and_textures_-_contemporary_abstract_art,_created_by_Dutch_artist_Fons_Heijnsbroek_in_2008_-_abstract_gouache_art_on_paper._Free_image_in_high_TIFF_resol.tif |
| `wc-crimson.jpg` | 멤버 카드 질감 | ‘Kitgen 7.’ (2008) · Fons Heijnsbroek | CC0 1.0 | https://commons.wikimedia.org/wiki/File:%27Kitgen_7.%27_-_a_small_abstract_watercolor_painting_with_transparent_layers_%26_texture,_painted_by_Dutch_artist_Fons_Heijnsbroek_in_2008,_created_in_a_series_of_small_abstract_gouache_art_works._Free_art_image_in_high_TIFF_resolution.tif |
| `wc-ring.jpg` | 멤버 카드 질감 | ‘Kwoan’ (2004) · Fons Heijnsbroek | CC0 1.0 | https://commons.wikimedia.org/wiki/File:%27Kwoan%27_-_abstract_gouache_painting_on_paper_with_brush_strokes_and_paint_texture,_created_by_Dutch_artist_Fons_Heijnsbroek_in_2004.png |
| `wc-green.jpg` | 토요 러닝 크루 그룹 카드 | ‘Kitgen 9.’ (2008) · Fons Heijnsbroek | CC0 1.0 | https://commons.wikimedia.org/wiki/File:Kitgen_9.%27_a_small_abstract_watercolor_painting_with_transparent_green_layers_%26_texture,_painted_by_Dutch_artist_Fons_Heijnsbroek_in_2008_-_abstract_gouache._Free_art_image_in_high_TIFF_resolution.tif |
| `wc-arch.jpg` | 멤버 카드 질감 | ‘Aside 3.’ (2016) · Fons Heijnsbroek | CC0 1.0 | https://commons.wikimedia.org/wiki/File:%27Aside_3.%27_-_small_abstract_sketch_on_paper,_painted_in_2016_in_watercolor_by_Dutch_artist_Fons_Heijnsbroek.tif |
| `wc-ember.jpg` | 가을 캠핑 초대 | ‘On the Edge’ (2008) · Fons Heijnsbroek | CC0 1.0 | https://commons.wikimedia.org/wiki/File:%27On_the_Edge_-_abstract_art_image_in_watercolor_with_a_color_mixture_and_brush_texture_-_modern_abstract_impressionism_by_Fons_Heijnsbroek,_made_in_2008_-_gouache_painting_on_paper_in_high_resolution_TIF.tif |
| `fog-railway.jpg` | 새벽 스터디 그룹 카드 | “Railway lost in woods and morning fog” · Ted Moravec | CC0 1.0 | https://commons.wikimedia.org/wiki/File:Railway_lost_in_woods_and_morning_fog_(50584342811).jpg |
| `morning-sea.jpg` | 첫 시작 표지 | “Matin à la mer”(바다의 아침) · Joseph Vernet(1714–1789) | 퍼블릭 도메인 | https://commons.wikimedia.org/wiki/File:Joseph_Vernet-Matin_%C3%A0_la_mer.jpg |

출시 앱에 넣는다면 제출 직전에 원본 파일 페이지의 라이선스를 다시 확인한다. CC0·PD라 앱 내 표기 의무는 없지만
“오픈소스·사진 출처” 화면에 위 표를 옮겨 두는 것을 권장한다.

카드의 거친 질감(노이즈)과 빛 번짐, 그룹 트랙 그림은 CSS·SVG로 직접 만든 것이다(외부 이미지 아님).

## 글꼴 (`assets/fonts/`) — 모두 SIL Open Font License 1.1

| 파일 | 원본 | 처리 | 라이선스 |
|---|---|---|---|
| `InstrumentSerif-Regular.woff2`, `InstrumentSerif-Italic.woff2` | Instrument Serif (The Instrument Serif Project Authors), google/fonts `ofl/instrumentserif` | TTF → WOFF2 변환만 | OFL 1.1 — `InstrumentSerif-OFL.txt` (Reserved Font Name 없음) |
| `GowunBatang-Regular.subset.woff2`, `GowunBatang-Bold.subset.woff2` | Gowun Batang (The Gowun Batang Project Authors), google/fonts `ofl/gowunbatang` | KS X 1001 한글 2,350자 + ASCII·Latin-1·구두점으로 서브셋, WOFF2 | OFL 1.1 — `GowunBatang-OFL.txt` (Reserved Font Name 없음) |
| `PretendardVariable.woff2` | Pretendard 1.3.9 (Kil Hyung-jin) — 저장소의 `design/assets/fonts/`에서 수정 없이 복사 | 변경 없음(RFN “Pretendard”가 있어 서브셋하지 않음) | OFL 1.1 — `Pretendard-LICENSE.txt` |

서브셋에 없는 한글(드문 음절)은 시스템 명조(`Noto Serif KR` 등)로 대체된다.

## 참고만 한 자료(저장소에 넣지 않음)

Mobbin MCP 검색 결과(How We Feel·Runbuds 등)의 저해상도 미리보기를 레이아웃·간격·타이포 참고용으로만 봤다.
화면 이미지·로고·상표·고유 일러스트·전용 글꼴은 복사하지 않았다. 링크는 `README.md`에 있다.
