# ToDa Player v1.9.5 (Windows & Android)

제작자 기쁜날의왈츠 · 이메일 ldw0403@gmail.com · 텔레그램 @ldw0403

## 변경 사항

- **네트워크 영상 전송(캐스트) 추가 — 안드로이드·윈도우 공통**
  - 크롬캐스트 내장 TV(예: U+tv UHD4) 1순위: mDNS(`_googlecast._tcp`) 탐색 + Cast 프로토콜 자체 구현(기본 미디어 수신기 LOAD, 재생/일시정지/탐색/볼륨/중지). Google Cast SDK 없이 공개 프로토콜만으로 새로 구현
  - DLNA/UPnP TV 보조: SSDP 탐색 + AVTransport 제어(SetAVTransportURI/Play/Pause/Seek/Stop/위치 조회)
  - 영상 재생 화면 상단 "📺 전송" 버튼 → "전송 대상" 팝업에 찾은 기기 목록(크롬캐스트/DLNA 구분 표시)
  - 전송 중 리모컨: 기기명·지금 재생 중 제목·탐색 시간(실제 위치/길이), 재생/일시정지, ±10초, 볼륨(크롬캐스트), 이전/다음, 재생 대기열, 전송 중지(연결 해제). 하단 재생/탐색바도 TV를 제어하고, 중지하면 그 위치부터 기기에서 이어 재생
  - 로컬 파일은 앱 내장 HTTP 서버(Range 지원, 추측하기 어려운 토큰 경로, LAN 전용, 전송 종료 시 중지)로 TV가 받아 재생
  - NAS/네트워크 파일은 TV가 직접 닿는 주소면 그대로, 아니면 앱이 중계해 자격증명이 TV에 보이는 주소에 노출되지 않음
  - 자막: 읽어 둔 자막(SMI/SRT/ASS 변환 결과)을 크롬캐스트는 WebVTT 트랙, DLNA는 SRT 리소스로 함께 전송 시도. TV가 자막을 안 받아도 영상은 재생됨
  - 코덱은 TV가 직접 디코딩(x265 MKV 등 TV 지원 범위). TV가 거부하면 사유를 안내하며, 실시간 트랜스코딩은 하지 않음
  - 유튜브 영상은 전송 대상이 아님(로컬·NAS 영상 재생 후 전송)
- 안드로이드 홈 위젯 설정 카테고리/재생 소스: 설정 > 위젯에서 투명도·테마·재생 소스(Mornye 라이브러리/음악 지정폴더/최근 재생 중 하나)·지정폴더 선택, 소스가 비면 다음 소스로 폴백 (v1.9.4 말미 빌드에서 정식 버전으로 편입)
- macOS DMG 재패키징: universal(arm64+x64) 앱, Electron Framework·Helper 앱·심볼릭 링크 구조 보존, ad-hoc 서명. 기존 DMG의 프레임워크 누락으로 실행 즉시 종료되던 문제 수정
  - macOS 안내: DMG를 열고 **ToDaPlayer.app을 응용 프로그램 폴더로 복사한 뒤** 실행하세요(DMG 안에서 바로 실행하면 임시 경로로 실행돼 문제가 생길 수 있어요). 공증되지 않은 앱이라 처음 실행 시 "확인되지 않은 개발자" 경고가 뜨면 앱을 우클릭(Control+클릭) → 열기, 또는 시스템 설정 > 개인정보 보호 및 보안에서 "확인 없이 열기"를 눌러 허용하세요.

## 파일

| 파일 | 크기 | SHA-256 |
|---|---|---|
| `ToDaPlayer-Setup-v1.9.5.exe` | 232,374,704 B | `ebc3364f131d554ec6c45d5f65b3d1d5329cb30b5a6b5fa6095be5848a7ed01e` |
| `ToDaPlayer-Windows-FullCodec-v1.9.5.exe` | 209,390,055 B | `7ea2c0959638765a4a4625b9b78ffb8b0a6f3505ac93ccd2a66ba58dc9dc4776` |
| `ToDaPlayer-Windows-Folder-v1.9.5.zip` | 299,936,916 B | `eaea336ba7b863ce3e539878f15c1322e50722638f3b020af944795ff7ad5ce8` |
| `ToDaPlayer-Android-FullCodec-v1.9.5.apk` | 74,090,723 B | `3e20bee82ad3d8767ef11cc76bddfc32ffa30ab9ff766ccf74af11e2f1ac14e4` |
| `ToDaPlayer-macOS-universal-v1.9.5.dmg` | 369,561,487 B | `b124e8907c7fe63b419e341e7d3f8774747d489d48fd4cc446b59b4c1e000319` |

MD5: 설치형 `5285e4702acf0aad4a015ab9c0fe2c17` · 포터블 `0812c77f51b4dd96f7390b1637f5d574` · 폴더형 `a5272bf3f7af23841f33dc7b03ae71f8` · APK `5d4f895f34766acdd6ad6f8f8aec50b4` · DMG `fc56d9283f277bd915679457698c04e4`
