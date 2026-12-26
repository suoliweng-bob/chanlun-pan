' 在桌面放一个「一键升级缠论PC」快捷方式，图标用 shell\图标.ico
' 想撤掉就删桌面上那个快捷方式，本脚本不动别的东西。
' 双击本文件即可生成。

Dim sh, fso, here, root, desk, lnk, target, icon
Set sh  = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")

here = fso.GetParentFolderName(WScript.ScriptFullName)
root = fso.GetParentFolderName(here)
desk = sh.SpecialFolders("Desktop")
target = here & "\升级.vbs"
icon = here & "\图标.ico"

If Not fso.FileExists(target) Then
    MsgBox "找不到 shell\升级.vbs，这个包不完整。", 16, "一键升级"
    WScript.Quit 1
End If

Set lnk = sh.CreateShortcut(desk & "\一键升级缠论PC.lnk")
lnk.TargetPath = target
lnk.WorkingDirectory = root
lnk.Description = "一键升级缠论PC · 本地归档包换装"
If fso.FileExists(icon) Then
    lnk.IconLocation = icon & ",0"
End If
lnk.WindowStyle = 1
lnk.Save

MsgBox "已经在桌面放好「一键升级缠论PC」。" & vbCrLf & vbCrLf & _
       "双击它即用 assets\pkg 里最新的本地包换装。", 64, "一键升级"
