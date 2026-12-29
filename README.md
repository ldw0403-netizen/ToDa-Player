# ToDa Player

풀코덱 내장 동영상·음원 플레이어. 제작자 **기쁜날의왈츠**.

현재 버전: **v1.8.7** (Windows · Android · macOS)

## 다운로드

릴리즈 페이지에서 받으세요: https://github.com/ldw0403-netizen/ToDa-Player/releases/tag/v1.8.7

| 파일 | 용도 | 크기 |
|---|---|---|
| `ToDaPlayer-Windows-FullCodec-v1.8.7.exe` | Windows exe형 (포터블, 설치 없이 실행) | 167,591,226 B |
| `ToDaPlayer-Setup-v1.8.7.exe` | Windows 설치형 (바탕화면·시작메뉴 바로가기, 제거 지원) | 194,996,770 B |
| `ToDaPlayer-Windows-Folder-v1.8.7.zip` | Windows 폴더형 (압축 풀고 실행) | 257,560,541 B |
| `ToDaPlayer-Android-FullCodec-v1.8.7.apk` | Android APK (arm64 전용) | 73,997,382 B |
| `ToDaPlayer-macOS-universal-v1.8.7.dmg` | macOS 유니버설 (Intel + Apple Silicon, macOS 11 이상) | 364,332,539 B |

Windows 세 가지 모두 같은 v1.8.7입니다. 코드 서명 인증서가 없어 Windows SmartScreen "알 수 없는 게시자" 경고가 뜰 수 있습니다. "추가 정보 → 실행"으로 실행하세요. macOS DMG도 서명·공증이 없어 처음 열 때 Gatekeeper 경고가 뜰 수 있습니다. Finder에서 앱을 우클릭해 "열기"를 선택하세요.

앱 안에서도 업데이트할 수 있습니다. 실행할 때 자동으로, 또는 정보 화면의 업데이트 확인 버튼으로 이 저장소의 최신 릴리즈를 확인하고, 새 버전이 있으면 앱 안에서 다운로드(진행률 표시)한 뒤 설치·실행까지 이어집니다.

SHA-256:

- Windows exe형: `b8224f5734a3226e1a51a5e60621a3c293df7d65fdd72a37e1bbfd7def046f62`
- Windows 설치형: `d1b754c7ac3efbc967f97c3f8fcd43734d8282b7fe2e44e351fcfc2ac675101a`
- Windows 폴더형: `cdfcabc7127398edad4b58ae2593f7df6f6fa23d7255076fe393f89d5f8c887e`
- Android APK: `d333d9ddd14dc4b100788f50783f46343595c258ded348dce91d28a6271cfb18`
- macOS DMG: `581aa58e3423df0da42a278dd1a786051fe715448f8b78577823ba2d4a20c0b7`

## 주요 기능

- **풀코덱 재생**: FFmpeg(libdav1d 포함)·libmpv 내장, 별도 코덱 팩 불필요. MKV·MP4·AVI·WMV·TS·HEVC·AV1 등, 하드웨어 디코딩 우선·소프트웨어 폴백
- **자막**: 같은 이름 자막(SMI/SRT/ASS/VTT) 자동 연결, 카라오케 색상 진행, 크기·색상·위치·배경 투명도·싱크 조절, 내장 자막/오디오 트랙 전환, 언어 기억
- **AI 자막 싱크 자동수정 (Windows)**: 음성 구간 분석으로 자막 오프셋·드리프트를 계산해 고쳐 저장하고 즉시 적용. 5.1채널은 대사 채널만 분석, 신뢰도가 낮으면 적용하지 않거나 후보를 보여주고 확인
- **AI 자막·맥락 번역**: Whisper 로컬 자막 생성(Windows, 무료, 엔진·모델 다운로드, 진행률 표시), AI 번역 10종(개인 API 키 사용, 키는 앱에 포함하지 않고 기기에만 저장). 맥락 번역은 앞뒤 대사·작품 정보를 함께 넘겨 줄 단위 직역보다 자연스럽게 번역하고, 가사 짝짓기도 지원
- **자막·토렌트 검색**: OpenSubtitles 자막 검색·다운로드, 토렌트 인덱서 36곳 검색(마그넷 열기·복사)
- **NAS/SFTP**: QuickConnect 공유 링크, WebDAV, SMB, FTP/FTPS, SFTP 연결·탐색 팝업·스트리밍 재생·다운로드, 같은 이름 자막 연동, 이름순 정렬
- **음원·Mornye**: FLAC·MP3 등 재생, 앨범아트, 가사(LRC) 카라오케, 셔플·반복·자동 다음 곡. Mornye 라이브러리를 재생 목록으로 불러와 메타데이터·가사와 짝지어 재생
- **책·만화 뷰어**: PDF·EPUB·CBZ·ZIP·TXT·이미지 열람, 만화 세로 스크롤·가운데 정렬, 만화 폴더 지정·기억
- **YouTube**: 검색·재생(영상 화면만, 자체 하단 바 제어), 다운로드(기본·720p·음원), yt-dlp 내장·자체 업데이트(Android)
- **업데이트**: GitHub 릴리즈 자동·수동 확인, 새 버전 알림, 앱 내 다운로드 진행률 표시 후 설치/실행
- **화면**: 테마 6종, 화면 비율 12종, 풀페이지·전체화면 적응형 하단 UI, 왼쪽 메뉴 숨기기, HDR·업스케일링 보정, 밝기, PiP, 스크린샷, EQ 18종(Android 더보기)
- **Android**: 제스처(오른쪽 음량·왼쪽 밝기·가로 시간 이동), 화면 잠금, 다운로드 진행 배지, 설정·더보기 체크박스 즉시 반영, 백그라운드 재생
- 설정·로그는 앱 내부 저장소에 보관, 정보 화면에서 로그 내보내기

## v1.8.7 변경 사항

- 왼쪽 메뉴 칩 두 칸 채우기: 자막 폴더 옆에 만화 폴더·다운로드 폴더 칩 추가 (3열×2줄)
- 왼쪽 메뉴 숨기기 버그 수정: 숨기면 왼쪽 전체가 사라지고 본 화면이 넓어짐
- GitHub 업데이트 확인: 실행 시 자동 확인 + 수동 버튼, 새 버전 알림
- 앱 안 업데이트 다운로드: 진행률 % 표시, 완료 후 설치/실행, 서명 경고 안내 포함
- 전 플랫폼 v1.8.7 (Windows 3종 · Android APK · macOS 유니버설 DMG)

## 한계

- Windows 코드 서명이 없어 SmartScreen 경고가 뜰 수 있습니다. macOS DMG도 서명·공증이 없습니다.
- AI 자막 싱크 자동수정과 Whisper 자막 생성은 Windows 전용입니다. Android에는 수동 싱크 조절만 있습니다.
- Android APK는 arm64 전용입니다.
- HDR·업스케일링은 보정 수준이며, 기기·출력 환경에 따라 실제 HDR 패스스루와 다를 수 있습니다.
- YouTube 스트림은 정책·네트워크에 따라 재생이 달라질 수 있습니다.

## 저장소 구성

- `src/` — Electron 메인/렌더러 소스 (v1.8.7 릴리즈 빌드와 동일, `subtitle-sync.js`·`ai-context.js`·`renderer/book.js` 포함)
- `android/` — Android 앱 소스 (MainActivity, PlaybackService, UpdateApkProvider, 매니페스트, 오픈소스 고지)
- `assets/logo.svg` — 로고
- `installer.nsi` — 설치형 NSIS 스크립트
- `package.json` — electron-builder 설정

저장소에 넣지 않은 것: 빌드 바이너리(릴리즈 첨부), `engine/`의 FFmpeg·yt-dlp 실행 파일과 Android 네이티브 라이브러리·폰트·아이콘 일체(용량·라이선스 — FFmpeg는 BtbN GPL 빌드, 소스는 ffmpeg.org / github.com/BtbN/FFmpeg-Builds), Android 키스토어와 빌드 스크립트, 개인 API 키·NAS 비밀번호(앱에도 포함되지 않습니다).

## 연락

- 이메일: ldw0403@gmail.com
- 텔레그램: @ldw0403
