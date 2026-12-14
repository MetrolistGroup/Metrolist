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
$sdk = $kit.DirectoryName

function Get-LoginHelper([string]$Directory) {
    $files = @(Get-ChildItem $Directory -Recurse -File -Filter $helper)
    if ($files.Count -ne 1 -or !(Test-Path "$($files[0].FullName).sha256" -PathType Leaf)) {
        throw "Expected one login helper and checksum in $Directory"
    }
    return $files[0].FullName
}

function Invoke-SdkTool([string]$Tool, [string[]]$Arguments) {
    & "$sdk\$Tool.exe" @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Tool failed with exit code $LASTEXITCODE" }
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
    foreach ($file in Get-ChildItem unsigned -Recurse -File) {
        $info = $file.VersionInfo
        Write-Host "$($file.FullName): $($info.ProductName) $($info.ProductVersion)"
        if ($info.ProductName -cne 'Metrolist' -or $info.ProductVersion -cne $version) {
            throw "Unexpected product metadata for $file"
        }
    }
    return
}

# Trust only the pinned SignPath test certificate, on this disposable runner during verification.
$thumbprint = '7526CA6868A97272D13D4E32AE4DA1821834E78D'
$certificate = (Get-AuthenticodeSignature "signed/$installer").SignerCertificate
if ($certificate.Thumbprint -ne $thumbprint) { throw 'Unexpected SignPath test certificate' }

function Confirm-Signature([string]$Path) {
    $result = Invoke-SdkTool 'signtool' @('verify', '/pa', '/v', $Path)
    $result | Out-Host
    if (!($result -match $thumbprint)) { throw "Unexpected signer for $Path" }
}

function New-Msix([string]$Arch) {
    $app = "apps/$Arch"
    $publisher = [Security.SecurityElement]::Escape($certificate.Subject)
    $language = (Get-UICulture).Name
    New-Item -ItemType Directory "$app/Assets" | Out-Null
    $icon = [Drawing.Image]::FromFile("$PWD/desktopApp/src/desktopMain/resources/logo.png")
    try {
        foreach ($size in 44, 50, 150) {
            $bitmap = [Drawing.Bitmap]::new($icon, $size, $size)
            try { $bitmap.Save("$PWD/$app/Assets/Logo$size.png", [Drawing.Imaging.ImageFormat]::Png) }
            finally { $bitmap.Dispose() }
        }
    } finally { $icon.Dispose() }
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
        Get-ChildItem test-packages -File | Sort-Object Name | ForEach-Object {
            "$((Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant())  $($_.Name)"
        } | Set-Content test-packages/SHA256SUMS -Encoding ascii
    }
} finally {
    $store.Remove($certificate)
    $store.Close()
}
