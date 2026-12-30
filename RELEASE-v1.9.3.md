# ToDa Player v1.9.3

제작자 기쁜날의왈츠 · 이메일 ldw0403@gmail.com · 텔레그램 @ldw0403

## 변경 사항

- 음악·Mornye 재생 화면에 **뮤직비디오**·**다운로드** 버튼이 생겼습니다. 재생 중인 곡의 뮤직비디오를 바로 보거나 다운로드할 수 있습니다(Windows·Android·macOS).
- 음악·Mornye 리스트 곡 옆 버튼이 **▶ 뮤비** **⬇ 다운** 두 개로 나뉘었습니다.
- **뮤직비디오 연속재생**: 뮤직비디오가 끝나면 재생 리스트 다음 곡의 뮤직비디오로 자동으로 이어집니다. 셔플·전체 반복 설정을 따릅니다.
- **최근 재생 이어보기**: 음원도 듣던 위치를 기억해 다시 열면 이어서 재생하고, 앱을 켜면 전에 재생하던 영상·음원을 이어서 재생합니다.
- **가사 자동 찾기**: 같은 이름 가사 파일도 내장 가사도 없는 곡은 LRCLIB에서 아티스트+곡명으로 가사를 자동으로 찾아 싱크 가사로 보여줍니다. 제목을 정리해 여러 방식으로 찾고, 못 찾은 곡은 일주일 뒤 다시 찾습니다.

## 파일

| 파일 | 용도 | 크기 | SHA-256 |
|---|---|---|---|
| `ToDaPlayer-Windows-FullCodec-v1.9.3.exe` | Windows exe형 (포터블, 설치 없이 실행) | 210,594,012 B | `6e4d3113446a93bfeffd1c35290cfe63a243f84dc5c463dcd7f25a5912aad834` |
| `ToDaPlayer-Setup-v1.9.3.exe` | Windows 설치형 (바탕화면·시작메뉴 바로가기, 제거 지원) | 232,366,065 B | `a5204ceac99662ab173df5691337bce596fff1f2cb98da3529313cf9c045db8c` |
| `ToDaPlayer-Windows-Folder-v1.9.3.zip` | Windows 폴더형 (압축 풀고 실행) | 308,283,623 B | `e268cb15b67743d56a3519e797861b11756da69fcb15620b95595c882e40e326` |
| `ToDaPlayer-Android-FullCodec-v1.9.3.apk` | Android APK (arm64 전용) | 74,013,766 B | `fca009966e39ab66cdaa61da68b0e4613dd02b5032d9cf8f57354187a8859c47` |
| `ToDaPlayer-macOS-universal-v1.9.3.dmg` | macOS 유니버설 DMG (보조, Intel + Apple Silicon, macOS 11 이상) | 375,739,181 B | `ff01cf3e10ea75ad12d221a3220ed05f43dc30fa051db31dc27673c484af98dc` |

Windows 코드 서명이 없어 SmartScreen "알 수 없는 게시자" 경고가 뜰 수 있습니다. "추가 정보 → 실행"으로 실행하세요. macOS DMG도 서명·공증이 없어 Gatekeeper 경고가 뜰 수 있습니다. Finder에서 앱을 우클릭해 "열기"를 선택하세요.

- 재빌드 수정: 다운로드 진행을 플레이어 상단에 표시, 이어보기 실제 위치 재생, 가사 배경 0% 투명, HEVC 등 로컬 영상 mpv 강제 재생(실패 시 FFmpeg 변환 폴백), APK 다운로드 버튼 짤림·Mornye 제목 가림 수정.
- 재빌드 수정: 뮤비/다운 버튼 작게(윈도우 기준), 긴 제목 마퀴(Mornye·음악폴더·재생리스트·NAS, 윈도우·안드로이드), 다운로드 파일명 한글 인코딩, LRC 가사 offset 보정.
