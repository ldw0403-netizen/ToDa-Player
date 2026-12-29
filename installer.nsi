Unicode True
Name "ToDa Player"
OutFile "ToDaPlayer-Setup-v1.9.2.exe"
InstallDir "$LOCALAPPDATA\Programs\ToDaPlayer"
InstallDirRegKey HKCU "Software\ToDaPlayer" "InstallDir"
RequestExecutionLevel user
SetCompressor lzma
BrandingText "ToDa Player v1.9.2 · 제작자 기쁜날의왈츠 · ldw0403@gmail.com · 텔레그램 @ldw0403"
VIProductVersion "1.9.2.0"
VIAddVersionKey "ProductName" "ToDa Player"
VIAddVersionKey "FileDescription" "ToDa Player 설치"
VIAddVersionKey "CompanyName" "기쁜날의왈츠"
VIAddVersionKey "FileVersion" "1.9.2"
VIAddVersionKey "ProductVersion" "1.9.2"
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
!define MUI_WELCOMEPAGE_TITLE "ToDa Player v1.9.2 설치"
!define MUI_WELCOMEPAGE_TEXT "제작자 기쁜날의왈츠$\r$\n이메일 ldw0403@gmail.com$\r$\n텔레그램 @ldw0403$\r$\n$\r$\n설치를 시작하려면 다음을 누르세요."
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_UNPAGE_FINISH
!insertmacro MUI_LANGUAGE "Korean"

Function StrStr
  Exch $R1
  Exch
  Exch $R2
  Push $R3
  Push $R4
  Push $R5
  StrLen $R3 $R1
  StrCpy $R4 0
  loop:
    StrCpy $R5 $R2 $R3 $R4
    StrCmp $R5 $R1 done
    StrCmp $R5 "" done
    IntOp $R4 $R4 + 1
    Goto loop
  done:
  StrCpy $R1 $R2 "" $R4
  Pop $R5
  Pop $R4
  Pop $R3
  Pop $R2
  Exch $R1
FunctionEnd
!macro StrStr ResultVar String SubString
  Push "${String}"
  Push "${SubString}"
  Call StrStr
  Pop "${ResultVar}"
!macroend
!define StrStr "!insertmacro StrStr"

; 실행 중인 ToDa Player를 확실히 종료한다 (업데이트 설치 시 파일 사용 중 오류 방지)
Function KillToDaPlayer
  StrCpy $R9 0
  kill_loop:
    nsExec::ExecToLog '"$SYSDIR\taskkill.exe" /F /T /IM ToDaPlayer.exe'
    Pop $0
    Sleep 700
    nsExec::ExecToStack '"$SYSDIR\tasklist.exe" /FI "IMAGENAME eq ToDaPlayer.exe" /NH'
    Pop $0
    Pop $1
    ${StrStr} $2 $1 "ToDaPlayer.exe"
    StrCmp $2 "" kill_done
    IntOp $R9 $R9 + 1
    IntCmp $R9 6 kill_done kill_loop kill_done
  kill_done:
    Sleep 500
FunctionEnd
Function .onInit
  Call KillToDaPlayer
FunctionEnd
Section "Install"
  ; 실행 중인 ToDa Player가 있으면 먼저 종료한다 (업데이트 설치 시 파일 사용 중 오류 방지, 없으면 무시)
  Call KillToDaPlayer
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
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "DisplayVersion" "1.9.2"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "Publisher" "기쁜날의왈츠"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "UninstallString" "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer" "DisplayIcon" "$INSTDIR\ToDaPlayer.ico"
SectionEnd
Section "Uninstall"
  ; 실행 중인 ToDa Player가 있으면 먼저 종료한다 (업데이트 설치 시 파일 사용 중 오류 방지, 없으면 무시)
  nsExec::ExecToLog '"$SYSDIR\taskkill.exe" /F /T /IM ToDaPlayer.exe'
  Sleep 1000
  nsExec::ExecToLog '"$SYSDIR\taskkill.exe" /F /T /IM ToDaPlayer.exe'
  Sleep 1000
  RMDir /r "$INSTDIR"
  Delete "$DESKTOP\ToDa Player.lnk"
  RMDir /r "$SMPROGRAMS\ToDa Player"
  DeleteRegKey HKCU "Software\ToDaPlayer"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\ToDaPlayer"
SectionEnd
