# ToDa Player v1.8.6

풀코덱 내장 동영상·음원 플레이어. 제작자 **기쁜날의왈츠**.

Windows · Android · macOS 전 플랫폼 v1.8.6입니다.

## 다운로드

| 파일 | 용도 | 크기 |
|---|---|---|
| `ToDaPlayer-Windows-FullCodec-v1.8.6.exe` | Windows exe형 (포터블, 설치 없이 실행) | 167,124,497 B |
| `ToDaPlayer-Setup-v1.8.6.exe` | Windows 설치형 (바로가기·제거 지원) | 194,996,209 B |
| `ToDaPlayer-Windows-Folder-v1.8.6.zip` | Windows 폴더형 (압축 풀고 실행) | 249,085,812 B |
| `ToDaPlayer-Android-FullCodec-v1.8.6.apk` | Android APK (arm64 전용) | 73,997,382 B |
| `ToDaPlayer-macOS-universal-v1.8.6.dmg` | macOS 유니버설 (Intel + Apple Silicon, macOS 11 이상) | 365,272,206 B |

Windows 코드 서명이 없어 SmartScreen "알 수 없는 게시자" 경고가 뜰 수 있습니다. "추가 정보 → 실행"으로 실행하세요. macOS DMG도 서명·공증이 없어 처음 열 때 Finder에서 앱을 우클릭해 "열기"를 선택해야 할 수 있습니다.

이미 ToDa Player를 쓰고 계시면 앱 안에서 업데이트할 수 있습니다. 실행 시 자동으로, 또는 정보 화면의 업데이트 확인 버튼으로 새 버전을 확인하고, 앱 안에서 다운로드(진행률 표시)한 뒤 설치·실행까지 이어집니다.

SHA-256:

- Windows exe형: `e46baf1a8e8a068f1eea9c40ad1d84484d2319033bba24e494601000cb7865e3`
- Windows 설치형: `7ddeb13ade9c4487629b52c80a5c637f6f089b734d50bb5b994baa2ce37617a5`
- Windows 폴더형: `c02c04ea701e034dc8130992d2413bb443618484d36cd9603b02ecd726d1ce5f`
- Android APK: `65eb0f1322ae0a6ca284fbc2d9aa0eb62921041d1cbcd8e2d328cc587bee670c`
- macOS DMG: `68ee446b701d41aa70fec4906c49626249acf2dada86c2338e5fccdde2de125b`

## v1.8.6 변경 사항

- 왼쪽 메뉴 칩 두 칸 채우기: 자막 폴더 옆에 만화 폴더·다운로드 폴더 칩 추가 (3열×2줄). 만화 폴더는 지정하면 기억하고 책·만화 목록을 보여주며, 다운로드 폴더는 다운로드/ToDaPlayer 폴더를 탐색기/Finder로 엽니다.
- 왼쪽 메뉴 숨기기 버그 수정: 숨기면 왼쪽 전체가 사라지고 본 화면이 넓어집니다.
- GitHub 업데이트 확인: 실행 시 자동 확인 + 수동 버튼, 새 버전 알림.
- 앱 안 업데이트 다운로드: 진행률 % 표시, 완료 후 설치/실행, 서명 경고 안내 포함. Windows는 설치형을, macOS는 유니버설 DMG를, Android는 APK를 골라 받습니다.

## 주요 기능

- 풀코덱 재생 (FFmpeg·libmpv 내장, HEVC·AV1 포함, 하드웨어 디코딩 우선)
- 자막 자동 연결·카라오케 진행·싱크 조절, AI 자막 싱크 자동수정(Windows), Whisper 로컬 자막 생성(Windows)
- AI 번역 10종 + 맥락 번역 (개인 API 키 사용, 키는 기기에만 저장)
- OpenSubtitles 자막 검색, 토렌트 인덱서 36곳 검색
- NAS(QuickConnect·WebDAV·SMB·FTP/FTPS)·SFTP 스트리밍·다운로드
- 음원 재생·가사 카라오케·Mornye 라이브러리 연동
- 책·만화 뷰어 (PDF·EPUB·CBZ·ZIP·TXT·이미지)
- YouTube 검색·재생·다운로드
- 테마 6종, 화면 비율 12종, PiP, 스크린샷, Android 제스처·화면 잠금·백그라운드 재생
