; LinkLens NSIS installer hooks: register/unregister the DirectShow virtual camera.
!macro LL_REGSVR ARGS
  IfFileExists "$WINDIR\Sysnative\regsvr32.exe" 0 +3
    ExecWait '"$WINDIR\Sysnative\regsvr32.exe" ${ARGS} "$INSTDIR\softcam\softcam.dll"'
    Goto +2
  ExecWait '"$WINDIR\System32\regsvr32.exe" ${ARGS} "$INSTDIR\softcam\softcam.dll"'
  IfFileExists "$INSTDIR\softcam\x86\softcam.dll" 0 +2
    ExecWait '"$WINDIR\SysWOW64\regsvr32.exe" ${ARGS} "$INSTDIR\softcam\x86\softcam.dll"'
!macroend

!macro NSIS_HOOK_POSTINSTALL
  DetailPrint "Registering LinkLens Virtual Camera..."
  !insertmacro LL_REGSVR "/s"
!macroend

!macro NSIS_HOOK_PREUNINSTALL
  DetailPrint "Removing LinkLens Virtual Camera..."
  !insertmacro LL_REGSVR "/u /s"
!macroend
