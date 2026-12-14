package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 审计日志：append-only；detail 上限 1024B（超限截断并标记 truncated）。 */
public final class AuditDao {

    public static final int DETAIL_MAX = 1024;

    private final Context ctx;

    public AuditDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public void append(String action, String requestId, String detail) {
        ContentValues v = new ContentValues();
        v.put("ts", System.currentTimeMillis());
        v.put("action", action);
        v.put("request_id", requestId);
        v.put("detail", sanitize(detail));
        db().insert("audit_log", null, v);
    }

    public static String sanitize(String detail) {
        if (detail == null) return null;
        String s = detail;
        if (s.length() > DETAIL_MAX) {
            s = s.substring(0, DETAIL_MAX - 20) + "…[truncated]";
        }
        return s;
    }

    public int count() {
        try (Cursor c = db().rawQuery("SELECT COUNT(*) FROM audit_log", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }
}
