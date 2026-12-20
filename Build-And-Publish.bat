@echo off
setlocal DisableDelayedExpansion
set "BS_BUILD_SCRIPT=%~f0"
powershell.exe -NoLogo -NoProfile -Command "$raw = Get-Content -LiteralPath $env:BS_BUILD_SCRIPT -Raw; $parts = [regex]::Split($raw, '(?m)^# === POWERSHELL ===\r?$'); if ($parts.Count -ne 2) { throw 'Invalid builder script' }; & ([scriptblock]::Create($parts[1]))"
set "BS_BUILD_EXIT=%ERRORLEVEL%"
echo.
if not "%BS_BUILD_EXIT%"=="0" echo Publish failed. See the error above.
pause
exit /b %BS_BUILD_EXIT%
# === POWERSHELL ===
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$utf8 = New-Object System.Text.UTF8Encoding($false)

function Step([string]$message) {
    Write-Host "`n=== $message ===" -ForegroundColor Cyan
}
function Run([string]$exe, [string[]]$arguments) {
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "$exe failed (exit $LASTEXITCODE)." }
}
function CommandPath([string]$name) {
    $cmd = Get-Command $name -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { return $cmd.Source }
    return $null
}
function RefreshPath {
    $paths = @($env:Path, [Environment]::GetEnvironmentVariable('Path','Machine'), [Environment]::GetEnvironmentVariable('Path','User'))
    if ($env:LOCALAPPDATA) {
        $paths += "$env:LOCALAPPDATA\Microsoft\WindowsApps"
        $py = Get-ChildItem "$env:LOCALAPPDATA\Programs\Python" -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending
        foreach ($p in $py) { $paths += $p.FullName }
    }
    if ($env:ProgramFiles) {
        $paths += "$env:ProgramFiles\nodejs"
        $paths += "$env:ProgramFiles\GitHub CLI"
        $jdks = Get-ChildItem "$env:ProgramFiles\Eclipse Adoptium" -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending
        foreach ($j in $jdks) { $paths += (Join-Path $j.FullName 'bin') }
    }
    $env:Path = (($paths -join ';') -split ';' | Where-Object { $_ } | Select-Object -Unique) -join ';'
}
function InstallTool([string]$id) {
    $winget = CommandPath 'winget.exe'
    if (-not $winget) { throw "Windows Package Manager (winget) is missing. Install App Installer from Microsoft Store, then rerun this builder." }
    Write-Host "Installing $id with winget. Windows may prompt for approval."
    Run $winget @('install','--id',$id,'--exact','--source','winget','--accept-source-agreements','--accept-package-agreements')
    RefreshPath
}
function Fetch([string]$url,[string]$path,[string]$hash) {
    if (Test-Path -LiteralPath $path -PathType Leaf) {
        if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ieq $hash) {
            Write-Host "Using cached $(Split-Path $path -Leaf)"
            return
        }
        throw "Checksum mismatch: $path. Move or delete that file, then rerun."
    }
    $partial = "$path.part"
    if (Test-Path -LiteralPath $partial) { Remove-Item -LiteralPath $partial -Force }
    try {
        Write-Host "Downloading $(Split-Path $path -Leaf)..."
        Run (CommandPath 'curl.exe') @('--fail','--location','--retry','2','--output',$partial,$url)
        if ((Get-FileHash -LiteralPath $partial -Algorithm SHA256).Hash -ine $hash) { throw "Downloaded file failed SHA-256 verification: $url" }
        Move-Item -LiteralPath $partial -Destination $path
    } finally {
        if (Test-Path -LiteralPath $partial) { Remove-Item -LiteralPath $partial -Force }
    }
}
function RevealSecret([Security.SecureString]$secure) {
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr); $secure.Dispose() }
}
function GetSecret([string]$prompt) {
    return (RevealSecret (Read-Host $prompt -AsSecureString))
}
function SigningCachePath([string]$keyPath, [string]$keyAlias) {
    # Cache per exact keystore content and alias, outside the project/Git folder.
    $identity = (Get-FileHash -LiteralPath $keyPath -Algorithm SHA256).Hash + ':' + $keyAlias
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $id = [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($identity))).Replace('-','').ToLowerInvariant()
    } finally { $sha.Dispose() }
    $folder = Join-Path $env:LOCALAPPDATA 'BetterStremio\Signing'
    return (Join-Path $folder "$id.dpapi")
}
function SaveSigningPassword([string]$cachePath) {
    try {
        $null = New-Item -ItemType Directory -Force -Path (Split-Path $cachePath)
        $secure = ConvertTo-SecureString $env:BS_KEY_PASSWORD -AsPlainText -Force
        try { $encrypted = ConvertFrom-SecureString -SecureString $secure }
        finally { $secure.Dispose() }
        # Windows DPAPI encrypts with the current user's credentials.
        [IO.File]::WriteAllText($cachePath,$encrypted,$utf8)
        Write-Host 'Saved signing password securely for this Windows user.'
    } catch {
        Write-Warning 'Could not cache the password. This build can continue, but the next build will ask again.'
    }
}
function UnlockSigningKey([string]$keyPath,[string]$keyAlias) {
    $cachePath = SigningCachePath $keyPath $keyAlias
    $listArgs = @('-list','-keystore',$keyPath,'-alias',$keyAlias,'-storepass:env','BS_KEY_PASSWORD')
    if (Test-Path -LiteralPath $cachePath -PathType Leaf) {
        try {
            $env:BS_KEY_PASSWORD = RevealSecret (ConvertTo-SecureString ([IO.File]::ReadAllText($cachePath).Trim()))
            Run $keytool $listArgs
            Write-Host 'Using saved signing password.'
            return
        } catch {
            Remove-Item Env:BS_KEY_PASSWORD -ErrorAction SilentlyContinue
            Write-Warning 'Saved password could not unlock this key. Enter the correct password once more.'
        }
    }
    $env:BS_KEY_PASSWORD = GetSecret 'Existing keystore password (saved securely for future builds)'
    if (-not $env:BS_KEY_PASSWORD) { throw 'A keystore password is required.' }
    Run $keytool $listArgs
    SaveSigningPassword $cachePath
}

$repo = 'murdaware/BetterStremio-TV'

$root = Split-Path -Parent $env:BS_BUILD_SCRIPT
$exitCode = 0
$tmp = $null
try {
    Set-Location -LiteralPath $root
    $pack = Join-Path $root 'BetterStremio-TV-PatchPack.zip'
    $pub = Join-Path $root 'patch-publisher.der'
    $sig = "$pack.sig"
    foreach ($f in @($pack,$pub,(Join-Path $root 'SignPack.java'),(Join-Path $root 'VerifyPack.java'))) {
        if (-not (Test-Path -LiteralPath $f -PathType Leaf)) { throw "Missing release file $f. Extract the complete release kit first." }
    }

    if ((Get-FileHash -LiteralPath $pub -Algorithm SHA256).Hash -ine '92e1e2547247b52f1423a0b9c4b757d0f945e1e635fcf65ab08e0d1add09c2e6') { throw 'Pinned publisher certificate hash mismatch.' }
    RefreshPath
    $gh = CommandPath 'gh.exe'
    if (-not $gh) { InstallTool 'GitHub.cli'; $gh = CommandPath 'gh.exe' }
    if (-not $gh) { throw 'GitHub CLI missing. Reopen the BAT.' }
    if (-not (CommandPath 'java.exe') -or -not (CommandPath 'keytool.exe') -or -not (CommandPath 'javac.exe')) {
        InstallTool 'EclipseAdoptium.Temurin.17.JDK'
    }
    $java = CommandPath 'java.exe'
    $keytool = CommandPath 'keytool.exe'
    if (-not $java -or -not $keytool -or -not (CommandPath 'javac.exe')) { throw 'JDK 17+ required. Reopen the BAT.' }
    & $gh auth status --hostname github.com
    if ($LASTEXITCODE -ne 0) { Run $gh @('auth','login','--hostname','github.com') }
    $visibility = & $gh repo view $repo --json visibility --jq '.visibility'
    if ($LASTEXITCODE -ne 0 -or $visibility -ine 'PUBLIC') { throw "Repository $repo must be accessible and public." }
    $tags = @(& $gh api --hostname github.com --paginate "repos/$repo/tags?per_page=100" --jq '.[].name')
    if ($LASTEXITCODE -ne 0) { throw 'Could not check release tags.' }
    $releases = @(& $gh api --hostname github.com --paginate "repos/$repo/releases?per_page=100" --jq '.[].tag_name')
    if ($LASTEXITCODE -ne 0) { throw 'Could not check releases.' }
    $python = CommandPath 'python.exe'
    $node = CommandPath 'node.exe'
    $git = CommandPath 'git.exe'
    if (-not $python -or -not $node -or -not $git) { throw 'Install Python 3, Node.js and Git for Windows first.' }
    $local = & $python -c "import zipfile,json; print(json.loads(zipfile.ZipFile('BetterStremio-TV-PatchPack.zip').read('index.json'))['version'])"
    if ($LASTEXITCODE -ne 0) { throw 'Cannot read local pack version.' }
    $latest = [version]$local
    foreach ($t in ($releases+$tags)) {
        if ($t -match '^tv-patch-v([0-9]+\.[0-9]+\.[0-9]+)$' -and [version]$Matches[1] -gt $latest) { throw "Remote pack $t is newer than local $local. Download it first to preserve compatibility." }
    }
    $version = "$($latest.Major).$($latest.Minor).$($latest.Build+1)"
    $tag = "tv-patch-v$version"
    Step "Build $tag"
    Step 'Scan for plugin updates'
    Run $python @('Source/runtime/update-plugins.py')
    Run $node @('Source/runtime/build-overlay.mjs')
    $sdkRoots = @($env:ANDROID_SDK_ROOT,$env:ANDROID_HOME,"$env:LOCALAPPDATA\Android\Sdk")
    $tools = $null
    foreach ($sdk in $sdkRoots) {
        if (-not $sdk) { continue }
        $tools = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory -ErrorAction SilentlyContinue | Where-Object { (Test-Path (Join-Path $_.FullName 'apksigner.bat')) -and (Test-Path (Join-Path $_.FullName 'zipalign.exe')) -and (Test-Path (Join-Path $_.FullName 'd8.bat')) } | Sort-Object Name -Descending | Select-Object -First 1
        if ($tools) { break }
    }
    if (-not $tools) { throw 'Install Android SDK Build-Tools 35 or newer using Android Studio SDK Manager.' }
    $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $java)
    $platform = Get-ChildItem (Join-Path $sdk 'platforms') -Directory -ErrorAction SilentlyContinue | Where-Object { $_.Name -match '^android-[0-9]+$' -and (Test-Path (Join-Path $_.FullName 'android.jar')) } | Sort-Object { [int]($_.Name -replace 'android-','') } -Descending | Select-Object -First 1
    if (-not $platform) { throw 'Install an Android SDK platform using Android Studio SDK Manager.' }
    Step 'Compile native TV settings and bridge'
    Run $python @('Source/compile_bridge.py',(CommandPath 'javac.exe'),(Join-Path $tools.FullName 'd8.bat'),(Join-Path $platform.FullName 'android.jar'))
    $newPack = Join-Path $root 'BetterStremio-TV-PatchPack.next.zip'
    Run $python @('Source/repack.py',$pack,$newPack,$version)
    $pack = $newPack
    $sig = "$pack.sig"
    $key = Join-Path $root 'betterstremio-tv.p12'
    if (-not (Test-Path -LiteralPath $key -PathType Leaf)) { $key = Join-Path (Split-Path -Parent $root) 'betterstremio-tv.p12' }
    if (-not (Test-Path -LiteralPath $key -PathType Leaf)) {
        $key = (Read-Host 'Path to your ORIGINAL betterstremio-tv.p12').Trim('"')
    }
    if (-not (Test-Path -LiteralPath $key -PathType Leaf)) { throw 'Existing signing key not found.' }
    $key = (Resolve-Path -LiteralPath $key).Path
    $alias = 'betterstremio'
    Step 'Unlock original publisher key'
    UnlockSigningKey $key $alias
    $tmp = Join-Path ([IO.Path]::GetTempPath()) ("bstv-cert-"+[guid]::NewGuid().ToString()+".der")
    Run $keytool @('-exportcert','-alias',$alias,'-keystore',$key,'-storepass:env','BS_KEY_PASSWORD','-file',$tmp)
    if ((Get-FileHash -LiteralPath $tmp -Algorithm SHA256).Hash -ne (Get-FileHash -LiteralPath $pub -Algorithm SHA256).Hash) { throw 'Wrong signing key: the installed Manager will reject this certificate.' }
    Step 'Sign and verify patch pack'
    Run $java @((Join-Path $root 'SignPack.java'),$key,$pack,$sig)
    Step 'Build and sign installable APKs'
    $apkWork = Join-Path ([IO.Path]::GetTempPath()) ('bstv-apk-'+[guid]::NewGuid().ToString())
    $null = New-Item -ItemType Directory -Path $apkWork
    $inputDir = Join-Path $root 'BaseAPKs'
    $null = New-Item -ItemType Directory -Force -Path $inputDir
    Run $python @('Source/build_release_apks.py',$pack,$inputDir,$apkWork)
    $apkAssets = @()
    foreach ($unsigned in (Get-ChildItem $apkWork -Filter '*.unsigned.apk')) {
        $name = $unsigned.Name.Replace('.unsigned.apk','.apk')
        $aligned = Join-Path $apkWork 'aligned.tmp.apk'
        $output = Join-Path $apkWork $name
        Run (Join-Path $tools.FullName 'zipalign.exe') @('-P','16','-f','4',$unsigned.FullName,$aligned)
        Run (Join-Path $tools.FullName 'apksigner.bat') @('sign','--ks',$key,'--ks-key-alias',$alias,'--ks-pass','env:BS_KEY_PASSWORD','--key-pass','env:BS_KEY_PASSWORD','--out',$output,$aligned)
        Run (Join-Path $tools.FullName 'zipalign.exe') @('-c','-P','16','4',$output)
        Run (Join-Path $tools.FullName 'apksigner.bat') @('verify','--verbose','--print-certs',$output)
        $apkAssets += $output
    }
    if (-not $apkAssets.Count) { throw 'No APKs built.' }
    Remove-Item Env:BS_KEY_PASSWORD -ErrorAction SilentlyContinue
    Run $java @((Join-Path $root 'VerifyPack.java'),$pub,$pack,$sig)
    Step 'Push source code (isolated clone)'
    Run $gh @('auth','setup-git')
    $checkout = Join-Path ([IO.Path]::GetTempPath()) ('bstv-source-'+[guid]::NewGuid().ToString())
    Run $gh @('repo','clone',$repo,$checkout)
    # Explicit allowlist: never copy the private keystore or APK inputs.
    $dest = Join-Path $checkout 'Source'
    $null = New-Item -ItemType Directory -Force -Path $dest
    foreach ($name in @('assets','dex','src','runtime','branding.apk','build_pack_114.py','make_pack.py','manifest_patch.py','patch_smali.py','test_runtime.py','verify_pack_114.py','repack.py','build_release_apks.py','compile_bridge.py')) {
        $from = Join-Path $root "Source/$name"
        if (Test-Path $from -PathType Container) {
            $to = Join-Path $dest $name
            $null = New-Item -ItemType Directory -Force -Path $to
            & robocopy.exe @($from,$to,'/E','/XD','node_modules','__pycache__','.git','/XF','*.p12','*.jks','*.keystore','*.pem','*.key','.env','*.apk')
            if ($LASTEXITCODE -ge 8) { throw 'Source copy failed.' }
        } else { Copy-Item -LiteralPath $from -Destination $dest -Force }
    }
    foreach ($name in @('Build-And-Publish.bat','SignPack.java','VerifyPack.java','patch-publisher.der')) { Copy-Item (Join-Path $root $name) $checkout -Force }
    Run $git @('-C',$checkout,'add','--','Source','Build-And-Publish.bat','SignPack.java','VerifyPack.java','patch-publisher.der')
    $staged = @(& $git -C $checkout diff --cached --name-only)
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect staged files.' }
    if ($staged -match '(?i)(\.p12$|\.jks$|\.keystore$|\.pem$|\.key$|(^|/)\.env)') { throw 'Sensitive file staged; refusing push.' }
    Run $git @('-C',$checkout,'commit','--allow-empty','-m',"Build TV patch $version")
    $branch = & $git -C $checkout branch --show-current
    Run $git @('-C',$checkout,'push','origin',"HEAD:$branch")
    $commit = & $git -C $checkout rev-parse HEAD
    Step 'Publish compatible pack'
    $releaseDir = Join-Path $checkout 'release-output'
    $null = New-Item -ItemType Directory -Path $releaseDir
    $releasePack = Join-Path $releaseDir 'BetterStremio-TV-PatchPack.zip'
    Copy-Item $pack $releasePack
    Copy-Item $sig "$releasePack.sig"
    Run $gh (@('release','create',$tag,$releasePack,"$releasePack.sig") + $apkAssets + @('--repo',$repo,'--target',$commit,'--latest=true','--title',"BetterStremio TV patches $version",'--notes',"Updated 1.14.1 patch; retains legacy variants; includes signed APKs.") )
    Copy-Item $releasePack (Join-Path $root 'BetterStremio-TV-PatchPack.zip') -Force
    Copy-Item "$releasePack.sig" (Join-Path $root 'BetterStremio-TV-PatchPack.zip.sig') -Force
    $outDir = Join-Path $root "Releases/$tag"
    $null = New-Item -ItemType Directory -Force -Path $outDir
    Copy-Item $apkAssets -Destination $outDir -Force
    Remove-Item $pack,$sig -Force
    Write-Host "Published: https://github.com/$repo/releases/tag/$tag" -ForegroundColor Green
    Write-Host 'Open your existing Manager and select Build / Update BetterStremio.'
} catch {
    Write-Host "ERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
} finally {
    Remove-Item Env:BS_KEY_PASSWORD -ErrorAction SilentlyContinue
    if ($apkWork -and (Test-Path $apkWork)) { Remove-Item $apkWork -Recurse -Force -ErrorAction SilentlyContinue }
    if ($checkout -and (Test-Path $checkout)) { Remove-Item $checkout -Recurse -Force -ErrorAction SilentlyContinue }
    if ($tmp -and (Test-Path -LiteralPath $tmp)) { Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue }
}
exit $exitCode
