#!/bin/sh
# Local laboratory identity only. Never import an app release key or print passwords.
set -eu
: "${CAST_LAB_HOME:?new private directory outside the checkout}" "${JAVA_HOME:?JDK 21}"
umask 077
mkdir -m 700 "$CAST_LAB_HOME" # Existing identities are never overwritten.
openssl rand -hex 32 > "$CAST_LAB_HOME/password"
"$JAVA_HOME/bin/keytool" -genkeypair -keystore "$CAST_LAB_HOME/lab.p12" -storetype PKCS12 -alias cast-lab -keyalg EC -groupname secp256r1 -validity 365 -storepass:file "$CAST_LAB_HOME/password" -keypass:file "$CAST_LAB_HOME/password" -dname 'CN=FadCast Local Lab'
