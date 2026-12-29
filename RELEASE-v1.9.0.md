# ToDa Player v1.9.0

- mpv 내장 (Windows): shinchiro Windows 빌드 mpv.exe를 패키지에 포함해 풀코덱 재생 경로를 mpv로 복원. mpv 시작 실패 시 HTML5 폴백으로 자동 전환.
- 엔진 일괄 업데이트 확장: yt-dlp·FFmpeg·Whisper·mpv를 한 번에 최신 확인·다운로드·교체. Whisper는 최신 릴리스 확인 후 엔진 교체(모델 유지), mpv는 최신 Windows 빌드를 받아 교체(내장 7za 사용).
- 하단 UI: 왼쪽 메뉴 펼침/숨김 모두 전체화면과 동일하게 두 그룹이 고르게 퍼지는 배치로 통일.
- Android: 정보 화면·버튼에서 yt-dlp 표기 제거(기능 유지). 평소 상태표시줄만 숨기고 하단 홈바는 표시, 전체화면에서만 홈바까지 숨김.
- Android: 홈바 겹침 수정(UI·팝업을 홈바 위로), 상단 UI를 상태표시줄 높이만큼 내려 스와이프로 상태표시줄이 나올 때 가려지지 않게 함.
- macOS DMG는 mpv 창 임베드가 안 돼 FFmpeg 재생 유지(mpv 미내장).

제작자 기쁜날의왈츠. Windows SmartScreen·macOS Gatekeeper 경고가 뜰 수 있습니다(서명 없음).
