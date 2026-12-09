#!/data/data/com.termux/files/usr/bin/bash
# Starts the sinkhole on a rooted Android device with the prod profile.
# Run it from anywhere; paths resolve against the repository root.
set -euo pipefail

cd "$(dirname "$(readlink -f "$0")")"

JAR=target/dns-sinkhole.jar
if [ ! -f "$JAR" ]; then
    echo "$JAR not found. Build it first: mvn clean package -DskipTests" >&2
    exit 1
fi

# Wraps a value in single quotes so the shell started by su reads it back as
# exactly one argument, even if it contains spaces or quotes.
quote() {
    printf "'%s'" "$(printf '%s' "$1" | sed "s/'/'\\\\''/g")"
}

# su starts a clean environment, so pass the profile and java path explicitly.
cmd="cd $(quote "$PWD") && $(quote "$(command -v java)") -jar $(quote "$JAR") --spring.profiles.active=prod"
for arg in "$@"; do
    cmd+=" $(quote "$arg")"
done
exec su -c "$cmd"
