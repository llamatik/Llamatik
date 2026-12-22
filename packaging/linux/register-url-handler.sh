#!/bin/sh
# Registers llamatik:// links with the desktop, for installs that did not do it themselves (the .deb made by
# jpackage cannot: its launcher entry has no URL scheme). The Arch package already does, see packaging/arch.
#
# Usage: register-url-handler.sh [path-to-launcher]      (default: /opt/llamatik/bin/Llamatik)
set -eu

launcher="${1:-/opt/llamatik/bin/Llamatik}"
[ -x "$launcher" ] || { echo "Llamatik launcher not found at $launcher" >&2; exit 1; }

applications="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
mkdir -p "$applications"

sed "s|^Exec=.*|Exec=$launcher %u|" "$(dirname "$0")/llamatik-url-handler.desktop" > "$applications/llamatik-url-handler.desktop"

command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database "$applications" || true
xdg-mime default llamatik-url-handler.desktop x-scheme-handler/llamatik

echo "llamatik:// links now open $launcher"
echo "Check with: xdg-mime query default x-scheme-handler/llamatik"
