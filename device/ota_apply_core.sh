#!/system/bin/sh
# /data/local/voyahmods/ota_apply_core.sh
# Detached atomic core updater with automatic backup & rollback.
# Usage: sh ota_apply_core.sh [staging_dir] [new_version]

STAGING_DIR="${1:-/data/local/voyahmods/ota/core}"
NEW_VERSION="${2:-}"
BASE_DIR="/data/local/voyahmods"
BOOT_HOOK="/data/local/tmp/boot-hooks.d/60-voyahmods.sh"
STATE_DIR="/data/local/tmp/voyahmods_state"
LOG_FILE="$STATE_DIR/fridamgrd.log"
APPLY_LIST="$STAGING_DIR/apply.list"
APPLIED_LIST="$STAGING_DIR/applied.list"
VERSION_FILE="$BASE_DIR/core.version"

log_msg() {
    echo "[$(date "+%Y-%m-%d %H:%M:%S")] [ota-apply-core] $1" >> "$LOG_FILE"
}

is_allowed_dest() {
    case "$1" in
        "$BASE_DIR/"*|"$BOOT_HOOK")
            case "$1" in
                *..*) return 1 ;;
            esac
            return 0
            ;;
        *)
            return 1
            ;;
    esac
}

rollback_all() {
    log_msg "ROLLBACK: Restoring previous core files from .bak"
    if [ -f "$APPLIED_LIST" ]; then
        while IFS='|' read -r _src _dest _mode; do
            [ -n "$_dest" ] || continue
            if [ -f "${_dest}.bak" ]; then
                mv -f "${_dest}.bak" "$_dest" 2>/dev/null
                [ -n "$_mode" ] && chmod "$_mode" "$_dest" 2>/dev/null
                log_msg "ROLLBACK: Restored $_dest"
            fi
        done < "$APPLIED_LIST"
    fi
    if [ -f "${VERSION_FILE}.bak" ]; then
        mv -f "${VERSION_FILE}.bak" "$VERSION_FILE" 2>/dev/null
    fi
    restart_services
}

stop_services() {
    # Stop fridamgrd watchdog and process by PID file
    if [ -f "$STATE_DIR/fridamgrd.pid" ]; then
        _wp=$(cat "$STATE_DIR/fridamgrd.pid" 2>/dev/null)
        [ -n "$_wp" ] && kill "$_wp" 2>/dev/null
    fi
    for _p in $(ps -A -o PID,NAME 2>/dev/null | awk '$2 == "fridamgrd" {print $1}'); do
        kill "$_p" 2>/dev/null
    done

    # Stop supervisor by PID file
    if [ -f "$STATE_DIR/supervisor.pid" ]; then
        _sp=$(cat "$STATE_DIR/supervisor.pid" 2>/dev/null)
        [ -n "$_sp" ] && kill "$_sp" 2>/dev/null
    fi
    sleep 2
}

restart_services() {
    rm -f "$STATE_DIR/fridamgrd.pid" "$STATE_DIR/supervisor.pid"
    if [ -f "$BOOT_HOOK" ]; then
        sh -p "$BOOT_HOOK" >/dev/null 2>&1
    fi
}

check_health() {
    _tries=0
    while [ "$_tries" -lt 10 ]; do
        sleep 2
        _daemon_ok=0
        _sup_ok=0
        if ps -A -o NAME 2>/dev/null | grep -qx 'fridamgrd'; then
            _daemon_ok=1
        fi
        if [ -f "$STATE_DIR/supervisor.pid" ]; then
            _sp=$(cat "$STATE_DIR/supervisor.pid" 2>/dev/null)
            if [ -n "$_sp" ] && kill -0 "$_sp" 2>/dev/null; then
                _sup_ok=1
            fi
        fi
        if [ -f "/data/local/tmp/voyahmods.disable" ] || [ -f "$BASE_DIR/disable" ]; then
            _sup_ok=1
        fi
        if [ "$_daemon_ok" -eq 1 ] && [ "$_sup_ok" -eq 1 ]; then
            return 0
        fi
        _tries=$((_tries + 1))
    done
    return 1
}

mkdir -p "$STATE_DIR" 2>/dev/null

if [ ! -f "$APPLY_LIST" ]; then
    log_msg "ERROR: Missing $APPLY_LIST; aborting."
    exit 1
fi

log_msg "Starting atomic core update (targetVersion=${NEW_VERSION:-unchanged})"
: > "$APPLIED_LIST"

# Wait briefly so caller IPC response flushes before fridamgrd restarts
sleep 2

# 1. Validate all entries first
while IFS='|' read -r _rel _dest _mode; do
    [ -n "$_rel" ] || continue
    case "$_rel" in
        *..*|/*)
            log_msg "ERROR: Invalid staging filename '$_rel'"
            exit 1
            ;;
    esac
    if [ ! -f "$STAGING_DIR/$_rel" ]; then
        log_msg "ERROR: Staged file missing: $STAGING_DIR/$_rel"
        exit 1
    fi
    if ! is_allowed_dest "$_dest"; then
        log_msg "ERROR: Forbidden destination path '$_dest'"
        exit 1
    fi
done < "$APPLY_LIST"

# 2. Backup and atomically swap each file (mv new inode)
while IFS='|' read -r _rel _dest _mode; do
    [ -n "$_rel" ] || continue
    _src="$STAGING_DIR/$_rel"
    _dest_dir=$(dirname "$_dest")
    mkdir -p "$_dest_dir" 2>/dev/null
    if [ -f "$_dest" ]; then
        cp -p "$_dest" "${_dest}.bak" 2>/dev/null || {
            log_msg "ERROR: Failed to backup $_dest"
            rollback_all
            exit 1
        }
    fi
    cp "$_src" "${_dest}.new" 2>/dev/null && mv -f "${_dest}.new" "$_dest" 2>/dev/null || {
        log_msg "ERROR: Failed to swap $_dest"
        rm -f "${_dest}.new"
        rollback_all
        exit 1
    }
    [ -n "$_mode" ] && chmod "$_mode" "$_dest" 2>/dev/null
    echo "${_rel}|${_dest}|${_mode}" >> "$APPLIED_LIST"
    log_msg "Updated $_dest (mode=$_mode)"
done < "$APPLY_LIST"

# 3. Update core.version
if [ -n "$NEW_VERSION" ]; then
    [ -f "$VERSION_FILE" ] && cp -p "$VERSION_FILE" "${VERSION_FILE}.bak" 2>/dev/null
    printf "%s\n" "$NEW_VERSION" > "${VERSION_FILE}.new" && mv -f "${VERSION_FILE}.new" "$VERSION_FILE"
    chmod 644 "$VERSION_FILE" 2>/dev/null
fi

# 4. Restart services and verify health
stop_services
restart_services

if check_health; then
    log_msg "Core update SUCCESS (version=${NEW_VERSION:-unchanged}); cleaning staging dir."
    # Remove backups & staging files after healthy boot
    while IFS='|' read -r _rel _dest _mode; do
        [ -n "$_dest" ] && rm -f "${_dest}.bak"
    done < "$APPLIED_LIST"
    rm -f "${VERSION_FILE}.bak"
    rm -rf "$STAGING_DIR"
    exit 0
else
    log_msg "ERROR: Healthcheck failed after core update! Rolling back."
    rollback_all
    exit 1
fi
