' Launch Chanlun PC panel: start local service (if needed) + open the app window.
' open.ps1 takes care of both, so this is the only script you need to start.
Dim sh, fso, here
Set sh  = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
here = fso.GetParentFolderName(WScript.ScriptFullName)
sh.CurrentDirectory = fso.GetParentFolderName(here)
sh.Run "powershell -NoProfile -ExecutionPolicy Bypass -File " & Chr(34) & here & Chr(92) & "open.ps1" & Chr(34), 0, False
