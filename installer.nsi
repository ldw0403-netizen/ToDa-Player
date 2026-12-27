Unicode True
Name "ToDa Player"
OutFile "ToDaPlayer-Setup-v1.7.0.exe"
InstallDir "$LOCALAPPDATA\Programs\ToDaPlayer"
InstallDirRegKey HKCU "Software\ToDaPlayer" "InstallDir"
RequestExecutionLevel user
SetCompressor lzma
BrandingText "ToDa Player v1.7.0 · 제작자 기쁜날의왈츠"
VIProductVersion "1.7.0.0"
VIAddVersionKey "ProductName" "ToDa Player"
VIAddVersionKey "FileDescription" "ToDa Player 설치"
VIAddVersionKey "CompanyName" "기쁜날의왈츠"
VIAddVersionKey "FileVersion" "1.7.0"
VIAddVersionKey "ProductVersion" "1.7.0"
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
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "DisplayVersion" "1.7.0"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "Publisher" "기쁜날의왈츠"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "UninstallString" "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "DisplayIcon" "$INSTDIR\ToDaPlayer.ico"
SectionEnd
Section "Uninstall"
  RMDir /r "$INSTDIR"
  Delete "$DESKTOP\ToDa Player.lnk"
  RMDir /r "$SMPROGRAMS\ToDa Player"
  DeleteRegKey HKCU "Software\ToDaPlayer"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer"
SectionEnd
