package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;

/** 解锁请求状态机持久化。所有状态迁移使用条件 UPDATE + rowcount 判定，保证并发/幂等。 */
public final class UnlockRequestDao {

    public static final class Row {
        public String requestId;
        public String state;
        public String source;
        public String monthKey;
        public long lockSessionId;
        public String preimageJson;
        public boolean quotaReserved;
        public boolean refunded;
        public String failReason;
        public String phase;
        public boolean failedRestore;
        public int retryCount;
        public long createdAt;
        public long reservedAt;
        public long finishedAt;
    }

    private final Context ctx;

    public UnlockRequestDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public void insertPending(String requestId, String source, String monthKey,
                              long lockSessionId, String preimageJson, long now) {
        ContentValues v = new ContentValues();
        v.put("request_id", requestId);
        v.put("state", "PENDING");
        v.put("source", source);
        v.put("month_key", monthKey);
        v.put("lock_session_id", lockSessionId);
        v.put("preimage_json", preimageJson);
        v.put("phase", "NONE");
        v.put("created_at", now);
        db().insertOrThrow("unlock_requests", null, v);
    }

    public void updatePhase(String requestId, String phase) {
        ContentValues v = new ContentValues();
        v.put("phase", phase);
        db().update("unlock_requests", v, "request_id=?", new String[]{requestId});
    }

    /** PENDING -> RESERVED（与额度预留同一事务调用）。 */
    public boolean markReserved(String requestId, long now) {
        ContentValues v = new ContentValues();
        v.put("state", "RESERVED");
        v.put("quota_reserved", 1);
        v.put("reserved_at", now);
        return db().update("unlock_requests", v,
                "request_id=? AND state='PENDING'", new String[]{requestId}) == 1;
    }

    /** RESERVED -> SUCCEEDED。 */
    public boolean markSucceeded(String requestId, long now) {
        ContentValues v = new ContentValues();
        v.put("state", "SUCCEEDED");
        v.put("finished_at", now);
        return db().update("unlock_requests", v,
                "request_id=? AND state='RESERVED'", new String[]{requestId}) == 1;
    }

    /** 非终态 -> FAILED（refunded 标记同事务由调用方保证）。 */
    public boolean markFailed(String requestId, String reason, boolean refunded, long now) {
        ContentValues v = new ContentValues();
        v.put("state", "FAILED");
        v.put("fail_reason", reason);
        v.put("refunded", refunded ? 1 : 0);
        v.put("finished_at", now);
        return db().update("unlock_requests", v,
                "request_id=? AND state IN ('PENDING','RESERVED')", new String[]{requestId}) == 1;
    }

    public boolean markFailedRestore(String requestId) {
        ContentValues v = new ContentValues();
        v.put("failed_restore", 1);
        return db().update("unlock_requests", v, "request_id=?", new String[]{requestId}) == 1;
    }

    public int bumpRetry(String requestId) {
        db().execSQL("UPDATE unlock_requests SET retry_count = retry_count + 1 WHERE request_id=?",
                new Object[]{requestId});
        try (Cursor c = db().query("unlock_requests", new String[]{"retry_count"},
                "request_id=?", new String[]{requestId}, null, null, null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public Row get(String requestId) {
        try (Cursor c = db().query("unlock_requests", null, "request_id=?",
                new String[]{requestId}, null, null, null)) {
            if (!c.moveToFirst()) return null;
            return map(c);
        }
    }

    public List<Row> listNonTerminal() {
        List<Row> out = new ArrayList<>();
        try (Cursor c = db().query("unlock_requests", null,
                "state IN ('PENDING','RESERVED')", null, null, null, "created_at ASC")) {
            while (c.moveToNext()) out.add(map(c));
        }
        return out;
    }

    /** 所有 SUCCEEDED 请求（启动补偿用；正确性不依赖时间窗口）。 */
    public List<Row> listSucceeded() {
        List<Row> out = new ArrayList<>();
        try (Cursor c = db().query("unlock_requests", null,
                "state=?", new String[]{"SUCCEEDED"}, null, null, "finished_at ASC")) {
            while (c.moveToNext()) out.add(map(c));
        }
        return out;
    }

    private Row map(Cursor c) {
        Row r = new Row();
        r.requestId = c.getString(c.getColumnIndexOrThrow("request_id"));
        r.state = c.getString(c.getColumnIndexOrThrow("state"));
        r.source = c.getString(c.getColumnIndexOrThrow("source"));
        r.monthKey = c.getString(c.getColumnIndexOrThrow("month_key"));
        r.lockSessionId = c.getLong(c.getColumnIndexOrThrow("lock_session_id"));
        r.preimageJson = c.getString(c.getColumnIndexOrThrow("preimage_json"));
        r.quotaReserved = c.getInt(c.getColumnIndexOrThrow("quota_reserved")) == 1;
        r.refunded = c.getInt(c.getColumnIndexOrThrow("refunded")) == 1;
        r.failReason = c.getString(c.getColumnIndexOrThrow("fail_reason"));
        r.phase = c.getString(c.getColumnIndexOrThrow("phase"));
        r.failedRestore = c.getInt(c.getColumnIndexOrThrow("failed_restore")) == 1;
        r.retryCount = c.getInt(c.getColumnIndexOrThrow("retry_count"));
        r.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        r.reservedAt = c.getLong(c.getColumnIndexOrThrow("reserved_at"));
        r.finishedAt = c.getLong(c.getColumnIndexOrThrow("finished_at"));
        return r;
    }
}
