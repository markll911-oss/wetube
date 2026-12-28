#!/bin/bash
# Run every 5 minutes by wetube-update.timer. Installs the version named in tv/version.json on GitHub when it is newer
# than the one here, but not while somebody is watching, and goes back to the old one if the new one doesn't start.
set -euo pipefail

app="${WETUBE_APP:-/opt/wetube}"
repo=markll911-oss/wetube
branch="${WETUBE_BRANCH:-main}"
exec 9>/run/wetube-update.lock
flock -n 9 || exit 0

field() { sed -n "s/.*\"$1\" *: *\"\{0,1\}\([^\",}]*\).*/\1/p" <<<"$info" | head -1; }
healthy() {
  for _ in $(seq 1 45); do
    if curl -fs -o /dev/null --max-time 5 http://localhost:8787/; then return 0; fi
    sleep 2
  done
  return 1
}

# Stopped halfway through a swap (power cut): put the old one back.
if [ ! -d "$app/lib" ] && [ -d "$app/lib.old" ]; then mv "$app/lib.old" "$app/lib"; systemctl restart wetube; fi

# The API answers at once; the plain address may be some minutes behind.
info="$(curl -fsS --max-time 20 -H 'Accept: application/vnd.github.raw+json' "https://api.github.com/repos/$repo/contents/tv/version.json?ref=$branch" 2>/dev/null \
  || curl -fsS --max-time 20 "https://raw.githubusercontent.com/$repo/$branch/tv/version.json" 2>/dev/null)" || exit 0
new="$(field version)"; name="$(field file)"; sum="$(field sha256)"
have="$(cat "$app/VERSION")"
[[ "$new" =~ ^[0-9]+$ && "$sum" =~ ^[0-9a-f]{64}$ && "$name" =~ ^wetube-tv-[0-9]+\.tar\.gz$ ]] || { echo "version.json is not readable"; exit 1; }
[ "$new" -gt "$have" ] || exit 0
[ "$(cat "$app/skip" 2>/dev/null || true)" != "$sum" ] || exit 0

# Fetched once, then kept until nobody is watching.
file="$app/new-$sum.tar.gz"
if [ ! -f "$file" ]; then
  rm -f "$app"/new-*
  echo "Fetching version $new"
  curl -fsSL --max-time 900 -o "$file.part" "https://raw.githubusercontent.com/$repo/$branch/releases/$name"
  sha256sum -c --quiet <<<"$sum  $file.part" || { rm -f "$file.part"; echo "The download is damaged; trying again later."; exit 1; }
  mv "$file.part" "$file"
fi

# Watching: the TV says every minute in the log that it plays, and video leaves this machine.
if [ -n "$(find "$app/wetube-log.txt" -mmin -3 2>/dev/null)" ] && tail -n 3 "$app/wetube-log.txt" | grep -q ' tv: '; then echo "Version $new waits: the TV is in use."; exit 0; fi
sent() { systemctl show wetube -p IPEgressBytes --value; }
a="$(sent)"; sleep "${WETUBE_WATCH:-40}"; b="$(sent)"
if [[ "$a" =~ ^[0-9]{1,18}$ && "$b" =~ ^[0-9]{1,18}$ ]] && [ $((b - a)) -gt 1000000 ]; then echo "Version $new waits: a video is playing."; exit 0; fi

echo "Installing version $new"
rm -rf "$app/lib.new" "$app/unpack"
mkdir "$app/unpack"
tar -xzf "$file" -C "$app/unpack" --no-same-owner --no-same-permissions lib
[ -f "$app/unpack/lib/wetube-tv.jar" ] || { echo "$sum" > "$app/skip"; rm -rf "$app/unpack" "$file"; echo "The package has no WeTube in it."; exit 1; }
mv "$app/unpack/lib" "$app/lib.new"; rmdir "$app/unpack"
chmod -R a+rX "$app/lib.new"
sync
systemctl stop wetube
rm -rf "$app/lib.old"
mv "$app/lib" "$app/lib.old"
mv "$app/lib.new" "$app/lib"
systemctl start wetube
if healthy; then
  echo "$new" > "$app/VERSION"
  rm -rf "$app/lib.old" "$file"
  echo "Version $new is running."
else
  echo "Version $new does not start; going back to $have."
  echo "$sum" > "$app/skip"
  systemctl stop wetube
  rm -rf "$app/lib"
  mv "$app/lib.old" "$app/lib"
  rm -f "$file"
  systemctl start wetube
  exit 1
fi
