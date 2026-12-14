package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** T5 成功后固定的记录归属；启动补偿只读这里，不重新推导历史窗口。 */
public final class UnlockAttributionDao {

    public static final class Row {
        public String requestId;
        public Long planId;
        public String sleepDate;
        public String operationId;
        public String basis;
        public long lockedTs;
    }

    private final Context ctx;

    public UnlockAttributionDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public Row get(String requestId) {
        try (Cursor c = db().query("unlock_attributions", null, "request_id=?",
                new String[]{requestId}, null, null, null)) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    public synchronized boolean insert(String requestId, Long planId, String sleepDate,
                                       String operationId, String basis, long now) {
        ContentValues v = new ContentValues();
        v.put("request_id", requestId);
        v.put("plan_id", planId);
        v.put("sleep_date", sleepDate);
        v.put("operation_id", operationId);
        v.put("basis", basis);
        v.put("locked_ts", now);
        v.put("created_ts", now);
        return db().insertWithOnConflict("unlock_attributions", null, v,
                SQLiteDatabase.CONFLICT_IGNORE) > 0;
    }

    private Row map(Cursor c) {
        Row r = new Row();
        r.requestId = c.getString(c.getColumnIndexOrThrow("request_id"));
        int i = c.getColumnIndex("plan_id");
        if (i >= 0 && !c.isNull(i)) r.planId = c.getLong(i);
        r.sleepDate = c.getString(c.getColumnIndexOrThrow("sleep_date"));
        r.operationId = c.getString(c.getColumnIndexOrThrow("operation_id"));
        r.basis = c.getString(c.getColumnIndexOrThrow("basis"));
        r.lockedTs = c.getLong(c.getColumnIndexOrThrow("locked_ts"));
        return r;
    }
}
