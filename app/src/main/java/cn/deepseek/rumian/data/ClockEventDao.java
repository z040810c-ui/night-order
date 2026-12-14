package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

/** 时钟/时区异常记录。 */
public final class ClockEventDao {

    private final Context ctx;

    public ClockEventDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public void append(String anomalyType, long wallTs, long elapsedMs, String tzId,
                       String monthBefore, String monthAfter) {
        ContentValues v = new ContentValues();
        v.put("ts", System.currentTimeMillis());
        v.put("wall_ts", wallTs);
        v.put("elapsed_ms", elapsedMs);
        v.put("tz_id", tzId);
        v.put("anomaly_type", anomalyType);
        v.put("month_before", monthBefore);
        v.put("month_after", monthAfter);
        db().insert("clock_events", null, v);
    }
}
