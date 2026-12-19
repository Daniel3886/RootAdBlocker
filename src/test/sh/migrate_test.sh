#!/bin/sh
# End-to-end test for scripts/migrate.sh. Runs as root, like on the phone:
#
#   sudo env "PATH=$PATH" sh src/test/sh/migrate_test.sh target/dns-sinkhole.jar
#
# Starts a fake old clone with a rule and a custom DB_PASSWORD, migrates it
# while it runs, then starts the new install and the old clone in turn and
# checks both still have the rule.

set -eu

jar=$(cd "$(dirname "$1")" && pwd -P)/$(basename "$1")
migrate=$(cd "$(dirname "$0")/../../../scripts" && pwd -P)/migrate.sh
port=18080
password=never-printed-$$
termux_user=1000:1000

work=$(mktemp -d)
pid=
cleanup() {
    if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || true; fi
    rm -rf "$work"
}
trap cleanup EXIT

clone=$work/home/RootAdBlocker
install=$work/home/rootadblocker

fail() {
    echo "FAIL: $1"
    exit 1
}

http() {
    if command -v curl > /dev/null; then
        curl -fsS "$@"
    else
        # BusyBox has wget but no curl.
        url=$1
        shift
        wget -qO- "$@" "$url"
    fi
}

block() {
    if command -v curl > /dev/null; then
        http "localhost:$port/api/rules/block" -H 'Content-Type: application/json' -d "{\"domain\":\"$1\"}" > /dev/null
    else
        http "http://localhost:$port/api/rules/block" --header 'Content-Type: application/json' --post-data "{\"domain\":\"$1\"}" > /dev/null
    fi
}

# Starts the blocker from folder $1 and waits until the API answers.
start_in() {
    (cd "$1" && exec java -jar "$2" > "$work/app.log" 2>&1) &
    pid=$!
    for _ in $(seq 90); do
        if http "http://localhost:$port/api/stats" > /dev/null 2>&1; then return 0; fi
        kill -0 "$pid" 2>/dev/null || break
        sleep 1
    done
    cat "$work/app.log"
    fail "the blocker in $1 didn't start"
}

stop() {
    kill "$pid"
    wait "$pid" || true
    pid=
}

expect_rule() {
    http "http://localhost:$port/api/rules" | grep -q '"migrated.example"' || fail "$1 lost the rule"
}

echo "== an old clone with a rule, a custom password and a custom list"
mkdir -p "$clone/target" "$clone/config" "$clone/blocklist" "$install/blocklist"
cp "$jar" "$clone/target/dns-sinkhole.jar"
printf 'DB_PASSWORD=%s\nSERVER_PORT=%s\nSINKHOLE_LISTEN_PORT=15300\n' "$password" "$port" > "$clone/.env"
printf 'sinkhole:\n  query-log:\n    retention-days: 5\n' > "$clone/config/application.yml"
echo '0.0.0.0 custom-list.example' > "$clone/blocklist/custom.txt"
echo '0.0.0.0 clone-hosts.example' > "$clone/blocklist/hosts.txt"
echo '0.0.0.0 install-hosts.example' > "$install/blocklist/hosts.txt"
echo 'DB_PASSWORD=a-different-password' > "$install/.env"
chown -R "$termux_user" "$work/home"
start_in "$clone" target/dns-sinkhole.jar
block migrated.example
clone_pid=$pid

echo "== migrate while the old clone runs"
out=$(sh "$migrate" "$clone" "$install") || fail "migrate.sh exited $?: $out"
echo "$out"
kill -0 "$clone_pid" 2>/dev/null && fail "the old blocker is still running"
wait "$clone_pid" || true
pid=
case $out in *"$password"*) fail "the output shows the database password" ;; esac
cmp -s "$clone/.env" "$install/.env" || fail ".env differs from the clone's"
[ "$(stat -c %a "$install/.env")" = 600 ] || fail ".env isn't private"
for f in data/sinkhole.mv.db dns-sinkhole.jar config/application.yml blocklist/custom.txt; do
    [ -f "$install/$f" ] || fail "$f wasn't copied"
done
grep -q install-hosts.example "$install/blocklist/hosts.txt" || fail "the install folder's own hosts.txt was overwritten"
grep -q a-different-password "$install/.env.before-migration" || fail "the install folder's own .env wasn't kept aside"
[ -f "$clone/data/sinkhole.mv.db" ] || fail "the clone lost its database"
bad=$(find "$install" ! -user "${termux_user%%:*}")
[ -z "$bad" ] || fail "not owned by the Termux user: $bad"
[ -z "$(find "$install" -name '*.migrating')" ] || fail "a temporary file was left behind"

echo "== a second run changes nothing"
before=$(cksum "$install/data/sinkhole.mv.db")
if out=$(sh "$migrate" "$clone" "$install"); then fail "a second run succeeded"; else code=$?; fi
[ "$code" = 3 ] || fail "a second run exited $code: $out"
[ "$before" = "$(cksum "$install/data/sinkhole.mv.db")" ] || fail "a second run changed the database"

echo "== the new install opens the copy with the old password"
start_in "$install" dns-sinkhole.jar
expect_rule "the new install"
http "http://localhost:$port/api/blocklist/check?domain=custom-list.example" | grep -q '"blocked":true' ||
    fail "the custom blocklist isn't loaded"
stop

echo "== the old clone still starts with its own copy"
start_in "$clone" target/dns-sinkhole.jar
expect_rule "the old clone"
stop

echo "== a clone without .env doesn't leave the install folder's password in place"
bare=$work/home/bare
fresh=$work/home/fresh
mkdir -p "$bare/data" "$fresh"
touch "$bare/data/sinkhole.mv.db"
echo 'DB_PASSWORD=a-different-password' > "$fresh/.env"
out=$(sh "$migrate" "$bare" "$fresh") || fail "migrate.sh exited $?: $out"
[ ! -e "$fresh/.env" ] || fail "the install folder kept a .env the copied database wasn't made with"
grep -q a-different-password "$fresh/.env.before-migration" || fail "the install folder's own .env wasn't kept aside"

echo "== refuses to run without root"
# The checkout may sit in a home folder nobody can't read, so use a copy.
chmod 755 "$work"
cp "$migrate" "$work/migrate.sh"
if out=$(su -s /bin/sh nobody -c "sh '$work/migrate.sh' '$clone' '$work/other'" 2>&1); then
    fail "ran without root"
fi
case $out in "Run this as root"*) ;; *) fail "unexpected message without root: $out" ;; esac

echo "PASS"
