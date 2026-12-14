package cn.deepseek.rumian.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 暂停时间线（M1）：每个计划最多一个未闭合区间。 */
public final class PlanPauseDao {

    public static final class Row {
        public long id;
        public String pauseId;
        public long planId;
        public long fromTs;
        public Long resumeTs;
        public String pauseSleepDate;
    }

    private final Context ctx;

    public PlanPauseDao(Context c) { this.ctx = c.getApplicationContext(); }

    private SQLiteDatabase db() { return DatabaseManager.get(ctx).getWritableDatabase(); }

    public Row openFor(long planId) {
        try (Cursor c = db().query("plan_pause_periods", null,
                "plan_id=? AND resume_ts IS NULL", new String[]{String.valueOf(planId)},
                null, null, "id DESC", "1")) {
            return c.moveToFirst() ? map(c) : null;
        }
    }

    public List<Row> allFor(long planId) {
        List<Row> out = new ArrayList<>();
        try (Cursor c = db().query("plan_pause_periods", null, "plan_id=?",
                new String[]{String.valueOf(planId)}, null, null, "pause_from_ts ASC")) {
            while (c.moveToNext()) out.add(map(c));
        }
        return out;
    }

    public synchronized Row open(long planId, long fromTs, String pauseSleepDate, String reason) {
        Row existing = openFor(planId);
        if (existing != null) return existing;
        String id = UUID.randomUUID().toString();
        ContentValues v = new ContentValues();
        v.put("pause_id", id);
        v.put("plan_id", planId);
        v.put("pause_from_ts", fromTs);
        v.put("pause_sleep_date", pauseSleepDate);
        v.put("reason", reason);
        v.put("created_ts", System.currentTimeMillis());
        v.put("updated_ts", System.currentTimeMillis());
        db().insertOrThrow("plan_pause_periods", null, v);
        return openFor(planId);
    }

    public synchronized boolean resume(long planId, long resumeTs) {
        ContentValues v = new ContentValues();
        v.put("resume_ts", resumeTs);
        v.put("updated_ts", resumeTs);
        return db().update("plan_pause_periods", v,
                "plan_id=? AND resume_ts IS NULL", new String[]{String.valueOf(planId)}) == 1;
    }

    private Row map(Cursor c) {
        Row r = new Row();
        r.id = c.getLong(c.getColumnIndexOrThrow("id"));
        r.pauseId = c.getString(c.getColumnIndexOrThrow("pause_id"));
        r.planId = c.getLong(c.getColumnIndexOrThrow("plan_id"));
        r.fromTs = c.getLong(c.getColumnIndexOrThrow("pause_from_ts"));
        int i = c.getColumnIndex("resume_ts");
        if (i >= 0 && !c.isNull(i)) r.resumeTs = c.getLong(i);
        r.pauseSleepDate = c.getString(c.getColumnIndexOrThrow("pause_sleep_date"));
        return r;
    }
}
