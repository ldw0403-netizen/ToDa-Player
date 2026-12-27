# ToDa Player

풀코덱 내장 동영상·음원 플레이어. 제작자 **기쁜날의왈츠**.

현재 버전: **v1.7.0** (Windows)

## 다운로드

릴리즈 페이지에서 받으세요: https://github.com/ldw0403-netizen/ToDa-Player/releases/tag/v1.7.0

| 파일 | 용도 |
|---|---|
| `ToDaPlayer-Windows-FullCodec-v1.7.0.exe` | exe형 (포터블, 설치 없이 실행) |
| `ToDaPlayer-Setup-v1.7.0.exe` | 설치형 (바탕화면·시작메뉴 바로가기, 제거 지원) |
| `ToDaPlayer-Windows-Folder-v1.7.0.zip` | 폴더형 (압축 풀고 실행) |

세 가지 모두 같은 v1.7.0입니다. 코드 서명 인증서가 없어 Windows SmartScreen "알 수 없는 게시자" 경고가 뜰 수 있습니다. "추가 정보 → 실행"으로 실행하세요.

SHA-256:

- exe형: `79f6c27642c056c968041a50f1065f6704a11c9b76e6d790bc5829e91263a605`
- 설치형: `ad7c22bc9c794377caec7ce9458b3dac02359ed7629e81118ce88ca6b8bce1fb`
- 폴더형: `b1bb83e9dff5bcb0c7f375df5701520cc258776e7390ccb0ea269fa6b1113541`

## 주요 기능

- **풀코덱 재생**: FFmpeg(libdav1d 포함) 내장, 별도 코덱 팩 불필요. MKV·MP4·AVI·WMV·TS·HEVC·AV1 등, 하드웨어 디코딩 우선·소프트웨어 폴백
- **자막**: 같은 이름 자막(SMI/SRT/ASS/VTT) 자동 연결, 카라오케 색상 진행, 크기·색상·위치·배경 투명도·싱크 조절, 내장 자막/오디오 트랙 전환
- **AI 자막**: Whisper 로컬 자막 생성(무료, 엔진·모델 다운로드, 진행률 표시), AI 번역 10종(개인 API 키 사용, 키는 앱에 포함하지 않고 이 PC에만 저장)
- **자막·토렌트 검색**: OpenSubtitles 자막 검색·다운로드, 토렌트 인덱서 36곳 검색(마그넷 열기·복사)
- **NAS**: QuickConnect 공유 링크, WebDAV, SMB, FTP/FTPS 연결·탐색 팝업·스트리밍 재생·다운로드, 같은 이름 자막 연동
- **음원**: FLAC·MP3 등 재생, 앨범아트, 가사(LRC) 카라오케, 셔플·반복·자동 다음 곡, Mornye 라이브러리 연동(목록 먼저, 설치되어 있으면 앱 실행, 없으면 공식 설치 페이지)
- **YouTube**: 검색·임베드 재생, 하단 바 연동, 다운로드
- **화면**: 테마 6종, 화면 비율 12종, 풀페이지·전체화면 적응형 하단 UI, HDR·업스케일링 보정, 밝기, PiP, 스크린샷, EQ
- 설정·로그는 앱 내부 저장소에 보관, 정보 화면에서 로그 내보내기

## 저장소 구성

- `src/` — Electron 메인/렌더러 소스 (v1.7.0 릴리즈 빌드와 동일)
- `assets/logo.svg` — 로고
- `installer.nsi` — 설치형 NSIS 스크립트
- `package.json` — electron-builder 설정

저장소에 넣지 않은 것: 빌드 바이너리(릴리즈 첨부), `engine/`의 FFmpeg·yt-dlp 실행 파일(용량·라이선스 — FFmpeg는 BtbN GPL 빌드, 소스는 ffmpeg.org / github.com/BtbN/FFmpeg-Builds), 아이콘 PNG/ICO 일체, Android 소스·키스토어, 개인 API 키·NAS 비밀번호(앱에도 포함되지 않습니다).

## 연락

- 이메일: ldw0403@gmail.com
- 텔레그램: @ldw0403
