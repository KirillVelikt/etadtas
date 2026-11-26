#define MyAppName "TerminalYumani Demo Controller"
#define MyAppVersion "1.0.0"
#define MyAppPublisher "TerminalYumani Demo"

[Setup]
AppId={{A3D56DBA-0C74-4F03-9634-6B4E2F2AF001}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher={#MyAppPublisher}
DefaultDirName={localappdata}\Programs\TerminalYumaniDemo
DefaultGroupName=TerminalYumani Demo
OutputDir=.
OutputBaseFilename=TerminalYumaniDemoSetup
Compression=lzma
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=lowest

[Files]
Source: "..\pc-control\*"; DestDir: "{app}\pc-control"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\TerminalYumani Demo Controller"; Filename: "{cmd}"; Parameters: "/c pythonw.exe ""{app}\pc-control\terminal_control.py"""; WorkingDir: "{app}\pc-control"
Name: "{userdesktop}\TerminalYumani Demo Controller"; Filename: "{cmd}"; Parameters: "/c pythonw.exe ""{app}\pc-control\terminal_control.py"""; WorkingDir: "{app}\pc-control"; Tasks: desktopicon

[Tasks]
Name: "desktopicon"; Description: "Создать ярлык на рабочем столе"; GroupDescription: "Дополнительные значки:"

[Run]
Filename: "python.exe"; Parameters: """{app}\pc-control\terminal_control.py"""; WorkingDir: "{app}\pc-control"; Description: "Запустить ПК-пульт"; Flags: postinstall nowait skipifsilent
