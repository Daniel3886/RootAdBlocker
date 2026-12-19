#!/bin/sh
# Copies your rules, settings and blocklists from an old clone into the
# install folder. It copies and never moves, so the old clone keeps its own
# database and .env and still starts as before.
#
# Run it as root, because it stops the old blocker (which runs as root) and
# hands the copied files to the Termux user:
#
#   su -c "sh $HOME/RootAdBlocker/scripts/migrate.sh"
#
# Usage: migrate.sh [OLD_CLONE] [INSTALL_FOLDER]
#   OLD_CLONE       default: the clone this script is in
#   INSTALL_FOLDER  default: rootadblocker in the Termux home
#
# POSIX sh only: the Android app runs it with the system sh (mksh + toybox).

set -u

JAR=dns-sinkhole.jar
# Matches the blocker's java command line only. The bare jar name would also
# match a command that mentions the file, such as wget -O dns-sinkhole.jar.
PROCESS='[-]jar [^ ]*dns-sinkhole[.]jar'
DB=data/sinkhole.mv.db
STOP_WAIT_SECONDS=20

fail() {
    echo "$1"
    exit "$2"
}

# Prints the pids of blockers whose working folder is $1. pgrep alone can't
# tell an old clone from the install folder, because both run dns-sinkhole.jar.
pids_in() {
    for pid in $(pgrep -f "$PROCESS" 2>/dev/null); do
        if [ "$(readlink "/proc/$pid/cwd" 2>/dev/null)" = "$1" ]; then echo "$pid"; fi
    done
}

# H2 locks its file while the blocker runs, and a copy taken then can be
# corrupt. SIGTERM first so the query log is flushed.
stop_blocker_in() {
    pids=$(pids_in "$1")
    [ -n "$pids" ] || return 0
    echo "Stopping the blocker running from $1"
    # shellcheck disable=SC2086
    kill $pids 2>/dev/null
    i=0
    while [ -n "$(pids_in "$1")" ] && [ "$i" -lt "$STOP_WAIT_SECONDS" ]; do
        sleep 1
        i=$((i + 1))
    done
    pids=$(pids_in "$1")
    if [ -n "$pids" ]; then
        # shellcheck disable=SC2086
        kill -9 $pids 2>/dev/null
        sleep 1
    fi
    [ -z "$(pids_in "$1")" ] || fail "Couldn't stop the blocker running from $1. Nothing was copied." 4
}

# Copies $from/$1 to $to/$2 (default: the same path) unless that already
# exists. Writes to a temporary name first, so a failed copy never leaves half
# a file behind.
copy_if_missing() {
    src=$1
    dest=${2:-$1}
    [ -e "$from/$src" ] || return 0
    if [ -e "$to/$dest" ]; then
        echo "Kept $dest, the install folder already has one"
        return 0
    fi
    if ! { mkdir -p "$(dirname "$to/$dest")" &&
        cp -p "$from/$src" "$to/$dest.migrating" &&
        mv -f "$to/$dest.migrating" "$to/$dest"; }; then
        rm -f "$to/$dest.migrating"
        fail "Couldn't copy $src into $to" 5
    fi
    echo "Copied $src"
}

# Every regular file under folder $1 of the old clone.
copy_folder() {
    [ -d "$from/$1" ] || return 0
    (cd "$from" && find "$1" -type f) | while IFS= read -r file; do
        copy_if_missing "$file"
    done || exit 5
}

# H2 keeps the user and password inside the database file, so the copied
# database only opens with the clone's .env, or with none if the clone had
# none. The install folder's own .env is kept next to it in case it held other
# settings. Never print .env: it holds the database password.
copy_env() {
    if [ -f "$to/.env" ] && ! { [ -f "$from/.env" ] && cmp -s "$from/.env" "$to/.env"; }; then
        mv -f "$to/.env" "$to/.env.before-migration" || fail "Couldn't move $to/.env aside" 5
        echo "Moved the install folder's own .env to .env.before-migration"
    fi
    [ -f "$from/.env" ] || return 0
    copy_if_missing .env
    chmod 600 "$to/.env"
    if grep -qF "$from" "$to/.env"; then
        echo "Warning: .env still names a path inside $from. Edit it, or the new install keeps using files from the old clone."
    fi
}

if [ "$(id -u)" != 0 ]; then
    fail "Run this as root: su -c \"sh $0\"" 1
fi

script_dir=$(cd "$(dirname "$0")" && pwd -P)
from=$(cd "${1:-$script_dir/..}" 2>/dev/null && pwd -P) || fail "Old clone not found: ${1:-}" 2
to=${2:-/data/data/com.termux/files/home/rootadblocker}
to=${to%/}

[ -f "$from/$DB" ] || fail "There's no database in $from/data, so there are no rules to carry over." 2

# Root creates every file below, so they get handed to the owner of the
# install folder, or of its parent if root has to create it.
if [ -d "$to" ]; then
    owner=$(stat -c %u:%g "$to")
else
    owner=$(stat -c %u:%g "$(dirname "$to")" 2>/dev/null) || fail "Folder not found: $(dirname "$to")" 2
fi
mkdir -p "$to/data" || fail "Couldn't create $to" 2
to=$(cd "$to" && pwd -P)
[ "$from" != "$to" ] || fail "The old clone and the install folder are the same folder: $to" 2

# A second run, or a run after the new install already started once, must not
# replace rules that are already there.
if [ -e "$to/$DB" ]; then
    fail "The install folder already has a database, so nothing was copied. To replace it, stop blocking, move $to/$DB away, and run this again." 3
fi

stop_blocker_in "$from"

copy_env
copy_folder config
copy_folder blocklist
copy_if_missing "target/$JAR" "$JAR"
copy_if_missing data/installed-release
# The database goes last: its presence is what marks the migration as done.
copy_if_missing "$DB"

if ! chown -R "$owner" "$to"; then
    echo "Warning: couldn't hand $to to the Termux user, so Termux may not be able to edit it. Run: su -c \"chown -R $owner $to\""
fi

echo "Done. Your rules are in $to now. $from keeps its own copy, so you can go back to it."
