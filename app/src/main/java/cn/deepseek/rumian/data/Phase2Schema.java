package cn.deepseek.rumian.data;

/**
 * 阶段二数据库 schema（v2）。只新增表/索引，不修改阶段一旧表。
 * 版本唯一来源仍是 DatabaseManager.DATABASE_VERSION。
 */
public final class Phase2Schema {

    private Phase2Schema() {}

    public static final String[] CREATE_ALL = {
            "CREATE TABLE IF NOT EXISTS sleep_plans (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "name TEXT NOT NULL," +
                    "bed_min INTEGER NOT NULL," +
                    "wake_min INTEGER NOT NULL," +
                    "days_mask INTEGER NOT NULL DEFAULT 127," +
                    "status TEXT NOT NULL DEFAULT 'ACTIVE'," +
                    "is_default INTEGER NOT NULL DEFAULT 0," +
                    "created_ts INTEGER NOT NULL," +
                    "updated_ts INTEGER NOT NULL" +
                    ")",
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_plan_one_default " +
                    "ON sleep_plans(is_default) WHERE is_default=1",
            "CREATE INDEX IF NOT EXISTS idx_plan_status ON sleep_plans(status)",

            "CREATE TABLE IF NOT EXISTS plan_runtime (" +
                    "id INTEGER PRIMARY KEY CHECK(id=1)," +
                    "plan_id INTEGER," +
                    "sleep_date TEXT," +
                    "phase TEXT NOT NULL DEFAULT 'IDLE'," +
                    "planned_bed_ts INTEGER," +
                    "planned_wake_ts INTEGER," +
                    "zone_id TEXT," +
                    "active_plan_session_id INTEGER," +
                    "active_cover_session_id INTEGER," +
                    "active_cover_source TEXT," +
                    "recovery_state TEXT NOT NULL DEFAULT 'NONE'," +
                    "pending_sleep_date TEXT," +
                    "recovery_run_id TEXT," +
                    "suppressed_sleep_date TEXT," +
                    "suppression_reason TEXT," +
                    "last_start_operation_id TEXT," +
                    "last_fire_key TEXT," +
                    "updated_ts INTEGER NOT NULL," +
                    "boot_token TEXT" +
                    ")",

            "CREATE TABLE IF NOT EXISTS sleep_records (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "plan_id INTEGER NOT NULL," +
                    "sleep_date TEXT NOT NULL," +
                    "plan_snapshot_json TEXT," +
                    "planned_bed_ts INTEGER NOT NULL," +
                    "planned_wake_ts INTEGER NOT NULL," +
                    "primary_lock_session_id INTEGER," +
                    "primary_session_source TEXT," +
                    "actual_lock_start_ts INTEGER," +
                    "actual_lock_end_ts INTEGER," +
                    "coverage_ms INTEGER," +
                    "status TEXT NOT NULL DEFAULT 'PENDING'," +
                    "unlock_request_id TEXT," +
                    "recovery_used INTEGER NOT NULL DEFAULT 0," +
                    "anomaly_reason TEXT," +
                    "note TEXT," +
                    "created_ts INTEGER NOT NULL," +
                    "updated_ts INTEGER NOT NULL" +
                    ")",
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_record_plan_date ON sleep_records(plan_id,sleep_date)",
            "CREATE INDEX IF NOT EXISTS idx_record_date ON sleep_records(sleep_date)",
            "CREATE INDEX IF NOT EXISTS idx_record_status ON sleep_records(status)",

            "CREATE TABLE IF NOT EXISTS sleep_record_sessions (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "sleep_record_id INTEGER NOT NULL," +
                    "lock_session_id INTEGER NOT NULL," +
                    "source TEXT NOT NULL," +
                    "start_ts INTEGER NOT NULL," +
                    "end_ts INTEGER," +
                    "created_ts INTEGER NOT NULL," +
                    "updated_ts INTEGER NOT NULL" +
                    ")",
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_srs_record_session " +
                    "ON sleep_record_sessions(sleep_record_id,lock_session_id)",
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_srs_session " +
                    "ON sleep_record_sessions(lock_session_id)",
            "CREATE INDEX IF NOT EXISTS idx_srs_record ON sleep_record_sessions(sleep_record_id)",

            "CREATE TABLE IF NOT EXISTS plan_pause_periods (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "pause_id TEXT NOT NULL UNIQUE," +
                    "plan_id INTEGER NOT NULL," +
                    "pause_from_ts INTEGER NOT NULL," +
                    "resume_ts INTEGER," +
                    "pause_sleep_date TEXT," +
                    "reason TEXT," +
                    "created_ts INTEGER NOT NULL," +
                    "updated_ts INTEGER NOT NULL" +
                    ")",
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_pause_one_open " +
                    "ON plan_pause_periods(plan_id) WHERE resume_ts IS NULL",
            "CREATE INDEX IF NOT EXISTS idx_pause_plan " +
                    "ON plan_pause_periods(plan_id,pause_from_ts,resume_ts)",

            "CREATE TABLE IF NOT EXISTS plan_events (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "event_key TEXT UNIQUE," +
                    "event_type TEXT NOT NULL," +
                    "plan_id INTEGER NOT NULL," +
                    "sleep_date TEXT," +
                    "operation_id TEXT," +
                    "state TEXT NOT NULL DEFAULT 'REGISTERED'," +
                    "claim_token TEXT," +
                    "fencing_token INTEGER NOT NULL DEFAULT 0," +
                    "attempt_count INTEGER NOT NULL DEFAULT 0," +
                    "lease_until INTEGER," +
                    "session_id INTEGER," +
                    "last_error TEXT," +
                    "detail TEXT," +
                    "created_ts INTEGER NOT NULL," +
                    "updated_ts INTEGER NOT NULL" +
                    ")",
            "CREATE INDEX IF NOT EXISTS idx_events_state_lease ON plan_events(state,lease_until)",
            "CREATE INDEX IF NOT EXISTS idx_events_plan_date ON plan_events(plan_id,sleep_date)",
            "CREATE INDEX IF NOT EXISTS idx_events_operation ON plan_events(operation_id)",

            "CREATE TABLE IF NOT EXISTS plan_lock_operations (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "plan_id INTEGER NOT NULL," +
                    "sleep_date TEXT NOT NULL," +
                    "operation_id TEXT NOT NULL," +
                    "state TEXT NOT NULL," +
                    "auth_epoch INTEGER NOT NULL DEFAULT 1," +
                    "revoke_reason TEXT," +
                    "lock_session_id INTEGER," +
                    "service_started_ts INTEGER," +
                    "created_ts INTEGER NOT NULL," +
                    "updated_ts INTEGER NOT NULL" +
                    ")",
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_plo_plan_date ON plan_lock_operations(plan_id,sleep_date)",
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_plo_operation ON plan_lock_operations(operation_id)",
            "CREATE INDEX IF NOT EXISTS idx_plo_session ON plan_lock_operations(lock_session_id)",

            "CREATE TABLE IF NOT EXISTS recovery_runs (" +
                    "recovery_run_id TEXT PRIMARY KEY," +
                    "phase TEXT NOT NULL," +
                    "result TEXT NOT NULL," +
                    "r1_cleared_ts INTEGER," +
                    "r7_pending_ts INTEGER," +
                    "r7_completed_ts INTEGER," +
                    "sleep_date TEXT," +
                    "flag_payload TEXT," +
                    "evidence_source TEXT," +
                    "caller TEXT," +
                    "attempt_owner TEXT," +
                    "claim_token TEXT," +
                    "fencing_token INTEGER NOT NULL DEFAULT 0," +
                    "lease_until_elapsed INTEGER," +
                    "lease_boot_id TEXT," +
                    "attempt_count INTEGER NOT NULL DEFAULT 0," +
                    "created_ts INTEGER NOT NULL," +
                    "updated_ts INTEGER NOT NULL" +
                    ")",
            "CREATE INDEX IF NOT EXISTS idx_recovery_result ON recovery_runs(result,phase)",

            "CREATE TABLE IF NOT EXISTS reconcile_runs (" +
                    "reconcile_id TEXT PRIMARY KEY," +
                    "trigger TEXT NOT NULL," +
                    "start_ts INTEGER NOT NULL," +
                    "end_ts INTEGER," +
                    "result TEXT," +
                    "error TEXT," +
                    "events_scanned INTEGER NOT NULL DEFAULT 0," +
                    "actions_taken INTEGER NOT NULL DEFAULT 0," +
                    "attempt_no INTEGER NOT NULL DEFAULT 1" +
                    ")",

            "CREATE TABLE IF NOT EXISTS plan_dead_letters (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "event_key TEXT," +
                    "reason TEXT NOT NULL," +
                    "payload TEXT," +
                    "attempt_count INTEGER NOT NULL DEFAULT 0," +
                    "ts INTEGER NOT NULL," +
                    "resolved INTEGER NOT NULL DEFAULT 0" +
                    ")",

            "CREATE TABLE IF NOT EXISTS unlock_attributions (" +
                    "request_id TEXT PRIMARY KEY," +
                    "plan_id INTEGER," +
                    "sleep_date TEXT," +
                    "operation_id TEXT," +
                    "basis TEXT NOT NULL," +
                    "locked_ts INTEGER NOT NULL," +
                    "created_ts INTEGER NOT NULL" +
                    ")"
    };

    /** v1 -> v2 迁移种子值：统一重置作息为 23:30–07:00。 */
    public static final int DEFAULT_BED_MIN = 23 * 60 + 30;
    public static final int DEFAULT_WAKE_MIN = 7 * 60;

    public static void insertDefaultPlan(android.database.sqlite.SQLiteDatabase db, long now) {
        db.execSQL("INSERT INTO sleep_plans(name,bed_min,wake_min,days_mask,status,is_default," +
                        "created_ts,updated_ts) VALUES(?,?,?,?,?,?,?,?)",
                new Object[]{"默认作息", DEFAULT_BED_MIN, DEFAULT_WAKE_MIN, 127, "ACTIVE", 1, now, now});
    }

    public static void ensureRuntimeRow(android.database.sqlite.SQLiteDatabase db, long now) {
        db.execSQL("INSERT OR IGNORE INTO plan_runtime(id,phase,updated_ts) VALUES(1,'IDLE',?)",
                new Object[]{now});
    }

    public static void seedIfEmpty(android.database.sqlite.SQLiteDatabase db, long now) {
        android.database.Cursor c = null;
        try {
            c = db.rawQuery("SELECT COUNT(*) FROM sleep_plans", null);
            if (c.moveToFirst() && c.getInt(0) == 0) insertDefaultPlan(db, now);
        } finally {
            if (c != null) c.close();
        }
        ensureRuntimeRow(db, now);
    }
}
