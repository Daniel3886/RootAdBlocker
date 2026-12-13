# Shell functions the app loads into its root shell (libsu) to control the
# backend. The app calls each one in a subshell, e.g. ( rab_start '/path' ),
# so they must stay POSIX sh: Android's /system/bin/sh is mksh, not bash.

RAB_TERMUX=/data/data/com.termux/files
RAB_JAR=dns-sinkhole.jar
RAB_LOG=data/backend.log
RAB_LOG_MAX_BYTES=1048576

# The root shell has Android's environment, not Termux's. run-android.sh and
# the java it finds need Termux's PATH and folders.
rab_env() {
    export PREFIX="$RAB_TERMUX/usr"
    export HOME="$RAB_TERMUX/home"
    export TMPDIR="$PREFIX/tmp"
    export PATH="$PREFIX/bin:/system/bin:/system/xbin"
}

rab_pids() {
    pgrep -f "$RAB_JAR" 2>/dev/null
}

# Prints "running" if any backend process exists, else "stopped".
rab_status() {
    rab_env
    if [ -n "$(rab_pids)" ]; then echo running; else echo stopped; fi
}

# $1: repository folder on the device (the one holding run-android.sh).
rab_start() {
    rab_env
    cd "$1" 2>/dev/null || { echo "Folder not found: $1"; return 2; }
    [ -f run-android.sh ] || { echo "run-android.sh not found in $1. Clone the project into this folder first."; return 2; }
    [ -f "target/$RAB_JAR" ] || {
        echo "Nothing is installed in the install folder yet. Open Settings and tap Update to install the latest release."
        return 3
    }
    [ -x "$PREFIX/bin/bash" ] || { echo "Termux bash not found at $PREFIX/bin/bash"; return 4; }
    if [ -n "$(rab_pids)" ]; then echo "Already running"; return 0; fi

    mkdir -p data
    if [ -f "$RAB_LOG" ] && [ "$(wc -c < "$RAB_LOG")" -gt "$RAB_LOG_MAX_BYTES" ]; then
        mv -f "$RAB_LOG" "$RAB_LOG.1"
    fi
    echo "=== Started from the app at $(date) ===" >> "$RAB_LOG"
    # Redirect every stream so the root shell doesn't wait on the child, and
    # nohup so it survives the app closing.
    nohup "$PREFIX/bin/bash" ./run-android.sh < /dev/null >> "$RAB_LOG" 2>&1 &
    echo "Started"
}

# Sends SIGTERM so Spring flushes the query log, then SIGKILL after 20 s.
rab_stop() {
    rab_env
    if [ -z "$(rab_pids)" ]; then echo "Not running"; return 0; fi
    pkill -f "$RAB_JAR"
    i=0
    while [ -n "$(rab_pids)" ] && [ "$i" -lt 20 ]; do
        sleep 1
        i=$((i + 1))
    done
    if [ -n "$(rab_pids)" ]; then
        pkill -9 -f "$RAB_JAR"
        echo "Force-stopped after 20 s"
    else
        echo "Stopped"
    fi
}

# $1: repository folder, $2: number of lines.
rab_log() {
    [ -f "$1/$RAB_LOG" ] && tail -n "$2" "$1/$RAB_LOG"
    return 0
}

# Prints the release tag that rab_install last put in $1, if any.
rab_installed() {
    [ -f "$1/data/installed-release" ] && cat "$1/data/installed-release"
    return 0
}

# $1: repository folder, $2: a verified jar to install, $3: its release tag.
# Keeps the previous jar as .bak and restarts the backend only if it was running.
rab_install() {
    rab_env
    cd "$1" 2>/dev/null || { echo "Folder not found: $1"; return 2; }
    [ -f "$2" ] || { echo "Downloaded release not found: $2"; return 5; }
    mkdir -p target data
    owner=$(stat -c %u:%g . 2>/dev/null)
    was_running=$(rab_pids)
    if [ -n "$was_running" ]; then rab_stop > /dev/null; fi
    if [ -f "target/$RAB_JAR" ]; then cp -f "target/$RAB_JAR" "target/$RAB_JAR.bak"; fi
    cp -f "$2" "target/$RAB_JAR.new" && mv -f "target/$RAB_JAR.new" "target/$RAB_JAR" || {
        echo "Couldn't copy the release into $1/target"
        return 5
    }
    chmod 644 "target/$RAB_JAR"
    if [ -n "$owner" ]; then chown "$owner" target "target/$RAB_JAR" 2>/dev/null; fi
    echo "$3" > data/installed-release
    if [ -n "$was_running" ]; then rab_start "$1" > /dev/null; fi
    echo "Installed $3"
}

# Prints every folder in the Termux home that holds run-android.sh.
rab_detect() {
    for d in "$RAB_TERMUX"/home/*/; do
        [ -f "${d}run-android.sh" ] && echo "${d%/}"
    done
    return 0
}
