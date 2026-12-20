$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
function Run($exe, [string[]]$argv) { & $exe @argv; if ($LASTEXITCODE -ne 0) { throw "$exe failed ($LASTEXITCODE)" } }
$repo='murdaware/BetterStremio-TV'
try {
 Run gh @('auth','status')
 if ((git remote get-url origin) -notmatch 'murdaware/BetterStremio-TV(?:\.git)?$') { throw 'Unexpected origin repository' }
 if ((git branch --show-current) -ne 'main') { throw 'Switch to main first' }
 if (git diff --cached --name-only) { throw 'Unstage existing changes first' }
 $sdk=$env:ANDROID_SDK_ROOT; if (!$sdk) {$sdk=$env:ANDROID_HOME}; if (!$sdk) {$sdk="$env:LOCALAPPDATA\Android\Sdk"}
 if (!(Test-Path "$sdk\build-tools\35.0.0\aapt.exe")) {throw 'Install Android SDK Build Tools 35.0.0 and platform android-35 first'}
 $key=Join-Path $PSScriptRoot 'Manager\betterstremio-manager.p12'
 if (!(Test-Path $key)) { $key=Join-Path $PSScriptRoot 'Manager\betterstremio-tv.p12' }
 if (!(Test-Path $key)) {$key=Read-Host 'Path to Manager signing .p12'}
 if (!(Test-Path $key)) {throw 'Signing key missing'}
 $key=(Resolve-Path $key).Path
 $cache=Join-Path $env:LOCALAPPDATA 'BetterStremio\manager-signing-password.dat'
 $secret=$null
 if (Test-Path $cache) {try {$secret=Get-Content -Raw $cache | ConvertTo-SecureString} catch {$secret=$null}}
 $cert=[IO.Path]::GetTempFileName()
 try {
   $valid=$false
   if ($secret) {
     $env:BS_KEY_PASSWORD=[System.Net.NetworkCredential]::new('', $secret).Password
     & keytool -exportcert -alias betterstremio -keystore $key -storepass:env BS_KEY_PASSWORD -file $cert 2>$null | Out-Null
     $valid=($LASTEXITCODE -eq 0)
     if ($valid) {Write-Host 'Using saved Manager signing password.'}
   }
   if (!$valid) {
     $secret=Read-Host 'Manager signing password' -AsSecureString
     $env:BS_KEY_PASSWORD=[System.Net.NetworkCredential]::new('', $secret).Password
     Run keytool @('-exportcert','-alias','betterstremio','-keystore',$key,'-storepass:env','BS_KEY_PASSWORD','-file',$cert)
   }
   $fingerprint=(Get-FileHash $cert).Hash
   $pin=Join-Path (Split-Path $cache) 'manager-signing-certificate.sha256'
   if ((Test-Path $pin) -and ((Get-Content -Raw $pin).Trim() -ne $fingerprint)) {throw 'Manager signing certificate changed; restore original Manager key or explicitly remove the local certificate pin to rotate it.'}
   New-Item -ItemType Directory -Force (Split-Path $cache)|Out-Null
   $secret | ConvertFrom-SecureString | Set-Content -Encoding ASCII $cache
   Set-Content -Encoding ASCII $pin $fingerprint
 } finally {Remove-Item $cert -Force}
 $manifest='Manager/AndroidManifest.xml'; [xml]$xml=Get-Content -Raw $manifest; $ns='http://schemas.android.com/apk/res/android'; $v=[version]$xml.DocumentElement.GetAttribute('versionName',$ns)
 $tags=@(gh api --paginate "repos/$repo/tags?per_page=100" --jq '.[].name'); if ($LASTEXITCODE) {throw 'Tag lookup failed'}
 foreach ($t in $tags) {if ($t -match '^tv-manager-v(\d+\.\d+\.\d+)$') {$r=[version]$Matches[1]; if ($r -gt $v) {$v=$r}}}
 $version="$($v.Major).$($v.Minor).$($v.Build+1)"; $tag="tv-manager-v$version"; $code=[int]$xml.DocumentElement.GetAttribute('versionCode',$ns)+1; $xml.DocumentElement.SetAttribute('versionName',$ns,$version);$xml.DocumentElement.SetAttribute('versionCode',$ns,[string]$code);$xml.Save((Join-Path $PSScriptRoot $manifest))
 $out=Join-Path $PSScriptRoot "Manager\dist\BetterStremio-TV-Manager-v$version.apk"; New-Item -ItemType Directory -Force (Split-Path $out)|Out-Null
 Run python @('Manager/build_manager.py','--sdk',$sdk,'--keystore',$key,'--output',$out)
 $unsafe='(?i)(\.(p12|pfx|jks|keystore|key|pem|dpapi|pk8)(\.|$)|(^|/)(\.env|credentials[^/]*\.json|secrets[^/]*\.(json|txt)))'
 if (@(git ls-files | Where-Object {$_ -match $unsafe}).Count) {throw 'Sensitive files already tracked; remove from tracking before publishing'}
 Run git @('add','--','Manager','Build-And-Publish-Manager.bat','Publish-Manager.ps1')
 if (@(git diff --cached --name-only | Where-Object {$_ -match $unsafe}).Count) {throw 'Sensitive staged files; aborting'}
 git diff --cached --name-only
 if ((Read-Host 'Review staged files. Type YES to publish') -cne 'YES') {throw 'Cancelled'}
 Run git @('commit','-m',"Update Manager $version")
 Run git @('push','origin','main')
 Run gh @('release','create',$tag,$out,'--repo',$repo,'--target','main','--latest=false','--title',"BetterStremio TV Manager $version",'--notes','Manager update with build and install stage progress.')
} catch {Write-Host $_ -ForegroundColor Red; exit 1} finally {Remove-Item Env:BS_KEY_PASSWORD -ErrorAction SilentlyContinue}
