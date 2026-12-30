# ToDa Player (Windows & Android)

풀코덱 내장 동영상·음원 플레이어. 제작자 **기쁜날의왈츠**.

현재 버전: **v1.9.2** (Windows & Android)

## 다운로드

릴리즈 페이지에서 받으세요: https://github.com/ldw0403-netizen/ToDa-Player/releases/tag/v1.9.2

| 파일 | 용도 | 크기 |
|---|---|---|
| `ToDaPlayer-Windows-FullCodec-v1.9.2.exe` | Windows exe형 (포터블, 설치 없이 실행) | 221,613,791 B |
| `ToDaPlayer-Setup-v1.9.2.exe` | Windows 설치형 (바탕화면·시작메뉴 바로가기, 제거 지원) | 232,361,831 B |
| `ToDaPlayer-Windows-Folder-v1.9.2.zip` | Windows 폴더형 (압축 풀고 실행) | 296,317,142 B |
| `ToDaPlayer-Android-FullCodec-v1.9.2.apk` | Android APK (arm64 전용) | 74,009,670 B |
| `ToDaPlayer-macOS-universal-v1.9.2.dmg` | macOS 유니버설 DMG (보조, Intel + Apple Silicon, macOS 11 이상) | 370,501,060 B |

Windows 세 가지 모두 같은 v1.9.2입니다. 코드 서명 인증서가 없어 Windows SmartScreen "알 수 없는 게시자" 경고가 뜰 수 있습니다. "추가 정보 → 실행"으로 실행하세요. macOS DMG도 서명·공증이 없어 처음 열 때 Gatekeeper 경고가 뜰 수 있습니다. Finder에서 앱을 우클릭해 "열기"를 선택하세요.

앱 안에서도 업데이트할 수 있습니다. 실행할 때 자동으로, 또는 정보 화면의 업데이트 확인 버튼으로 이 저장소의 최신 릴리즈를 확인하고, 새 버전이 있으면 앱 안에서 다운로드(진행률 표시)한 뒤 설치·실행까지 이어집니다.

SHA-256:

- Windows exe형: `485704bfa92fea4a9fa3844c2077aba1ac9461dbaa83a3c87530fab420f21831`
- Windows 설치형: `eb0255cb814909377e7142f9460466539e8192e85e6250a702c918a3eb068a10`
- Windows 폴더형: `7fed4d6f267c015649a100a1330155c70ab69d002ec1b06cf64858d7fce6bd96`
- Android APK: `a821bb7192490b724bdcfe00a08cbc0fd93d3b7a9b540fc62534d15d085a7faa`
- macOS DMG: `c21507148f5097248426147228f25aa8193140208cf8e96638124d5ff2613971`

## 주요 기능

- **풀코덱 재생**: FFmpeg(libdav1d 포함)·libmpv 내장, 별도 코덱 팩 불필요. MKV·MP4·AVI·WMV·TS·HEVC·AV1 등, 하드웨어 디코딩 우선·소프트웨어 폴백
- **자막**: 같은 이름 자막(SMI/SRT/ASS/VTT) 자동 연결, 카라오케 색상 진행, 크기·색상·위치·배경 투명도·싱크 조절, 내장 자막/오디오 트랙 전환, 언어 기억
- **AI 자막 싱크 자동수정 (Windows)**: 음성 구간 분석으로 자막 오프셋·드리프트를 계산해 고쳐 저장하고 즉시 적용. 5.1채널은 대사 채널만 분석, 신뢰도가 낮으면 적용하지 않거나 후보를 보여주고 확인
- **AI 자막·맥락 번역**: Whisper 로컬 자막 생성(Windows, 무료, 엔진·모델 다운로드, 진행률 표시), AI 번역 10종(개인 API 키 사용, 키는 앱에 포함하지 않고 기기에만 저장). 맥락 번역은 앞뒤 대사·작품 정보를 함께 넘겨 줄 단위 직역보다 자연스럽게 번역하고, 가사 짝짓기도 지원
- **자막·토렌트 검색**: OpenSubtitles 자막 검색·다운로드, 토렌트 인덱서 36곳 검색(마그넷 열기·복사)
- **NAS/SFTP**: QuickConnect 공유 링크, WebDAV, SMB, FTP/FTPS, SFTP 연결·탐색 팝업·스트리밍 재생·다운로드, 같은 이름 자막 연동, 이름순 정렬
- **음원·Mornye**: FLAC·MP3 등 재생, 앨범아트, 가사(LRC) 카라오케, 셔플·반복·자동 다음 곡. Mornye 라이브러리를 재생 목록으로 불러와 메타데이터·가사와 짝지어 재생. 곡 옆 **뮤직비디오** 버튼을 누르면 아티스트+곡명으로 유튜브에서 뮤직비디오를 찾아 재생
- **책·만화 뷰어**: PDF·EPUB·CBZ·ZIP·TXT·이미지 열람, 만화 세로 스크롤·가운데 정렬, 만화 폴더 지정·기억
- **YouTube**: 검색·재생(영상 화면만, 자체 하단 바 제어), 다운로드(기본·720p·음원), yt-dlp 내장·엔진 일괄 업데이트
- **업데이트**: GitHub 릴리즈 자동·수동 확인, 새 버전 알림, 앱 내 다운로드 진행률 표시 후 설치/실행
- **화면**: 테마 6종, 화면 비율 12종, 풀페이지·전체화면 적응형 하단 UI, 왼쪽 메뉴 숨기기, HDR·업스케일링 보정, 밝기, PiP, 스크린샷, EQ 18종(Android 더보기)
- **Android**: 제스처(오른쪽 음량·왼쪽 밝기·가로 시간 이동), 화면 잠금, 다운로드 진행 배지, 설정·더보기 체크박스 즉시 반영, 백그라운드 재생
- 설정·로그는 앱 내부 저장소에 보관, 정보 화면에서 로그 내보내기

## v1.9.2 변경 사항

- Android: 모든 폴더/파일 선택창(음원·영상·자막·만화·Mornye 폴더 지정·저장 폴더·로그)을 시스템 선택창 대신 앱 안 예쁜 폴더 리스트로 바꿨습니다. 내부 저장소·SD 카드·다운로드·음악·동영상 바로가기, 상위 폴더, 이름순/날짜순/크기순 정렬, 폴더 모드에서는 위의 "이 폴더 선택"으로 고릅니다. 처음 한 번만 안드로이드 "모든 파일 접근" 허용이 필요합니다.
- Android: 뮤직비디오가 재생 중인데 "유튜브 재생 준비 중" 팝업이 계속 돌던 문제를 고쳤습니다. 재생 중 경로를 바꿔 이어 재생할 때는 팝업을 띄우지 않고, 재생이 시작되면 준비 팝업을 확실히 닫습니다.
- 앱을 켜면 백그라운드로 업데이트를 먼저 확인합니다(Windows·Android·macOS). 새 버전이 있을 때만 알리고, 실패하면 조용히 넘어갑니다.
- Windows: 설정 화면 오른쪽이 짤리던 문제를 고쳤습니다.
- 가사 앞의 구간 표시(v1:, [v2], Verse 1:, Chorus: 등)를 제거하고 가사만 보여줍니다.
- Windows: 만화 뷰어를 열 때 영상 창이 흰 창으로 위에 남던 레이어 문제를 고쳤습니다.

## v1.9.1 변경 사항

- Mornye·음악 리스트 곡 옆에 **뮤직비디오** 버튼이 생겼습니다. 누르면 아티스트+곡명으로 유튜브에서 뮤직비디오를 검색해 첫 결과를 바로 재생합니다. Windows·Android·macOS 공통입니다.
- Windows: Mornye 라이브러리를 조회한 뒤 Mornye 열기 버튼이 오그라들던 문제를 고쳐 높이를 고정했습니다.
- Android: 유튜브 재생이 1분쯤에서 튕기던 문제를 고쳤습니다. 빠른 경로 스트림이 중간에 차단되는 것을 감지하면 버퍼가 끝나기 전에 안정적인 경로로 같은 위치에서 이어 재생하고, 그래도 끊기면 자동으로 이어 재생합니다.

## v1.8.9 변경 사항

- 엔진 일괄 업데이트: 정보 화면 버튼 하나로 yt-dlp·FFmpeg·Whisper를 확인해 다운로드·설치하고 진행 상황을 표시합니다. 받은 엔진은 앱 내부 저장소에 두고 내장본보다 먼저 씁니다. Windows yt-dlp 업데이트가 새로 생겼습니다.
- Android 엔진 일괄 업데이트는 yt-dlp 중심입니다. libmpv·FFmpeg는 앱 내장이라 앱 업데이트로 갱신됩니다.
- mpv는 미내장이라 FFmpeg 재생을 쓰며, 설치하면 재생 경로가 바뀌어 일괄 업데이트에서는 받지 않고 상태만 알립니다. 맥 FFmpeg는 아키텍처별 내장본을 유지합니다.
- 폴더형 zip 압축 강화: 최대 압축 + 로케일 한국어·영어만 유지해 259MB에서 246MB로 줄였습니다.
- v1.8.8에서 깨졌던 app.asar 헤더를 올바르게 만들어 설치 후 실행이 안 되던 문제를 고쳤습니다.

## 한계

- Windows 코드 서명이 없어 SmartScreen 경고가 뜰 수 있습니다. macOS DMG도 서명·공증이 없습니다.
- AI 자막 싱크 자동수정과 Whisper 자막 생성은 Windows 전용입니다. Android에는 수동 싱크 조절만 있습니다.
- Android APK는 arm64 전용입니다.
- HDR·업스케일링은 보정 수준이며, 기기·출력 환경에 따라 실제 HDR 패스스루와 다를 수 있습니다.
- YouTube 스트림은 정책·네트워크에 따라 재생이 달라질 수 있습니다.

## 저장소 구성

- `src/` — Electron 메인/렌더러 소스 (v1.8.9 릴리즈 빌드와 동일, `subtitle-sync.js`·`ai-context.js`·`renderer/book.js` 포함)
- `android/` — Android 앱 소스 (MainActivity, PlaybackService, UpdateApkProvider, 매니페스트, 오픈소스 고지)
- `assets/logo.svg` — 로고
- `installer.nsi` — 설치형 NSIS 스크립트
- `portable.nsi` — 포터블 NSIS 스크립트 (진행 창 + 캐시 재사용)
- `electron-builder.yml` — electron-builder 설정
- `package.json` — 앱 메타데이터·의존성

저장소에 넣지 않은 것: 빌드 바이너리(릴리즈 첨부), `engine/`의 FFmpeg·yt-dlp 실행 파일과 Android 네이티브 라이브러리·폰트·아이콘 일체(용량·라이선스 — FFmpeg는 BtbN GPL 빌드, 소스는 ffmpeg.org / github.com/BtbN/FFmpeg-Builds), Android 키스토어와 빌드 스크립트, 개인 API 키·NAS 비밀번호(앱에도 포함되지 않습니다).

## 연락

- 이메일: ldw0403@gmail.com
- 텔레그램: @ldw0403
