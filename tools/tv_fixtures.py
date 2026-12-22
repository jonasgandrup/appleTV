"""Build small launchable TV test packages and seed Watch Next on a disposable emulator."""
from pathlib import Path
import os
import random
import struct
import subprocess
import tempfile
import shutil
import zlib
from zipfile import ZipFile

PREFIX = "test.atrium.tile"
COUNT = 26  # fill five rows including the dock on a stock Android TV system image


def write_banner(path, index, width=320, height=180):
    """A PNG at the size Android TV asks apps for. Real banners are pictures like this, not gradients
    that cost nothing to draw. Fine grain keeps it from compressing away to nothing."""
    noise = random.Random(index)
    hue = [noise.randrange(60, 230) for _ in range(3)]
    rows = bytearray()
    for y in range(height):
        rows.append(0)
        for x in range(width):
            light = 1 - (x / width + y / height) * 0.4
            rows.extend(min(255, int(c * light) + noise.randrange(6)) for c in hue)

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(bytes(rows), 9)) + chunk(b"IEND", b""))


def build_tiles(directory, count=COUNT):
    sdk = Path(os.environ["ANDROID_HOME"])
    tools = sdk / "build-tools" / "34.0.0"
    platform = sdk / "platforms" / "android-35" / "android.jar"
    store = directory / "tiles.jks"
    subprocess.run(["keytool", "-genkeypair", "-alias", "tile", "-keystore", store,
                    "-storepass", "android", "-keypass", "android", "-keyalg", "RSA",
                    "-dname", "CN=Emulator Test", "-validity", "2"], check=True)
    drawable = directory / "res" / "drawable-xhdpi"
    drawable.mkdir(parents=True)
    resources = directory / "resources.zip"
    manifest = directory / "AndroidManifest.xml"
    raw = drawable.parent / "raw"
    raw.mkdir()
    source = Path(__file__).with_name("SeedActivity.java")
    subprocess.run(["javac", "--release", "8", "-classpath", platform, "-d", directory, source], check=True)
    subprocess.run([tools / "d8", "--min-api", "26", "--lib", platform, "--output", directory,
                    *sorted((directory / "test/atrium/tile00").glob("SeedActivity*.class"))], check=True)
    shutil.copyfile(source.parents[1] / "docs/images/home.jpg", raw / "poster.jpg")
    for index in range(count):
        package = f"{PREFIX}{index:02}"
        write_banner(drawable / "banner.png", index)
        subprocess.run([tools / "aapt2", "compile", "--dir", drawable.parent,
                        "-o", resources], check=True)
        seed = f"""<activity android:name=".SeedActivity" android:exported="true"/>
                <provider android:name=".SeedActivity$Posters" android:authorities="{package}.posters"
                    android:exported="true"/>""" if index == 0 else ""
        hold = f'<instrumentation android:name=".SeedActivity$HeldRight" android:targetPackage="{package}"/>' if index == 0 else ""
        manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
            package="{package}" android:versionCode="1">
            <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="34"/>
            <uses-permission android:name="com.android.providers.tv.permission.WRITE_EPG_DATA"/>
            {hold}
            <application android:hasCode="{str(index == 0).lower()}" android:label="Channel {index:02}"
                android:icon="@drawable/banner"
                android:banner="@drawable/banner">
                {seed}
                <activity android:name="android.app.Activity" android:exported="true">
                    <intent-filter>
                        <action android:name="android.intent.action.MAIN"/>
                        <category android:name="android.intent.category.LEANBACK_LAUNCHER"/>
                    </intent-filter>
                </activity>
            </application>
        </manifest>""")
        apk = directory / f"{package}.apk"
        subprocess.run([tools / "aapt2", "link", "-0", "jpg", "-I", platform, "--manifest", manifest,
                        "-o", apk, resources], check=True)
        if index == 0:
            with ZipFile(apk, "a") as archive:
                archive.write(directory / "classes.dex", "classes.dex")
            (raw / "poster.jpg").unlink()
        subprocess.run([tools / "apksigner", "sign", "--ks", store,
                        "--ks-pass", "pass:android", apk], check=True)
        yield apk


def install_tiles(adb):
    directory = Path("fixtures")
    if directory.is_dir():
        for index in range(COUNT):
            adb("install", str(directory / f"{PREFIX}{index:02}.apk"))
        return
    with tempfile.TemporaryDirectory() as tmp:
        for apk in build_tiles(Path(tmp)):
            adb("install", str(apk))


if __name__ == "__main__":
    # Only signed test APKs need to move to the emulator runner.
    output = Path("fixtures")
    output.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        for apk in build_tiles(Path(tmp)):
            shutil.copyfile(apk, output / apk.name)
