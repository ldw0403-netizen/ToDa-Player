Unicode True
Name "ToDa Player"
OutFile "ToDaPlayer-Setup-v1.8.8.exe"
InstallDir "$LOCALAPPDATA\Programs\ToDaPlayer"
InstallDirRegKey HKCU "Software\ToDaPlayer" "InstallDir"
RequestExecutionLevel user
SetCompressor lzma
BrandingText "ToDa Player v1.8.8 · 제작자 기쁜날의왈츠"
VIProductVersion "1.8.8.0"
VIAddVersionKey "ProductName" "ToDa Player"
VIAddVersionKey "FileDescription" "ToDa Player 설치"
VIAddVersionKey "CompanyName" "기쁜날의왈츠"
VIAddVersionKey "FileVersion" "1.8.8"
VIAddVersionKey "ProductVersion" "1.8.8"
!include "MUI2.nsh"
!define MUI_ICON "..\assets\icon.ico"
!define MUI_UNICON "..\assets\icon.ico"
!define MUI_HEADERIMAGE
!define MUI_HEADERIMAGE_BITMAP "..\assets\installer-header-150x57.bmp"
!define MUI_HEADERIMAGE_RIGHT
!define MUI_WELCOMEFINISHPAGE_BITMAP "..\assets\installer-sidebar-164x314.bmp"
!define MUI_UNWELCOMEFINISHPAGE_BITMAP "..\assets\installer-sidebar-164x314.bmp"
!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_RUN "$INSTDIR\ToDaPlayer.exe"
!define MUI_FINISHPAGE_RUN_TEXT "ToDa Player 실행하기"
!define MUI_FINISHPAGE_LINK "텔레그램 @ldw0403"
!define MUI_FINISHPAGE_LINK_LOCATION "https://t.me/ldw0403"
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_UNPAGE_FINISH
!insertmacro MUI_LANGUAGE "Korean"
Section "Install"
  ; 실행 중인 ToDa Player가 있으면 먼저 종료한다 (업데이트 설치 시 파일 사용 중 오류 방지, 없으면 무시)
  nsExec::ExecToLog 'taskkill /IM ToDaPlayer.exe /F'
  Sleep 800
  SetOutPath "$INSTDIR"
  File /r "win-unpacked\*.*"
  File "/oname=ToDaPlayer.ico" "..\assets\icon.ico"
  CreateShortcut "$DESKTOP\ToDa Player.lnk" "$INSTDIR\ToDaPlayer.exe" "" "$INSTDIR\ToDaPlayer.ico" 0
  CreateDirectory "$SMPROGRAMS\ToDa Player"
  CreateShortcut "$SMPROGRAMS\ToDa Player\ToDa Player.lnk" "$INSTDIR\ToDaPlayer.exe" "" "$INSTDIR\ToDaPlayer.ico" 0
  CreateShortcut "$SMPROGRAMS\ToDa Player\ToDa Player 제거.lnk" "$INSTDIR\Uninstall.exe" "" "$INSTDIR\ToDaPlayer.ico" 0
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\ToDaPlayer" "InstallDir" "$INSTDIR"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "DisplayName" "ToDa Player"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "DisplayVersion" "1.8.8"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "Publisher" "기쁜날의왈츠"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "UninstallString" "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "DisplayIcon" "$INSTDIR\ToDaPlayer.ico"
SectionEnd
Section "Uninstall"
  ; 실행 중인 ToDa Player가 있으면 먼저 종료한다 (업데이트 설치 시 파일 사용 중 오류 방지, 없으면 무시)
  nsExec::ExecToLog 'taskkill /IM ToDaPlayer.exe /F'
  Sleep 800
  RMDir /r "$INSTDIR"
  Delete "$DESKTOP\ToDa Player.lnk"
  RMDir /r "$SMPROGRAMS\ToDa Player"
  DeleteRegKey HKCU "Software\ToDaPlayer"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer"
SectionEnd
