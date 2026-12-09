' Start the local service silently at logon (no window, no browser).
' Used by the Startup shortcut (see tools\set_autostart.ps1).
' Kept ASCII-only on purpose: .vbs is read with the system codepage, and a
' non-ASCII byte here would break the logon item without any visible error.
Dim sh, fso, here, root
Set sh  = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
here = fso.GetParentFolderName(WScript.ScriptFullName)
root = fso.GetParentFolderName(here)
sh.CurrentDirectory = root
' 0 = hidden window, False = do not wait for it to finish
sh.Run "powershell -NoProfile -ExecutionPolicy Bypass -File " & Chr(34) & here & Chr(92) & "run.ps1" & Chr(34) & " -Interval 60 -Port 8898", 0, False
