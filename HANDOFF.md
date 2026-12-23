# HANDOFF — 함정 기록

새 작업 전에 먼저 읽기. 새로 밟은 함정은 여기에 추가.

## 스플래시
- **One UI 홈에서 위젯을 눌러 실행하면 시스템이 아이콘 없는 스플래시(SOLID_COLOR)를 강제한다.**
  테마의 `windowSplashScreenBehavior=icon_preferred`, PendingIntent 옵션 `setSplashScreenStyle(ICON)`,
  `provider.view` 에 ImageView 끼워 넣기 — 모두 효과 없음(런처의 sender 옵션이 이김).
- 해결: `StopDetailActivity` 가 시스템 스플래시는 바로 넘기고, 앱이 직접 같은 모양의 로고 덮개
  (`splash_background` 전체 배경 + 가운데 288dp `splash_logo`)를 그렸다가 준비되면 페이드아웃.
  로고 크기·위치를 바꾸면 런처 실행(시스템 스플래시) 때와 어긋나지 않는지 같이 확인할 것.
- 위젯에서 앱이 열리는 건 정류장 이름·도착 줄·메시지만. 빈 공간 터치는 아무 일도 안 한다(테스트 때 착각 주의).
- 로고 덮개는 `savedInstanceState == null`(처음 실행)일 때만. 회전 · 다크 모드 전환으로 다시 만들어질 때 덮으면 로고가 다시 번쩍인다.

## 아이콘 생성 스크립트
- 아이콘은 스크래치 `gen_icons.py` 로 만들었다. 4번 단계(앱 안 버스 아이콘 교체)는 이미 적용돼
  `OLD_START` 가 더 이상 없으므로 **다시 돌리면 실패**한다. 1~3번만 필요하면 그 앞까지만 실행.

## 휴대폰 테스트 (Galaxy, 1440x3120)
- 빌드: `JAVA_HOME="/c/Program Files/Android/Android Studio/jbr" ./gradlew :app:assembleRelease :wear:assembleRelease -q`
- Git Bash 에서 adb 쓸 때 `export MSYS_NO_PATHCONV=1` (안 하면 /sdcard 경로가 깨짐).
- `am force-stop` 직후엔 홈 위젯이 잠깐 자리표시자로 바뀌어 탭이 먹지 않는다. 몇 초 기다린 뒤 탭.
- 스플래시 확인은 `screenrecord` + `ffmpeg -vf "fps=8,scale=180:-1,tile=Nx1"` 프레임 띠로.
- 폰 테스트 중 사용자가 동시에 폰을 만지면 녹화에 엉뚱한 화면이 섞인다. 이상하면 먼저 그걸 의심.

## 음성 안내 (AlarmVoice)
- 갤럭시는 `mIgnoreDuckingByNavigation=true` 면 USAGE_ASSISTANCE_NAVIGATION_GUIDANCE 포커스 요청으로는 음악을 줄여 주지 않는다. 줄이기 요청은 USAGE_ASSISTANCE_SONIFICATION 속성으로 한다 → 음악 -14dB. USAGE_ASSISTANT 는 -35dB 라 음악이 멈춘 것처럼 들린다. 확인: `dumpsys audio` 의 ducked players + `dumpsys media.audio_flinger` 트랙의 VS dB.
- PC 와 블루투스로 묶여 있으면 통화용 SCO 기기가 늘 "연결됨" 목록에 있다. 이어폰 여부는 목록이 아니라 `getAudioDevicesForAttributes`(실제 나갈 기기)로 판단.
- 무음 · 진동 모드 + 이어폰 없음이면 음성 안내를 안 한다(V2.1.1부터의 규칙). PC SCO 를 이어폰으로 오인하던 동안엔 이 규칙이 가려져 있었다 — "소리 안 남" 신고 시 벨소리 모드부터 확인.
- 안내가 앞 안내를 끊을 때 앞 포커스를 꼭 abandon — 안 그러면 음악이 줄어든 채로 남는다.

## 과거 도착 기록 (sync-server/src/history.js · ArrivalHistory.kt)
- 지난 도착 시각을 주는 API 는 없다(TAGO · 춘천 BIS 모두 실시간뿐). 서버 예약 작업이 1분마다 노선별 버스 위치(TAGO)를 받아 순번 변화로 직접 기록한다.
- 대상은 로그인 사용자의 즐겨찾기 춘천 노선(CCB…)만. 서버는 /favorites GET·PUT 때 watch 표를 맞춘다 — 로그인 안 한 사용자의 즐겨찾기는 서버가 모른다.
- TAGO 키는 앱 내장 키와 같은 것(서버 secret TAGO_KEY) → 노선 하나당 하루 약 1,200회가 앱 사용자 전체와 같은 한도를 쓴다. 노선을 늘리기 전에 한도부터 확인.
- KV 는 무료 쓰기 하루 1,000건이라 기록용으로 못 쓴다 → D1. KV list 도 하루 1,000회라 예약 작업에서 KV 를 훑지 말 것.
- 순번이 1~2칸 뒤로 가는 건 GPS 흔들림 — 무시해야 같은 정류장이 두 번 기록되지 않는다. 서 있는 차는 마지막으로 본 시각을 유지(처음 본 시각으로 두면 기점 대기 시간이 다음 정류장들에 퍼진다).
- 배포됨 (2026-11-06): D1 `ccbus-history` 생성 · schema.sql 적용 · secret TAGO_KEY 등록. 새벽 1~5시는 수집을 쉰다. 확인: `npx wrangler d1 execute ccbus-history --remote --command "SELECT COUNT(*) FROM arrival"`.
- 테스트: `node sync-server/test/history.test.mjs`, `node sync-server/test/worker.test.mjs` (가짜 D1 = node:sqlite).

## TAGO 중계 · 동시 연결 한도 (sync-server/src/tago.js · TagoApi.get)
- TAGO 서버는 자기 연결 30개가 차면 5초쯤 기다리다 HTTP 200 + 코드 99 '가용한 세션이 존재하지 않습니다. (30/30)' 을 준다. 처음엔 우리 키의 한도로 봤지만 아니다 — 직접 · 한 번에 하나씩 불러도 난다(2026-12-23 측정, 몰릴 때 약 18%). 우리가 없앨 수 없다.
- 그래서 도착 정보는 TAGO 가 2.5초 안에 답하지 않거나 실패하면 시청 BIS 만으로 만든다 (TagoApi.arrivals → ChuncheonBis.arrivals, 정류장 경유 노선마다 한 번씩 · 15개 노선 0.2초). 춘천 노선만 된다.
- 노선 · 정류장 목록은 새로 못 받으면 기간 지난 저장분을 쓴다 (cachedItems).
- 수집 작업은 코드 99 를 '버스 없음'으로 읽으면 직전 위치가 지워진다 → 오류로 던져 그 분은 건너뛴다.
- 앱은 sync.url 이 있으면 `/tago/<서비스>/<오퍼레이션>` 으로 부르고(서비스키 빼고), 서버가 키를 붙인다. 같은 요청은 한 번만 묻고 실시간 10초 · 그 외 1시간 기억한다 — Worker 메모리 + Cloudflare 캐시(caches.default, workers.dev 에서도 동작 확인. 인스턴스가 여러 개라 메모리만으론 거의 안 맞았다). 서버에 못 닿거나 서버가 404/5xx 면 앱이 직접 부른다 — 그래서 앱 내장 키는 아직 뺄 수 없다.
- 새 오퍼레이션을 쓰면 tago.js 의 ALLOWED 에 넣을 것 (없으면 404 → 앱이 직접 부름).
- 앱 안에서도 TAGO 동시 요청 4개 · 쉬는 연결 20초. 수집 작업(history.js)은 노선을 하나씩 부른다.
- AppUpdater 는 설치 전에 끝나지 않은 자기 세션을 지운다.

- wrangler 로그인은 Bash 도구 쪽에서 안 보인다(다른 설정 위치) → 배포 · tail 은 터미널 패널에서 `npx wrangler deploy`.

## 오류 문구 · 오프라인
- 화면에는 TagoApi.userMessage 로 세 가지만: 인터넷 연결 · 서버 붐빔 · 화면별 '불러오지 못했습니다'. 원문은 개발 빌드 logcat(TagoApi).
- 보던 정보가 있으면 실패해도 지우지 않는다: 정류장 창은 'HH:mm 기준'이 그대로, 위젯은 '오래됨' 가림막.
- 시청 BIS 실패는 화면에 안 보이고 TAGO 값으로 돌아간다 — 개발 빌드에서 `adb logcat -s ChuncheonBis` 로 확인.

## 하차 알람 위치 간격 (LocationFeed)
- 5정류장 이상 남으면 20초(직접 받기 30초), 4정류장 이하면 5초(10초). 직접 받기는 구독으로 위치가 안 들어올 때만.

## 앱 안 업데이트 (update/AppUpdater.kt)
- GitHub Releases 의 latest 를 본다 (api.github.com, 공개 저장소라 토큰 없음 · IP당 시간 60회 — 앱은 켤 때 6시간에 한 번 + 설정 화면 열 때).
- 릴리스 규칙: 태그 `v<version.properties 의 version>`, 배포용 키로 서명한 폰 APK 첨부. 파일 이름에 wear/워치 가 들어간 첨부는 건너뛴다. 태그가 지금 버전보다 커야 뜬다 → 올리기 전에 version.properties 를 올릴 것.
- '출처를 알 수 없는 앱' 권한은 서명으로 없앨 수 없다(설치하는 앱에 주는 권한). 처음 한 번 허용하면 끝. 안드로이드 12+ 는 USER_ACTION_NOT_REQUIRED 로 확인 창 없이 설치를 요청한다 — 기기가 거절하면 확인 창(InstallResultReceiver 가 띄움).
- 워치 앱은 이 방법으로 업데이트되지 않는다.

## 워치 진동 (wear/AlarmOngoing.alert · WearSync.alert)
- 진행 상태는 DataClient(워치를 찾을 필요 없음), 진동 알림은 capability `bus_alarm_wear` 로 워치를 찾아 메시지로 보낸다. 배포용 빌드의 리소스 줄이기가 이 이름을 지우면 "진행 중 활동은 뜨는데 진동이 없다" → res/raw/keep.xml 로 지킨다. 확인: `aapt2 dump resources wear-release.apk | grep bus_alarm_wear`.
- 서비스에서 울리는 진동은 USAGE_ALARM 을 밝혀야 한다 (용도 없는 백그라운드 진동은 시스템이 무시).

## 버전
- `version.properties` 하나가 폰·워치 공통 출처. versionCode = major*10000 + minor*100 + patch.
