param([Parameter(Mandatory = $true)][string]$Platform, [Parameter(Mandatory = $true)][string]$Work)
$ErrorActionPreference = 'Stop'
$arch = if ($Platform -eq 'windows-arm64') { 'arm64' } else { 'amd64' }
$vswhere = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
$vs = & $vswhere -latest -products * -property installationPath
if (-not $vs) { throw 'Visual Studio build tools are required' }
cmd /c "`"$vs\VC\Auxiliary\Build\vcvarsall.bat`" $arch >nul && set" | ForEach-Object {
    if ($_ -match '^([^=]+)=(.*)$') { [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2]) }
}
if ($LASTEXITCODE -ne 0) { throw "vcvarsall.bat $arch failed" }
$env:PATH = "C:\Strawberry\perl\bin;C:\Program Files\LLVM\bin;$env:PATH"
$env:CC = 'cl'
$env:CXX = 'cl'
python scripts/ffmpeg/build.py build --platform $Platform --work $Work
if ($LASTEXITCODE -ne 0) { throw "FFmpeg build failed with exit code $LASTEXITCODE" }
