@echo off
setlocal DisableDelayedExpansion
set "BS_BUILD_SCRIPT=%~f0"
powershell.exe -NoLogo -NoProfile -Command "$raw = Get-Content -LiteralPath $env:BS_BUILD_SCRIPT -Raw; $parts = [regex]::Split($raw, '(?m)^# === POWERSHELL ===\r?$'); if ($parts.Count -ne 2) { throw 'Invalid builder script' }; & ([scriptblock]::Create($parts[1]))"
set "BS_BUILD_EXIT=%ERRORLEVEL%"
echo.
if not "%BS_BUILD_EXIT%"=="0" echo Build failed. See the error above.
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
function FindPython {
    $candidates = @()
    $py = CommandPath 'py.exe'
    if ($py) {
        $result = & $py -3 -c 'import sys; print(sys.executable)' 2>$null
        if ($LASTEXITCODE -eq 0 -and $result) { $candidates += [string]($result | Select-Object -Last 1) }
    }
    $candidates += @(Get-Command python.exe -All -CommandType Application -ErrorAction SilentlyContinue | ForEach-Object Source)
    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        if ($candidate -match '\\Microsoft\\WindowsApps\\python.exe$') { continue }
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            & $candidate -c 'import sys; sys.exit(0 if sys.version_info >= (3,8) else 1)' 2>$null
            if ($LASTEXITCODE -eq 0) { return $candidate }
        }
    }
    return $null
}
function FindNode {
    foreach ($candidate in @(Get-Command node.exe -All -CommandType Application -ErrorAction SilentlyContinue | ForEach-Object Source)) {
        $v = & $candidate --version
        if ($LASTEXITCODE -eq 0 -and $v -match '^v(\d+)\.' -and [int]$Matches[1] -ge 22) { return $candidate }
    }
    return $null
}
function FindJdk {
    $candidates = @()
    foreach ($homePath in @($env:JAVA_HOME, [Environment]::GetEnvironmentVariable('JAVA_HOME','Machine'), [Environment]::GetEnvironmentVariable('JAVA_HOME','User'))) {
        if ($homePath) { $candidates += (Join-Path $homePath 'bin\javac.exe') }
    }
    $candidates += @(Get-Command javac.exe -All -CommandType Application -ErrorAction SilentlyContinue | ForEach-Object Source)
    foreach ($javac in ($candidates | Select-Object -Unique)) {
        if (-not (Test-Path -LiteralPath $javac -PathType Leaf)) { continue }
        $bin = Split-Path $javac
        if (-not (Test-Path (Join-Path $bin 'keytool.exe'))) { continue }
        $v = & $javac -version
        if ($LASTEXITCODE -eq 0 -and $v -match 'javac\s+(\d+)' -and [int]$Matches[1] -ge 17) { return (Split-Path $bin) }
    }
    return $null
}
# Only this repository is used by the installed TV APKs.
$repo = 'murdaware/BetterStremio-TV'
$ignoreBlock = @'
# BEGIN BETTERSTREMIO TV LOCAL FILES
# Never commit signing keys or credentials.
*.p12
*.p12.*
*.pfx
*.pfx.*
*.pkcs12
*.jks
*.jks.*
*.keystore
*.keystore.*
*.key
*.key.*
*.pem
*.pem.*
*.dpapi
*.kdbx
*.gpg
*.asc
*.secrets.*
.env
.env.*
.npmrc
.pypirc
.netrc
.git-credentials
.ssh/
.aws/
.gnupg/
*.secret
*.password
credentials*.json
service-account*.json
service_account*.json
secrets*.json
secrets*.txt
token*.txt
id_rsa*
id_ed25519*
id_ecdsa*
# Only publish the three explicitly named release assets via the builder.
.build-tools/
dist/
classes/
runtime-dex/
node_modules/
__pycache__/
*.py[cod]
*.apk
*.apks
*.aab
*.idsig
*.part
*.log
BetterStremio-TV-Runtime.json
stremio-tv-arm.apk
stremio-tv-arm64.apk
apktool.jar
BetterStremio-TV-Patcher-v*.zip
work/
inputs/
*.class
*.jar
*.idsig
# END BETTERSTREMIO TV LOCAL FILES
'@
function EnsureIgnore([string]$folder) {
    $path = Join-Path $folder '.gitignore'
    $existing = if (Test-Path -LiteralPath $path) { [IO.File]::ReadAllText($path) } else { '' }
    # Update our marked block if it exists; preserve all other rules.
    $marker = '(?ms)^# BEGIN BETTERSTREMIO TV LOCAL FILES\r?\n.*?^# END BETTERSTREMIO TV LOCAL FILES\r?$'
    # Preserve other rules, move our block last to override earlier negations.
    $prefix = [regex]::Replace($existing,$marker,'').TrimEnd([char[]]"`r`n")
    $updated = if ($prefix) { $prefix + "`r`n`r`n" + $ignoreBlock + "`r`n" } else { $ignoreBlock + "`r`n" }
    [IO.File]::WriteAllText($path,$updated,$utf8)
}
function GitRoot([string]$gitExe) {
    try {
        $top = & $gitExe rev-parse --show-toplevel 2>$null
        if ($LASTEXITCODE -eq 0 -and $top) { return [string]($top | Select-Object -First 1) }
    } catch { return $null }
    return $null
}
function ProtectGit([string]$folder) {
    EnsureIgnore $folder
    $git = CommandPath 'git.exe'
    if (-not $git) { return }
    Push-Location -LiteralPath $folder
    try {
        $top = GitRoot $git
        if (-not $top) { return }
        EnsureIgnore $top
        $tracked = @(& $git -C $top -c core.quotepath=false ls-files)
        if ($LASTEXITCODE -ne 0) { throw 'Could not inspect tracked Git files.' }
        $secretPattern = '(?i)(\.(p12|pfx|pkcs12|jks|keystore|key|pem|dpapi|kdbx|gpg|asc|secret|password)(?:\.[^/]*)?"?$|(?:^|/)(?:\.env(?:\.[^/]+)?|\.npmrc|\.pypirc|\.netrc|\.git-credentials|id_(?:rsa|ed25519|ecdsa)[^/]*|credentials[^/]*\.json|service[-_]account[^/]*\.json|secrets[^/]*\.(?:json|txt)|token[^/]*\.txt)"?$|\.secrets\.|(?:^|/)(?:\.ssh|\.aws|\.gnupg)/)'
        $unsafe = @($tracked | Where-Object { $_ -match $secretPattern })
        if ($unsafe.Count) {
            Write-Warning 'Potentially sensitive files are already Git-tracked. .gitignore cannot untrack them:'
            $unsafe | ForEach-Object { Write-Host "  $_" }
            throw 'Remove these from Git tracking (git rm --cached -- <path>), review history, and rerun. No release was published.'
        }
    } finally { Pop-Location }
}
function AssertKeyNotTracked([string]$keyPath) {
    $git = CommandPath 'git.exe'
    if (-not $git) { return }
    Push-Location -LiteralPath (Split-Path $keyPath)
    try {
        $top = GitRoot $git
        if (-not $top) { return }
        ProtectGit (Split-Path $keyPath)
        $tracked = @(& $git ls-files -- (Split-Path $keyPath -Leaf))
        if ($LASTEXITCODE -ne 0) { throw 'Could not check signing-key Git status.' }
        if ($tracked.Count) { throw 'Your signing key is already tracked by Git. Remove it from tracking first, without deleting your local copy.' }
        & $git check-ignore -q -- (Split-Path $keyPath -Leaf)
        if ($LASTEXITCODE -ne 0) { throw 'The signing key is not ignored by Git. Rename it to a .p12 or .keystore file, or add its name to .gitignore.' }
    } finally { Pop-Location }
}
function NextVersion([string[]]$versions) {
    $best = [version]'0.0.0'
    foreach ($candidate in $versions) {
        if ($candidate -match '^(0|[1-9][0-9]{0,5})\.(0|[1-9][0-9]{0,5})\.(0|[1-9][0-9]{0,5})$') {
            $v = [version]$candidate
            if ($v -gt $best) { $best = $v }
        }
    }
    if ($best.Build -ge 999999) { throw 'Patch number reached the limit; bump the minor version manually.' }
    return "$($best.Major).$($best.Minor).$($best.Build + 1)"
}
function ManagerTags([string[]]$tags) {
    @($tags | Where-Object { $_ -match '^tv-patch-v[0-9]+\.[0-9]+\.[0-9]+$' } | ForEach-Object { $_.Substring(10) })
}
function RuntimeTags([string[]]$tags) {
    @($tags | Where-Object { $_ -match '^tv-v[0-9]+\.[0-9]+\.[0-9]+$' } | ForEach-Object { $_.Substring(4) })
}
function RemoteTvVersions {
    # Query ALL pages of tags and releases, including drafts, to avoid collisions.
    $tags = @(& $gh api --hostname github.com --paginate "repos/$repo/tags?per_page=100" --jq '.[].name')
    if ($LASTEXITCODE -ne 0) { throw 'GitHub tag lookup failed; refusing to guess the next version.' }
    $releases = @(& $gh api --hostname github.com --paginate "repos/$repo/releases?per_page=100" --jq '.[].tag_name')
    if ($LASTEXITCODE -ne 0) { throw 'GitHub release lookup failed; refusing to guess the next version.' }
    return @($tags + $releases)
}

$exitCode = 0
$stage = $null
$buildSaved = $false
try {
    $here = Split-Path -Parent $env:BS_BUILD_SCRIPT
    $root = $here
    if (-not (Test-Path (Join-Path $root 'build_manager.py'))) {
        $zip = Get-ChildItem -LiteralPath $here -Filter 'BetterStremio-TV-Manager-Source-v*.zip' -File | Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if (-not $zip) { throw 'Place this BAT next to build_manager.py or the Manager source ZIP.' }
        $root = Join-Path $here $zip.BaseName
        if (-not (Test-Path (Join-Path $root 'build_manager.py'))) {
            if (Test-Path $root) { throw "Incomplete source folder: $root" }
            Expand-Archive -LiteralPath $zip.FullName -DestinationPath $root
        }
    }
    Set-Location -LiteralPath $root
    foreach ($f in @('build_manager.py','make_pack.py','prepare_clone_dex.py','SignPack.java','AndroidManifest.xml','src','res','assets\patch-publisher.der','assets\BetterStremio-TV-PatchPack.zip','patcher\patch.py','patcher\verify.py','patcher\runtime\release.json','patcher\src\com\betterstremio\tv\Update.java','patcher\stubs','patcher\smali')) {
        if (-not (Test-Path (Join-Path $root $f))) { throw "Missing $f. Use the standalone BetterStremio TV Manager source archive." }
    }
    Step 'BetterStremio TV Manager - automatic release'
    Write-Host "This script will build and publish to $repo, not the desktop repository."
    ProtectGit $root
    if ($here -ine $root) { ProtectGit $here }
    RefreshPath
    Step 'Connect to GitHub'
    $gh = CommandPath 'gh.exe'
    if (-not $gh) { InstallTool 'GitHub.cli'; $gh = CommandPath 'gh.exe' }
    if (-not $gh) { throw 'GitHub CLI not found after install. Reopen the builder.' }
    & $gh auth status --hostname github.com
    if ($LASTEXITCODE -ne 0) { Run $gh @('auth','login','--hostname','github.com') }
    $visibility = $null
    try { $visibility = & $gh repo view $repo --json visibility --jq '.visibility' 2>$null } catch {}
    if ($LASTEXITCODE -ne 0 -or -not $visibility) {
        Write-Host "Cannot access $repo. It may not exist yet. The Manager requires publicly readable releases."
        if ((Read-Host "Create the PUBLIC repository $repo now? Type YES to confirm") -cne 'YES') { throw 'Create or authorize access to the repository, then rerun.' }
        Run $gh @('repo','create',$repo,'--public','--add-readme','--description','BetterStremio Android TV manager and signed patch packs')
        $visibility = 'PUBLIC'
    }
    if ([string]$visibility -ine 'PUBLIC') { throw 'The Manager cannot fetch private GitHub releases without authentication. Make this release repository public if you want remote updates.' }
    $defaultBranch = & $gh repo view $repo --json defaultBranchRef --jq '.defaultBranchRef.name'
    if ($LASTEXITCODE -ne 0 -or -not $defaultBranch) { throw 'Initialize this repository with a README or source commit before releasing.' }
    $null = & $gh api --hostname github.com "repos/$repo/git/ref/heads/$defaultBranch"
    if ($LASTEXITCODE -ne 0) { throw 'The default branch does not have a commit. Initialize the repository and rerun.' }
    $remote = @(RemoteTvVersions)
    $local = @(Get-ChildItem -LiteralPath (Join-Path $root 'dist') -Directory -ErrorAction SilentlyContinue | ForEach-Object Name)
    [xml]$manifest = Get-Content -Raw -LiteralPath (Join-Path $root 'AndroidManifest.xml')
    $androidNs = 'http://schemas.android.com/apk/res/android'
    if ($manifest.DocumentElement.GetAttribute('package') -ne 'com.betterstremio.manager') { throw 'Unexpected manager package ID.' }
    $localVersion = $manifest.DocumentElement.GetAttribute('versionName',$androidNs)
    $localCode = [long]$manifest.DocumentElement.GetAttribute('versionCode',$androidNs)
    if ($localVersion -notmatch '^\d{1,6}\.\d{1,6}\.\d{1,6}$') { throw 'Invalid Manager version.' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $localPack = [IO.Compression.ZipFile]::OpenRead((Join-Path $root 'assets\BetterStremio-TV-PatchPack.zip'))
    try {
        $indexEntry = $localPack.GetEntry('index.json')
        if (-not $indexEntry) { throw 'Existing pack has no index.json.' }
        $reader = [IO.StreamReader]::new($indexEntry.Open())
        try { $packVersion = ($reader.ReadToEnd() | ConvertFrom-Json).version } finally { $reader.Dispose() }
    } finally { $localPack.Dispose() }
    if ($packVersion -notmatch '^\d{1,6}\.\d{1,6}\.\d{1,6}$') { throw 'Existing patch-pack version is invalid.' }
    $version = NextVersion (@($localVersion,[string]$packVersion) + @(ManagerTags $remote) + @(ManagerTags $local))
    $v = [version]$version
    if ($v.Major -gt 2000 -or $v.Minor -ge 1000 -or $v.Build -ge 1000) { throw 'Manager version exceeds versionCode encoding range; bump major/minor appropriately.' }
    $code = [Math]::Max(($localCode+1),([long]$v.Major*1000000+[long]$v.Minor*1000+$v.Build))
    if ($code -gt 2100000000) { throw 'Manager Android versionCode limit exceeded.' }
    $localRuntime = (Get-Content -Raw -LiteralPath (Join-Path $root 'patcher\runtime\release.json') | ConvertFrom-Json).version
    if ($localRuntime -notmatch '^\d{1,6}\.\d{1,6}\.\d{1,6}$') { throw 'Invalid runtime version.' }
    $runtimeVersion = NextVersion (@([string]$localRuntime) + @(RuntimeTags $remote))
    $tag = "tv-patch-v$version"
    $dist = Join-Path $root "dist\$tag"
    if (Test-Path $dist) { throw "Output already exists: $dist" }
    Write-Host "Manager + signed patch pack: $version (Android versionCode $code)" -ForegroundColor Green
    Write-Host "Embedded plugin runtime: $runtimeVersion"
    Step 'Checking Python, Node.js and Java'
    $python = FindPython
    if (-not $python) { InstallTool 'Python.Python.3.12'; $python = FindPython }
    if (-not $python) { throw 'Python not found after install. Reopen the builder.' }
    $node = FindNode
    if (-not $node) { InstallTool 'OpenJS.NodeJS.LTS'; $node = FindNode }
    if (-not $node) { throw 'Node.js 22+ not found after install. Reopen the builder.' }
    $env:Path = "$(Split-Path $node);$env:Path"
    $jdk = FindJdk
    if (-not $jdk) { InstallTool 'EclipseAdoptium.Temurin.17.JDK'; $jdk = FindJdk }
    if (-not $jdk) { throw 'JDK 17+ not found after install. Reopen the builder.' }
    $env:JAVA_HOME = $jdk
    $env:Path = "$jdk\bin;$env:Path"
    $javac = Join-Path $jdk 'bin\javac.exe'
    $keytool = Join-Path $jdk 'bin\keytool.exe'
    if (-not (CommandPath 'curl.exe')) { throw 'curl.exe is unavailable. Windows 10/11 is required.' }

    Step 'Setting up Android SDK and Apktool'
    $tools = Join-Path $root '.build-tools'
    $null = New-Item -ItemType Directory -Force -Path $tools
    $sdk = $env:ANDROID_HOME
    if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
    if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
    $sdk = [IO.Path]::GetFullPath($sdk)
    $null = New-Item -ItemType Directory -Force -Path $sdk
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_SDK_ROOT = $sdk
    $bt = Join-Path $sdk 'build-tools\35.0.0'
    $androidJar = Join-Path $sdk 'platforms\android-35\android.jar'
    $sdkReady = (Test-Path (Join-Path $bt 'apksigner.bat')) -and (Test-Path (Join-Path $bt 'zipalign.exe')) -and (Test-Path (Join-Path $bt 'd8.bat')) -and (Test-Path $androidJar)
    if (-not $sdkReady) {
        $sdkManager = Join-Path $sdk 'cmdline-tools\latest\bin\sdkmanager.bat'
        if (-not (Test-Path $sdkManager)) {
            $installed = Get-ChildItem (Join-Path $sdk 'cmdline-tools') -Directory -ErrorAction SilentlyContinue | ForEach-Object { Join-Path $_.FullName 'bin\sdkmanager.bat' } | Where-Object { Test-Path $_ } | Select-Object -First 1
            if ($installed) { $sdkManager = $installed }
            else {
                $sdkZip = Join-Path $tools 'commandlinetools-win-15859902_latest.zip'
                Fetch 'https://dl.google.com/android/repository/commandlinetools-win-15859902_latest.zip' $sdkZip '90ae805d20434428bffcb699c290860f19bb5f66a67e6b330067e3de801fb04a'
                $unpack = Join-Path $tools ('sdk-unpack-' + [guid]::NewGuid().ToString('N'))
                try {
                    Expand-Archive -LiteralPath $sdkZip -DestinationPath $unpack
                    $latest = Join-Path $sdk 'cmdline-tools\latest'
                    if (Test-Path $latest) { throw "Incomplete SDK tools directory: $latest. Move it aside and rerun." }
                    $null = New-Item -ItemType Directory -Force -Path (Split-Path $latest)
                    Move-Item -LiteralPath (Join-Path $unpack 'cmdline-tools') -Destination $latest
                } finally { if (Test-Path $unpack) { Remove-Item -Recurse -Force -LiteralPath $unpack } }
            }
        }
        Write-Host 'Review and accept the Android SDK licenses if prompted.'
        Run $sdkManager @("--sdk_root=$sdk",'--licenses')
        Run $sdkManager @("--sdk_root=$sdk",'platforms;android-35','build-tools;35.0.0')
    }
    foreach ($required in @((Join-Path $bt 'apksigner.bat'),(Join-Path $bt 'zipalign.exe'),(Join-Path $bt 'd8.bat'),$androidJar)) {
        if (-not (Test-Path -LiteralPath $required)) { throw "Missing SDK component: $required" }
    }
    $apktool = Join-Path $tools 'apktool.jar'
    Fetch 'https://github.com/iBotPeaches/Apktool/releases/download/v2.11.1/apktool_2.11.1.jar' $apktool '56d59c524fc764263ba8d345754d8daf55b1887818b15cd3b594f555d249e2db'

    Step 'Downloading official Stremio TV 1.10.4 APKs'
    $arm = Join-Path $tools 'stremio-tv-arm.apk'
    $arm64 = Join-Path $tools 'stremio-tv-arm64.apk'
    Fetch 'https://dl.strem.io/android/v1.10.4-androidTV/com.stremio.one-1.10.4-31048580-armeabi-v7a.apk' $arm 'e18a5405bb53e12a903ff477457318b8f8d3c8e1995e0a4c3ff5d8893d1ccf0b'
    Fetch 'https://dl.strem.io/android/v1.10.4-androidTV/com.stremio.one-1.10.4-33145732-arm64-v8a.apk' $arm64 'caaf4faba423a47c3174eda08b94057956ce32af616c6377b3485f4f5dec993c'
    Step 'Reuse the existing publisher key'
    $key = Join-Path $root 'betterstremio-tv.p12'
    if (-not (Test-Path -LiteralPath $key -PathType Leaf)) { $key = Join-Path $here 'betterstremio-tv.p12' }
    if (-not (Test-Path -LiteralPath $key -PathType Leaf)) {
        $chosen = Read-Host 'Existing betterstremio-tv.p12 path (do NOT generate a new key)'
        if (-not $chosen) { throw 'Original publisher key required.' }
        $key = [IO.Path]::GetFullPath($chosen.Trim('"'))
    }
    if (-not (Test-Path -LiteralPath $key -PathType Leaf)) { throw "Keystore not found: $key" }
    $alias = 'betterstremio'
    AssertKeyNotTracked $key
    UnlockSigningKey $key $alias
    $stage = Join-Path $tools ('manager-release-' + [guid]::NewGuid().ToString('N'))
    $null = New-Item -ItemType Directory -Force -Path $stage
    $cert = Join-Path $stage 'publisher.der'
    Run $keytool @('-exportcert','-alias',$alias,'-keystore',$key,'-storepass:env','BS_KEY_PASSWORD','-file',$cert)
    $pinned = Join-Path $root 'assets\patch-publisher.der'
    if ((Get-FileHash -LiteralPath $cert).Hash -ine (Get-FileHash -LiteralPath $pinned).Hash) { throw 'The signing key does not match the certificate trusted by installed Managers. No release produced.' }

    Step 'Preparing a clean build workspace'
    # Copy only specific source files/directories. Never copy a keystore or whole Git checkout.
    $project = Join-Path $stage 'project'
    $patcher = Join-Path $project 'patcher'
    $assets = Join-Path $project 'assets'
    $null = New-Item -ItemType Directory -Force -Path $project,$patcher,$assets
    foreach ($f in @('build_manager.py','make_pack.py','prepare_clone_dex.py','SignPack.java','AndroidManifest.xml','manifest_patch.py')) {
        Copy-Item -LiteralPath (Join-Path $root $f) -Destination $project
    }
    foreach ($d in @('src','res')) { Copy-Item -LiteralPath (Join-Path $root $d) -Destination $project -Recurse }
    Copy-Item -LiteralPath $pinned -Destination $assets
    foreach ($f in @('patch.py','verify.py','manifest_patch.py')) { Copy-Item -LiteralPath (Join-Path $root "patcher\$f") -Destination $patcher }
    foreach ($d in @('src','stubs','smali','runtime','assets')) { Copy-Item -LiteralPath (Join-Path $root "patcher\$d") -Destination $patcher -Recurse }
    $manifest.DocumentElement.SetAttribute('versionName',$androidNs,$version)
    $manifest.DocumentElement.SetAttribute('versionCode',$androidNs,[string]$code)
    $manifest.Save((Join-Path $project 'AndroidManifest.xml'))
    $runtimePath = Join-Path $patcher 'runtime\release.json'
    $r = Get-Content -Raw -LiteralPath $runtimePath | ConvertFrom-Json
    $r.version = $runtimeVersion
    [IO.File]::WriteAllText($runtimePath,($r | ConvertTo-Json -Depth 10 -Compress),$utf8)
    $updatePath = Join-Path $patcher 'src\com\betterstremio\tv\Update.java'
    $javaText = [IO.File]::ReadAllText($updatePath)
    $pattern = '(\bBASE\s*=\s*")[0-9]+\.[0-9]+\.[0-9]+(")'
    if ([regex]::Matches($javaText,$pattern).Count -ne 1 -or $javaText -notmatch '\bREPO\s*=\s*"murdaware/BetterStremio-TV"') { throw 'Unexpected TV bridge version or update repo.' }
    [IO.File]::WriteAllText($updatePath,([regex]::Replace($javaText,$pattern,('${1}'+$runtimeVersion+'${2}'))),$utf8)

    Step 'Compile native bridge and both temporary APKs'
    $classesDir = Join-Path $stage 'classes'
    $dexDir = Join-Path $patcher 'runtime-dex'
    $intermediate = Join-Path $stage 'patched'
    $out = Join-Path $stage 'out'
    $null = New-Item -ItemType Directory -Force -Path $classesDir,$dexDir,$intermediate,$out
    $sources = @(Get-ChildItem -Path (Join-Path $patcher 'src'),(Join-Path $patcher 'stubs') -Recurse -File -Filter '*.java' | ForEach-Object FullName)
    Run $javac (@('-encoding','UTF-8','-source','8','-target','8','-classpath',$androidJar,'-d',$classesDir) + $sources)
    $classes = @(Get-ChildItem (Join-Path $classesDir 'com\betterstremio\tv') -Recurse -File -Filter '*.class' | ForEach-Object FullName)
    Run (Join-Path $bt 'd8.bat') (@('--min-api','24','--lib',$androidJar,'--classpath',$classesDir,'--output',$dexDir) + $classes)
    $bridge = Join-Path $dexDir 'classes.dex'
    if (-not (Test-Path $bridge) -or (Get-ChildItem $dexDir -Filter '*.dex').Count -ne 1) { throw 'Invalid native bridge build.' }
    $patch = Join-Path $patcher 'patch.py'; $verify = Join-Path $patcher 'verify.py'
    $armPatched = Join-Path $intermediate "BetterStremio-TV-v$runtimeVersion-ARM.apk"
    $arm64Patched = Join-Path $intermediate "BetterStremio-TV-v$runtimeVersion-ARM64.apk"
    $options = @('--apktool',$apktool,'--build-tools',$bt,'--keystore',$key,'--alias',$alias)
    Run $python (@($patch,$arm,$armPatched) + $options)
    Run $python @($verify,$arm,$armPatched)
    Run $python (@($patch,$arm64,$arm64Patched) + $options)
    Run $python @($verify,$arm64,$arm64Patched)
    # The pinned recipe uses one shared classes5 clone DEX. Refuse a layout change.
    $compare = Join-Path $stage 'compare_dex.py'
    $compareSource = @'
import sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as a, zipfile.ZipFile(sys.argv[2]) as b:
    assert a.read("classes5.dex") == b.read("classes5.dex"), "ARM and ARM64 classes5 differ"
'@
    [IO.File]::WriteAllText($compare,$compareSource,$utf8)
    Run $python @($compare,$armPatched,$arm64Patched)

    Step 'Build and sign the patch pack'
    $pillowReady = $false
    try { & $python -c 'import PIL' 2>$null; $pillowReady = ($LASTEXITCODE -eq 0) } catch {}
    if (-not $pillowReady) { Run $python @('-m','pip','install','Pillow') }
    $cloneDex = Join-Path $stage 'clone-classes5.dex'
    Run $python @((Join-Path $project 'prepare_clone_dex.py'),$armPatched,$apktool,$cloneDex)
    $brand = Join-Path $stage 'branding.apk'
    Run (Join-Path $bt 'aapt.exe') @('package','-f','-M',(Join-Path $project 'AndroidManifest.xml'),'-S',(Join-Path $project 'res'),'-I',$androidJar,'-F',$brand)
    $pack = Join-Path $assets 'BetterStremio-TV-PatchPack.zip'
    $sig = "$pack.sig"
    Run $python @((Join-Path $project 'make_pack.py'),'--original-dir',$tools,'--patched-dir',$intermediate,'--classes5',$cloneDex,'--bridge',$bridge,'--branding',$brand,'--output',$pack,'--native-version',$runtimeVersion,'--version',$version)
    # Verify every copy/literal delta and every extra, rather than just checking ZIP integrity.
    $verifyScript = Join-Path $stage 'verify_release_pack.py'
    $verifySource = @'
import gzip, hashlib, io, json, struct, sys, zipfile
from pathlib import Path
pack, inputs, expected, runtime = Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3], sys.argv[4]
sha = lambda b: hashlib.sha256(b).hexdigest()
def apply(old, raw, size):
    f = io.BytesIO(gzip.decompress(raw))
    assert f.read(5) == b"BSDP1" and struct.unpack(">I", f.read(4))[0] == size
    out = bytearray()
    while True:
        op = f.read(1)
        if op == b"E": break
        assert op in (b"C", b"L")
        if op == b"C":
            i,n = struct.unpack(">II", f.read(8))
            assert n > 0 and i+n <= len(old)
            out += old[i:i+n]
        else:
            n = struct.unpack(">I", f.read(4))[0]
            literal = f.read(n)
            assert n > 0 and len(literal) == n
            out += literal
        assert len(out) <= size
    assert len(out) == size and not f.read()
    return out
with zipfile.ZipFile(pack) as z:
    assert z.testzip() is None
    index = json.loads(z.read("index.json"))
    assert index["format"] == 1 and index["package"] == "com.bstremio.tv" and index["version"] == expected
    assert sorted(v["abi"] for v in index["variants"]) == ["ARM","ARM64"]
    for v in index["variants"]:
        path = inputs / ("stremio-tv-" + v["abi"].lower() + ".apk")
        assert sha(path.read_bytes()) == v["sourceSha256"]
        with zipfile.ZipFile(path) as orig:
            for e in v["entries"]:
                old = orig.read(e["name"])
                assert sha(old) == e["old"]
                assert sha(apply(old,z.read(e["patch"]),e["size"])) == e["new"]
        marker = None
        for e in v["extras"]:
            b = z.read(e["asset"])
            assert len(b) == e["size"] and sha(b) == e["new"]
            if e["name"] == "assets/betterstremio-tv/apk-release.json":
                marker = json.loads(b)
        assert marker and marker["patchVersion"] == expected and marker["version"] == runtime and marker["sourceSha256"] == v["sourceSha256"] and marker["abi"] == v["abi"]
        print("Verified full patch delta and runtime:", v["abi"])
'@
    [IO.File]::WriteAllText($verifyScript,$verifySource,$utf8)
    Run $python @($verifyScript,$pack,$tools,$version,$runtimeVersion)
    Run (Join-Path $jdk 'bin\java.exe') @((Join-Path $project 'SignPack.java'),$key,$pack,$sig)
    $verifyJava = Join-Path $stage 'VerifyPack.java'
    $verifyJavaText = @'
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.*;
class VerifyPack {
 public static void main(String[] a) throws Exception {
  java.security.PublicKey key;
  try (InputStream in = new FileInputStream(a[0])) { key = CertificateFactory.getInstance("X.509").generateCertificate(in).getPublicKey(); }
  Signature signature = Signature.getInstance("SHA256withRSA"); signature.initVerify(key);
  try (InputStream in = new FileInputStream(a[1])) { byte[] b=new byte[65536]; int n; while((n=in.read(b))!=-1) signature.update(b,0,n); }
  if (!signature.verify(Files.readAllBytes(Path.of(a[2])))) throw new IOException("Patch publisher signature verification failed");
  System.out.println("Patch pack publisher signature verified");
 }
}
'@
    [IO.File]::WriteAllText($verifyJava,$verifyJavaText,$utf8)
    Run (Join-Path $jdk 'bin\java.exe') @($verifyJava,$pinned,$pack,$sig)
    if ((Get-Item -LiteralPath $pack).Length -gt 50MB) { throw 'Patch pack exceeds manager download limit.' }

    Step 'Building Manager APK'
    $manager = Join-Path $out "BetterStremio-TV-Manager-v$version.apk"
    Run $python @((Join-Path $project 'build_manager.py'),'--sdk',$sdk,'--keystore',$key,'--alias',$alias,'--output',$manager)
    Run (Join-Path $bt 'apksigner.bat') @('verify','--verbose',$manager)
    Run (Join-Path $bt 'zipalign.exe') @('-c','-P','16','4',$manager)
    $checkEmbedded = Join-Path $stage 'check_embedded.py'
    $checkEmbeddedSource = @'
import sys,zipfile,pathlib
p=pathlib.Path(sys.argv[2])
with zipfile.ZipFile(sys.argv[1]) as z:
    assert z.testzip() is None
    assert z.read("assets/BetterStremio-TV-PatchPack.zip") == p.read_bytes()
    assert z.read("assets/BetterStremio-TV-PatchPack.zip.sig") == pathlib.Path(str(p)+".sig").read_bytes()
'@
    [IO.File]::WriteAllText($checkEmbedded,$checkEmbeddedSource,$utf8)
    Run $python @($checkEmbedded,$manager,$pack)
    Copy-Item -LiteralPath $pack,$sig -Destination $out
    $null = New-Item -ItemType Directory -Force -Path (Split-Path $dist)
    Move-Item -LiteralPath $out -Destination $dist
    $buildSaved = $true
    # Persist source versions and verified assets only after the full build succeeds.
    Copy-Item -LiteralPath (Join-Path $project 'AndroidManifest.xml') -Destination (Join-Path $root 'AndroidManifest.xml') -Force
    Copy-Item -LiteralPath $runtimePath -Destination (Join-Path $root 'patcher\runtime\release.json') -Force
    Copy-Item -LiteralPath $updatePath -Destination (Join-Path $root 'patcher\src\com\betterstremio\tv\Update.java') -Force
    $null = New-Item -ItemType Directory -Force -Path (Join-Path $root 'patcher\runtime-dex')
    Copy-Item -LiteralPath $bridge -Destination (Join-Path $root 'patcher\runtime-dex\classes.dex') -Force
    Copy-Item -LiteralPath $pack,$sig -Destination (Join-Path $root 'assets') -Force
    Remove-Item Env:BS_KEY_PASSWORD -ErrorAction SilentlyContinue
    Step "Publishing $tag"
    $latest = @(RemoteTvVersions)
    $nextRemote = NextVersion @(ManagerTags $latest)
    if (($latest -contains $tag) -or ([version]$nextRemote -gt [version]$version)) { throw 'A matching or newer patch release appeared during the build; local files are saved, refusing to overwrite.' }
    $publish = @((Join-Path $dist "BetterStremio-TV-Manager-v$version.apk"),(Join-Path $dist 'BetterStremio-TV-PatchPack.zip'),(Join-Path $dist 'BetterStremio-TV-PatchPack.zip.sig'))
    Run $gh (@('release','create',$tag) + $publish + @('--repo',$repo,'--latest=true','--title',"BetterStremio TV Manager $version",'--notes',"Manager and signed TV patch pack $version. Embedded plugin runtime $runtimeVersion."))
    Write-Host "Published: https://github.com/$repo/releases/tag/$tag" -ForegroundColor Green
    Write-Host "Verified outputs: $dist" -ForegroundColor Green
} catch {
    Write-Host "`nERROR: $($_.Exception.Message)" -ForegroundColor Red
    $exitCode = 1
    if ($buildSaved) { Write-Warning "Verified build remains in $dist. Check GitHub for a partial/draft release before retrying." }
} finally {
    Remove-Item Env:BS_KEY_PASSWORD -ErrorAction SilentlyContinue
    if ($stage -and (Test-Path -LiteralPath $stage)) { Remove-Item -LiteralPath $stage -Recurse -Force -ErrorAction SilentlyContinue }
}
exit $exitCode
