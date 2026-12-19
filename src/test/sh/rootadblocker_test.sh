#!/bin/sh
# End-to-end test for scripts/rootadblocker against a fake Termux tree. Runs
# as root, like on the phone:
#
#   sudo env "PATH=$PATH" sh src/test/sh/rootadblocker_test.sh target/dns-sinkhole.jar
#
# Installs a release from a local fake GitHub answer, starts and stops the
# blocker, and checks that a copy the app started is seen and stopped here.

set -eu

jar=$(cd "$(dirname "$1")" && pwd -P)/$(basename "$1")
scripts=$(cd "$(dirname "$0")/../../../scripts" && pwd -P)
port=18081

termux=$(mktemp -d)
cleanup() {
    pkill -f "$termux/home" 2> /dev/null || true
    for pid in $(pgrep -f dns-sinkhole.jar); do
        case $(readlink "/proc/$pid/cwd") in "$termux"/*) kill -9 "$pid" ;; esac
    done
    rm -rf "$termux"
}
trap cleanup EXIT

fail() {
    echo "FAIL: $1"
    exit 1
}

# Termux's usr/bin holds java and the usual tools. backend.sh puts it first
# on PATH, then /system/bin, which doesn't exist here.
mkdir -p "$termux/usr/bin" "$termux/usr/tmp" "$termux/home/rootadblocker/blocklist"
ln -s "$(command -v java)" "$termux/usr/bin/java"
for tool in sh sed tr grep head cut tail wc cat date sleep nohup mv cp rm chmod chown \
    mkdir stat readlink pgrep pkill id dirname basename mktemp curl sha256sum printf cmp; do
    for dir in /usr/bin /bin; do
        if [ -x "$dir/$tool" ]; then
            ln -s "$dir/$tool" "$termux/usr/bin/$tool"
            break
        fi
    done
done
folder=$termux/home/rootadblocker
printf 'SERVER_PORT=%s\nSINKHOLE_LISTEN_PORT=15301\n' "$port" > "$folder/.env"
echo '0.0.0.0 ads.example' > "$folder/blocklist/hosts.txt"

export RAB_TERMUX="$termux"
export RAB_RELEASES_URL="file://$termux/release.json"
cli() {
    sh "$scripts/rootadblocker" "$@"
}

# A GitHub "latest release" answer with two assets, like the real one.
fake_release() {
    cat > "$termux/release.json" << JSON
{
  "tag_name": "$1",
  "assets": [
    { "url": "https://api.github.com/repos/x/y/releases/assets/1", "name": "rootadblocker.apk",
      "digest": "sha256:0000000000000000000000000000000000000000000000000000000000000000", "browser_download_url": "file:///nowhere.apk" },
    { "url": "https://api.github.com/repos/x/y/releases/assets/2", "name": "dns-sinkhole.jar",
      "uploader": { "login": "x", "url": "https://api.github.com/users/x" },
      "digest": "sha256:$2", "browser_download_url": "file://$jar" }
  ]
}
JSON
}

wait_for_api() {
    for _ in $(seq 90); do
        if curl -fs "localhost:$port/api/stats" > /dev/null; then return 0; fi
        sleep 1
    done
    cli log 100
    fail "the blocker didn't answer"
}

expect() {
    case $2 in *"$3"*) ;; *) fail "$1: expected \"$3\", got: $2" ;; esac
}

sum=$(sha256sum "$jar" | cut -d ' ' -f 1)

echo "== start with nothing installed"
if out=$(cli start); then fail "started with no jar"; fi
expect "start" "$out" "Nothing is installed"

echo "== update refuses a download that doesn't match the checksum"
fake_release v9.9.8 ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff
if out=$(cli update); then fail "installed a mismatched jar"; fi
expect "bad update" "$out" "doesn't match GitHub's checksum"
[ ! -e "$folder/dns-sinkhole.jar" ] || fail "a mismatched jar was installed"

echo "== update installs the latest release"
fake_release v9.9.9 "$sum"
out=$(cli update)
expect "update" "$out" "Installed v9.9.9"
cmp -s "$jar" "$folder/dns-sinkhole.jar" || fail "the installed jar differs"
expect "update again" "$(cli update)" "You have the latest release (v9.9.9)"

echo "== start, status, start again, log"
expect "start" "$(cli start)" "Started"
wait_for_api
out=$(cli status)
expect "status" "$out" "Running"
expect "status" "$out" "Installed release: v9.9.9"
expect "second start" "$(cli start)" "Already running"
expect "log" "$(cli log 1000)" "Started from the terminal"

echo "== stop"
expect "stop" "$(cli stop)" "Stopped"
expect "status after stop" "$(cli status)" "Stopped"

echo "== a copy the app started is seen and stopped here"
sh -c ". '$scripts/backend.sh'; ( rab_start '$folder' )" > /dev/null
wait_for_api
expect "status of the app's copy" "$(cli status)" "Running"
expect "log" "$(cli log 1000)" "Started from the app"
expect "stop the app's copy" "$(cli stop)" "Stopped"
if curl -fs "localhost:$port/api/stats" > /dev/null; then fail "still answering after stop"; fi

echo "== unknown command"
if cli frobnicate > /dev/null; then fail "accepted an unknown command"; fi

echo "PASS"
