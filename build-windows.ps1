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
foreach ($stale in @("$build\gen", "$build\classes", "$build\dex", "$build\deps")) {
    if (Test-Path -LiteralPath $stale) { Remove-Item -LiteralPath $stale -Recurse -Force }
}
foreach ($dir in @($build, "$build\gen", "$build\classes", "$build\dex", "$build\deps")) {
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
}
# Keep ARM ABIs only (drops unused x86/x86_64 native libs to keep APK size leaner).
$allowedAbis = @("arm64-v8a", "armeabi-v7a")
$aars = @(
    "tensorflow-lite-2.16.1.aar",
    "tensorflow-lite-api-2.16.1.aar",
    "tensorflow-lite-gpu-2.16.1.aar",
    "tensorflow-lite-gpu-api-2.16.1.aar"
)
$depJars = New-Object System.Collections.Generic.List[string]
foreach ($aarName in $aars) {
    $archive = Join-Path $root ("app\libs\" + $aarName)
    if (!(Test-Path -LiteralPath $archive -PathType Leaf)) { throw "Missing library: $archive" }
    $dest = Join-Path "$build\deps" ([IO.Path]::GetFileNameWithoutExtension($aarName))
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    $zip = [IO.Compression.ZipFile]::OpenRead($archive)
    try {
        foreach ($entry in $zip.Entries) {
            if ($entry.FullName -eq "classes.jar") {
                $target = Join-Path $dest "classes.jar"
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $true)
                $depJars.Add($target)
            } elseif ($entry.FullName -match '^jni/([^/]+)/[^/]+\.so$') {
                $abi = $Matches[1]
                if ($allowedAbis -contains $abi) {
                    $target = Join-Path $dest ($entry.FullName.Replace('/', '\'))
                    [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target)) | Out-Null
                    [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $true)
                }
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
$cp = (@($android) + $depJars) -join ";"
Invoke-CheckedTool "javac" (@("-encoding","UTF-8","-source","8","-target","8","-classpath",$cp,"-d","$build\classes") + $sources)
$classes = @(Get-ChildItem "$build\classes" -Recurse -Filter "*.class" | ForEach-Object FullName)
Invoke-CheckedTool "$tools\d8.bat" (@("--lib",$android,"--min-api","26","--output","$build\dex") + $depJars + $classes)
Copy-Item "$build\base.apk" "$build\unsigned.apk" -Force
$added = New-Object System.Collections.Generic.HashSet[string]
$zip = [IO.Compression.ZipFile]::Open("$build\unsigned.apk", [IO.Compression.ZipArchiveMode]::Update)
try {
    # Normalize any Windows backslash asset paths emitted by aapt2.exe (e.g. assets/tessdata\eng.traineddata).
    $bsEntries = @($zip.Entries | Where-Object { $_.FullName.Contains('\') })
    foreach ($oldEntry in $bsEntries) {
        $fixedName = $oldEntry.FullName.Replace('\', '/')
        $noComp = $fixedName -match '\.(tflite|mp3|traineddata)$'
        $level = if ($noComp) { [IO.Compression.CompressionLevel]::NoCompression } else { [IO.Compression.CompressionLevel]::Optimal }
        $ms = New-Object IO.MemoryStream
        $src = $oldEntry.Open()
        try { $src.CopyTo($ms) } finally { $src.Dispose() }
        $oldEntry.Delete()
        $newEntry = $zip.CreateEntry($fixedName, $level)
        $dst = $newEntry.Open()
        try {
            $bytes = $ms.ToArray()
            $dst.Write($bytes, 0, $bytes.Length)
        } finally { $dst.Dispose(); $ms.Dispose() }
    }
    foreach ($dex in Get-ChildItem "$build\dex" -Filter "classes*.dex" | Sort-Object Name) {
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dex.FullName, $dex.Name) | Out-Null
    }
    foreach ($so in Get-ChildItem "$build\deps" -Recurse -Filter "*.so") {
        $abi = $so.Directory.Name
        $entryName = "lib/$abi/$($so.Name)"
        if ($added.Add($entryName)) {
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $so.FullName, $entryName) | Out-Null
        }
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
