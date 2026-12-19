# Shell functions the app loads into its root shell (libsu) to control the
# backend. The app calls each one in a subshell, e.g. ( rab_start '/path' ),
# so they must stay POSIX sh: Android's /system/bin/sh is mksh, not bash.

RAB_TERMUX=/data/data/com.termux/files
RAB_JAR=dns-sinkhole.jar
# Matches the blocker's java command line only. The bare jar name would also
# match a command that mentions the file, such as wget -O dns-sinkhole.jar.
RAB_PROCESS='[-]jar [^ ]*dns-sinkhole[.]jar'
RAB_LOG=data/backend.log
RAB_LOG_MAX_BYTES=1048576

# The root shell has Android's environment, not Termux's. Termux's java needs
# Termux's PATH and folders.
rab_env() {
    export PREFIX="$RAB_TERMUX/usr"
    export HOME="$RAB_TERMUX/home"
    export TMPDIR="$PREFIX/tmp"
    export PATH="$PREFIX/bin:/system/bin:/system/xbin"
}

rab_pids() {
    pgrep -f "$RAB_PROCESS" 2>/dev/null
}

# Prints "running" if any backend process exists, else "stopped".
rab_status() {
    rab_env
    if [ -n "$(rab_pids)" ]; then echo running; else echo stopped; fi
}

# Makes $1 belong to the owner of the current folder, so files root creates
# in the install folder stay editable from Termux.
rab_own() {
    owner=$(stat -c %u:%g . 2>/dev/null)
    if [ -n "$owner" ]; then chown "$owner" "$@" 2>/dev/null; fi
    return 0
}

# $1: install folder on the device (the one holding dns-sinkhole.jar).
rab_start() {
    rab_env
    [ -f "$1/$RAB_JAR" ] || {
        echo "Nothing is installed in the install folder yet. Open Settings and tap Update to install the latest release."
        return 3
    }
    cd "$1" || return 2
    [ -x "$PREFIX/bin/java" ] || { echo "Install Java in Termux: pkg install openjdk-17"; return 4; }
    here=$(pwd -P)
    # pgrep finds a copy started from an old clone too. Its working folder
    # tells them apart.
    for pid in $(rab_pids); do
        dir=$(readlink "/proc/$pid/cwd" 2>/dev/null) || continue
        if [ "$dir" != "$here" ]; then
            echo "An older copy is running from $dir, and both can't use port 53. To bring its rules here, open Settings and tap Copy from an old setup. To start without them, tap Stop, then Start again."
            return 6
        fi
    done
    if [ -n "$(rab_pids)" ]; then echo "Already running"; return 0; fi

    mkdir -p data
    rab_own data
    if [ -f "$RAB_LOG" ] && [ "$(wc -c < "$RAB_LOG")" -gt "$RAB_LOG_MAX_BYTES" ]; then
        mv -f "$RAB_LOG" "$RAB_LOG.1"
    fi
    echo "=== Started from the app at $(date) ===" >> "$RAB_LOG"
    # The shell is already root, so java runs directly with no su. Redirect
    # every stream so the root shell doesn't wait on the child, and nohup so it
    # survives the app closing.
    nohup "$PREFIX/bin/java" -jar "$RAB_JAR" --spring.profiles.active=prod < /dev/null >> "$RAB_LOG" 2>&1 &
    echo "Started"
}

# Sends SIGTERM so Spring flushes the query log, then SIGKILL after 20 s.
rab_stop() {
    rab_env
    if [ -z "$(rab_pids)" ]; then echo "Not running"; return 0; fi
    pkill -f "$RAB_PROCESS"
    i=0
    while [ -n "$(rab_pids)" ] && [ "$i" -lt 20 ]; do
        sleep 1
        i=$((i + 1))
    done
    if [ -n "$(rab_pids)" ]; then
        pkill -9 -f "$RAB_PROCESS"
        echo "Force-stopped after 20 s"
    else
        echo "Stopped"
    fi
}

# $1: install folder, $2: number of lines.
rab_log() {
    [ -f "$1/$RAB_LOG" ] && tail -n "$2" "$1/$RAB_LOG"
    return 0
}

# Prints the release tag that rab_install last put in $1, if any.
rab_installed() {
    [ -f "$1/data/installed-release" ] && cat "$1/data/installed-release"
    return 0
}

# $1: install folder, $2: a verified jar to install, $3: its release tag.
# Keeps the previous jar as .bak and restarts the backend only if it was running.
rab_install() {
    rab_env
    # The first Update makes the install folder, so nothing has to be typed
    # in Termux. It gets the owner of the folder it's in, the Termux home.
    if [ ! -d "$1" ]; then
        parent=$(dirname "$1")
        [ -d "$parent" ] || { echo "Folder not found: $parent"; return 2; }
        mkdir -p "$1" && chown "$(stat -c %u:%g "$parent")" "$1"
    fi
    cd "$1" 2>/dev/null || { echo "Folder not found: $1"; return 2; }
    [ -f "$2" ] || { echo "Downloaded release not found: $2"; return 5; }
    mkdir -p data
    rab_own data
    was_running=$(rab_pids)
    if [ -n "$was_running" ]; then rab_stop > /dev/null; fi
    if [ -f "$RAB_JAR" ]; then cp -f "$RAB_JAR" "$RAB_JAR.bak"; fi
    if ! { cp -f "$2" "$RAB_JAR.new" && mv -f "$RAB_JAR.new" "$RAB_JAR"; }; then
        echo "Couldn't copy the release into $1"
        return 5
    fi
    chmod 644 "$RAB_JAR"
    rab_own "$RAB_JAR"
    echo "$3" > data/installed-release
    if [ -n "$was_running" ]; then rab_start "$1" > /dev/null; fi
    echo "Installed $3"
}

# $1: install folder. Prints every other folder in the Termux home with a
# database, such as a clone from before the app, that migrate.sh can copy.
rab_old_setups() {
    here=$(cd "$1" 2>/dev/null && pwd -P)
    for d in "$RAB_TERMUX"/home/*/; do
        d=${d%/}
        [ -f "$d/data/sinkhole.mv.db" ] && [ "$(cd "$d" && pwd -P)" != "$here" ] && echo "$d"
    done
    return 0
}

# Prints every folder in the Termux home that holds dns-sinkhole.jar.
rab_detect() {
    for d in "$RAB_TERMUX"/home/*/; do
        [ -f "${d}$RAB_JAR" ] && echo "${d%/}"
    done
    return 0
}
