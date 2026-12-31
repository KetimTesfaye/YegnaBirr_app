param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$BuildTools = "35.0.0",
    [string]$Platform = "android-35"
)
$ErrorActionPreference = "Stop"
if (-not $Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$root = $PSScriptRoot
$model = Join-Path $root 'app\src\main\assets\note.tflite'
if (!(Test-Path -LiteralPath $model -PathType Leaf)) {
    throw "Missing banknote model: $model. Copy the original note.tflite into app\src\main\assets before building."
}
$build = Join-Path $root "build"
$tools = Join-Path $Sdk "build-tools\$BuildTools"
$android = Join-Path $Sdk "platforms\$Platform\android.jar"
if (!(Test-Path $android)) { throw "Android platform not found: $android" }
if (!(Test-Path (Join-Path $tools "aapt2.exe"))) { throw "Android build tools not found: $tools" }
function Invoke-CheckedTool([string]$Executable, [string[]]$Arguments) {
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Tool failed with exit code $LASTEXITCODE : $Executable" }
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
foreach ($stale in @("$build\gen", "$build\classes")) {
    if (Test-Path -LiteralPath $stale) { Remove-Item -LiteralPath $stale -Recurse -Force }
}
foreach ($dir in @($build, "$build\gen", "$build\classes", "$build\dex", "$build\runtime", "$build\api")) {
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
}
foreach ($pair in @(@("tensorflow-lite-2.16.1.aar","runtime"), @("tensorflow-lite-api-2.16.1.aar","api"))) {
    $archive = Join-Path $root ("app\libs\" + $pair[0])
    $dest = Join-Path $build $pair[1]
    # Extract only the files used by this build, overwriting on repeat builds.
    $zip = [IO.Compression.ZipFile]::OpenRead($archive)
    try {
        foreach ($entry in $zip.Entries) {
            if ($entry.FullName -eq "classes.jar" -or $entry.FullName -match '^jni/[^/]+/libtensorflowlite_jni\.so$') {
                $target = Join-Path $dest ($entry.FullName.Replace('/', '\'))
                [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target)) | Out-Null
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $true)
            }
        }
    } finally { $zip.Dispose() }
}
$manifest = Get-Content -Raw -Encoding UTF8 (Join-Path $root "app\src\main\AndroidManifest.xml")
$manifest = $manifest.Replace('<manifest xmlns:', '<manifest package="et.yegnabirr" xmlns:')
[IO.File]::WriteAllText("$build\AndroidManifest.xml", $manifest, (New-Object Text.UTF8Encoding $false))
$assets = Join-Path $root "app\src\main\assets"
$res = Join-Path $root "app\src\main\res"
Invoke-CheckedTool "$tools\aapt2.exe" @("compile","--dir",$res,"-o","$build\resources.zip")
Invoke-CheckedTool "$tools\aapt2.exe" @("link","--auto-add-overlay","-I",$android,"--manifest","$build\AndroidManifest.xml",
    "--min-sdk-version","26","--target-sdk-version","35","--version-code","1","--version-name","1.0",
    "--java","$build\gen","-A",$assets,"-0","tflite","-0","mp3","-o","$build\base.apk","-R","$build\resources.zip")
$sources = @(
    Get-ChildItem (Join-Path $root "app\src\main\java") -Recurse -Filter "*.java" | ForEach-Object FullName
    Get-ChildItem "$build\gen" -Recurse -Filter "*.java" | ForEach-Object FullName
)
$cp = "$android;$build\runtime\classes.jar;$build\api\classes.jar"
Invoke-CheckedTool "javac" (@("-encoding","UTF-8","-source","8","-target","8","-classpath",$cp,"-d","$build\classes") + $sources)
$classes = @(Get-ChildItem "$build\classes" -Recurse -Filter "*.class" | ForEach-Object FullName)
Invoke-CheckedTool "$tools\d8.bat" (@("--lib",$android,"--min-api","26","--output","$build\dex",
    "$build\runtime\classes.jar","$build\api\classes.jar") + $classes)
Copy-Item "$build\base.apk" "$build\unsigned.apk" -Force
$zip = [IO.Compression.ZipFile]::Open("$build\unsigned.apk", [IO.Compression.ZipArchiveMode]::Update)
try {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$build\dex\classes.dex", "classes.dex") | Out-Null
    foreach ($so in Get-ChildItem "$build\runtime\jni" -Recurse -Filter "*.so") {
        $abi = $so.Directory.Name
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $so.FullName, "lib/$abi/$($so.Name)") | Out-Null
    }
} finally { $zip.Dispose() }
Invoke-CheckedTool "$tools\zipalign.exe" @("-f","4","$build\unsigned.apk","$build\aligned.apk")
$key = Join-Path $build "debug.jks"
if (!(Test-Path $key)) {
    Invoke-CheckedTool "keytool" @("-genkeypair","-keystore",$key,"-storepass","android","-keypass","android",
        "-alias","androiddebugkey","-keyalg","RSA","-keysize","2048","-validity","10000","-dname","CN=Android Debug,O=Android,C=US")
}
Invoke-CheckedTool "$tools\apksigner.bat" @("sign","--ks",$key,"--ks-key-alias","androiddebugkey",
    "--ks-pass","pass:android","--key-pass","pass:android","--out","$build\YegnaBirr-debug.apk","$build\aligned.apk")
Invoke-CheckedTool "$tools\apksigner.bat" @("verify","--verbose","$build\YegnaBirr-debug.apk")
Write-Host "Built $build\YegnaBirr-debug.apk"

