"""Build isolated synthetic probe with Android SDK. No production packaging."""
import os, pathlib, subprocess, sys, zipfile
here=pathlib.Path(__file__).resolve().parent
out=pathlib.Path(sys.argv[1]).resolve();out.mkdir(parents=True,exist_ok=True)
sdk=pathlib.Path(os.environ["ANDROID_HOME"])
bt=sdk/"build-tools"/"36.0.0"; android=sdk/"platforms"/"android-36"/"android.jar"
def tool(n):
    for suffix in (".exe",".bat",""):
        p=bt/(n+suffix)
        if p.is_file():return str(p)
    raise FileNotFoundError(n)
def run(*a):subprocess.run([str(x) for x in a],check=True)
classes=out/"classes";classes.mkdir(exist_ok=True)
dex=out/"dex";dex.mkdir(exist_ok=True)
javac=pathlib.Path(os.environ["JAVA_HOME"])/"bin"/("javac.exe" if os.name=="nt" else "javac")
run(javac,"-encoding","UTF-8","-source","8","-target","8","-classpath",android,"-d",classes,here/"ProbeActivity.java")
run(tool("d8"),"--lib",android,"--min-api","34","--output",dex,*classes.rglob("*.class"))
raw=out/"raw.apk";aligned=out/"aligned.apk";signed=out/"nprobe.apk"
run(tool("aapt2"),"link","-o",raw,"-I",android,"--manifest",here/"AndroidManifest.xml")
with zipfile.ZipFile(raw,"a") as z:z.write(dex/"classes.dex","classes.dex")
run(tool("zipalign"),"-f","4",raw,aligned)
run(tool("apksigner"),"sign","--ks",pathlib.Path.home()/".android"/"debug.keystore","--ks-pass","pass:android","--key-pass","pass:android","--out",signed,aligned)
run(tool("apksigner"),"verify",signed)
print(signed)
