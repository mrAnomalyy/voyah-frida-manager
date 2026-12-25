#!/system/bin/sh
# /data/local/tmp/boot-hooks.d/60-voyahmods.sh
# Auto-start VoyahMods supervisor and fridamgrd root daemon on vehicle boot.
# Never uses `exec` so both services start independently.

SAFE_MODE_FLAG="/data/local/tmp/voyah_safe_mode"
SUPERVISOR_DISABLE="/data/local/tmp/voyahmods.disable"
GLOBAL_DISABLE="/data/local/voyahmods/disable"
DAEMON_DISABLE="/data/local/tmp/fridamgrd.disable"

SUPERVISOR_SCRIPT="/data/local/voyahmods/supervisor.sh"
DAEMON_JAR="/data/local/voyahmods/fridamgrd.jar"
STATE_DIR="/data/local/tmp/voyahmods_state"
SUPERVISOR_PID_FILE="$STATE_DIR/supervisor.pid"
DAEMON_PID_FILE="$STATE_DIR/fridamgrd.pid"
DAEMON_LOG="$STATE_DIR/fridamgrd.log"
MAX_LOG_BYTES=262144

# Read-only safe mode check (never create voyah_safe_mode)
if [ -f "$SAFE_MODE_FLAG" ]; then
    exit 0
fi

mkdir -p "$STATE_DIR" 2>/dev/null

# Keep manager app out of Doze idle restrictions
dumpsys deviceidle whitelist +dev.anomalyy.fridahookmanager >/dev/null 2>&1 || true

# 1. Start supervisor.sh independently (respects voyahmods.disable / voyahmods/disable)
if [ ! -f "$SUPERVISOR_DISABLE" ] && [ ! -f "$GLOBAL_DISABLE" ] && [ -f "$SUPERVISOR_SCRIPT" ]; then
    _sup_running=0
    if [ -f "$SUPERVISOR_PID_FILE" ]; then
        _old_sup=$(cat "$SUPERVISOR_PID_FILE" 2>/dev/null)
        if [ -n "$_old_sup" ] && kill -0 "$_old_sup" 2>/dev/null; then
            _sup_running=1
        fi
    fi
    if [ "$_sup_running" -eq 0 ]; then
        setsid sh -p -c '
            echo $$ > /acct/cgroup.procs 2>/dev/null
            echo $$ > /acct/tasks 2>/dev/null
            exec sh -p /data/local/voyahmods/supervisor.sh
        ' </dev/null >/dev/null 2>&1 &
    fi
fi

# 2. Start fridamgrd watchdog independently (respects fridamgrd.disable only)
if [ ! -f "$DAEMON_DISABLE" ] && [ -f "$DAEMON_JAR" ]; then
    # Single-instance guard (match process NAME, never script ARGS)
    if ps -A -o NAME 2>/dev/null | grep -qx 'fridamgrd'; then
        exit 0
    fi
    if [ -f "$DAEMON_PID_FILE" ]; then
        _old_pid=$(cat "$DAEMON_PID_FILE" 2>/dev/null)
        if [ -n "$_old_pid" ] && kill -0 "$_old_pid" 2>/dev/null; then
            exit 0
        fi
    fi

    # Copytruncate log trim before launch
    if [ -f "$DAEMON_LOG" ]; then
        _sz=$(wc -c < "$DAEMON_LOG" 2>/dev/null)
        if [ -n "$_sz" ] && [ "$_sz" -gt "$MAX_LOG_BYTES" ] 2>/dev/null; then
            tail -c 65536 "$DAEMON_LOG" > "${DAEMON_LOG}.trim" 2>/dev/null && cat "${DAEMON_LOG}.trim" > "$DAEMON_LOG" && rm -f "${DAEMON_LOG}.trim"
        fi
    fi

    setsid sh -p -c '
        SAFE_MODE_FLAG="/data/local/tmp/voyah_safe_mode"
        DAEMON_DISABLE="/data/local/tmp/fridamgrd.disable"
        DAEMON_JAR="/data/local/voyahmods/fridamgrd.jar"
        STATE_DIR="/data/local/tmp/voyahmods_state"
        DAEMON_PID_FILE="$STATE_DIR/fridamgrd.pid"
        DAEMON_LOG="$STATE_DIR/fridamgrd.log"
        MAX_LOG_BYTES=262144
        RAPID_FAILS=0

        # Detach from adbd cgroup so disabling USB debugging does not kill the daemon
        echo $$ > /acct/cgroup.procs 2>/dev/null
        echo $$ > /acct/tasks 2>/dev/null
        echo -800 > /proc/self/oom_score_adj 2>/dev/null

        echo $$ > "$DAEMON_PID_FILE"

        while true; do
            if [ -f "$SAFE_MODE_FLAG" ] || [ -f "$DAEMON_DISABLE" ]; then
                rm -f "$DAEMON_PID_FILE"
                exit 0
            fi
            if [ ! -f "$DAEMON_JAR" ]; then
                sleep 3
                continue
            fi

            # Copytruncate rotation
            if [ -f "$DAEMON_LOG" ]; then
                _sz=$(wc -c < "$DAEMON_LOG" 2>/dev/null)
                if [ -n "$_sz" ] && [ "$_sz" -gt "$MAX_LOG_BYTES" ] 2>/dev/null; then
                    tail -c 65536 "$DAEMON_LOG" > "${DAEMON_LOG}.trim" 2>/dev/null && cat "${DAEMON_LOG}.trim" > "$DAEMON_LOG" && rm -f "${DAEMON_LOG}.trim"
                fi
            fi

            START_UP=$(cut -d. -f1 /proc/uptime 2>/dev/null || echo 0)
            echo "[$(date "+%Y-%m-%d %H:%M:%S")] Starting fridamgrd..." >> "$DAEMON_LOG"
            ANDROID_NO_USE_FWMARK_CLIENT=1 CLASSPATH="$DAEMON_JAR" /system/bin/app_process /data/local/voyahmods --nice-name=fridamgrd dev.anomalyy.fridamgrd.FridaMgrDaemon >> "$DAEMON_LOG" 2>&1
            RC=$?
            END_UP=$(cut -d. -f1 /proc/uptime 2>/dev/null || echo 0)
            echo "[$(date "+%Y-%m-%d %H:%M:%S")] fridamgrd exited with code $RC" >> "$DAEMON_LOG"

            if [ "$RC" -eq 0 ]; then
                if [ -f "$SAFE_MODE_FLAG" ] || [ -f "$DAEMON_DISABLE" ]; then
                    rm -f "$DAEMON_PID_FILE"
                    exit 0
                fi
            fi

            ELAPSED=$((END_UP - START_UP))
            if [ "$ELAPSED" -ge 0 ] && [ "$ELAPSED" -lt 10 ]; then
                RAPID_FAILS=$((RAPID_FAILS + 1))
            else
                RAPID_FAILS=0
            fi

            if [ "$RAPID_FAILS" -ge 8 ]; then
                echo "[$(date "+%Y-%m-%d %H:%M:%S")] Circuit breaker tripped: too many rapid exits ($RAPID_FAILS), halting fridamgrd" >> "$DAEMON_LOG"
                rm -f "$DAEMON_PID_FILE"
                exit 0
            fi

            if [ "$RAPID_FAILS" -le 2 ]; then
                SLEEP_SECS=2
            elif [ "$RAPID_FAILS" -le 4 ]; then
                SLEEP_SECS=5
            elif [ "$RAPID_FAILS" -le 6 ]; then
                SLEEP_SECS=10
            else
                SLEEP_SECS=30
            fi
            sleep "$SLEEP_SECS"
        done
    ' </dev/null >/dev/null 2>&1 &
fi
