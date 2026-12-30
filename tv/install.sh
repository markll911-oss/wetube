#!/bin/bash
# Installs WeTube TV on a Raspberry Pi (or any Debian machine) and keeps it running.
# It then looks for a new version on GitHub every 5 minutes (update.sh). The library on this machine is always kept.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
if [ "$(id -u)" -ne 0 ]; then exec sudo bash "$here/install.sh" "$@"; fi

app=/opt/wetube
data=/var/lib/wetube/WeTube-TV
[ -f "$here/lib/wetube-tv.jar" ] && [ -f "$here/VERSION" ] && [ -f "$here/update.sh" ] || { echo "Some files are missing next to install.sh. Extract the whole ZIP file and try again."; exit 1; }

java_version() { java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1; }
echo "1/4 Installing Java (a few minutes the first time)..."
if [ "$(java_version || true)" = "" ] || [ "$(java_version)" -lt 21 ]; then
  apt-get update -qq
  if ! apt-cache show openjdk-21-jre-headless >/dev/null 2>&1; then
    echo "This system is too old: WeTube needs Java 21."
    echo "Write the card again and choose the newest Raspberry Pi OS Lite (64-bit), not the Legacy one."
    exit 1
  fi
  DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-21-jre-headless >/dev/null
fi
java="$(command -v java)"
[ "$(java_version)" -ge 21 ] || java="$(ls /usr/lib/jvm/java-21-openjdk-*/bin/java | head -1)"
command -v curl >/dev/null || DEBIAN_FRONTEND=noninteractive apt-get install -y -qq curl >/dev/null

echo "2/4 Copying WeTube..."
id wetube >/dev/null 2>&1 || useradd --system --home-dir /var/lib/wetube --shell /usr/sbin/nologin wetube
systemctl stop wetube-update.timer wetube 2>/dev/null || true
mkdir -p "$app" "$data"
rm -rf "$app/lib.new"
cp -r "$here/lib" "$app/lib.new"
rm -rf "$app/lib"
mv "$app/lib.new" "$app/lib"
cp "$here/VERSION" "$app/VERSION"
rm -f "$app/skip"
install -m 755 "$here/update.sh" "$app/update.sh"
if [ -d "$here/data" ] && [ ! -f "$data/library.json" ]; then
  cp -r "$here/data/." "$data/"
  echo "    Subscriptions, lists and history copied from the computer."
fi
# The copied settings hold the TV's pairing keys: only WeTube may read them.
chown -R wetube:wetube /var/lib/wetube
# The program itself belongs to root, so WeTube cannot change it. It only writes its log.
chown -R root:root "$app"
touch "$app/wetube-log.txt"
chown wetube:wetube "$app/wetube-log.txt"
chmod 700 /var/lib/wetube

echo "3/4 Setting it to start with the power..."
cat > /etc/systemd/system/wetube.service <<UNIT
[Unit]
Description=WeTube TV
Wants=network-online.target
After=network-online.target
StartLimitIntervalSec=0

[Service]
User=wetube
WorkingDirectory=/opt/wetube
Environment=APPDATA=/var/lib/wetube
# Without it Java cannot open files with Arabic names.
Environment=LC_ALL=C.UTF-8
ExecStart=$java -Xmx384m -XX:+UseSerialGC -Djava.awt.headless=true -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp /opt/wetube/lib/* com.wetube.tv.MainKt quiet
AmbientCapabilities=CAP_NET_BIND_SERVICE
NoNewPrivileges=true
IPAccounting=yes
Restart=always
RestartSec=5
# Java ends with 143 when it is asked to stop.
SuccessExitStatus=143

[Install]
WantedBy=multi-user.target
UNIT
cat > /etc/systemd/system/wetube-update.service <<'UNIT'
[Unit]
Description=Look for a new WeTube TV
Wants=network-online.target
After=network-online.target

[Service]
Type=oneshot
ExecStart=/opt/wetube/update.sh
UNIT
cat > /etc/systemd/system/wetube-update.timer <<'UNIT'
[Unit]
Description=Look for a new WeTube TV every 5 minutes

[Timer]
OnBootSec=1min
OnUnitActiveSec=5min
AccuracySec=10s

[Install]
WantedBy=timers.target
UNIT
systemctl daemon-reload
systemctl enable -q wetube wetube-update.timer
systemctl restart wetube

echo "4/4 Checking..."
for _ in $(seq 1 45); do
  if curl -fs -o /dev/null http://localhost:8787/; then
    rm -rf "$here/data"
    systemctl start wetube-update.timer
    echo
    echo "WeTube is running: http://$(hostname -I | awk '{print $1}'):8787"
    echo "New versions install themselves."
    exit 0
  fi
  sleep 2
done
echo "WeTube did not start. Send these lines to Claude:"
journalctl -u wetube -n 30 --no-pager || true
exit 1
