#!/system/bin/sh
# /data/local/voyahmods/supervisor.sh
# Production Master Supervisor for VoyahMods Persistent Frida Hooks

TAG="voyahmods-supervisor"
BASE_DIR="/data/local/voyahmods"
HOOKS_DIR="$BASE_DIR/hooks.d"
RUN_DIR="$BASE_DIR/run.d"
STATE_DIR="/data/local/tmp/voyahmods_state"
SAFE_MODE_FLAG="/data/local/tmp/voyah_safe_mode"
KILLSWITCH="/data/local/tmp/voyahmods.disable"
GLOBAL_KILLSWITCH="$BASE_DIR/disable"
SUPERVISOR_PID_FILE="$STATE_DIR/supervisor.pid"
FRIDA_INJECT="$BASE_DIR/frida-inject-15"
NOSELINUX_SO="$BASE_DIR/libnoselinux.so"
MAX_CRASHES=3
SETTLE_SECONDS=20
MAX_LOG_BYTES=262144
KEEP_LOG_BYTES=65536

mkdir -p "$HOOKS_DIR" "$STATE_DIR"

# Ensure single-instance supervisor
if [ -f "$SUPERVISOR_PID_FILE" ]; then
    _old_pid=$(cat "$SUPERVISOR_PID_FILE" 2>/dev/null)
    if [ -n "$_old_pid" ] && [ "$_old_pid" != "$$" ] && kill -0 "$_old_pid" 2>/dev/null; then
        _old_cmd=$(tr '\0' ' ' < "/proc/$_old_pid/cmdline" 2>/dev/null)
        case "$_old_cmd" in
            *supervisor.sh*)
                exit 0
                ;;
        esac
    fi
fi
echo "$$" > "$SUPERVISOR_PID_FILE"

cleanup_pid() {
    rm -f "$SUPERVISOR_PID_FILE"
}
trap cleanup_pid EXIT INT TERM

# 1. Read-only Safe Mode & Own Killswitch Check
if [ -f "$SAFE_MODE_FLAG" ] || [ -f "$KILLSWITCH" ] || [ -f "$GLOBAL_KILLSWITCH" ]; then
    echo "[$TAG] Safe mode or killswitch file present. Supervisor aborted." >> "$STATE_DIR/supervisor.log"
    exit 0
fi

# 2. Boot Completion Gate
while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ]; do
    if [ -f "$SAFE_MODE_FLAG" ] || [ -f "$KILLSWITCH" ] || [ -f "$GLOBAL_KILLSWITCH" ]; then
        exit 0
    fi
    sleep 3
done
sleep "$SETTLE_SECONDS"

# 3. Ensure Environment
if [ "$(getenforce 2>/dev/null)" != "Permissive" ]; then
    setenforce 0 2>/dev/null
fi
auditctl -r 1 2>/dev/null
export TMPDIR=/data/local/tmp

echo "[$TAG] Supervisor initialized at $(date) (pid=$$)" >> "$STATE_DIR/supervisor.log"

# 4. Helpers
monotonic_sec() {
    cut -d. -f1 /proc/uptime 2>/dev/null || echo 0
}

is_valid_hook_id() {
    case "$1" in
        ""|*[!a-z0-9_-]*)
            return 1
            ;;
    esac
    _len=${#1}
    [ "$_len" -ge 1 ] && [ "$_len" -le 64 ]
}

is_valid_pkg() {
    case "$1" in
        ""|*[!a-zA-Z0-9._]*)
            return 1
            ;;
    esac
    _len=${#1}
    [ "$_len" -ge 3 ] && [ "$_len" -le 128 ]
}

# Copytruncate log rotation (safe for open O_APPEND descriptors)
trim_log() {
    _lf="$1"
    [ -f "$_lf" ] || return 0
    _sz=$(wc -c < "$_lf" 2>/dev/null || echo 0)
    if [ -n "$_sz" ] && [ "$_sz" -gt "$MAX_LOG_BYTES" ] 2>/dev/null; then
        tail -c "$KEEP_LOG_BYTES" "$_lf" > "$_lf.trim" 2>/dev/null && cat "$_lf.trim" > "$_lf" && rm -f "$_lf.trim"
    fi
}

# Stop a managed injector strictly by its PID file (never killall!)
stop_managed_hook() {
    _h="$1"
    _pf="$STATE_DIR/$_h.inj_pid"
    if [ -f "$_pf" ]; then
        _ip=$(cat "$_pf" 2>/dev/null)
        if [ -n "$_ip" ] && [ -d "/proc/$_ip" ]; then
            _comm=$(cat "/proc/$_ip/comm" 2>/dev/null)
            case "$_comm" in
                frida-inject*)
                    echo "[$TAG] Stopping managed hook: $_h (PID $_ip)" >> "$STATE_DIR/supervisor.log"
                    kill "$_ip" 2>/dev/null
                    ;;
            esac
        fi
    fi
    rm -f "$_pf" "$STATE_DIR/$_h.injected_pid" "$STATE_DIR/$_h.inj_time"
}

stop_all_managed_hooks() {
    for _pf in "$STATE_DIR"/*.inj_pid; do
        [ -f "$_pf" ] || continue
        _hn=$(basename "$_pf" .inj_pid)
        stop_managed_hook "$_hn"
    done
}

# Parse /proc/$pid/stat safely after the LAST ')'
# Returns: "<state> <starttime_ticks>"
read_proc_stat() {
    _p="$1"
    _sf="/proc/$_p/stat"
    [ -f "$_sf" ] || return 1
    _after=$(sed 's/.*) //' "$_sf" 2>/dev/null)
    [ -n "$_after" ] || return 1
    # After ") ", field 1 is state, field 20 is starttime (clock ticks since boot)
    echo "$_after" | awk '{print $1 " " $20}'
}

# 5. Health & Safety Checks
is_clean_imminent() {
    _alarm=$(dumpsys alarm 2>/dev/null | grep -A 2 'tag=\*alarm\*:com.voyah.cleanup' | grep -o 'whenElapsed=[^ ]*' | head -n 1)
    _val=$(echo "$_alarm" | cut -d= -f2)
    case "$_val" in
        *m*|*h*|*d*)
            return 1
            ;;
        *s*)
            _sec=$(echo "$_val" | tr -dc '0-9' | head -c 2)
            if [ -n "$_sec" ] && [ "$_sec" -lt 15 ]; then
                return 0
            fi
            return 1
            ;;
        *ms*)
            return 0
            ;;
        *)
            return 1
            ;;
    esac
}

# 6. Supervisor Loop
while true; do
    # Immediate exit if safe mode or own killswitch appears (stop ONLY managed PIDs)
    if [ -f "$SAFE_MODE_FLAG" ] || [ -f "$KILLSWITCH" ] || [ -f "$GLOBAL_KILLSWITCH" ]; then
        echo "[$TAG] Safe mode / killswitch engaged. Stopping managed injectors by PID." >> "$STATE_DIR/supervisor.log"
        stop_all_managed_hooks
        exit 0
    fi

    # Copytruncate rotation for supervisor log
    trim_log "$STATE_DIR/supervisor.log"

    # Clean up any injector whose script was deleted or disabled
    for pid_file in "$STATE_DIR"/*.inj_pid; do
        [ -f "$pid_file" ] || continue
        h_name=$(basename "$pid_file" .inj_pid)
        if ! is_valid_hook_id "$h_name"; then
            stop_managed_hook "$h_name"
            continue
        fi
        if [ ! -f "$HOOKS_DIR/$h_name.js" ] || [ -f "$HOOKS_DIR/$h_name.disabled" ]; then
            stop_managed_hook "$h_name"
        fi
    done

    # Scan drop-in directory
    for script_file in "$HOOKS_DIR"/*.js; do
        [ -f "$script_file" ] || continue
        hook_name=$(basename "$script_file" .js)

        if ! is_valid_hook_id "$hook_name"; then
            echo "[$TAG] Skipping invalid hook filename: $hook_name" >> "$STATE_DIR/supervisor.log"
            continue
        fi

        # Copytruncate rotation for every hook log
        trim_log "$STATE_DIR/$hook_name.log"

        # Check if hook is manually disabled
        if [ -f "$HOOKS_DIR/$hook_name.disabled" ]; then
            continue
        fi

        # Determine and validate target process name (default: com.voyah.car)
        target_file="$HOOKS_DIR/$hook_name.target"
        if [ -f "$target_file" ]; then
            target_pkg=$(tr -d '\r\n ' < "$target_file" 2>/dev/null)
        else
            target_pkg="com.voyah.car"
        fi
        [ -z "$target_pkg" ] && target_pkg="com.voyah.car"
        if ! is_valid_pkg "$target_pkg"; then
            echo "[$TAG] Skipping $hook_name: invalid target package '$target_pkg'" >> "$STATE_DIR/supervisor.log"
            continue
        fi

        # Check Circuit Breaker
        tripped_file="$STATE_DIR/$hook_name.tripped"
        crash_file="$STATE_DIR/$hook_name.crashes"
        if [ -f "$tripped_file" ]; then
            continue
        fi

        # Handle explicit reload flag WITHOUT incrementing crashes
        reload_flag="$STATE_DIR/$hook_name.reload"
        is_reload=0
        if [ -f "$reload_flag" ]; then
            echo "[$TAG] Reload requested for $hook_name; restarting managed injector without crash penalty." >> "$STATE_DIR/supervisor.log"
            stop_managed_hook "$hook_name"
            rm -f "$reload_flag"
            is_reload=1
        fi

        # Resolve Target PID
        target_pid=$(pidof "$target_pkg" 2>/dev/null | cut -d" " -f1)
        if [ -z "$target_pid" ] || [ "$target_pid" -le 0 ] 2>/dev/null; then
            continue
        fi

        # Check if already running for this target PID
        pid_tracker="$STATE_DIR/$hook_name.injected_pid"
        last_pid=$(cat "$pid_tracker" 2>/dev/null || echo 0)

        inj_pid_file="$STATE_DIR/$hook_name.inj_pid"
        last_inj_pid=$(cat "$inj_pid_file" 2>/dev/null || echo 0)

        is_running=0
        if [ "$is_reload" = "0" ] && [ "$last_pid" = "$target_pid" ] && [ "$last_inj_pid" -gt 0 ] 2>/dev/null; then
            if kill -0 "$last_inj_pid" 2>/dev/null; then
                is_running=1
            fi
        fi

        if [ "$is_running" = "0" ]; then
            # Health Check 1: Target process state (must be S or R, not Z, D, or T)
            stat_pair=$(read_proc_stat "$target_pid") || continue
            proc_state=$(echo "$stat_pair" | cut -d' ' -f1)
            start_ticks=$(echo "$stat_pair" | cut -d' ' -f2)
            if [ "$proc_state" != "S" ] && [ "$proc_state" != "R" ]; then
                echo "[$TAG] Skipping $hook_name: target ($target_pkg, PID $target_pid) state is '$proc_state' (not ready)" >> "$STATE_DIR/supervisor.log"
                continue
            fi

            # Health Check 2: Minimum process age (>= 8s monotonic)
            uptime_sec=$(monotonic_sec)
            proc_age=$(( uptime_sec - (start_ticks / 100) ))
            if [ "$proc_age" -lt 8 ]; then
                continue
            fi

            # Health Check 3: Imminent OOM/Clean task (<15s)
            if is_clean_imminent; then
                echo "[$TAG] Postponing $hook_name injection: cleanup cycle is imminent (<15s)" >> "$STATE_DIR/supervisor.log"
                continue
            fi

            crashes=$(cat "$crash_file" 2>/dev/null || echo 0)
            last_inj_time_file="$STATE_DIR/$hook_name.inj_time"
            last_time=$(cat "$last_inj_time_file" 2>/dev/null || echo 0)
            now=$(monotonic_sec)

            if [ "$is_reload" = "0" ]; then
                elapsed=$((now - last_time))
                if [ "$last_time" -gt 0 ] && [ "$elapsed" -ge 0 ] && [ "$elapsed" -lt 15 ]; then
                    crashes=$((crashes + 1))
                    echo "$crashes" > "$crash_file"
                    echo "[$TAG] Warning: $hook_name target ($target_pkg) died in ${elapsed}s (crash $crashes/$MAX_CRASHES)" >> "$STATE_DIR/supervisor.log"

                    if [ "$crashes" -ge "$MAX_CRASHES" ]; then
                        touch "$tripped_file"
                        echo "[$TAG] CRITICAL: Circuit breaker TRIPPED for $hook_name! Stopped auto-injection." >> "$STATE_DIR/supervisor.log"
                        continue
                    fi
                else
                    if [ "$crashes" -gt 0 ]; then
                        echo 0 > "$crash_file"
                    fi
                fi
            fi

            # Ensure SELinux is permissive; NEVER launch frida-inject-15 without libnoselinux.so if Enforcing
            selinux_mode=$(getenforce 2>/dev/null)
            if [ "$selinux_mode" != "Permissive" ]; then
                setenforce 0 2>/dev/null
                selinux_mode=$(getenforce 2>/dev/null)
            fi
            if [ "$selinux_mode" != "Permissive" ] && [ ! -f "$NOSELINUX_SO" ]; then
                echo "[$TAG] ERROR: SELinux is '$selinux_mode' and $NOSELINUX_SO is missing; refusing to inject $hook_name." >> "$STATE_DIR/supervisor.log"
                continue
            fi

            # Prefer generated secure wrapper in run.d/<id>.js (fallback to hooks.d/<id>.js)
            inject_script="$script_file"
            if [ -f "$RUN_DIR/$hook_name.js" ]; then
                inject_script="$RUN_DIR/$hook_name.js"
            fi

            echo "[$TAG] Injecting $hook_name into $target_pkg (PID $target_pid, script=$inject_script)..." >> "$STATE_DIR/supervisor.log"
            echo "$target_pid" > "$pid_tracker"
            echo "$now" > "$last_inj_time_file"

            if [ -f "$NOSELINUX_SO" ] && [ "$selinux_mode" = "Permissive" ]; then
                nohup env TMPDIR=/data/local/tmp LD_PRELOAD="$NOSELINUX_SO" "$FRIDA_INJECT" -p "$target_pid" -s "$inject_script" </dev/null >> "$STATE_DIR/$hook_name.log" 2>&1 &
            else
                nohup env TMPDIR=/data/local/tmp "$FRIDA_INJECT" -p "$target_pid" -s "$inject_script" </dev/null >> "$STATE_DIR/$hook_name.log" 2>&1 &
            fi
            inj_pid=$!
            echo "$inj_pid" > "$inj_pid_file"
        fi
    done

    sleep 5
done
