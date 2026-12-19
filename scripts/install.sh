#!/bin/sh
# Sets up RootAdBlocker in Termux in one go, for the app, the terminal or both:
#
#   curl -fsSL https://raw.githubusercontent.com/Daniel3886/RootAdBlocker/main/scripts/install.sh | sh
#
# Installs Java if it's missing, makes ~/rootadblocker with a blocklist,
# installs the rootadblocker command, and installs the latest release.
# Running it again keeps your blocklist and settings, and updates the command.
#
# Run it as the Termux user, not with su, so the folder stays editable from
# Termux. It asks Magisk for root only to install the release.

set -eu

# Everything is inside main, so sh has read the whole script before anything
# runs, even when it arrives through a pipe. Commands that could read input
# get /dev/null, so they can't eat the rest of the piped script.
main() {
    if [ "$(id -u)" = 0 ]; then
        echo "Run this in Termux without su, so the files belong to Termux."
        exit 1
    fi
    ref=${ROOTADBLOCKER_REF:-main}
    source=${ROOTADBLOCKER_SOURCE:-https://raw.githubusercontent.com/Daniel3886/RootAdBlocker/$ref/scripts}
    blocklist=${ROOTADBLOCKER_BLOCKLIST:-https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts}
    folder=${ROOTADBLOCKER_HOME:-$HOME/rootadblocker}

    if ! command -v java > /dev/null; then
        echo "Installing Java"
        pkg install -y openjdk-17 < /dev/null
    fi

    mkdir -p "$folder/blocklist" "$folder/data" "$folder/bin"
    if [ -z "$(ls -A "$folder/blocklist")" ]; then
        echo "Downloading a blocklist"
        download "$blocklist" "$folder/blocklist/hosts.txt"
    fi

    echo "Installing the rootadblocker command"
    for file in rootadblocker backend.sh; do
        download "$source/$file" "$folder/bin/$file"
    done
    chmod +x "$folder/bin/rootadblocker"
    ln -sf "$folder/bin/rootadblocker" "$PREFIX/bin/rootadblocker"

    echo "Installing the latest release. Approve root when Magisk asks."
    ROOTADBLOCKER_HOME=$folder "$folder/bin/rootadblocker" update < /dev/null

    echo "Done. Start blocking in the RootAdBlocker app, or run: rootadblocker start"
}

# Downloads $1 to $2 through a temporary name, so a failed download never
# leaves half a file behind.
download() {
    if ! curl -fsSL -o "$2.part" "$1"; then
        rm -f "$2.part"
        echo "Couldn't download $1. If curl says a library is missing, run: yes | pkg upgrade"
        exit 1
    fi
    mv -f "$2.part" "$2"
}

main "$@"
