package cn.deepseek.rumian.data;

/** 数据库 schema v1（阶段 1）。版本唯一来源：DatabaseManager.DATABASE_VERSION。 */
public final class Schema {

    private Schema() {}

    public static final String[] CREATE_ALL = {
            "CREATE TABLE IF NOT EXISTS monthly_quota (" +
                    "month_key TEXT PRIMARY KEY," +
                    "used INTEGER NOT NULL DEFAULT 0," +
                    "limit_count INTEGER NOT NULL DEFAULT 3," +
                    "first_used_at INTEGER," +
                    "updated_at INTEGER NOT NULL" +
                    ")",

            "CREATE TABLE IF NOT EXISTS quota_state (" +
                    "id INTEGER PRIMARY KEY CHECK(id=1)," +
                    "last_confirmed_month TEXT NOT NULL," +
                    "last_wall_ts INTEGER NOT NULL," +
                    "last_elapsed_ms INTEGER NOT NULL," +
                    "last_boot_marker INTEGER," +
                    "boot_token TEXT," +
                    "tz_id TEXT NOT NULL," +
                    "anomaly_count INTEGER NOT NULL DEFAULT 0" +
                    ")",

            "CREATE TABLE IF NOT EXISTS unlock_requests (" +
                    "request_id TEXT PRIMARY KEY," +
                    "state TEXT NOT NULL," +
                    "source TEXT NOT NULL," +
                    "month_key TEXT NOT NULL," +
                    "lock_session_id INTEGER," +
                    "preimage_json TEXT," +
                    "quota_reserved INTEGER NOT NULL DEFAULT 0," +
                    "refunded INTEGER NOT NULL DEFAULT 0," +
                    "fail_reason TEXT," +
                    "phase TEXT NOT NULL DEFAULT 'NONE'," +
                    "crash_point_tag TEXT," +
                    "failed_restore INTEGER NOT NULL DEFAULT 0," +
                    "retry_count INTEGER NOT NULL DEFAULT 0," +
                    "created_at INTEGER NOT NULL," +
                    "reserved_at INTEGER," +
                    "finished_at INTEGER" +
                    ")",

            "CREATE INDEX IF NOT EXISTS idx_requests_state ON unlock_requests(state)",

            "CREATE TABLE IF NOT EXISTS lock_sessions (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "start_ts INTEGER NOT NULL," +
                    "end_ts INTEGER," +
                    "planned_end_ts INTEGER," +
                    "end_reason TEXT," +
                    "boot_id TEXT," +
                    "source TEXT," +
                    "lock_task_id TEXT" +
                    ")",

            "CREATE INDEX IF NOT EXISTS idx_sessions_active ON lock_sessions(end_ts)",

            "CREATE TABLE IF NOT EXISTS audit_log (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "ts INTEGER NOT NULL," +
                    "action TEXT NOT NULL," +
                    "request_id TEXT," +
                    "detail TEXT" +
                    ")",

            "CREATE INDEX IF NOT EXISTS idx_audit_ts ON audit_log(ts)",

            "CREATE TABLE IF NOT EXISTS clock_events (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "ts INTEGER NOT NULL," +
                    "wall_ts INTEGER NOT NULL," +
                    "elapsed_ms INTEGER," +
                    "tz_id TEXT," +
                    "anomaly_type TEXT NOT NULL," +
                    "month_before TEXT," +
                    "month_after TEXT" +
                    ")"
    };
}
