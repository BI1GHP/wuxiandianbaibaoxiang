#!/bin/bash
# 卫星数据定时更新：TLE（CelesTrak）+ 频率资料（SatNOGS），每小时一次
set -u
V=/opt/sat/vendor
LOG=/var/log/sat-data.log
TMP=$(mktemp -d /tmp/satdata.XXXXXX)
trap 'rm -rf "$TMP"' EXIT

log() { echo "$(date '+%F %T') $*" >> "$LOG"; }

tle_n=0
st_n=0
freq_n=0
tle_ok=0
st_ok=0
freq_ok=0

# 1) CelesTrak amateur 组（业余卫星）
if curl -sS -m 60 --retry 1 -o "$TMP/amateur.tle" \
    'https://celestrak.org/NORAD/elements/gp.php?GROUP=amateur&FORMAT=tle'; then
    tle_n=$(grep -c '^1 ' "$TMP/amateur.tle" 2>/dev/null || echo 0)
    if [ "$tle_n" -ge 20 ]; then
        install -m 644 -o www -g www "$TMP/amateur.tle" "$V/amateur.tle"
        tle_ok=1
    fi
fi

# 2) CelesTrak stations 组（空间站 / ISS）
if curl -sS -m 60 --retry 1 -o "$TMP/stations.tle" \
    'https://celestrak.org/NORAD/elements/gp.php?GROUP=stations&FORMAT=tle'; then
    st_n=$(grep -c '^1 ' "$TMP/stations.tle" 2>/dev/null || echo 0)
    if [ "$st_n" -ge 1 ]; then
        install -m 644 -o www -g www "$TMP/stations.tle" "$V/stations.tle"
        st_ok=1
    fi
fi

# 3) 频率资料（SatNOGS 发射机数据库，约 4MB，慢但每小时一次可接受）
if curl -sS -m 300 --retry 2 -o "$TMP/sn.json" \
    'https://db.satnogs.org/api/transmitters/?format=json'; then
    if python3 /opt/sat/gen_freq.py "$TMP/sn.json" \
        "$V/amateur.tle,$V/stations.tle" "$TMP/freq.json" > "$TMP/freq_count" 2>>"$LOG"; then
        freq_n=$(cat "$TMP/freq_count" 2>/dev/null || echo 0)
        if [ -s "$TMP/freq.json" ] && [ "$freq_n" -ge 300 ]; then
            install -m 644 -o www -g www "$TMP/freq.json" "$V/frequencies.json"
            freq_ok=1
        fi
    fi
fi

# 4) 元信息：供页面显示更新时间
TLE_AT=""
if [ "$tle_ok" = "1" ]; then TLE_AT=$(date -Iseconds); fi
cat > "$TMP/meta.json" <<EOF
{"tleAt":"$([ -n "$TLE_AT" ] && echo "$TLE_AT" || echo "")","tleCount":$tle_n,"stationCount":$st_n,"freqAt":"$([ "$freq_ok" = "1" ] && date -Iseconds || echo "")","freqCount":$freq_n}
EOF
if [ "$tle_ok" = "1" ] || [ "$freq_ok" = "1" ]; then
    install -m 644 -o www -g www "$TMP/meta.json" "$V/update-meta.json"
fi

log "tle_ok=$tle_ok($tle_n) stations_ok=$st_ok($st_n) freq_ok=$freq_ok($freq_n)"
