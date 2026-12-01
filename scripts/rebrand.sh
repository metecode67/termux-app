#!/usr/bin/env bash
# Change the display name of the app, like "NovaShell", everywhere it is defined.
#
# Usage: scripts/rebrand.sh "New Name"
#
# Only the display name changes. The package name stays com.termux, because the bootstrap and
# every package in the Termux repositories are compiled for the /data/data/com.termux/files/usr
# prefix. Changing the package name requires building your own bootstrap and package repository,
# see https://github.com/termux/termux-packages/wiki/Building-packages and the "Forking" section
# of README.md.
set -euo pipefail

if [ $# -ne 1 ] || [ -z "$1" ]; then
    echo "Usage: $0 \"New Name\"" >&2
    exit 2
fi

NEW_NAME="$1"
case "$NEW_NAME" in
    *[\"\&\<\>\\/\|]*) echo "The name must not contain any of: \" & < > \\ / |" >&2; exit 2;;
esac

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CONSTANTS="$ROOT/termux-shared/src/main/java/com/termux/shared/termux/TermuxConstants.java"
OLD_NAME="$(sed -n 's/.*public static final String TERMUX_APP_NAME = "\([^"]*\)".*/\1/p' "$CONSTANTS")"
if [ -z "$OLD_NAME" ]; then
    echo "Could not find the current name in $CONSTANTS" >&2
    exit 1
fi

replace() { # file, sed expression
    sed -i "$2" "$1"
    echo "Updated ${1#"$ROOT"/}"
}

replace "$CONSTANTS" "s|public static final String TERMUX_APP_NAME = \"[^\"]*\"|public static final String TERMUX_APP_NAME = \"$NEW_NAME\"|"
for strings in "$ROOT/app/src/main/res/values/strings.xml" "$ROOT/termux-shared/src/main/res/values/strings.xml"; do
    replace "$strings" "s|<!ENTITY TERMUX_APP_NAME \"[^\"]*\">|<!ENTITY TERMUX_APP_NAME \"$NEW_NAME\">|"
done
replace "$ROOT/app/build.gradle" "s|manifestPlaceholders.TERMUX_APP_NAME = \"[^\"]*\"|manifestPlaceholders.TERMUX_APP_NAME = \"$NEW_NAME\"|"
replace "$ROOT/art/tv-banner.svg" "s|>$OLD_NAME</text>|>$NEW_NAME</text>|"

echo
echo "Renamed \"$OLD_NAME\" to \"$NEW_NAME\"."
echo "Next: regenerate app/src/main/res/drawable/banner.png from art/tv-banner.svg (art/generate-tv-banner.sh),"
echo "update the icon in app/src/main/res/drawable/ic_foreground.xml and art/ if wanted, and rebuild."
