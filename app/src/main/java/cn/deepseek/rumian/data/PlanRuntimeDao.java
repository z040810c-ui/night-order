package cn.deepseek.rumian.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 计划运行态单行 DAO（只允许 PlanEngine/协调器写；M0 仅提供最基础读写）。 */
public final class PlanRuntimeDao {

    public static final class Row {
        public long planId;
        public String sleepDate;
        public String phase;
        public Long plannedBedTs;
        public Long plannedWakeTs;
        public String zoneId;
        public Long activePlanSessionId;
        public Long activeCoverSessionId;
        public String activeCoverSource;
        public String recoveryState;
        public String pendingSleepDate;
        public String recoveryRunId;
        public String suppressedSleepDate;
        public String suppressionReason;
        public String lastStartOperationId;
    }

    private final android.content.Context ctx;

    public PlanRuntimeDao(android.content.Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public Row get() {
        try (Cursor c = db().query("plan_runtime", null, "id=1", null, null, null, null)) {
            if (!c.moveToFirst()) return null;
            Row r = new Row();
            int i;
            if ((i = c.getColumnIndex("plan_id")) >= 0 && !c.isNull(i)) r.planId = c.getLong(i);
            if ((i = c.getColumnIndex("sleep_date")) >= 0 && !c.isNull(i)) r.sleepDate = c.getString(i);
            r.phase = c.getString(c.getColumnIndexOrThrow("phase"));
            if ((i = c.getColumnIndex("planned_bed_ts")) >= 0 && !c.isNull(i)) r.plannedBedTs = c.getLong(i);
            if ((i = c.getColumnIndex("planned_wake_ts")) >= 0 && !c.isNull(i)) r.plannedWakeTs = c.getLong(i);
            if ((i = c.getColumnIndex("zone_id")) >= 0 && !c.isNull(i)) r.zoneId = c.getString(i);
            if ((i = c.getColumnIndex("active_plan_session_id")) >= 0 && !c.isNull(i)) r.activePlanSessionId = c.getLong(i);
            if ((i = c.getColumnIndex("active_cover_session_id")) >= 0 && !c.isNull(i)) r.activeCoverSessionId = c.getLong(i);
            if ((i = c.getColumnIndex("active_cover_source")) >= 0 && !c.isNull(i)) r.activeCoverSource = c.getString(i);
            r.recoveryState = c.getString(c.getColumnIndexOrThrow("recovery_state"));
            if ((i = c.getColumnIndex("pending_sleep_date")) >= 0 && !c.isNull(i)) r.pendingSleepDate = c.getString(i);
            if ((i = c.getColumnIndex("recovery_run_id")) >= 0 && !c.isNull(i)) r.recoveryRunId = c.getString(i);
            if ((i = c.getColumnIndex("suppressed_sleep_date")) >= 0 && !c.isNull(i)) r.suppressedSleepDate = c.getString(i);
            if ((i = c.getColumnIndex("suppression_reason")) >= 0 && !c.isNull(i)) r.suppressionReason = c.getString(i);
            if ((i = c.getColumnIndex("last_start_operation_id")) >= 0 && !c.isNull(i)) r.lastStartOperationId = c.getString(i);
            return r;
        }
    }

    public void setSuppression(String sleepDate, String reason, long now) {
        db().execSQL("UPDATE plan_runtime SET suppressed_sleep_date=?,suppression_reason=?,updated_ts=? WHERE id=1",
                new Object[]{sleepDate, reason, now});
    }

    public void clearSuppression(long now) {
        db().execSQL("UPDATE plan_runtime SET suppressed_sleep_date=NULL,suppression_reason=NULL,updated_ts=? WHERE id=1",
                new Object[]{now});
    }

    public void setRecovery(String state, String sleepDate, String runId, long now) {
        db().execSQL("UPDATE plan_runtime SET recovery_state=?,pending_sleep_date=?,recovery_run_id=?,updated_ts=? WHERE id=1",
                new Object[]{state, sleepDate, runId, now});
    }

    public void setRecoveryState(String state, long now) {
        db().execSQL("UPDATE plan_runtime SET recovery_state=?,updated_ts=? WHERE id=1",
                new Object[]{state, now});
    }

    public void setActivePlan(long planId, String sleepDate, String phase, long bedTs, long wakeTs,
                              long sessionId, long now) {
        db().execSQL("UPDATE plan_runtime SET plan_id=?,sleep_date=?,phase=?,planned_bed_ts=?," +
                        "planned_wake_ts=?,active_plan_session_id=?,active_cover_session_id=?," +
                        "active_cover_source='PLAN',updated_ts=? WHERE id=1",
                new Object[]{planId, sleepDate, phase, bedTs, wakeTs, sessionId, sessionId, now});
    }

    public void setLastStartOperationId(String operationId, long now) {
        db().execSQL("UPDATE plan_runtime SET last_start_operation_id=?,updated_ts=? WHERE id=1",
                new Object[]{operationId, now});
    }

    /** MANUAL 覆盖计划窗口：只写 cover 槽，不写 PLAN session。 */
    public void setCover(long planId, String sleepDate, long bedTs, long wakeTs,
                         long coverSessionId, String source, long now) {
        db().execSQL("UPDATE plan_runtime SET plan_id=?,sleep_date=?,phase='LOCKING'," +
                        "planned_bed_ts=?,planned_wake_ts=?,active_cover_session_id=?," +
                        "active_cover_source=?,updated_ts=? WHERE id=1",
                new Object[]{planId, sleepDate, bedTs, wakeTs, coverSessionId, source, now});
    }

    public void setPhase(String phase, long now) {
        db().execSQL("UPDATE plan_runtime SET phase=?,updated_ts=? WHERE id=1",
                new Object[]{phase, now});
    }

    public void clearActiveSession(long now) {
        db().execSQL("UPDATE plan_runtime SET active_plan_session_id=NULL," +
                        "active_cover_session_id=NULL,active_cover_source=NULL,phase='IDLE'," +
                        "updated_ts=? WHERE id=1",
                new Object[]{now});
    }
}
