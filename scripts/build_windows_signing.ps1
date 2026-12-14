param([Parameter(Mandatory)][ValidateSet('stage', 'package', 'verify')][string]$Step)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$version = $env:APP_VERSION
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Test signing requires a numeric appVersion' }
$installer = "metrolist-installer-windows-x64-$version.exe"
$bundle = "Metrolist-$version.msixbundle"
$helper = 'metro-wv2-helper.exe'
$architectures = @('x64', 'arm64')
$kit = Get-ChildItem "${env:ProgramFiles(x86)}\Windows Kits\10\bin\10.*\x64\makeappx.exe" |
    Sort-Object { [version]$_.Directory.Parent.Name } -Descending | Select-Object -First 1
if (!$kit) { throw 'Windows SDK MakeAppx.exe is missing' }
$sdk = $kit.DirectoryName

function Get-LoginHelper([string]$Directory) {
    $files = @(Get-ChildItem $Directory -Recurse -File -Filter $helper)
    if ($files.Count -ne 1 -or !(Test-Path "$($files[0].FullName).sha256" -PathType Leaf)) {
        throw "Expected one login helper and checksum in $Directory"
    }
    $path = $files[0].FullName
    if ((Get-FileHash $path -Algorithm SHA256).Hash -ne (Get-Content "$path.sha256" -Raw).Trim()) {
        throw "Login helper checksum mismatch in $Directory"
    }
    return $path
}

function Invoke-SdkTool([string]$Tool, [string[]]$Arguments) {
    & "$sdk\$Tool.exe" @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Tool failed with exit code $LASTEXITCODE" }
}

function Confirm-Executables([string]$Directory) {
    $expected = @{
        $installer = 0x8664
        'x64/Metrolist.exe' = 0x8664
        "x64/$helper" = 0x8664
        'arm64/Metrolist.exe' = 0xAA64
        "arm64/$helper" = 0xAA64
    }
    $root = (Resolve-Path $Directory).Path
    $files = @(Get-ChildItem $root -File -Recurse -Force)
    if ($files.Count -ne $expected.Count) { throw "Expected five executables in $root" }
    foreach ($file in $files) {
        $name = [IO.Path]::GetRelativePath($root, $file.FullName).Replace('\', '/')
        if (!$expected.ContainsKey($name)) { throw "Unexpected file: $name" }
        $info = $file.VersionInfo
        Write-Host "${name}: $($info.ProductName) $($info.ProductVersion)"
        if ($info.ProductName -cne 'Metrolist' -or $info.ProductVersion -cne $version) {
            throw "Unexpected product metadata for $name"
        }
        $reader = [IO.BinaryReader]::new($file.OpenRead())
        try {
            $reader.BaseStream.Position = 0x3c
            $reader.BaseStream.Position = $reader.ReadUInt32()
            if ($reader.ReadUInt32() -ne 0x4550 -or $reader.ReadUInt16() -ne $expected[$name]) {
                throw "Invalid PE header or wrong architecture for $name"
            }
        } finally { $reader.Dispose() }
    }
}

if ($Step -eq 'stage') {
    New-Item -ItemType Directory unsigned | Out-Null
    Copy-Item "packages/release-windows-manager/$installer" unsigned
    foreach ($arch in $architectures) {
        $artifact = if ($arch -eq 'x64') { 'desktop-windows' } else { 'desktop-windows-arm64' }
        $archives = @(Get-ChildItem "packages/$artifact" -Filter '*.zip' -File)
        if ($archives.Count -ne 1) { throw "Expected one $arch ZIP" }
        [IO.Compression.ZipFile]::ExtractToDirectory($archives[0].FullName, "$PWD/apps/$arch")
        New-Item -ItemType Directory "unsigned/$arch" | Out-Null
        Copy-Item "apps/$arch/Metrolist.exe" "unsigned/$arch"
        Copy-Item (Get-LoginHelper "apps/$arch") "unsigned/$arch"
    }
    Confirm-Executables 'unsigned'
    return
}

# Trust only the pinned SignPath test certificate, on this disposable runner during verification.
$thumbprint = '7526CA6868A97272D13D4E32AE4DA1821834E78D'
$certificate = (Get-AuthenticodeSignature "signed/$installer").SignerCertificate
if ($certificate.Thumbprint -ne $thumbprint) { throw 'Unexpected SignPath test certificate' }

function Confirm-Signature([string]$Path) {
    Invoke-SdkTool 'signtool' @('verify', '/pa', '/v', $Path)
    $signature = Get-AuthenticodeSignature -LiteralPath $Path
    if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Thumbprint -ne $thumbprint) {
        throw "Invalid signature or unexpected signer for $Path ($($signature.Status))"
    }
}

function New-Msix([string]$Arch) {
    $app = "apps/$Arch"
    $publisher = [Security.SecurityElement]::Escape($certificate.Subject)
    $language = (Get-UICulture).Name
    Copy-Item msix-assets "$app/Assets" -Recurse
    @"
<Package xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10"
         xmlns:uap="http://schemas.microsoft.com/appx/manifest/uap/windows10"
         xmlns:rescap="http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities"
         IgnorableNamespaces="uap rescap">
  <Identity Name="MetrolistGroup.Metrolist.Test" Publisher="$publisher" Version="$version.0" ProcessorArchitecture="$Arch"/>
  <Properties>
    <DisplayName>Metrolist Test</DisplayName>
    <PublisherDisplayName>MetrolistGroup</PublisherDisplayName>
    <Logo>Assets\Logo50.png</Logo>
  </Properties>
  <Dependencies>
    <TargetDeviceFamily Name="Windows.Desktop" MinVersion="10.0.17763.0" MaxVersionTested="10.0.26100.0"/>
  </Dependencies>
  <Resources><Resource Language="$language"/></Resources>
  <Applications>
    <Application Id="Metrolist" Executable="Metrolist.exe" EntryPoint="Windows.FullTrustApplication">
      <uap:VisualElements DisplayName="Metrolist Test" Description="Metrolist" BackgroundColor="transparent"
          Square44x44Logo="Assets\Logo44.png" Square150x150Logo="Assets\Logo150.png"/>
    </Application>
  </Applications>
  <Capabilities><rescap:Capability Name="runFullTrust"/></Capabilities>
</Package>
"@ | Set-Content "$app/AppxManifest.xml" -Encoding utf8NoBOM
    Invoke-SdkTool 'makeappx' @('pack', '/d', $app, '/p', "msix/Metrolist-$Arch.msix", '/h', 'SHA256')
}

$store = [Security.Cryptography.X509Certificates.X509Store]::new('Root', 'LocalMachine')
$store.Open('ReadWrite')
try {
    $store.Add($certificate)
    if ($Step -eq 'package') {
        Confirm-Executables 'signed'
        Confirm-Signature "signed/$installer"
        New-Item -ItemType Directory test-packages, msix, bundle | Out-Null
        Copy-Item "signed/$installer" test-packages
        foreach ($arch in $architectures) {
            $app = "apps/$arch"
            $target = Get-LoginHelper $app
            Copy-Item "signed/$arch/Metrolist.exe" "$app/Metrolist.exe" -Force
            Copy-Item "signed/$arch/$helper" $target -Force
            Confirm-Signature "$app/Metrolist.exe"
            Confirm-Signature $target
            (Get-FileHash $target -Algorithm SHA256).Hash.ToLowerInvariant() |
                Set-Content "$target.sha256" -Encoding ascii -NoNewline
            [IO.Compression.ZipFile]::CreateFromDirectory("$PWD/$app", "$PWD/test-packages/Metrolist-$arch.zip")
            New-Msix $arch
        }
        Invoke-SdkTool 'makeappx' @('bundle', '/d', 'msix', '/p', "bundle/$bundle", '/bv', "$version.0")
    } else {
        Confirm-Signature "signed-bundle/$bundle"
        Copy-Item "signed-bundle/$bundle" test-packages
        $lines = Get-ChildItem test-packages/* -File -Exclude SHA256SUMS | Sort-Object Name | ForEach-Object {
            "$((Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant())  $($_.Name)"
        }
        if ($lines.Count -ne 4) { throw 'Expected the installer, two portable ZIPs and the bundle' }
        Set-Content test-packages/SHA256SUMS -Value (($lines -join "`n") + "`n") -Encoding ascii -NoNewline
    }
} finally {
    $store.Remove($certificate)
    $store.Close()
}
