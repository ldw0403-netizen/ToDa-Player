Unicode True
Name "ToDa Player"
OutFile "ToDaPlayer-Windows-FullCodec-v1.9.3.exe"
Icon "..\assets\icon.ico"
RequestExecutionLevel user
CRCCheck off
WindowIcon Off
AutoCloseWindow True
SetCompress off
BrandingText "ToDa Player v1.9.3 · 제작자 기쁜날의왈츠 · ldw0403@gmail.com · 텔레그램 @ldw0403"
VIProductVersion "1.9.3.0"
VIAddVersionKey "ProductName" "ToDa Player"
VIAddVersionKey "FileDescription" "ToDa Player 포터블"
VIAddVersionKey "CompanyName" "기쁜날의왈츠"
VIAddVersionKey "FileVersion" "1.9.3"
VIAddVersionKey "ProductVersion" "1.9.3"
!addplugindir /x86-unicode "/home/hatch/.cache/electron-builder/nsis/nsis-resources-3.4.1/plugins/x86-unicode"
!addplugindir /x86-unicode "/home/hatch/.cache/electron-builder/nsis/nsis-3.0.4.1/Plugins/x86-unicode"
!include "/home/hatch/.npm/_npx/009083ec26dc578f/node_modules/app-builder-lib/templates/nsis/include/StdUtils.nsh"
!include "LogicLib.nsh"

; v1.9.3 재빌드: 기존 포터블은 SetSilent silent라 617MB 압축 해제가
; 아무 표시 없이 진행돼 실행 안 되는 것처럼 보였다.
; 1) Banner 진행 창을 띄워 실행 중임을 보인다.
; 2) %LOCALAPPDATA%\ToDaPlayer\portable-cache\v1.9.3-<해시> 에 한 번만 풀고
;    완료 마커(내장 app-64.7z SHA-256)와 핵심 파일 존재를 확인해 재사용한다.
;    두 번째 실행부터는 압축 해제를 건너뛴다.
!define CACHE_NAME "v1.9.3-268be5dfb917"
!define PACKAGE_SHA256 "268be5dfb9175e2aee83d616e0be0a6a780904404616faa97d2c573d68dd56a4"

Var CacheDir
Var StageDir
Var RunDir
Var MarkerText
Var MutexHandle
Var WaitCount

Function CheckCache
  ; $0 = 1 이면 캐시 사용 가능
  StrCpy $0 0
  IfFileExists "$CacheDir\.toda-complete" 0 done
  IfFileExists "$CacheDir\ToDaPlayer.exe" 0 done
  IfFileExists "$CacheDir\resources\app.asar" 0 done
  IfFileExists "$CacheDir\resources\engine\ffmpeg.exe" 0 done
  IfFileExists "$CacheDir\resources\engine\ffprobe.exe" 0 done
  IfFileExists "$CacheDir\resources\engine\yt-dlp.exe" 0 done
  IfFileExists "$CacheDir\resources\engine\mpv.exe" 0 done
  ClearErrors
  FileOpen $1 "$CacheDir\.toda-complete" r
  IfErrors done
  FileRead $1 $MarkerText
  FileClose $1
  ${If} $MarkerText == "${PACKAGE_SHA256}"
    StrCpy $0 1
  ${EndIf}
  done:
FunctionEnd

Function ExtractTo
  ; $RunDir 에 app-64.7z 를 푼다 (호출 전 Banner 표시됨)
  InitPluginsDir
  SetOutPath $PLUGINSDIR
  File /oname=$PLUGINSDIR\app-64.7z "app-64.7z"
  CreateDirectory "$PLUGINSDIR\7z-out"
  ClearErrors
  SetOutPath "$PLUGINSDIR\7z-out"
  Nsis7z::Extract "$PLUGINSDIR\app-64.7z"
  Pop $R0
  SetOutPath $R0
  CreateDirectory $RunDir
  CopyFiles /SILENT "$PLUGINSDIR\7z-out\*" $RunDir
FunctionEnd

Section
  StrCpy $CacheDir "$LOCALAPPDATA\ToDaPlayer\portable-cache\${CACHE_NAME}"
  Banner::show /NOUNLOAD "ToDa Player v1.9.3 실행 준비 중입니다. 최초 실행은 압축 해제로 시간이 걸릴 수 있어요."
  Call CheckCache
  ${If} $0 == 1
    StrCpy $RunDir $CacheDir
    Goto run
  ${EndIf}

  ; 동시 실행 시 같은 캐시를 두 번 풀지 않게 뮤텍스로 한쪽만 추출한다.
  System::Call 'kernel32::CreateMutex(p 0, i 1, t "ToDaPlayerPortableCache187") p .r2'
  StrCpy $MutexHandle $2
  System::Call 'kernel32::GetLastError() i .r3'
  ${If} $3 == 183
    ; 다른 실행이 추출 중: 완료 마커가 생길 때까지 최대 약 3분 기다린다.
    StrCpy $WaitCount 0
    waitloop:
      Sleep 500
      IntOp $WaitCount $WaitCount + 1
      Call CheckCache
      ${If} $0 == 1
        StrCpy $RunDir $CacheDir
        Goto run
      ${EndIf}
      ${If} $WaitCount < 360
        Goto waitloop
      ${EndIf}
    ; 시간 초과: 임시 폴더에 풀어 실행한다 (캐시는 건드리지 않음)
    InitPluginsDir
    StrCpy $RunDir "$PLUGINSDIR\app"
    RMDir /r $RunDir
    Call ExtractTo
    Goto run
  ${EndIf}

  ; 스테이징에 풀고 마커를 쓴 뒤 캐시 폴더로 옮긴다.
  StrCpy $StageDir "$CacheDir.stage"
  RMDir /r $StageDir
  StrCpy $RunDir $StageDir
  Call ExtractTo
  ${If} ${FileExists} "$StageDir\ToDaPlayer.exe"
    FileOpen $1 "$StageDir\.toda-complete" w
    FileWrite $1 "${PACKAGE_SHA256}"
    FileClose $1
    RMDir /r $CacheDir
    Rename $StageDir $CacheDir
    ${If} ${FileExists} "$CacheDir\ToDaPlayer.exe"
      StrCpy $RunDir $CacheDir
    ${Else}
      StrCpy $RunDir $StageDir
    ${EndIf}
  ${EndIf}
  System::Call 'kernel32::CloseHandle(p $MutexHandle)'

  run:
  Banner::destroy
  System::Call 'Kernel32::SetEnvironmentVariable(t, t)i ("PORTABLE_EXECUTABLE_DIR", "$EXEDIR").r0'
  System::Call 'Kernel32::SetEnvironmentVariable(t, t)i ("PORTABLE_EXECUTABLE_FILE", "$EXEPATH").r0'
  System::Call 'Kernel32::SetEnvironmentVariable(t, t)i ("PORTABLE_EXECUTABLE_APP_FILENAME", "ToDaPlayer").r0'
  ${StdUtils.GetAllParameters} $R0 0
  ExecWait "$RunDir\ToDaPlayer.exe $R0" $0
  SetErrorLevel $0
SectionEnd
