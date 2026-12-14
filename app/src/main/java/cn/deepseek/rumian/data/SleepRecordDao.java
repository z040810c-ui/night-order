package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 每日睡眠记录（M0：基础 upsert/取消；M2 扩展覆盖结算）。 */
public final class SleepRecordDao {

    public static final String PENDING = "PENDING";
    public static final String LOCKED = "LOCKED";
    public static final String COMPLETED = "COMPLETED";
    public static final String CANCELLED = "CANCELLED";
    public static final String INTERRUPTED_RECOVERY = "INTERRUPTED_RECOVERY";
    public static final String MISSED = "MISSED";
    public static final String ANOMALY = "ANOMALY";

    public static final class Row {
        public long id;
        public long planId;
        public String sleepDate;
        public long plannedBedTs;
        public long plannedWakeTs;
        public long actualLockStartTs;
        public long actualLockEndTs;
        public long coverageMs;
        public int recoveryUsed;
        public String status;
        public String anomalyReason;
        public String note;
        public String unlockRequestId;
        public long primaryLockSessionId;
    }

    private final Context ctx;

    public SleepRecordDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public Row get(long planId, String sleepDate) {
        try (Cursor c = db().query("sleep_records", null, "plan_id=? AND sleep_date=?",
                new String[]{String.valueOf(planId), sleepDate}, null, null, null)) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    public Row byId(long id) {
        try (Cursor c = db().query("sleep_records", null, "id=?",
                new String[]{String.valueOf(id)}, null, null, null)) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    public Row byUnlockRequest(String requestId) {        try (Cursor c = db().query("sleep_records", null, "unlock_request_id=?",
                new String[]{requestId}, null, null, null)) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    public synchronized Row ensure(long planId, String sleepDate, long plannedBedTs, long plannedWakeTs,
                                   long now) {
        ContentValues v = new ContentValues();
        v.put("plan_id", planId);
        v.put("sleep_date", sleepDate);
        v.put("planned_bed_ts", plannedBedTs);
        v.put("planned_wake_ts", plannedWakeTs);
        v.put("status", PENDING);
        v.put("created_ts", now);
        v.put("updated_ts", now);
        db().insertWithOnConflict("sleep_records", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        return get(planId, sleepDate);
    }

    /** 窗口开始后标记 LOCKED（仅 PENDING）。 */
    public synchronized boolean markLocked(long planId, String sleepDate, long now) {
        ContentValues v = new ContentValues();
        v.put("status", LOCKED);
        v.put("updated_ts", now);
        return db().update("sleep_records", v,
                "plan_id=? AND sleep_date=? AND status='PENDING'",
                new String[]{String.valueOf(planId), sleepDate}) == 1;
    }

    /** 窗口结束结算（M1 简化；M2 由 CoverageCalculator 扩展）。 */
    public synchronized boolean settle(long planId, String sleepDate, String status,
                                       long actualStart, long actualEnd, long now) {
        ContentValues v = new ContentValues();
        v.put("status", status);
        v.put("actual_lock_start_ts", actualStart);
        v.put("actual_lock_end_ts", actualEnd);
        v.put("updated_ts", now);
        return db().update("sleep_records", v,
                "plan_id=? AND sleep_date=? AND status='LOCKED'",
                new String[]{String.valueOf(planId), sleepDate}) == 1;
    }

    /** 窗口结束按覆盖证据结算（M2）：只有非终止状态可写入。 */
    public synchronized boolean settleWithCoverage(long planId, String sleepDate, String status,
                                                   long actualStart, long actualEnd,
                                                   long coverageMs, String note, long now) {
        ContentValues v = new ContentValues();
        v.put("status", status);
        v.put("actual_lock_start_ts", actualStart);
        v.put("actual_lock_end_ts", actualEnd);
        v.put("coverage_ms", coverageMs);
        if (note != null) v.put("note", note);
        v.put("updated_ts", now);
        return db().update("sleep_records", v,
                "plan_id=? AND sleep_date=? AND status IN ('PENDING','LOCKED')",
                new String[]{String.valueOf(planId), sleepDate}) == 1;
    }

    /** 恢复正式结算：不覆盖更高优先级的 CANCELLED。 */
    public synchronized boolean markInterruptedRecovery(long planId, String sleepDate,
                                                        long actualEnd, long now) {
        ContentValues v = new ContentValues();
        v.put("status", INTERRUPTED_RECOVERY);
        v.put("recovery_used", 1);
        v.put("actual_lock_end_ts", actualEnd);
        v.put("updated_ts", now);
        return db().update("sleep_records", v,
                "plan_id=? AND sleep_date=? AND status IN ('PENDING','LOCKED','ANOMALY','MISSED')",
                new String[]{String.valueOf(planId), sleepDate}) == 1;
    }

    public String latestDate(long planId) {
        try (Cursor c = db().query("sleep_records", new String[]{"sleep_date"},
                "plan_id=?", new String[]{String.valueOf(planId)}, null, null,
                "sleep_date DESC", "1")) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    public java.util.List<Row> recent(int limit) {        java.util.List<Row> out = new java.util.ArrayList<>();
        try (Cursor c = db().query("sleep_records", null, null, null, null, null,
                "sleep_date DESC", String.valueOf(limit))) {
            while (c.moveToNext()) out.add(map(c));
        }
        return out;
    }

    /** 健康 fail-safe：非终止记录转 ANOMALY（不覆盖 CANCELLED/恢复）。 */
    public synchronized boolean markAnomaly(long planId, String sleepDate, String reason, long now) {
        ContentValues v = new ContentValues();
        v.put("status", ANOMALY);
        v.put("anomaly_reason", reason);
        v.put("updated_ts", now);
        return db().update("sleep_records", v,
                "plan_id=? AND sleep_date=? AND status IN ('PENDING','LOCKED')",
                new String[]{String.valueOf(planId), sleepDate}) == 1;
    }

    /** T5 成功后取消；只允许非终态 -> CANCELLED。 */
    public synchronized boolean cancel(long planId, String sleepDate, String requestId,
                                       long actualEndTs, long now) {        ContentValues v = new ContentValues();
        v.put("status", CANCELLED);
        v.put("unlock_request_id", requestId);
        v.put("actual_lock_end_ts", actualEndTs);
        v.put("updated_ts", now);
        return db().update("sleep_records", v,
                "plan_id=? AND sleep_date=? AND status IN ('PENDING','LOCKED')",
                new String[]{String.valueOf(planId), sleepDate}) == 1;
    }

    /** 无记录时创建一条 CANCELLED（真实取消事件，不伪造覆盖时间）。 */
    public synchronized boolean cancelOrCreate(long planId, String sleepDate, long plannedBedTs,
                                               long plannedWakeTs, String requestId, long now) {
        Row r = ensure(planId, sleepDate, plannedBedTs, plannedWakeTs, now);
        if (r == null) return false;
        return cancel(planId, sleepDate, requestId, now, now);
    }

    private Row map(Cursor c) {
        Row r = new Row();
        r.id = c.getLong(c.getColumnIndexOrThrow("id"));
        r.planId = c.getLong(c.getColumnIndexOrThrow("plan_id"));
        r.sleepDate = c.getString(c.getColumnIndexOrThrow("sleep_date"));
        r.plannedBedTs = c.getLong(c.getColumnIndexOrThrow("planned_bed_ts"));
        r.plannedWakeTs = c.getLong(c.getColumnIndexOrThrow("planned_wake_ts"));
        r.status = c.getString(c.getColumnIndexOrThrow("status"));
        r.unlockRequestId = c.getString(c.getColumnIndexOrThrow("unlock_request_id"));

        int idxStart = c.getColumnIndex("actual_lock_start_ts");
        if (idxStart >= 0 && !c.isNull(idxStart)) r.actualLockStartTs = c.getLong(idxStart);

        int idxEnd = c.getColumnIndex("actual_lock_end_ts");
        if (idxEnd >= 0 && !c.isNull(idxEnd)) r.actualLockEndTs = c.getLong(idxEnd);

        int idxCov = c.getColumnIndex("coverage_ms");
        if (idxCov >= 0 && !c.isNull(idxCov)) r.coverageMs = c.getLong(idxCov);

        int idxRec = c.getColumnIndex("recovery_used");
        if (idxRec >= 0 && !c.isNull(idxRec)) r.recoveryUsed = c.getInt(idxRec);

        int idxReason = c.getColumnIndex("anomaly_reason");
        if (idxReason >= 0 && !c.isNull(idxReason)) r.anomalyReason = c.getString(idxReason);

        int idxNote = c.getColumnIndex("note");
        if (idxNote >= 0 && !c.isNull(idxNote)) r.note = c.getString(idxNote);

        int i = c.getColumnIndex("primary_lock_session_id");
        if (i >= 0 && !c.isNull(i)) r.primaryLockSessionId = c.getLong(i);
        return r;
    }
}
