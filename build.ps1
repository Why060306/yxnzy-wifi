# 构建脚本：不用 Android Studio，只用 JDK + build-tools + android.jar 手动打包
#
# 需要三个东西（都不是本仓库内容，需自行下载）：
#   1) JDK 17                          → $JDK\bin\javac.exe
#   2) Android build-tools (建议 34.0.0) → aapt2 / d8 / zipalign / apksigner
#   3) platform 的 android.jar (建议 35)  → $PLAT
#
# 用法：改下面 6 个路径，然后右键“使用 PowerShell 运行”。

$ErrorActionPreference = 'Stop'

# ---- 路径（改成你自己的）----
$T    = 'C:\apkbuild'                                  # 工作目录
$JDK  = "$T\jdk\jdk-17.0.21.1+2"
$BT   = "$T\bt\android-14"                             # build-tools 解压目录
$PLAT = "$T\platform\android-35\android.jar"
$PROJ = $PSScriptRoot                                   # 本仓库根目录
$OUT  = "$T\out"

$env:JAVA_HOME = $JDK
$env:PATH = "$JDK\bin;$BT;$env:PATH"

Remove-Item $OUT -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $OUT, "$OUT\gen", "$OUT\classes" | Out-Null

Write-Host "=== 1/7 aapt2 compile res ==="
& "$BT\aapt2.exe" compile --dir "$PROJ\res" -o "$OUT\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "=== 2/7 aapt2 link ==="
& "$BT\aapt2.exe" link -o "$OUT\base.apk" -I "$PLAT" --manifest "$PROJ\AndroidManifest.xml" -R "$OUT\res.zip" -A "$PROJ\assets" --java "$OUT\gen" --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "=== 3/7 javac ==="
$srcs = New-Object System.Collections.ArrayList
[void]$srcs.Add("$OUT\gen\com\yxnzy\wifiauth\R.java")
Get-ChildItem "$PROJ\src" -Recurse -Filter *.java | ForEach-Object { [void]$srcs.Add($_.FullName) }
& "$JDK\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -bootclasspath "$PLAT" -classpath "$PLAT" -d "$OUT\classes" $srcs
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "=== 4/7 d8 ==="
$cls = Get-ChildItem "$OUT\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
Push-Location $BT
& "$BT\d8.bat" --release --min-api 21 --lib "$PLAT" --output "$OUT" $cls
$code = $LASTEXITCODE
Pop-Location
if ($code -ne 0) { throw "d8 failed" }

Write-Host "=== 5/7 insert classes.dex ==="
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$OUT\base.apk", 'Update')
$had = $zip.Entries | Where-Object { $_.FullName -eq 'classes.dex' }
if ($had) { $had.Delete() }
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$OUT\classes.dex", 'classes.dex', 'Optimal') | Out-Null
$zip.Dispose()

Write-Host "=== 6/7 zipalign ==="
& "$BT\zipalign.exe" -f -p 4 "$OUT\base.apk" "$OUT\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "=== 7/7 sign ==="
$ks = "$T\debug.keystore"
if (-not (Test-Path $ks)) {
  & "$JDK\bin\keytool.exe" -genkeypair -keystore $ks -alias androiddebugkey -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=CN"
  if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}
Push-Location $BT
& "$BT\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out "$OUT\校园网认证.apk" "$OUT\aligned.apk"
$code = $LASTEXITCODE
if ($code -eq 0) { & "$BT\apksigner.bat" verify --print-certs "$OUT\校园网认证.apk" | Select-Object -First 3 }
Pop-Location
if ($code -ne 0) { throw "apksigner failed" }

$apk = Get-Item "$OUT\校园网认证.apk"
Write-Host ""
Write-Host ("BUILD OK  " + $apk.FullName + "  " + [math]::Round($apk.Length/1KB,1) + " KB")
