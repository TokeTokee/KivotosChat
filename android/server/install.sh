#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
apt-get update
apt-get install -y python3
id kivotos >/dev/null 2>&1 || useradd --system --home /var/lib/kivotos --shell /usr/sbin/nologin kivotos
install -d -m 755 /opt/kivotos
install -d -m 750 -o kivotos -g kivotos /var/lib/kivotos
install -d -m 750 -o root -g kivotos /etc/kivotos
install -m 644 server.py /opt/kivotos/server.py
if [ ! -f /etc/kivotos/config.json ]; then
    python3 configure.py
fi
chown root:kivotos /etc/kivotos/config.json
chmod 640 /etc/kivotos/config.json
cat > /etc/systemd/system/kivotos.service <<'EOF'
[Unit]
Description=KivotosChat private scheduler
After=network-online.target ntfy.service
Wants=network-online.target
[Service]
User=kivotos
Group=kivotos
ExecStart=/usr/bin/python3 /opt/kivotos/server.py
Restart=on-failure
RestartSec=10
UMask=0077
NoNewPrivileges=true
ProtectSystem=strict
ProtectHome=true
ReadWritePaths=/var/lib/kivotos
PrivateTmp=true
[Install]
WantedBy=multi-user.target
EOF
python3 - <<'PY'
from pathlib import Path
p = Path('/etc/nginx/sites-available/kivotos-ntfy')
t = p.read_text()
if 'location /cloud/' not in t:
    marker = '    location / {'
    if t.count(marker) != 1:
        raise SystemExit('Unexpected nginx config; no changes made. Ask for help.')
    Path(str(p) + '.before-cloud').write_text(t)
    t = t.replace(marker, '''    location /cloud/ {
        client_max_body_size 256k;
        proxy_pass http://127.0.0.1:8090;
        proxy_read_timeout 30s;
    }

''' + marker)
marker = '    location /cloud/ {'
for route, rules in {
    'location = /cloud/messaging/onebot': 'return 403;',
    'location /cloud/workshop/': 'client_max_body_size 13m; proxy_pass http://127.0.0.1:8090; proxy_read_timeout 30s;'
}.items():
    if route == 'location /cloud/workshop/':
        import re
        t=re.sub(r'(location /cloud/workshop/\s*\{[^{}]*?client_max_body_size\s+)1m;', r'\g<1>13m;', t)
    if route + ' {' not in t:
        if t.count(marker) != 1:
            raise SystemExit('Unexpected cloud location')
        t = t.replace(marker, '    ' + route + ' { ' + rules + ' }\n' + marker)
if t != p.read_text():
    p.write_text(t)
PY
nginx -t
systemctl daemon-reload
systemctl enable --now kivotos
systemctl restart kivotos
systemctl reload nginx
systemctl status kivotos --no-pager -l
