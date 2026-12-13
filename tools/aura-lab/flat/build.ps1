$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
function Invoke-Checked($exe){ & $exe @args; if($LASTEXITCODE){throw "$exe failed"} }
$sdk="$env:LOCALAPPDATA/Android/Sdk"
$bt="$sdk/build-tools/35.0.1"
$jar="$sdk/platforms/android-35/android.jar"
$ndk="$sdk/ndk/27.0.12077973/toolchains/llvm/prebuilt/windows-x86_64/bin"
$build=Join-Path ([IO.Path]::GetTempPath()) ("AuraBuild-"+[guid]::NewGuid())
New-Item -ItemType Directory "$build/classes","$build/lib/arm64-v8a" | Out-Null
$aar=(Get-ChildItem "$HOME/.gradle/caches/modules-2/files-2.1/org.khronos.openxr/openxr_loader_for_android/1.1.65" -Recurse -Filter *.aar -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
if(!$aar){$aar="$build/xr.aar";Invoke-WebRequest 'https://repo.maven.apache.org/maven2/org/khronos/openxr/openxr_loader_for_android/1.1.65/openxr_loader_for_android-1.1.65.aar' -OutFile $aar}
if((Get-FileHash $aar).Hash -ne 'A298C326085B09181C85235FB04D37510939BD30938ED4322C093C09780E8643'){throw 'AAR checksum mismatch'}
Invoke-Checked tar -xf $aar -C $build
Copy-Item "$build/jni/arm64-v8a/libopenxr_loader.so" "$build/lib/arm64-v8a/"
Invoke-Checked "$ndk/clang++.exe" --target=aarch64-linux-android31 -std=c++17 -static-libstdc++ -fPIC -shared -O2 "-I$build/prefab/modules/headers/include" flat.cpp "-L$build/lib/arm64-v8a" -lopenxr_loader -lEGL "-Wl,-z,max-page-size=16384" -o "$build/lib/arm64-v8a/libflat.so"
Invoke-Checked javac -encoding UTF-8 --release 11 -classpath $jar -d "$build/classes" Main.java Head.java
Invoke-Checked jar cf "$build/c.jar" -C "$build/classes" .
Invoke-Checked "$bt/d8.bat" --min-api 31 --lib $jar --output $build "$build/c.jar"
Invoke-Checked "$bt/aapt2.exe" link -I $jar --manifest AndroidManifest.xml -o "$build/base.apk"
Invoke-Checked jar uf "$build/base.apk" -C $build classes.dex -C $build lib
Invoke-Checked "$bt/zipalign.exe" -f -P 16 4 "$build/base.apk" "$build/aligned.apk"
$key="$env:LOCALAPPDATA/AuraFlat/debug.p12"
if(!(Test-Path $key)){New-Item -ItemType Directory -Force "$env:LOCALAPPDATA/AuraFlat" | Out-Null;Invoke-Checked keytool -genkeypair -keystore $key -storepass android -keypass android -alias flat -keyalg RSA -validity 3650 -dname CN=AuraFlatDebug}
Invoke-Checked "$bt/apksigner.bat" sign --ks $key --ks-pass pass:android --out ../AuraFlat.apk "$build/aligned.apk"
Invoke-Checked "$bt/apksigner.bat" verify --verbose ../AuraFlat.apk
