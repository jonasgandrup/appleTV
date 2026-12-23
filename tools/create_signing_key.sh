#!/bin/sh
# Makes the key that signs your release builds. Run it once, on the computer you build on.
# Android only updates an app signed with the same key, so keep a backup of the folder it prints.
set -eu
umask 077

folder="${1:-$HOME/.atrium}"
if [ -e "$folder/release.jks" ] || [ -e "$folder/signing.properties" ]; then
    echo "There's already a key in $folder. Nothing was changed." >&2
    echo "Replacing it would mean uninstalling Atrium from every TV it's on." >&2
    exit 1
fi
command -v keytool >/dev/null || { echo "keytool wasn't found. It comes with the JDK." >&2; exit 1; }

mkdir -p "$folder"
ATRIUM_PASSWORD="$(LC_ALL=C od -An -N24 -tx1 /dev/urandom | tr -d ' \n')"
export ATRIUM_PASSWORD
keytool -genkeypair -keystore "$folder/release.jks" -storetype PKCS12 -alias atrium \
    -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Atrium" \
    -storepass:env ATRIUM_PASSWORD -keypass:env ATRIUM_PASSWORD
cat > "$folder/signing.properties" <<PROPERTIES
storeFile=release.jks
storePassword=$ATRIUM_PASSWORD
keyAlias=atrium
PROPERTIES

echo "Made your signing key in $folder."
echo "Back that folder up somewhere private, and never add it to the repository."
