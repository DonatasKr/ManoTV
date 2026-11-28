#ifndef MyAppVersion
  #define MyAppVersion "1.0.0"
#endif

[Setup]
AppId={{8B7E6E4A-3C2B-4F7B-9F55-5A1D0C2E7A11}
AppName=ManoTV
AppVersion={#MyAppVersion}
AppVerName=ManoTV {#MyAppVersion}
AppPublisher=ManoTV
DefaultDirName={localappdata}\Programs\ManoTV
DefaultGroupName=ManoTV
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=lowest
OutputDir=..\..\out
OutputBaseFilename=ManoTV-Setup
SetupIconFile=..\ManoTV\Assets\manotv.ico
UninstallDisplayIcon={app}\ManoTV.exe
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
CloseApplications=yes

[Tasks]
Name: "desktopicon"; Description: "Sukurti nuorodą darbalaukyje"; GroupDescription: "Papildomai:"

[Files]
Source: "..\..\publish\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\ManoTV"; Filename: "{app}\ManoTV.exe"
Name: "{autodesktop}\ManoTV"; Filename: "{app}\ManoTV.exe"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "Software\Classes\Applications\ManoTV.exe\shell\open\command"; ValueType: string; ValueData: """{app}\ManoTV.exe"" ""%1"""; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\.torrent\OpenWithList\ManoTV.exe"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\.m3u\OpenWithList\ManoTV.exe"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\.m3u8\OpenWithList\ManoTV.exe"; Flags: uninsdeletekey

[Run]
Filename: "{app}\ManoTV.exe"; Description: "Paleisti ManoTV"; Flags: nowait postinstall skipifsilent
