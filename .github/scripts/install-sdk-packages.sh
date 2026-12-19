#!/usr/bin/env bash
# Install SDK packages, trying again: a download now and then arrives broken ("Error on ZipFile
# unknown archive").

set -euo pipefail

[ "$#" -gt 0 ] || { echo "usage: $0 <package>..." >&2; exit 2; }

for attempt in 1 2 3; do
    if "${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager" --install "$@" > /dev/null; then
        echo "installed $*"
        exit 0
    fi
    echo "attempt ${attempt} to install $* failed"
    [ "$attempt" = 3 ] || sleep $((attempt * 10))
done
echo "::error::could not install $*"
exit 1
