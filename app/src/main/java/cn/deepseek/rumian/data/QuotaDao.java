package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 月度额度 DAO：只有这里是额度增减的权威实现（事务由 DatabaseManager.tx 提供）。 */
public final class QuotaDao {

    public static final class Row {
        public String monthKey;
        public int used;
        public int limit;
        public long firstUsedAt;
        public long updatedAt;
    }

    private final Context ctx;

    public QuotaDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public void ensureMonth(String monthKey, int limit) {
        ContentValues v = new ContentValues();
        v.put("month_key", monthKey);
        v.put("used", 0);
        v.put("limit_count", limit);
        v.put("updated_at", System.currentTimeMillis());
        db().insertWithOnConflict("monthly_quota", null, v, SQLiteDatabase.CONFLICT_IGNORE);
    }

    public Row get(String monthKey) {
        try (Cursor c = db().query("monthly_quota", null, "month_key=?",
                new String[]{monthKey}, null, null, null)) {
            if (!c.moveToFirst()) return null;
            Row r = new Row();
            r.monthKey = c.getString(c.getColumnIndexOrThrow("month_key"));
            r.used = c.getInt(c.getColumnIndexOrThrow("used"));
            r.limit = c.getInt(c.getColumnIndexOrThrow("limit_count"));
            r.firstUsedAt = c.getLong(c.getColumnIndexOrThrow("first_used_at"));
            r.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
            return r;
        }
    }

    /** 原子预留：只有 used < limit 才成功。返回是否成功。 */
    public boolean tryReserve(String monthKey, int limit) {
        SQLiteDatabase d = db();
        d.execSQL("UPDATE monthly_quota SET used = used + 1," +
                        " first_used_at = CASE WHEN used = 0 THEN ? ELSE first_used_at END," +
                        " updated_at = ? WHERE month_key = ? AND used < ?",
                new Object[]{System.currentTimeMillis(), System.currentTimeMillis(), monthKey, limit});
        try (Cursor c = d.rawQuery("SELECT changes()", null)) {
            return c.moveToFirst() && c.getInt(0) == 1;
        }
    }

    /** 退款：used 减一，不低于 0。 */
    public boolean refund(String monthKey) {
        SQLiteDatabase d = db();
        d.execSQL("UPDATE monthly_quota SET used = CASE WHEN used > 0 THEN used - 1 ELSE 0 END," +
                        " updated_at = ? WHERE month_key = ?",
                new Object[]{System.currentTimeMillis(), monthKey});
        try (Cursor c = d.rawQuery("SELECT changes()", null)) {
            return c.moveToFirst() && c.getInt(0) > 0;
        }
    }
}
