ToDa Player v1.7.0 (Windows & Android)

풀코덱 내장 동영상·음원 플레이어. 제작자 기쁜날의왈츠.

## 다운로드

- `ToDaPlayer-Windows-FullCodec-v1.7.0.exe` — Windows exe형 포터블 (212MB)
- `ToDaPlayer-Setup-v1.7.0.exe` — Windows 설치형, 바로가기·제거 지원 (223MB)
- `ToDaPlayer-Windows-Folder-v1.7.0.zip` — Windows 폴더형 (295MB)
- `ToDaPlayer-Android-FullCodec-v1.7.0.apk` — Android APK, arm64 전용 (70MB)

Windows는 코드 서명 인증서가 없어 SmartScreen "알 수 없는 게시자" 경고가 뜰 수 있습니다. "추가 정보 → 실행"으로 실행하세요.

## v1.7.0

- 풀코덱 재생: FFmpeg·libmpv 내장, MKV·MP4·AVI·WMV·TS·HEVC·AV1 등, 하드웨어 우선·소프트웨어 폴백
- AI 자막 싱크 자동수정 (Windows): 음성 구간 분석으로 오프셋·드리프트 계산, 5.1 대사 채널 분석, 신뢰도 낮으면 후보 확인, `.syncfix.srt` 저장 후 즉시 적용
- Whisper 자막 생성 (Windows): 엔진·모델 다운로드, 긴 영화 조각 인식, 진행률 % 표시. AI 번역 10종은 개인 API 키 사용
- YouTube: 검색·재생(영상 화면만, 자체 하단 바 제어), 다운로드 기본·720p·음원. Android는 yt-dlp 내장·자체 업데이트
- NAS: QuickConnect·WebDAV·SMB·FTP/FTPS 탐색·스트리밍·다운로드, 같은 이름 자막 연동
- 음원·가사 카라오케, Mornye 라이브러리 연동, 테마 6종, EQ, 제스처·화면 잠금(Android)
- 자막·토렌트 검색: OpenSubtitles, 토렌트 인덱서 36곳 마그넷 열기·복사

## 한계

- AI 자막 싱크 자동수정은 Windows 전용입니다(Android는 수동 싱크만).
- Android APK는 arm64 전용입니다.
- YouTube 스트림은 정책·네트워크에 따라 재생이 달라질 수 있습니다.

## SHA-256

- Windows exe형: 841809e822018d90838321ddeb8bcec630a7d936fd8b3141950df93ea14ac699
- Windows 설치형: 374f00bcde8cbca92d04dc51f8b1b6e544fbc642eafde1464a88d316d97af8f1
- Windows 폴더형: cf6916d5ee74fd1aa193c4e5e47e64b7a11066f065921c1459763f00bb7551bc
- Android APK: de375bce335fa5c107d4f2054e8dfbfa73de06a44696aeb5ea8cbe2ab2e1a6e6
