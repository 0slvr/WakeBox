; Windows setup. Installs for this user only, so no admin prompt and self-update keeps working.
[Setup]
AppId=WakeBoxPC
AppName=WakeBox
AppVersion={#GetEnv("VERSION_NAME")}
DefaultDirName={localappdata}\Programs\WakeBox
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=.
OutputBaseFilename=WakeBox-Setup
SetupIconFile=icon.ico
UninstallDisplayIcon={app}\WakeBox-PC.exe
CloseApplications=force

[Files]
Source: "WakeBox-PC.exe"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{userprograms}\WakeBox"; Filename: "{app}\WakeBox-PC.exe"
Name: "{userdesktop}\WakeBox"; Filename: "{app}\WakeBox-PC.exe"

Name: "{userdesktop}\WakeBox (new window)"; Filename: "{app}\WakeBox-PC.exe"; Parameters: "native"

[Run]
Filename: "{app}\WakeBox-PC.exe"; Description: "WakeBox"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/F /IM WakeBox-PC.exe"; Flags: runhidden; RunOnceId: "stop"
Filename: "{sys}\reg.exe"; Parameters: "delete HKCU\Software\Microsoft\Windows\CurrentVersion\Run /v WakeBox /f"; Flags: runhidden; RunOnceId: "autostart"
