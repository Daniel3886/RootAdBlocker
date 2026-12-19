#!/bin/sh
# End-to-end test for scripts/install.sh against a fake Termux tree. Runs as
# root, because the installer's final step asks for root:
#
#   sudo env "PATH=$PATH" sh src/test/sh/install_test.sh target/dns-sinkhole.jar
#
# The installer is piped into sh, as on the phone. Stand-ins make it look like
# the Termux user (id) and let su re-run the rootadblocker command as root.

set -eu

jar=$(cd "$(dirname "$1")" && pwd -P)/$(basename "$1")
scripts=$(cd "$(dirname "$0")/../../../scripts" && pwd -P)

termux=$(mktemp -d)
trap 'rm -rf "$termux"' EXIT

fail() {
    echo "FAIL: $1"
    exit 1
}

mkdir -p "$termux/usr/bin" "$termux/usr/tmp" "$termux/home" "$termux/stubs"
ln -s "$(command -v java)" "$termux/usr/bin/java"
for tool in sh sed tr grep head cut tail wc cat date sleep nohup mv cp rm chmod chown \
    mkdir stat readlink pgrep pkill id dirname basename mktemp curl sha256sum printf cmp ls ln; do
    for dir in /usr/bin /bin; do
        if [ -x "$dir/$tool" ]; then
            ln -s "$dir/$tool" "$termux/usr/bin/$tool"
            break
        fi
    done
done

real_path=$termux/usr/bin
cat > "$termux/stubs/id" << 'STUB'
#!/bin/sh
echo 10123
STUB
cat > "$termux/stubs/su" << STUB
#!/bin/sh
[ "\$1" = -c ] || exit 1
PATH=$real_path exec sh -c "\$2"
STUB
cat > "$termux/stubs/pkg" << STUB
#!/bin/sh
echo "\$*" >> $termux/pkg.log
STUB
chmod +x "$termux/stubs/"*

echo '0.0.0.0 ads.example' > "$termux/hosts"
sum=$(sha256sum "$jar" | cut -d ' ' -f 1)
cat > "$termux/release.json" << JSON
{ "tag_name": "v9.9.9", "assets": [
  { "url": "https://api.github.com/repos/x/y/releases/assets/1", "name": "dns-sinkhole.jar",
    "digest": "sha256:$sum", "browser_download_url": "file://$jar" } ] }
JSON

folder=$termux/home/rootadblocker
install() {
    env HOME="$termux/home" PREFIX="$termux/usr" PATH="$termux/stubs:$real_path" \
        RAB_TERMUX="$termux" RAB_RELEASES_URL="file://$termux/release.json" \
        ROOTADBLOCKER_SOURCE="file://$scripts" ROOTADBLOCKER_BLOCKLIST="file://$termux/hosts" \
        sh < "$scripts/install.sh"
}

echo "== first run"
out=$(install) || fail "the installer exited $?: $out"
echo "$out"
case $out in *"Installed v9.9.9"*"Done."*) ;; *) fail "unexpected output" ;; esac
[ ! -e "$termux/pkg.log" ] || fail "installed Java although it was there"
grep -q ads.example "$folder/blocklist/hosts.txt" || fail "no blocklist"
cmp -s "$jar" "$folder/dns-sinkhole.jar" || fail "the release wasn't installed"
[ "$(cat "$folder/data/installed-release")" = v9.9.9 ] || fail "the release tag wasn't recorded"
[ -x "$termux/usr/bin/rootadblocker" ] || fail "rootadblocker isn't on PATH"
[ -z "$(find "$folder" -name '*.part')" ] || fail "a temporary file was left behind"

echo "== second run keeps the blocklist"
echo '0.0.0.0 mine.example' > "$folder/blocklist/hosts.txt"
out=$(install) || fail "the second run exited $?: $out"
case $out in *"You have the latest release"*) ;; *) fail "unexpected second output: $out" ;; esac
grep -q mine.example "$folder/blocklist/hosts.txt" || fail "the blocklist was replaced"

echo "== the installed command works from PATH"
out=$(env PATH="$termux/stubs:$real_path" RAB_TERMUX="$termux" rootadblocker status)
case $out in *"Installed release: v9.9.9"*) ;; *) fail "status: $out" ;; esac

echo "== installs Java when it's missing"
rm "$termux/usr/bin/java"
install > /dev/null || fail "the run without Java failed"
grep -qx "install -y openjdk-17" "$termux/pkg.log" || fail "Java wasn't installed"

echo "== refuses to run as root"
if out=$(env HOME="$termux/home" PREFIX="$termux/usr" sh < "$scripts/install.sh"); then fail "ran as root"; fi
case $out in "Run this in Termux without su"*) ;; *) fail "unexpected message as root: $out" ;; esac

echo "PASS"
