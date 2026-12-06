' 在桌面放一个「缠论盯盘」快捷方式，图标用 shell\图标.ico
' 想撤掉就删桌面上的那个快捷方式，本脚本不会动别的东西。
'
'   powershell -File shell\创建快捷方式.ps1    （或者直接双击本文件）

Dim sh, fso, here, root, desk, lnk, target, icon
Set sh  = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")

here = fso.GetParentFolderName(WScript.ScriptFullName)
root = fso.GetParentFolderName(here)
desk = sh.SpecialFolders("Desktop")
target = here & "\启动.vbs"
icon = here & "\图标.ico"

If Not fso.FileExists(target) Then
    MsgBox "找不到 shell\启动.vbs，这个包不完整。", 16, "缠论盯盘"
    WScript.Quit 1
End If

Set lnk = sh.CreateShortcut(desk & "\缠论盯盘.lnk")
lnk.TargetPath = target
lnk.WorkingDirectory = root
lnk.Description = "缠论盯盘 · PC 版"
If fso.FileExists(icon) Then
    lnk.IconLocation = icon & ",0"
End If
lnk.WindowStyle = 7
lnk.Save

MsgBox "已经在桌面放好「缠论盯盘」。" & vbCrLf & vbCrLf & _
       "以后双击桌面上那个就行，不用每次翻到这个目录。", 64, "缠论盯盘"
