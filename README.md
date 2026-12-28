# ToDa Player

풀코덱 내장 동영상·음원 플레이어. 제작자 **기쁜날의왈츠**.

현재 버전: **v1.7.0** (Windows & Android)

## 다운로드

릴리즈 페이지에서 받으세요: https://github.com/ldw0403-netizen/ToDa-Player/releases/tag/v1.7.0

| 파일 | 용도 |
|---|---|
| `ToDaPlayer-Windows-FullCodec-v1.7.0.exe` | Windows exe형 (포터블, 설치 없이 실행) |
| `ToDaPlayer-Setup-v1.7.0.exe` | Windows 설치형 (바탕화면·시작메뉴 바로가기, 제거 지원) |
| `ToDaPlayer-Windows-Folder-v1.7.0.zip` | Windows 폴더형 (압축 풀고 실행) |
| `ToDaPlayer-Android-FullCodec-v1.7.0.apk` | Android APK (arm64 전용) |

Windows 세 가지 모두 같은 v1.7.0입니다. 코드 서명 인증서가 없어 Windows SmartScreen "알 수 없는 게시자" 경고가 뜰 수 있습니다. "추가 정보 → 실행"으로 실행하세요.

SHA-256:

- Windows exe형: `841809e822018d90838321ddeb8bcec630a7d936fd8b3141950df93ea14ac699`
- Windows 설치형: `374f00bcde8cbca92d04dc51f8b1b6e544fbc642eafde1464a88d316d97af8f1`
- Windows 폴더형: `cf6916d5ee74fd1aa193c4e5e47e64b7a11066f065921c1459763f00bb7551bc`
- Android APK: `de375bce335fa5c107d4f2054e8dfbfa73de06a44696aeb5ea8cbe2ab2e1a6e6`

## 주요 기능

- **풀코덱 재생**: FFmpeg(libdav1d 포함)·libmpv 내장, 별도 코덱 팩 불필요. MKV·MP4·AVI·WMV·TS·HEVC·AV1 등, 하드웨어 디코딩 우선·소프트웨어 폴백
- **자막**: 같은 이름 자막(SMI/SRT/ASS/VTT) 자동 연결, 카라오케 색상 진행, 크기·색상·위치·배경 투명도·싱크 조절, 내장 자막/오디오 트랙 전환
- **AI 자막 싱크 자동수정 (Windows)**: 음성 구간 분석으로 자막 오프셋·드리프트를 계산해 고쳐 저장하고 즉시 적용. 5.1채널은 대사 채널만 분석, 신뢰도가 낮으면 적용하지 않거나 후보를 보여주고 확인
- **AI 자막**: Whisper 로컬 자막 생성(Windows, 무료, 엔진·모델 다운로드, 진행률 표시), AI 번역 10종(개인 API 키 사용, 키는 앱에 포함하지 않고 기기에만 저장)
- **자막·토렌트 검색**: OpenSubtitles 자막 검색·다운로드, 토렌트 인덱서 36곳 검색(마그넷 열기·복사)
- **NAS**: QuickConnect 공유 링크, WebDAV, SMB, FTP/FTPS 연결·탐색 팝업·스트리밍 재생·다운로드, 같은 이름 자막 연동
- **음원**: FLAC·MP3 등 재생, 앨범아트, 가사(LRC) 카라오케, 셔플·반복·자동 다음 곡, Mornye 라이브러리 연동(목록 먼저, 설치되어 있으면 앱 실행, 없으면 공식 설치 페이지)
- **YouTube**: 검색·재생(영상 화면만, 자체 하단 바 제어), 다운로드(기본·720p·음원), yt-dlp 내장·자체 업데이트(Android)
- **화면**: 테마 6종, 화면 비율 12종, 풀페이지·전체화면 적응형 하단 UI, HDR·업스케일링 보정, 밝기, PiP, 스크린샷, EQ 18종(Android 더보기)
- **Android**: 제스처(오른쪽 음량·왼쪽 밝기·가로 시간 이동), 화면 잠금, 다운로드 진행 배지, 설정·더보기 체크박스 즉시 반영
- 설정·로그는 앱 내부 저장소에 보관, 정보 화면에서 로그 내보내기

## 한계

- Windows 코드 서명이 없어 SmartScreen 경고가 뜰 수 있습니다.
- AI 자막 싱크 자동수정은 Windows 전용입니다. Android에는 수동 싱크 조절만 있습니다.
- Android APK는 arm64 전용입니다.
- HDR·업스케일링은 보정 수준이며, 기기·출력 환경에 따라 실제 HDR 패스스루와 다를 수 있습니다.
- YouTube 스트림은 정책·네트워크에 따라 재생이 달라질 수 있습니다.

## 저장소 구성

- `src/` — Electron 메인/렌더러 소스 (v1.7.0 릴리즈 빌드와 동일, `subtitle-sync.js` 포함)
- `android/` — Android 앱 소스 (MainActivity, 매니페스트, 오픈소스 고지)
- `assets/logo.svg` — 로고
- `installer.nsi` — 설치형 NSIS 스크립트
- `package.json` — electron-builder 설정

저장소에 넣지 않은 것: 빌드 바이너리(릴리즈 첨부), `engine/`의 FFmpeg·yt-dlp 실행 파일과 Android 네이티브 라이브러리·폰트·아이콘 일체(용량·라이선스 — FFmpeg는 BtbN GPL 빌드, 소스는 ffmpeg.org / github.com/BtbN/FFmpeg-Builds), Android 키스토어와 빌드 스크립트, 개인 API 키·NAS 비밀번호(앱에도 포함되지 않습니다).

## 연락

- 이메일: ldw0403@gmail.com
- 텔레그램: @ldw0403
