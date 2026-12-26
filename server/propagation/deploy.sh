#!/usr/bin/env bash
# 在服务器上以 root 执行：bash /opt/propagation/deploy.sh
# 幂等：venv / systemd 单元 / 服务重启
set -euo pipefail
BASE=/opt/propagation
SRC="$(cd "$(dirname "$0")" && pwd)"

mkdir -p "$BASE/data"
[ "$SRC" != "$BASE" ] && { cp -f "$SRC/prop_service.py" "$BASE/prop_service.py"; cp -f "$SRC/requirements.txt" "$BASE/requirements.txt"; }

if [ ! -x "$BASE/venv/bin/python" ]; then
  python3 -m venv "$BASE/venv"
fi
"$BASE/venv/bin/pip" install -q -r "$BASE/requirements.txt" \
  -i https://pypi.tuna.tsinghua.edu.cn/simple

cat > /etc/systemd/system/propagation.service <<UNIT
[Unit]
Description=Hama HF propagation service (DVOACAP / VOACAP)
After=network.target

[Service]
Type=simple
WorkingDirectory=/opt/propagation
ExecStart=/opt/propagation/venv/bin/python /opt/propagation/prop_service.py
Restart=always
RestartSec=3
Environment=PROP_HOST=127.0.0.1
Environment=PROP_PORT=8792

[Install]
WantedBy=multi-user.target
UNIT

systemctl daemon-reload
systemctl enable propagation.service >/dev/null 2>&1 || true
systemctl restart propagation.service
sleep 2
systemctl is-active propagation.service
curl -s http://127.0.0.1:8792/api/health
echo
