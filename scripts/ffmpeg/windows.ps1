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
if (-not $env:MSYS2_LOCATION) { throw 'MSYS2_LOCATION must point to the MSYS2 build tools' }
$msysBin = Join-Path $env:MSYS2_LOCATION 'usr\bin'
$env:METROLIST_FFMPEG_BASH = Join-Path $msysBin 'bash.exe'
if (-not (Test-Path $env:METROLIST_FFMPEG_BASH)) { throw 'MSYS2 Bash is required to build FFmpeg' }
$pkgConfig = Get-ChildItem "$env:ChocolateyInstall\lib\pkgconfiglite" -Recurse -Filter pkg-config.exe | Select-Object -First 1
if (-not $pkgConfig) { throw 'The native pkg-config.exe from pkgconfiglite is required' }
$compilerDirectory = Split-Path -Parent (Get-Command cl.exe).Source
$env:PATH = "$compilerDirectory;$($pkgConfig.DirectoryName);$msysBin;C:\Program Files\LLVM\bin;$env:PATH"
$env:SHELL = $env:METROLIST_FFMPEG_BASH.Replace('\', '/')
Get-Command cl.exe, link.exe, make.exe, awk.exe | ForEach-Object { Write-Host "$($_.Name): $($_.Source)" }
$env:PKG_CONFIG = $pkgConfig.FullName
& $pkgConfig.FullName --version
if ($LASTEXITCODE -ne 0) { throw 'Native pkg-config failed' }
$env:CC = 'cl'
$env:CXX = 'cl'
python scripts/ffmpeg/build.py build --platform $Platform --work $Work
if ($LASTEXITCODE -ne 0) { throw "FFmpeg build failed with exit code $LASTEXITCODE" }
