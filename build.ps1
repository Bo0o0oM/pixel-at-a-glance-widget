[CmdletBinding()]
param(
    [string]$OutApk = "",
    [string]$KeystorePath = "",
    [switch]$RunTests
)

$ErrorActionPreference = 'Stop'
if (-not $OutApk) { $OutApk = Join-Path $PSScriptRoot ".build\ataglance.apk" }
if (-not $KeystorePath) { $KeystorePath = Join-Path $PSScriptRoot ".build\debug.keystore" }

function Resolve-AndroidSdk {
    $candidates = @(@($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA "Android\Sdk")) |
        Where-Object { $_ -and (Test-Path $_) })
    if (-not $candidates -or $candidates.Count -eq 0) {
        throw "Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT."
    }
    return $candidates[0]
}

function Resolve-JdkTool([string]$ToolName) {
    $cmd = Get-Command $ToolName -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    if ($env:JAVA_HOME) {
        $p = Join-Path $env:JAVA_HOME "bin\$ToolName.exe"
        if (Test-Path $p) { return $p }
    }
    $jdkRoots = @("C:\Program Files\Microsoft", "C:\Program Files\Java", "C:\Program Files\Eclipse Adoptium")
    foreach ($root in $jdkRoots) {
        if (Test-Path $root) {
            $found = Get-ChildItem $root -Recurse -Filter "$ToolName.exe" -ErrorAction SilentlyContinue | Select-Object -First 1
            if ($found) { return $found.FullName }
        }
    }
    throw "Could not find $ToolName. Install JDK 17+ or set JAVA_HOME."
}

$sdk = Resolve-AndroidSdk
$btDir = Get-ChildItem (Join-Path $sdk "build-tools") -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $btDir) { throw "No Android build-tools found under $sdk\build-tools" }
$bt = $btDir.FullName

$platDir = Get-ChildItem (Join-Path $sdk "platforms") -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $platDir) { throw "No Android platform found under $sdk\platforms" }
$androidJar = Join-Path $platDir.FullName "android.jar"
if (-not (Test-Path $androidJar)) { throw "Missing $androidJar" }

$javac = Resolve-JdkTool "javac"
$java = Resolve-JdkTool "java"
$keytool = Resolve-JdkTool "keytool"

$buildDir = Join-Path $PSScriptRoot ".build"
$compiled = Join-Path $buildDir "compiled"
$classesApp = Join-Path $buildDir "classes_app"
$classesTest = Join-Path $buildDir "classes_test"
$dexDir = Join-Path $buildDir "dex"
$genDir = Join-Path $buildDir "gen"

Remove-Item $compiled, $classesApp, $classesTest, $dexDir, $genDir -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $compiled, $classesApp, $classesTest, $dexDir, $genDir, (Split-Path $OutApk -Parent), (Split-Path $KeystorePath -Parent) | Out-Null

& "$bt\aapt2.exe" compile --dir (Join-Path $PSScriptRoot "res") -o (Join-Path $compiled "res.zip")
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$unaligned = Join-Path $buildDir "unsigned-unaligned.apk"
& "$bt\aapt2.exe" link -o $unaligned -I $androidJar --manifest (Join-Path $PSScriptRoot "AndroidManifest.xml") --java $genDir (Join-Path $compiled "res.zip")
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$javaFiles = @((Get-ChildItem $genDir -Recurse -Filter "*.java").FullName) + @((Get-ChildItem (Join-Path $PSScriptRoot "src") -Recurse -Filter "*.java").FullName)
& $javac -encoding UTF-8 -source 11 -target 11 -Xlint:-options -cp $androidJar -d $classesApp $javaFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

if ($RunTests) {
    & $javac -encoding UTF-8 -cp "$classesApp;$androidJar" -d $classesTest (Join-Path $PSScriptRoot "test\VerifyWidgetTime.java")
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & $java -cp "$classesTest;$classesApp;$androidJar" VerifyWidgetTime
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

$classFiles = (Get-ChildItem $classesApp -Recurse -Filter "*.class").FullName
& "$bt\d8.bat" --min-api 34 --output $dexDir $classFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($unaligned, 'Update')
$existingDex = $zip.GetEntry("classes.dex")
if ($existingDex) { $existingDex.Delete() }
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $dexDir "classes.dex"), "classes.dex", 'Optimal') | Out-Null
$zip.Dispose()

$aligned = Join-Path $buildDir "aligned.apk"
& "$bt\zipalign.exe" -f -p 4 $unaligned $aligned
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

if (-not (Test-Path $KeystorePath)) {
    & $keytool -genkeypair -v -keystore $KeystorePath -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

& "$bt\apksigner.bat" sign --ks $KeystorePath --ks-pass pass:android --key-pass pass:android --out $OutApk $aligned
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

& "$bt\apksigner.bat" verify --verbose $OutApk
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Output ("Built signed APK: " + $OutApk + " (" + (Get-Item $OutApk).Length + " bytes)")
