Set fso = CreateObject("Scripting.FileSystemObject")
Set shell = CreateObject("WScript.Shell")
baseDir = fso.GetParentFolderName(WScript.ScriptFullName)
pyw = baseDir & "\.venv\Scripts\pythonw.exe"
mainPy = baseDir & "\main.py"
If Not fso.FileExists(pyw) Then
    shell.Run "cmd /c """ & baseDir & "\install.bat""", 1, True
End If
extraArgs = ""
For Each a In WScript.Arguments
    extraArgs = extraArgs & " """ & a & """"
Next
If fso.FileExists(pyw) Then
    shell.CurrentDirectory = baseDir
    shell.Run """" & pyw & """ """ & mainPy & """" & extraArgs, 0, False
End If
