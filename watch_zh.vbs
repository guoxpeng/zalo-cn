' Zalo PC 汉化守护进程 (watch_zh.vbs)
' 作用：开机静默启动，定时检查 Zalo 最新版本是否已汉化；未汉化则自动重打并安装。
' 安装：把本文件的快捷方式（或直接副本）放进 Startup 文件夹即可（见 install_autostart.py）。
' 安全：只调用 auto_patch.py；不碰账号数据；Zalo 运行时不会覆盖 app.asar。

Option Explicit

Dim shell, pyw, py, script, intervalMs, bootDelayMs
Dim fso, here, logPath, runLog, q, runCmd

Set fso = CreateObject("Scripting.FileSystemObject")
here = fso.GetParentFolderName(WScript.ScriptFullName)
script = fso.BuildPath(fso.BuildPath(here, "work"), "auto_patch.py")
logPath = fso.BuildPath(fso.BuildPath(here, "work"), "watchdog.log")

' 用 python.exe（带控制台）+ cmd 重定向把输出落盘：pythonw 没有 stdout，
' 一旦 auto_patch.py 报错（新版本词库格式变化、fuse 失败等）会静默退出，
' 之前在 watchdog.log 里只剩 tick、auto_patch.log 一片空白，无从排障。
py = "C:\Users\laogu\AppData\Local\Programs\Python\Python313\python.exe"
If Not fso.FileExists(py) Then
    py = "C:\Users\laogu\.workbuddy\binaries\python\versions\3.13.12\python.exe"
End If
runLog = fso.BuildPath(fso.BuildPath(here, "work"), "auto_patch_run.log")

intervalMs = 600000   ' 每 10 分钟检查一次
bootDelayMs = 20000   ' 开机后先等 20 秒，避开系统启动高峰

Function LogLine(msg)
    On Error Resume Next
    Dim f
    Set f = fso.OpenTextFile(logPath, 8, True)
    f.WriteLine "[" & Now & "] " & msg
    f.Close
End Function

Set shell = CreateObject("WScript.Shell")
q = Chr(34)

' 开机延迟
WScript.Sleep bootDelayMs

Do
    LogLine "watchdog tick -> auto_patch.py"
    On Error Resume Next
    ' 0 = 隐藏窗口, True = 等待完成（避免并发跑多个流水线）
    ' cmd /c 让 stdout+stderr 都进 auto_patch_run.log，出错可查；
    ' 引号用 Chr(34) 拼接，避免 VBS 字符串里嵌套双引号把脚本弄坏。
    runCmd = "cmd /c " & q & q & py & q & " " & q & script & q & _
             " >> " & q & runLog & q & " 2>&1" & q
    LogLine "run: " & runCmd
    shell.Run runCmd, 0, True
    If Err.Number <> 0 Then
        LogLine "ERROR running auto_patch: " & Err.Description
        Err.Clear
    End If
    On Error GoTo 0
    WScript.Sleep intervalMs
Loop
