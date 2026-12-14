package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.UUID;

/** 阶段二可恢复事件（claim/lease/fencing）。 */
public final class PlanEventDao {

    public static final String EVENT_START = "START";
    public static final String EVENT_END = "END";
    public static final String EVENT_PAUSE = "PAUSE";
    public static final String EVENT_RESUME = "RESUME";
    public static final String EVENT_SUPPRESS = "SUPPRESS";
    public static final String EVENT_CLEAR_SUPPRESS = "CLEAR_SUPPRESS";
    public static final String EVENT_RECOVERY_SETTLE = "RECOVERY_SETTLE";
    public static final String EVENT_MANUAL_END = "MANUAL_END_RECONCILE";

    public static final String STATE_REGISTERED = "REGISTERED";
    public static final String STATE_EXECUTING = "EXECUTING";
    public static final String STATE_SUCCEEDED = "SUCCEEDED";
    public static final String STATE_RETRY = "RETRYABLE_FAILED";
    public static final String STATE_STALE = "STALE";
    public static final String STATE_DEAD = "DEAD_LETTER";

    public static final class Claim {
        public String eventKey;
        public String claimToken;
        public int fencingToken;
        public int attemptCount;
        public String eventType;
        public long planId;
        public String sleepDate;
        public String operationId;
    }

    public static final class Row {
        public String eventKey;
        public String eventType;
        public long planId;
        public String sleepDate;
        public String operationId;
        public String state;
        public String claimToken;
        public int fencingToken;
        public int attemptCount;
        public Long leaseUntil;
        public String lastError;
    }

    private final Context ctx;

    public PlanEventDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    /** 登记（幂等）。返回 event id；已存在返回现有 id，不重置状态。 */
    public synchronized long register(String eventKey, String eventType, long planId, String sleepDate,
                                      String operationId, long now) {
        ContentValues v = new ContentValues();
        v.put("event_key", eventKey);
        v.put("event_type", eventType);
        v.put("plan_id", planId);
        v.put("sleep_date", sleepDate);
        v.put("operation_id", operationId);
        v.put("state", STATE_REGISTERED);
        v.put("fencing_token", 0);
        v.put("attempt_count", 0);
        v.put("created_ts", now);
        v.put("updated_ts", now);
        long id = db().insertWithOnConflict("plan_events", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        if (id > 0) return id;
        try (Cursor c = db().query("plan_events", new String[]{"id"}, "event_key=?",
                new String[]{eventKey}, null, null, null)) {
            return c.moveToFirst() ? c.getLong(0) : -1;
        }
    }

    /**
     * 原子 claim：REGISTERED/RETRYABLE，或 EXECUTING 且 lease 过期。
     * 新 claim 生成新 token，fencing++。
     */
    public synchronized Claim claim(String eventKey, long now, long leaseMs) {
        String token = UUID.randomUUID().toString();
        ContentValues v = new ContentValues();
        v.put("state", STATE_EXECUTING);
        v.put("claim_token", token);
        v.put("lease_until", now + leaseMs);
        v.put("updated_ts", now);
        int n = db().update("plan_events", v,
                "event_key=? AND (state IN ('REGISTERED','RETRYABLE_FAILED') " +
                        "OR (state='EXECUTING' AND (lease_until IS NULL OR lease_until<?)))",
                new String[]{eventKey, String.valueOf(now)});
        if (n != 1) return null;
        db().execSQL("UPDATE plan_events SET fencing_token=fencing_token+1,attempt_count=attempt_count+1 " +
                "WHERE event_key=? AND claim_token=?", new Object[]{eventKey, token});
        Claim c = new Claim();
        c.eventKey = eventKey;
        c.claimToken = token;
        Row r = get(eventKey);
        if (r == null) return null;
        c.fencingToken = r.fencingToken;
        c.attemptCount = r.attemptCount;
        c.eventType = r.eventType;
        c.planId = r.planId;
        c.sleepDate = r.sleepDate;
        c.operationId = r.operationId;
        return c;
    }

    /** 条件提交：token/fencing/state/lease 必须匹配。 */
    public synchronized boolean markSucceeded(String eventKey, String token, int fencing, long now) {
        ContentValues v = new ContentValues();
        v.put("state", STATE_SUCCEEDED);
        v.put("updated_ts", now);
        return db().update("plan_events", v,
                "event_key=? AND state='EXECUTING' AND claim_token=? AND fencing_token=? " +
                        "AND (lease_until IS NULL OR lease_until>=?)",
                new String[]{eventKey, token, String.valueOf(fencing), String.valueOf(now)}) == 1;
    }

    public synchronized boolean markRetry(String eventKey, String token, int fencing, String error, long now) {
        ContentValues v = new ContentValues();
        v.put("state", STATE_RETRY);
        v.put("last_error", error);
        v.put("updated_ts", now);
        return db().update("plan_events", v,
                "event_key=? AND state='EXECUTING' AND claim_token=? AND fencing_token=?",
                new String[]{eventKey, token, String.valueOf(fencing)}) == 1;
    }

    public synchronized boolean markStale(String eventKey, String reason, long now) {
        ContentValues v = new ContentValues();
        v.put("state", STATE_STALE);
        v.put("last_error", reason);
        v.put("updated_ts", now);
        return db().update("plan_events", v,
                "event_key=? AND state IN ('REGISTERED','EXECUTING','RETRYABLE_FAILED')",
                new String[]{eventKey}) == 1;
    }

    public Row get(String eventKey) {
        try (Cursor c = db().query("plan_events", null, "event_key=?",
                new String[]{eventKey}, null, null, null)) {
            if (!c.moveToFirst()) return null;
            return mapRow(c);
        }
    }

    /** M1-R8/M3：可回收的 START/END 事件（登记未执行、可重试、租约过期）。 */
    public java.util.List<Row> listRecoverable(long now) {
        java.util.List<Row> out = new java.util.ArrayList<>();
        try (Cursor c = db().query("plan_events", null,
                "event_type IN ('START','END') AND (state IN ('REGISTERED','RETRYABLE_FAILED') " +
                        "OR (state='EXECUTING' AND (lease_until IS NULL OR lease_until<?)))",
                new String[]{String.valueOf(now)}, null, null, "created_ts ASC", "40")) {
            while (c.moveToNext()) out.add(mapRow(c));
        }
        return out;
    }

    private Row mapRow(Cursor c) {
        Row r = new Row();
        r.eventKey = c.getString(c.getColumnIndexOrThrow("event_key"));
        r.eventType = c.getString(c.getColumnIndexOrThrow("event_type"));
        r.planId = c.getLong(c.getColumnIndexOrThrow("plan_id"));
        r.sleepDate = c.getString(c.getColumnIndexOrThrow("sleep_date"));
        r.operationId = c.getString(c.getColumnIndexOrThrow("operation_id"));
        r.state = c.getString(c.getColumnIndexOrThrow("state"));
        r.claimToken = c.getString(c.getColumnIndexOrThrow("claim_token"));
        r.fencingToken = c.getInt(c.getColumnIndexOrThrow("fencing_token"));
        r.attemptCount = c.getInt(c.getColumnIndexOrThrow("attempt_count"));
        int i = c.getColumnIndex("lease_until");
        if (i >= 0 && !c.isNull(i)) r.leaseUntil = c.getLong(i);
        r.lastError = c.getString(c.getColumnIndexOrThrow("last_error"));
        return r;
    }

    public static String key(String eventType, long planId, String sleepDate) {
        return eventType + ":" + planId + ":" + sleepDate;
    }

    // ---------------- M3：SystemEntry 授权离屏证据 ----------------

    public static final String EVENT_ENTRY_OFFSCREEN = "ENTRY_OFFSCREEN";

    public synchronized void entryStart(String entryId, long planId, String sleepDate,
                                        String source, long now) {
        if (entryId == null) return;
        // 连续点击系统入口时，先将同窗口下尚未闭合的旧入口记录封口，避免永久 EXECUTING。
        ContentValues closeOld = new ContentValues();
        closeOld.put("state", STATE_SUCCEEDED);
        closeOld.put("updated_ts", now);
        db().update("plan_events", closeOld,
                "event_type=? AND state=? AND plan_id=? AND sleep_date=?",
                new String[]{EVENT_ENTRY_OFFSCREEN, STATE_EXECUTING,
                        String.valueOf(planId), sleepDate});

        ContentValues v = new ContentValues();
        v.put("event_key", "ENTRY:" + entryId);
        v.put("event_type", EVENT_ENTRY_OFFSCREEN);
        v.put("plan_id", planId);
        v.put("sleep_date", sleepDate);
        v.put("state", STATE_EXECUTING);
        v.put("claim_token", source);
        v.put("fencing_token", 0);
        v.put("attempt_count", 1);
        v.put("lease_until", 0);
        v.put("created_ts", now);
        v.put("updated_ts", now);
        db().insertWithOnConflict("plan_events", null, v, SQLiteDatabase.CONFLICT_IGNORE);
    }

    public synchronized void entryEnd(String entryId, long now) {
        if (entryId == null) return;
        ContentValues v = new ContentValues();
        v.put("state", STATE_SUCCEEDED);
        v.put("updated_ts", now);
        db().update("plan_events", v, "event_key=? AND event_type=? AND state=?",
                new String[]{"ENTRY:" + entryId, EVENT_ENTRY_OFFSCREEN, STATE_EXECUTING});
    }

    /** 进程重启兜底：将所有未闭合的 ENTRY_OFFSCREEN 统一封口，防止结算误扣整晚。 */
    public synchronized int closeAllOpenEntries(long now) {
        ContentValues v = new ContentValues();
        v.put("state", STATE_SUCCEEDED);
        v.put("updated_ts", now);
        return db().update("plan_events", v, "event_type=? AND state=?",
                new String[]{EVENT_ENTRY_OFFSCREEN, STATE_EXECUTING});
    }

    public static final class EntryBreak {
        public long startTs;
        public Long endTs;
        public String source;
    }

    /** 某记录窗口的授权离屏区间；endTs=null 表示缺失结束证据（不可信）。 */
    public java.util.List<EntryBreak> entryBreaks(long planId, String sleepDate) {
        java.util.List<EntryBreak> out = new java.util.ArrayList<>();
        try (Cursor c = db().query("plan_events",
                new String[]{"created_ts", "updated_ts", "state", "claim_token"},
                "event_type=? AND plan_id=? AND sleep_date=?",
                new String[]{EVENT_ENTRY_OFFSCREEN, String.valueOf(planId), sleepDate},
                null, null, "created_ts ASC")) {
            while (c.moveToNext()) {
                EntryBreak b = new EntryBreak();
                b.startTs = c.getLong(0);
                boolean done = STATE_SUCCEEDED.equals(c.getString(2));
                b.endTs = done ? c.getLong(1) : null;
                b.source = c.getString(3);
                out.add(b);
            }
        }
        return out;
    }
}
