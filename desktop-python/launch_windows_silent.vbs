Set fso = CreateObject("Scripting.FileSystemObject")
Set shell = CreateObject("WScript.Shell")
baseDir = fso.GetParentFolderName(WScript.ScriptFullName)
pyw = baseDir & "\.venv\Scripts\pythonw.exe"
mainPy = baseDir & "\main.py"
If Not fso.FileExists(pyw) Then
    shell.Run "cmd /c """ & baseDir & "\install.bat""", 1, True
End If
If fso.FileExists(pyw) Then
    shell.CurrentDirectory = baseDir
    shell.Run """" & pyw & """ """ & mainPy & """", 0, False
End If
