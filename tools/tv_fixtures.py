"""Build small launchable TV test packages using only framework resources and Activity."""
from pathlib import Path
import os
import subprocess
import tempfile

PREFIX = "test.atrium.tile"
COUNT = 26  # fill five rows including the dock on a stock Android TV system image


def build_tiles(directory, count=COUNT):
    sdk = Path(os.environ["ANDROID_HOME"])
    tools = sdk / "build-tools" / "34.0.0"
    platform = sdk / "platforms" / "android-35" / "android.jar"
    store = directory / "tiles.jks"
    subprocess.run(["keytool", "-genkeypair", "-alias", "tile", "-keystore", store,
                    "-storepass", "android", "-keypass", "android", "-keyalg", "RSA",
                    "-dname", "CN=Emulator Test", "-validity", "2"], check=True)
    colors = ("blue_dark", "orange_dark", "green_dark", "purple", "red_dark", "blue_light", "green_light")
    drawable = directory / "res" / "drawable"
    drawable.mkdir(parents=True)
    resources = directory / "resources.zip"
    manifest = directory / "AndroidManifest.xml"
    for index in range(count):
        package = f"{PREFIX}{index:02}"
        color = colors[index % len(colors)]
        (drawable / "banner.xml").write_text(f"""<shape xmlns:android="http://schemas.android.com/apk/res/android">
            <size android:width="320dp" android:height="180dp"/>
            <gradient android:startColor="@android:color/holo_{color}"
                android:endColor="#192343" android:angle="315"/>
        </shape>""")
        subprocess.run([tools / "aapt2", "compile", "--dir", drawable.parent,
                        "-o", resources], check=True)
        manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
            package="{package}" android:versionCode="1">
            <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="34"/>
            <application android:hasCode="false" android:label="Channel {index:02}"
                android:icon="@drawable/banner"
                android:banner="@drawable/banner">
                <activity android:name="android.app.Activity" android:exported="true">
                    <intent-filter>
                        <action android:name="android.intent.action.MAIN"/>
                        <category android:name="android.intent.category.LEANBACK_LAUNCHER"/>
                    </intent-filter>
                </activity>
            </application>
        </manifest>""")
        apk = directory / f"{package}.apk"
        subprocess.run([tools / "aapt2", "link", "-I", platform, "--manifest", manifest,
                        "-o", apk, resources], check=True)
        subprocess.run([tools / "apksigner", "sign", "--ks", store,
                        "--ks-pass", "pass:android", apk], check=True)
        yield apk


def install_tiles(adb):
    with tempfile.TemporaryDirectory() as tmp:
        for apk in build_tiles(Path(tmp)):
            adb("install", str(apk))
