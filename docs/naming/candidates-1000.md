# 앱 이름 후보 1000개 생성과 스토어 동명 앱 1차 필터

> **스토어 검색만 한 1차 필터다.** 상표·도메인·웹 검색은 조사하지 않았고 법률 자문도 아니다.
> 계정 생성, 로그인, 결제는 하지 않았다. 외부 요청에는 일반 User-Agent만 썼고 개인정보를 넣지 않았다.
> 조회 일시(KST): App Store 2026-10-21 00:32:38 ~ 2026-10-21 02:55:57, Google Play 2026-10-21 00:32:39 ~ 2026-10-21 02:29:14.
> 대상: 그룹·멀티디바이스 동기화 알람 앱(같은 알람을 친구·가족이 함께 울리고, 해제·스누즈를 공유). 디자인 콘셉트는 "새벽 하늘 그라데이션 + 24시간 링 + 링을 도는 점 + 함께 울림"이다.
> 전체 목록: [candidates-1000.csv](candidates-1000.csv). 이전 조사: [rish.md](rish.md), [cher.md](cher.md), [korean.md](korean.md).

## 0. 요약

- **생성 1000개**: 조합 풀 5,514개 → 필터 통과 4,080개 → 철자 변형 정리 2,237개 → 다양성 상한 적용 후 품질 점수 상위 1000개. 이전 대화 후보 27개를 포함한다.
- **조회**: App Store 1000개(요청 2,000회), Google Play 1000개(요청 1,889회). 두 스토어 모두 조회한 후보는 1000개다.
- **두 스토어 모두 "없음"**: **794개**. 이 중 주의 표시와 근접 앱(참고)이 모두 없는 후보는 426개다.
- App Store: 없음 839 / 충돌 161 / 미확인 0. Play: 없음 847 / 충돌 152 / 미확인 1.
- **추천 상위 10**: 1. **Cowake**, 2. **Wechime**, 3. **Cheerwake**, 4. **Simrise**, 5. **Orsol**, 6. **Solkin**, 7. **Dachime**, 8. **Aurbel**, 9. **Wedawn**, 10. **Lumate**. 30개 전체와 이유는 3절에 있다.

## 1. 방법

### 1.1 생성

재현 가능한 Python 스크립트(`gen.py`, 무작위 요소 없음)로 만들었다. 재료 단어는 여섯 주제로 묶었다.

| 주제 | 재료(예) |
|---|---|
| 새벽·빛·해 | aurora·aube(프)·alba(스/이)·eos·sol·sun·lux/lum·día·day·morn·matin(프)·ray·dawn·Ra(태양신)·해·새·빛(bit)·朝 asa·光 hika·alvorada(포)·zora(슬라브)·helios·oriri(라)·glow·beam·luce(이) |
| 울림·종·소리 | bell·chime·ring·sonus(라)·tone·ding·vox·울림(ul)·鈴 rin·鈴 suzu·echo·resonare·징 |
| 깨움·일어남 | wake·わくわく waku·起き oki·wecken(독)·amka(스와힐리어)·-움(um)·rise |
| 함께·친구·가족 | we·our·us·com-(co)·syn/simul(sim)·uni·duo·ami(프)·友 tomo·kin·mate·하나·우리·모아·다·둘·cheer·ally·pal |
| 링·궤도·원 | orbis(orb)·loop·rond(프)·aro(스)·anel(포)·輪 wa·girar(gira)·rota |
| 시간·약속 | hora·ora(이)·時 toki |

생성 규칙:

- **A 결합**: 접두 재료 + 접미 재료(예: Co+wake → Cowake, Lu+mate → Lumate). 맞닿는 글자가 같으면 한 번만 쓴다(Sol+loop → Soloop).
- **B 어근+어미**: 어근에 -y, -ly, -a, -o, -i, -ia, -ora(시간), -ra(태양신), -wa(輪), -ami(친구), -us(우리), -um(-움) 등을 붙인다.
- **K 한국어 로마자**: 해울·새빛·빛울·해달·우리울·하나울·깨움·울림·도란·늘봄 등 수작업 30개.
- **L 이전 후보**: Rish, Cheerwake, Orsol, Aubell, Ourbit, Wedawn, Orbi, Dabel, Unisol, Simrise, Solmate, Chimora, Horaloop, Unira, Sonora, Ringus, Simi, Wakeum, Amka, Lormy와 이전 문서의 Sunring, Cher, Haemil, Dongsal, Saenyeok, Daullim, Meondong. 필터를 면제해 그대로 넣고, 걸린 항목은 '주의' 열에 적었다.
- 최종 1000개의 생성 방식: A 결합 789개, B 어근+어미 173개, K 한국어 로마자 11개, L 이전 후보 27개. 음절: 1음절 2개, 2음절 561개, 3음절 437개(1음절은 이전 후보 Rish·Cher).

필터(제외):

| 사유 | 제외 수 | 기준 |
|---|---:|---|
| 유명 브랜드·인물·지명과 같거나 유사 | 462 | 수작업 목록 366개(Sora, Oura, Halo, Chime, Orbit, Lux, Dia 등). 5글자 이상은 편집거리 1까지 |
| 흔한 영단어 그대로 | 36 | `/usr/share/dict/american-english` 소문자 항목과 정확 일치 |
| 비속어·부정 의미 | 142 | 영어·한국어·일본어·스페인어·프랑스어·포르투갈어·독일어·이탈리아어와 터키어·러시아어·힌디어·인도네시아어 등 176개 부분 문자열(아는 범위) |
| Alarmy 유사 | 2 | 'alarm'·'larm'·'alam' 포함 또는 Alarmy와 편집거리 2 이내 |
| 음절 수 | 398 | 영어 발음 기준 2~3음절만(모음군 규칙으로 추정) |
| 발음 어려움 | 409 | 어색한 자음 쌍·자음 3연속·모음 3연속 |

- 애매한 경우(예: 스웨덴어 'hora', 영어 urine을 떠올리는 'Uri-', 일본어 'ガチ')는 제외하지 않고 '주의' 열에 "확인 필요"로 적고 감점했다.
- 영어 사전의 고유명사(인명·지명)와 같으면 주의로 표시하고 감점했다.
- **철자 변형 정리**: 자음 뼈대와 모음 수가 같으면(예: Lumi·Lumo·Luma) 점수가 높은 하나만 남겼다(1,843개 정리).
- **다양성 상한**: 같은 재료가 35개를 넘지 않게 했다.

품질 점수(0~100)는 음절 수(2음절 우대), 길이(5~6자 우대), 주제 조합(함께+새벽/울림/깨움 최우대), 재료 인지도, 자음·모음 리듬, 끝소리, 한국어 표기 쉬움(f·v·z·th·자음군 감점)을 더하고, 발음 문제·모음 충돌·일반어 두 개 결합·주의 항목을 뺐다. 사람이 매긴 점수가 아니라 정렬용 휴리스틱이다.

### 1.2 스토어 조회

- **App Store**: iTunes Search API `https://itunes.apple.com/search?term=<후보>&entity=software&country=us|kr&limit=50`.
- **Google Play**: 공개 검색 페이지 `https://play.google.com/store/search?q=<후보>&c=apps&hl=en&gl=US|KR`(비로그인). 상단 대표 카드와 결과 목록의 앱 제목을 읽었다.
- **판정**(대소문자·공백·하이픈 무시): 앱 이름이 후보와 같으면 [정확], 후보로 시작하고 바로 뒤가 단어 경계면 [단어접두](예: "Ourbit: Trade Everything"), 후보 글자로 시작하지만 단어가 이어지면 [글자접두](예: Dabel → "Dabela Vendas")로 적었다. **셋 다 "충돌"이다.** 근접 앱(첫 단어 편집거리 1 이내)은 참고로만 적고 판정에 쓰지 않았다.
- 결과: 두 나라(US·KR)를 모두 조회했고 충돌이 없으면 "없음", 충돌이 하나라도 있으면 "충돌", 요청 실패로 한쪽이라도 못 보면 "미확인"이다.
- 요청 예절: 스토어별로 순차 실행했고, 요청 사이에 App Store 3.2~4.2초, Play 2.5~4초를 쉬었다. 실패 시 30~120초 쉬고 최대 3회 재시도했다. US에서 [정확]·[단어접두] 충돌이 나오면 KR 조회는 생략했다(Play 111개 생략). App Store는 2시간 실행 제한으로 900번째 후보에서 한 번 멈췄고, 이어서 조회할 때 생략 규칙이 빠져 1000개 모두 US·KR을 조회했다(판정에는 영향 없음).
- 요청 실패: App Store 0건, Play 2건. Play 실패 2건은 한 후보(Matimate, 977위)의 US·KR 페이지에서 결과 영역이 비어 있던 경우다(재시도 3회 후 "미확인"). HTTP 429·403, 캡차, 차단 페이지는 한 번도 없었다.

## 2. 결과 수치

| 구분 | App Store | Google Play |
|---|---:|---:|
| 없음 | 839 | 847 |
| 충돌 | 161 | 152 |
| 미확인 | 0 | 1 |
| 미조회 | 0 | 0 |
| 요청 수 | 2,000 | 1,889 |

- 두 스토어 모두 "없음": **794개**(전체의 79%).
- [글자접두] 충돌만 있는 후보(기준을 단어 경계로 완화하면 통과): 49개. CSV에서 충돌 앱 이름으로 확인할 수 있다.

## 3. 추천 30개 (두 스토어 모두 "없음")

선정 기준: 두 스토어 모두 "없음", 주의 표시 없음, 품질 점수 상위, 주제(함께 + 새벽·울림·깨움·링) 전달력, 한국어 표기 자연스러움, 재료가 한쪽에 몰리지 않게 했다. 근접 앱이 있으면 적었다.

| # | 이름 | 읽기 | 뜻 | 왜 좋은지 | 점수 | 근접 앱(참고) |
|---:|---|---|---|---|---:|---|
| 1 | **Cowake** | 코웨이크 /koʊ·weɪk/ | co(함께) + wake(깨다): 함께 깨기 | 핵심 기능(같은 알람, 공유 해제)을 영어권에서 바로 이해한다. 2음절 6자다. 참고: 한국 브랜드 Coway(코웨이)와 앞 네 글자가 같고, cow로 끊어 읽힐 수 있다 | 85 | - |
| 2 | **Wechime** | 위차임 /wiː·tʃaɪm/ | we + chime: 우리가 함께 울린다 | 'We chime'이 문장처럼 읽혀 함께 울림이 바로 전달된다. 맑은 종소리 이미지가 알람과 맞는다 | 79 | - |
| 3 | **Cheerwake** | 치어웨이크 | cheer + wake: 응원하며 깨우기 | 이전 조사(cher.md, rish.md)에서 상표·도메인 충돌이 가장 적었고, 이번에도 두 스토어 모두 0건이다. 9자로 다소 길다 | 76 | - |
| 4 | **Simrise** | 심라이즈 | sim(동시) + rise: 같이 일어남 | 동기화 알람의 '동시' 개념을 담았고 sunrise와 운율이 맞는다. SIM 카드가 약하게 연상된다 | 76 | - |
| 5 | **Orsol** | 오르솔 | orbis(궤도) + sol(해): 궤도를 도는 해 | 24시간 링을 도는 점(해)이라는 디자인과 그대로 맞는다. 5자로 짧다. '함께'라는 뜻은 약하다 | 84 | - |
| 6 | **Solkin** | 솔킨 | sol(해) + kin(가족): 아침 해를 함께 맞는 가족 | 가족·친구 그룹과 아침을 함께 담았다. 2음절 6자, 근접 앱 없음 | 87 | - |
| 7 | **Dachime** | 다차임 | 다(모두) + chime: 다 같이 울리는 종 | 한국어 '다'와 영어 chime의 조합이라 한국 사용자에게 직관적이다. 일본어 속어 ダチ(친구)와도 겹친다. 근접 앱 없음 | 83 | - |
| 8 | **Aurbel** | 오르벨 | aurora(새벽) + bell: 새벽 종 | 새벽 그라데이션과 울림을 함께 담았다. 이전 후보 Aubell은 App Store에 'Aubelle'(글자접두)이 있어 이 이름이 대안이 된다 | 83 | - |
| 9 | **Wedawn** | 위던 | we + dawn: 우리의 새벽 | 콘셉트와 바로 이어진다(이전 후보). 근접 앱은 Play 'Wedawaru'로 분야가 다르다 | 76 | Play: Wedawaru; Play: Wedawaru plus |
| 10 | **Lumate** | 루메이트 | lumen(빛) + mate(친구): 아침 빛 친구 | 발음이 부드럽고 '아침 친구'라는 뜻이 쉽다. 다만 Luma·Lumat 계열 앱이 많아 검색 노출 경쟁이 있다 | 88 | App Store: Lumat Labs HQ; App Store: Luma Residencial |
| 11 | **Amibel** | 아미벨 | ami(친구) + bell: 친구의 종 | 친구 그룹 알람이라는 뜻이 프랑스어·스페인어권에서 쉽게 짐작된다. 3음절이다 | 83 | Play: Amiboli – Speak English; Play: Ambel Pro |
| 12 | **Moarise** | 모아라이즈 | 모아(모으다) + rise: 모여서 함께 일어나기 | 한국어 '모아'와 영어 rise의 조합이다. 근접 앱이 없다. 영어권에서는 moa의 뜻이 전달되지 않는다 | 84 | - |
| 13 | **Simwake** | 심웨이크 | sim(동시) + wake: 동시에 깨기 | 기능을 그대로 설명한다. 근접 앱 없음 | 85 | - |
| 14 | **Luchime** | 루차임 | lux(빛) + chime: 빛과 종소리 | 새벽빛과 울림을 담고 발음이 부드럽다. '함께'라는 뜻은 약하다 | 82 | - |
| 15 | **Chimora** | 치모라 | chime + hora(시간): 제시간의 종소리 | 이전 후보 중 통과했다. 3음절로 부드럽다. 근접 앱은 Play 'Chiora' | 77 | Play: Chiora |
| 16 | **Amisol** | 아미솔 | ami(친구) + sol(해): 친구와 맞는 해 | 로망스어권에서 뜻을 짐작하기 쉽고, 한국어로도 자연스럽다. 근접 앱 없음 | 83 | - |
| 17 | **Simbel** | 심벨 | sim(함께) + bell: 함께 울리는 종 | 짧고 뜻이 직관적이다. 근접 앱은 Play 'Simbe Mobile', 'Sambel'. 유적 Abu Simbel이 연상된다 | 87 | Play: Simbe Mobile; Play: Sambel |
| 18 | **Risami** | 리사미 | rise + ami(친구): 일어나, 친구야 | 밝은 어감이다(스페인어 risa는 웃음). 3음절, 근접 앱 없음 | 85 | - |
| 19 | **Haerise** | 해라이즈 | 해 + rise: 해가 뜬다(sunrise의 한영 말장난) | 한국어 사용자에게 재치 있게 읽힌다. 영어권에서는 hair-rise처럼 읽힐 수 있다 | 80 | - |
| 20 | **Wehae** | 위해 | we + 해(sun), 한국어 '위해(for)'와 소리가 같다 | '너를 위해 깨워 줄게'라는 메시지를 담는다. 영어권에서는 발음이 애매하다. 근접 앱은 WEHAGO 등 | 86 | App Store: WE HAVE GOSPEL \| WEHA  (RADIO); App Store: WEHAGO 근태관리 |
| 21 | **Moasol** | 모아솔 | 모아 + sol: 해를 함께 맞이하다 | 한국어로 자연스럽고 부드럽다. 근접 앱 없음 | 86 | - |
| 22 | **Hanabel** | 하나벨 | 하나 + bell: 하나 되어 울리는 종 | 한국어 '하나'와 일본어 花(hana) 모두 긍정적이다. 다만 'Hana' 브랜드(하나은행 등)가 많다 | 79 | - |
| 23 | **Ringus** | 링어스 | ring + us: 우리를 울린다 | 문장처럼 읽혀 기능이 바로 전달된다(이전 후보). 근접 앱은 'Rings' 계열 게임 | 85 | App Store: Rings Power; Play: Rings-3 |
| 24 | **Bomul** | 보물 | 봄 + 울림, 한국어 '보물'과 소리가 같다 | 한국어로 기억하기 쉽고 긍정적이다. 영어권에서는 뜻이 없다 | 80 | - |
| 25 | **Hanaul** | 하나울 | 하나 + 울림: 하나 되어 울림 | 한국어로 자연스럽다. 근접 앱 없음. 영어권에서는 Hana-ul로 끊어 읽어야 한다 | 80 | - |
| 26 | **Aurkin** | 오르킨 | aurora + kin: 새벽을 함께하는 가족 | 가족 그룹과 새벽을 담았다. 근접 앱은 Play 'Aurin' | 87 | Play: Aurin: Budget Planner |
| 27 | **Ringami** | 링아미 | ring + ami: 친구를 울리는 링 | 링 디자인과 친구를 함께 담았다. 3음절, 근접 앱 없음 | 81 | - |
| 28 | **Moawake** | 모아웨이크 | 모아 + wake: 모여서 깨우기 | 한국어와 영어를 결합했다. 근접 앱 없음 | 81 | - |
| 29 | **Solbel** | 솔벨 | sol + bell: 해의 종 | 짧고 쉽다. 근접 앱 없음. '함께'라는 뜻은 약하다 | 81 | - |
| 30 | **Tomobel** | 토모벨 | 友(tomo, 친구) + bell: 친구 종 | 일본어권에서 친근하다. 3음절, 근접 앱 없음 | 79 | - |

## 4. 이전 후보 결과

| 이름 | 음절 | App Store | Play | 충돌 앱(일부) | 주의 |
|---|---:|---|---|---|---|
| Dabel | 2 | 충돌 | 없음 | App Store: [글자접두] Dabela Vendas (US) | - |
| Ourbit | 2 | 충돌 | 충돌 | App Store: [단어접두] Ourbit: Trade Everything (US); [단어접두] Ourbit Authenticator (US) 외 1 / Play: [단어접두] Ourbit Authenticator (US) | 필터 해당(이전 후보라 유지): 유명 브랜드·인물·지명과 같거나 유사(orbit) |
| Ringus | 2 | 없음 | 없음 | - | - |
| Orsol | 2 | 없음 | 없음 | - | - |
| Unira | 3 | 충돌 | 충돌 | App Store: [단어접두] UNIRA: AI for Surgeons (US) / Play: [정확] UNIRA (US) | 필터 해당(이전 후보라 유지): 유명 브랜드·인물·지명과 같거나 유사(unita) |
| Unisol | 3 | 충돌 | 충돌 | App Store: [단어접두] UNISOL Viewer (US); [단어접두] UniSol by Universal Solutions (US) / Play: [단어접두] UniSol by Universal Solutions (US); [단어접두] UNISOL Viewer (US) | - |
| Aubell | 2 | 충돌 | 없음 | App Store: [글자접두] Aubelle (US) | - |
| Sonora | 3 | 충돌 | 충돌 | App Store: [정확] Sonora (KR); [단어접두] Sonora - Offline Music Player (US) 외 19 / Play: [정확] Sonora (US); [단어접두] Sonora Digital (US) 외 12 | 필터 해당(이전 후보라 유지): 유명 브랜드·인물·지명과 같거나 유사(sonora) |
| Solmate | 2 | 충돌 | 충돌 | App Store: [정확] SOLmate (US); [정확] solmate (US) 외 3 / Play: [단어접두] SOLmate - Get your bank card (US) | - |
| Chimora | 3 | 없음 | 없음 | - | - |
| Cheerwake | 2 | 없음 | 없음 | - | - |
| Daullim | 3 | 없음 | 없음 | - | - |
| Simrise | 2 | 없음 | 없음 | - | - |
| Wedawn | 2 | 없음 | 없음 | - | - |
| Orbi | 2 | 충돌 | 충돌 | App Store: [정확] Orbi (US); [단어접두] Orbi – Your campus events (US) 외 25 / Play: [정확] Orbi (US); [단어접두] Orbi - AI Chatbot & Assistant (US) 외 8 | 필터 해당(이전 후보라 유지): 유명 브랜드·인물·지명과 같거나 유사(orbi) |
| Simi | 2 | 충돌 | 충돌 | App Store: [정확] SIMI (US); [단어접두] Simi Aventuras FS (US) 외 7 / Play: [정확] SIMI (US); [정확] Simi (US) 외 8 | 필터 해당(이전 후보라 유지): 유명 브랜드·인물·지명과 같거나 유사(simi) |
| Wakeum | 2 | 없음 | 없음 | - | - |
| Haemil | 2 | 없음 | 없음 | - | - |
| Lormy | 2 | 없음 | 없음 | - | 필터 해당(이전 후보라 유지): Alarmy 유사 |
| Sunring | 2 | 충돌 | 없음 | App Store: [정확] Sun Ring (US) | - |
| Amka | 2 | 충돌 | 없음 | App Store: [글자접두] Amkaa (US) | 필터 해당(이전 후보라 유지): 비속어·부정 의미: 'amk' (터키어 비속어 약어) |
| Rish | 1 | 없음 | 충돌 | Play: [글자접두] Rishfin: Loan App Assist (KR) | 필터 해당(이전 후보라 유지): 음절 수 1 |
| Dongsal | 2 | 없음 | 없음 | - | 필터 해당(이전 후보라 유지): 비속어·부정 의미: 'dong' (영어 속어·한국어 '똥' 연상) |
| Saenyeok | 2 | 없음 | 없음 | - | - |
| Horaloop | 3 | 없음 | 없음 | - | 확인 필요: 스웨덴어·노르웨이어·덴마크어 'hor/hora'(간통·매춘부) |
| Cher | 1 | 충돌 | 충돌 | App Store: [단어접두] Cher's Closet: Outfit Planner (US) / Play: [단어접두] Cher's Closet: Outfit Planner (US); [단어접두] Cher Ami—Your Monthly Magazine (US) 외 1 | 필터 해당(이전 후보라 유지): 유명 브랜드·인물·지명과 같거나 유사(cher) |
| Meondong | 2 | 없음 | 없음 | - | 필터 해당(이전 후보라 유지): 비속어·부정 의미: 'dong' (영어 속어·한국어 '똥' 연상) |

## 5. 한계

- **스토어 검색만 했다.** 상표(USPTO·KIPRIS 등), 도메인, 웹·SNS 검색, 회사명은 조사하지 않았다. 최종 후보는 별도로 상표·도메인 조사가 필요하다.
- 스토어 검색은 철자를 교정할 수 있다(예: rish → rush). 교정되면 같은 이름의 앱이 결과에 안 나올 수 있다.
- App Store는 검색 결과 상위 50개, Play는 첫 화면(대표 카드 + 목록 약 30개)만 봤다. 앱 이름이 아니라 개발자명·회사명이 같은 경우는 보지 않았다.
- 판정은 앱 이름의 앞부분만 본다. 이름 중간에 후보가 들어간 앱(예: "My Dabel")이나 발음만 같은 앱은 충돌로 잡지 않는다. 근접 앱 열은 참고용이다.
- 국가는 US·KR만 봤다. 한국 스토어의 한글 이름(예: '해울')은 조회하지 않았다. Play는 비로그인·`hl=en` 기준이라 기기·계정·지역에 따라 다를 수 있다.
- 비속어·부정 의미 필터는 아는 범위의 부분 문자열 목록이다. 원어민 검토를 대신하지 못한다. 확실치 않은 것은 '주의' 열에 표시했다.
- 음절 수와 품질 점수는 휴리스틱이다. 실제 발음·호감도는 사람 평가가 필요하다.
- 조회 시점 이후 새 앱이 나올 수 있다.

## 부록: 재현

저장소 밖 `/tmp/naming-1000/`에서 작업했다. 스크립트와 원본 조회 기록(jsonl)은 저장소에 넣지 않았다. 임시 경로라 컨테이너를 정리하면 사라진다.

```
python3 scripts/gen.py data/candidates.json                       # 생성·필터·점수 (결정적)
python3 scripts/check.py apple data/candidates.json data/apple.jsonl  # App Store 조회(재개 가능)
python3 scripts/check.py play  data/candidates.json data/play.jsonl   # Google Play 조회(재개 가능)
python3 scripts/build.py data/candidates.json data/apple.jsonl data/play.jsonl candidates-1000.csv data/summary.json
python3 scripts/build_md.py data/summary.json data/picks.json candidates-1000.md   # picks.json = 추천 30개 수작업 메모
```

CSV 열: 순위, 이름, 음절수, 생성방식, 재료·어원, 뜻, 품질점수, 주의, AppStore결과, AppStore충돌앱, Play결과, Play충돌앱, 근접앱(참고), 두스토어없음. '뜻'은 스크립트가 재료 주제로 만든 한 줄 설명이고, 추천 30개만 3절에서 사람이 다시 썼다.
