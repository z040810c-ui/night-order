package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 作息计划 DAO（阶段二 M0，单默认计划；多计划预留）。 */
public final class SleepPlanDao {

    public static final class Row {
        public long id;
        public String name;
        public int bedMin;
        public int wakeMin;
        public int daysMask;
        public String status;
        public boolean isDefault;
    }

    private final Context ctx;

    public SleepPlanDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public Row defaultPlan() {
        try (Cursor c = db().query("sleep_plans", null, "is_default=1",
                null, null, null, "id DESC", "1")) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    public Row byId(long id) {
        try (Cursor c = db().query("sleep_plans", null, "id=?",
                new String[]{String.valueOf(id)}, null, null, null)) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    public boolean updateWindow(long id, int bedMin, int wakeMin, long now) {
        if (bedMin < 0 || bedMin >= 1440 || wakeMin < 0 || wakeMin >= 1440 || bedMin == wakeMin) return false;
        ContentValues v = new ContentValues();
        v.put("bed_min", bedMin);
        v.put("wake_min", wakeMin);
        v.put("updated_ts", now);
        return db().update("sleep_plans", v, "id=?", new String[]{String.valueOf(id)}) == 1;
    }

    public boolean updateDaysMask(long id, int daysMask, long now) {
        if (daysMask <= 0 || daysMask > 127) return false;
        ContentValues v = new ContentValues();
        v.put("days_mask", daysMask);
        v.put("updated_ts", now);
        return db().update("sleep_plans", v, "id=?", new String[]{String.valueOf(id)}) == 1;
    }

    public boolean setStatus(long id, String status, long now) {
        if (!"ACTIVE".equals(status) && !"PAUSED".equals(status) && !"ARCHIVED".equals(status)) {
            return false;
        }
        ContentValues v = new ContentValues();
        v.put("status", status);
        v.put("updated_ts", now);
        return db().update("sleep_plans", v, "id=?", new String[]{String.valueOf(id)}) == 1;
    }

    private Row map(Cursor c) {
        Row r = new Row();
        r.id = c.getLong(c.getColumnIndexOrThrow("id"));
        r.name = c.getString(c.getColumnIndexOrThrow("name"));
        r.bedMin = c.getInt(c.getColumnIndexOrThrow("bed_min"));
        r.wakeMin = c.getInt(c.getColumnIndexOrThrow("wake_min"));
        r.daysMask = c.getInt(c.getColumnIndexOrThrow("days_mask"));
        r.status = c.getString(c.getColumnIndexOrThrow("status"));
        r.isDefault = c.getInt(c.getColumnIndexOrThrow("is_default")) == 1;
        return r;
    }
}
