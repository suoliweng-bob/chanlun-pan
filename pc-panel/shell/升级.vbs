' Upgrade Chanlun PC panel from the local archive zip in assets\pkg\
' Visible window: upgrade.ps1 keeps it open until deploy.ps1 returns.
Dim sh, fso, here
Set sh  = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
here = fso.GetParentFolderName(WScript.ScriptFullName)
sh.CurrentDirectory = fso.GetParentFolderName(here)
sh.Run "powershell -NoProfile -ExecutionPolicy Bypass -File """ & here & "\upgrade.ps1""", 1, False
