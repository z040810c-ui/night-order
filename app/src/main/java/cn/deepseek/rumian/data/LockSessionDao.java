package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;

/** 锁定会话 DAO：只记录真实发生过的锁定（不承担阶段 3 的完成判定）。 */
public final class LockSessionDao {

    public static final class Row {
        public long id;
        public long startTs;
        public long endTs;
        public long plannedEndTs;
        public String endReason;
        public String bootId;
        public String source;
        public String lockTaskId;
    }

    private final Context ctx;

    public LockSessionDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public long start(long startTs, long plannedEndTs, String bootId, String source, String lockTaskId) {
        ContentValues v = new ContentValues();
        v.put("start_ts", startTs);
        v.put("planned_end_ts", plannedEndTs);
        v.put("boot_id", bootId);
        v.put("source", source);
        v.put("lock_task_id", lockTaskId);
        return db().insertOrThrow("lock_sessions", null, v);
    }

    /** 只有当前进行中的会话能被结束；返回是否由本次调用结束（并发裁决）。 */
    public boolean endIfActive(long id, long endTs, String reason) {
        ContentValues v = new ContentValues();
        v.put("end_ts", endTs);
        v.put("end_reason", reason);
        return db().update("lock_sessions", v,
                "id=? AND end_ts IS NULL", new String[]{String.valueOf(id)}) == 1;
    }

    public long findActiveId() {
        try (Cursor c = db().query("lock_sessions", new String[]{"id"},
                "end_ts IS NULL", null, null, null, "id DESC")) {
            return c.moveToFirst() ? c.getLong(0) : -1;
        }
    }

    public Row get(long id) {
        try (Cursor c = db().query("lock_sessions", null, "id=?",
                new String[]{String.valueOf(id)}, null, null, null)) {
            if (!c.moveToFirst()) return null;
            Row r = new Row();
            r.id = c.getLong(c.getColumnIndexOrThrow("id"));
            r.startTs = c.getLong(c.getColumnIndexOrThrow("start_ts"));
            r.endTs = c.getLong(c.getColumnIndexOrThrow("end_ts"));
            r.plannedEndTs = c.getLong(c.getColumnIndexOrThrow("planned_end_ts"));
            r.endReason = c.getString(c.getColumnIndexOrThrow("end_reason"));
            r.bootId = c.getString(c.getColumnIndexOrThrow("boot_id"));
            r.source = c.getString(c.getColumnIndexOrThrow("source"));
            r.lockTaskId = c.getString(c.getColumnIndexOrThrow("lock_task_id"));
            return r;
        }
    }

    public List<Row> recent(int limit) {
        List<Row> out = new ArrayList<>();
        try (Cursor c = db().query("lock_sessions", null, null, null, null, null,
                "id DESC", String.valueOf(limit))) {
            while (c.moveToNext()) {
                Row r = new Row();
                r.id = c.getLong(c.getColumnIndexOrThrow("id"));
                r.startTs = c.getLong(c.getColumnIndexOrThrow("start_ts"));
                r.endTs = c.getLong(c.getColumnIndexOrThrow("end_ts"));
                r.endReason = c.getString(c.getColumnIndexOrThrow("end_reason"));
                r.source = c.getString(c.getColumnIndexOrThrow("source"));
                out.add(r);
            }
        }
        return out;
    }
}
