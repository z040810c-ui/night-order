package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 恢复完成凭证（M0：最小阶段推进）。 */
public final class RecoveryRunDao {

    public static final class Row {
        public String runId;
        public String phase;
        public String result;
        public Long r1ClearedTs;
        public Long r7CompletedTs;
        public String claimToken;
        public int fencingToken;
    }

    private final Context ctx;

    public RecoveryRunDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public synchronized void ensureStarted(String runId, String flagPayload, String caller,
                                           String sleepDate, long now) {
        ContentValues v = new ContentValues();
        v.put("recovery_run_id", runId);
        v.put("phase", "STARTED");
        v.put("result", "IN_PROGRESS");
        v.put("flag_payload", flagPayload);
        v.put("caller", caller);
        v.put("sleep_date", sleepDate);
        v.put("created_ts", now);
        v.put("updated_ts", now);
        db().insertWithOnConflict("recovery_runs", null, v, SQLiteDatabase.CONFLICT_IGNORE);
    }

    public Row get(String runId) {
        try (Cursor c = db().query("recovery_runs", null, "recovery_run_id=?",
                new String[]{runId}, null, null, null)) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    /** 条件推进：只有当前阶段匹配才更新；成功返回 true。 */
    public synchronized boolean updatePhase(String runId, String expectedPhase, String newPhase,
                                            String result, Long r1Ts, Long r7Ts, long now) {
        ContentValues v = new ContentValues();
        v.put("phase", newPhase);
        v.put("result", result);
        v.put("updated_ts", now);
        if (r1Ts != null) v.put("r1_cleared_ts", r1Ts);
        if (r7Ts != null) v.put("r7_completed_ts", r7Ts);
        return db().update("recovery_runs", v,
                "recovery_run_id=? AND phase=?", new String[]{runId, expectedPhase}) == 1;
    }

    private Row map(Cursor c) {
        Row r = new Row();
        r.runId = c.getString(c.getColumnIndexOrThrow("recovery_run_id"));
        r.phase = c.getString(c.getColumnIndexOrThrow("phase"));
        r.result = c.getString(c.getColumnIndexOrThrow("result"));
        int i = c.getColumnIndex("r1_cleared_ts");
        if (i >= 0 && !c.isNull(i)) r.r1ClearedTs = c.getLong(i);
        i = c.getColumnIndex("r7_completed_ts");
        if (i >= 0 && !c.isNull(i)) r.r7CompletedTs = c.getLong(i);
        r.claimToken = c.getString(c.getColumnIndexOrThrow("claim_token"));
        r.fencingToken = c.getInt(c.getColumnIndexOrThrow("fencing_token"));
        return r;
    }
}
