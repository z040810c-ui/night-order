package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 记录 ↔ 锁会话关联（M0）。阶段二一个 session 最多关联一个 record。 */
public final class SleepRecordSessionDao {

    public static final class Row {
        public long id;
        public long sleepRecordId;
        public long lockSessionId;
        public String source;
        public long startTs;
        public Long endTs;
    }

    private final Context ctx;

    public SleepRecordSessionDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public synchronized boolean link(long recordId, long lockSessionId, String source,
                                     long startTs, long now) {
        ContentValues v = new ContentValues();
        v.put("sleep_record_id", recordId);
        v.put("lock_session_id", lockSessionId);
        v.put("source", source);
        v.put("start_ts", startTs);
        v.put("created_ts", now);
        v.put("updated_ts", now);
        return db().insertWithOnConflict("sleep_record_sessions", null, v,
                SQLiteDatabase.CONFLICT_IGNORE) > 0;
    }

    /** 一个 session 最多一条关联；返回对应 record id，找不到 -1。 */
    public long recordForSession(long lockSessionId) {
        try (Cursor c = db().query("sleep_record_sessions", new String[]{"sleep_record_id"},
                "lock_session_id=?", new String[]{String.valueOf(lockSessionId)},
                null, null, "id DESC", "1")) {
            return c.moveToFirst() ? c.getLong(0) : -1;
        }
    }

    public java.util.List<Row> allForRecord(long recordId) {
        java.util.List<Row> out = new java.util.ArrayList<>();
        try (Cursor c = db().query("sleep_record_sessions", null, "sleep_record_id=?",
                new String[]{String.valueOf(recordId)}, null, null, "start_ts ASC")) {
            while (c.moveToNext()) out.add(map(c));
        }
        return out;
    }

    public Row byLockSession(long lockSessionId) {        try (Cursor c = db().query("sleep_record_sessions", null, "lock_session_id=?",
                new String[]{String.valueOf(lockSessionId)}, null, null, "id DESC", "1")) {
            if (!c.moveToFirst()) return null;
            Row r = new Row();
            r.id = c.getLong(c.getColumnIndexOrThrow("id"));
            r.sleepRecordId = c.getLong(c.getColumnIndexOrThrow("sleep_record_id"));
            r.lockSessionId = c.getLong(c.getColumnIndexOrThrow("lock_session_id"));
            r.source = c.getString(c.getColumnIndexOrThrow("source"));
            r.startTs = c.getLong(c.getColumnIndexOrThrow("start_ts"));
            int i = c.getColumnIndex("end_ts");
            if (i >= 0 && !c.isNull(i)) r.endTs = c.getLong(i);
            return r;
        }
    }

    private Row map(Cursor c) {
        Row r = new Row();
        r.id = c.getLong(c.getColumnIndexOrThrow("id"));
        r.sleepRecordId = c.getLong(c.getColumnIndexOrThrow("sleep_record_id"));
        r.lockSessionId = c.getLong(c.getColumnIndexOrThrow("lock_session_id"));
        r.source = c.getString(c.getColumnIndexOrThrow("source"));
        r.startTs = c.getLong(c.getColumnIndexOrThrow("start_ts"));
        int i = c.getColumnIndex("end_ts");
        if (i >= 0 && !c.isNull(i)) r.endTs = c.getLong(i);
        return r;
    }

    public void closeBySession(long lockSessionId, long endTs, long now) {        ContentValues v = new ContentValues();
        v.put("end_ts", endTs);
        v.put("updated_ts", now);
        db().update("sleep_record_sessions", v,
                "lock_session_id=? AND end_ts IS NULL", new String[]{String.valueOf(lockSessionId)});
    }
}
