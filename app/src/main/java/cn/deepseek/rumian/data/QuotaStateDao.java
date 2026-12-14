package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** 额度/时钟状态单行表。 */
public final class QuotaStateDao {

    public static final class Row {
        public String lastConfirmedMonth;
        public long lastWallTs;
        public long lastElapsedMs;
        public long lastBootMarker;
        public String bootToken;
        public String tzId;
        public int anomalyCount;
    }

    private final Context ctx;

    public QuotaStateDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public Row load() {
        try (Cursor c = db().query("quota_state", null, "id=1", null, null, null, null)) {
            if (!c.moveToFirst()) return null;
            Row r = new Row();
            r.lastConfirmedMonth = c.getString(c.getColumnIndexOrThrow("last_confirmed_month"));
            r.lastWallTs = c.getLong(c.getColumnIndexOrThrow("last_wall_ts"));
            r.lastElapsedMs = c.getLong(c.getColumnIndexOrThrow("last_elapsed_ms"));
            r.lastBootMarker = c.getLong(c.getColumnIndexOrThrow("last_boot_marker"));
            r.bootToken = c.getString(c.getColumnIndexOrThrow("boot_token"));
            r.tzId = c.getString(c.getColumnIndexOrThrow("tz_id"));
            r.anomalyCount = c.getInt(c.getColumnIndexOrThrow("anomaly_count"));
            return r;
        }
    }

    public void save(Row r) {
        ContentValues v = new ContentValues();
        v.put("id", 1);
        v.put("last_confirmed_month", r.lastConfirmedMonth);
        v.put("last_wall_ts", r.lastWallTs);
        v.put("last_elapsed_ms", r.lastElapsedMs);
        v.put("last_boot_marker", r.lastBootMarker);
        v.put("boot_token", r.bootToken);
        v.put("tz_id", r.tzId);
        v.put("anomaly_count", r.anomalyCount);
        db().insertWithOnConflict("quota_state", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void bumpAnomaly(String tzId) {
        db().execSQL("UPDATE quota_state SET anomaly_count = anomaly_count + 1, tz_id = ? WHERE id=1",
                new Object[]{tzId});
    }
}
