package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 每个 sleep_date 唯一的计划锁启动授权。 */
public final class PlanLockOperationDao {

    public static final String STATE_STARTING = "STARTING";
    public static final String STATE_ACTIVE = "ACTIVE";
    public static final String STATE_ENDED = "ENDED";
    public static final String STATE_ABORTED = "ABORTED";

    public static final class Row {
        public long id;
        public long planId;
        public String sleepDate;
        public String operationId;
        public String state;
        public int authEpoch;
        public Long lockSessionId;
        public Long serviceStartedTs;
        public String revokeReason;
    }

    private final Context ctx;

    public PlanLockOperationDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    /** 幂等确保 STARTING；若已存在则原样返回（不同 operation 由唯一约束拒绝）。 */
    public synchronized Row ensureStarting(long planId, String sleepDate, String operationId, long now) {
        ContentValues v = new ContentValues();
        v.put("plan_id", planId);
        v.put("sleep_date", sleepDate);
        v.put("operation_id", operationId);
        v.put("state", STATE_STARTING);
        v.put("auth_epoch", 1);
        v.put("created_ts", now);
        v.put("updated_ts", now);
        db().insertWithOnConflict("plan_lock_operations", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        return get(planId, sleepDate);
    }

    public Row get(long planId, String sleepDate) {
        try (Cursor c = db().query("plan_lock_operations", null, "plan_id=? AND sleep_date=?",
                new String[]{String.valueOf(planId), sleepDate}, null, null, null)) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    public Row byOperation(String operationId) {
        try (Cursor c = db().query("plan_lock_operations", null, "operation_id=?",
                new String[]{operationId}, null, null, null)) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    public synchronized boolean activate(long id, long sessionId, long serviceStartedTs, long now) {
        ContentValues v = new ContentValues();
        v.put("state", STATE_ACTIVE);
        v.put("lock_session_id", sessionId);
        v.put("service_started_ts", serviceStartedTs);
        v.put("updated_ts", now);
        return db().update("plan_lock_operations", v,
                "id=? AND state=? AND (lock_session_id IS NULL OR lock_session_id=?)",
                new String[]{String.valueOf(id), STATE_STARTING, String.valueOf(sessionId)}) == 1;
    }

    /** 撤销：只允许从 STARTING/ACTIVE 进入 ABORTED；auth_epoch 递增。 */
    public synchronized boolean revoke(long id, String reason, long now) {
        int n = db().update("plan_lock_operations",
                content("state", STATE_ABORTED, "revoke_reason", reason, "updated_ts", now),
                "id=? AND state IN ('STARTING','ACTIVE')",
                new String[]{String.valueOf(id)});
        if (n == 1) {
            db().execSQL("UPDATE plan_lock_operations SET auth_epoch=auth_epoch+1 WHERE id=?",
                    new Object[]{id});
        }
        return n == 1;
    }

    public synchronized boolean end(long id, long now) {
        ContentValues v = new ContentValues();
        v.put("state", STATE_ENDED);
        v.put("updated_ts", now);
        return db().update("plan_lock_operations", v,
                "id=? AND state=?", new String[]{String.valueOf(id), STATE_ACTIVE}) == 1;
    }

    private static ContentValues content(Object... kv) {
        ContentValues v = new ContentValues();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            String k = (String) kv[i];
            Object val = kv[i + 1];
            if (val instanceof String) v.put(k, (String) val);
            else if (val instanceof Long) v.put(k, (Long) val);
            else if (val instanceof Integer) v.put(k, (Integer) val);
        }
        return v;
    }

    private Row map(Cursor c) {
        Row r = new Row();
        r.id = c.getLong(c.getColumnIndexOrThrow("id"));
        r.planId = c.getLong(c.getColumnIndexOrThrow("plan_id"));
        r.sleepDate = c.getString(c.getColumnIndexOrThrow("sleep_date"));
        r.operationId = c.getString(c.getColumnIndexOrThrow("operation_id"));
        r.state = c.getString(c.getColumnIndexOrThrow("state"));
        r.authEpoch = c.getInt(c.getColumnIndexOrThrow("auth_epoch"));
        int i = c.getColumnIndex("lock_session_id");
        if (i >= 0 && !c.isNull(i)) r.lockSessionId = c.getLong(i);
        i = c.getColumnIndex("service_started_ts");
        if (i >= 0 && !c.isNull(i)) r.serviceStartedTs = c.getLong(i);
        r.revokeReason = c.getString(c.getColumnIndexOrThrow("revoke_reason"));
        return r;
    }
}
