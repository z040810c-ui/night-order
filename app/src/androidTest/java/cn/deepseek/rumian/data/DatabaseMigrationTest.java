package cn.deepseek.rumian.data;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** M0：v1 -> v2 schema 迁移，旧数据保留，默认作息 23:30–07:00，重复迁移幂等。 */
@RunWith(AndroidJUnit4.class)
public class DatabaseMigrationTest {

    private Context ctx;
    private File dbFile;
    private int oldStart;
    private int oldEnd;

    @Before public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        dbFile = ctx.getDatabasePath("m0-migration-test.db");
        if (dbFile.exists()) dbFile.delete();
        File wal = new File(dbFile.getPath() + "-wal");
        File shm = new File(dbFile.getPath() + "-shm");
        if (wal.exists()) wal.delete();
        if (shm.exists()) shm.delete();
        android.content.SharedPreferences sp = ctx.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE);
        oldStart = sp.getInt("start_min", -1);
        oldEnd = sp.getInt("end_min", -1);
    }

    @After public void tearDown() {
        if (dbFile.exists()) dbFile.delete();
        android.content.SharedPreferences.Editor e = ctx.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE).edit();
        if (oldStart < 0) e.remove("start_min"); else e.putInt("start_min", oldStart);
        if (oldEnd < 0) e.remove("end_min"); else e.putInt("end_min", oldEnd);
        e.commit();
    }

    @Test public void v1MigratesAndPreservesOldData() {
        SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(dbFile, null);
        for (String sql : Schema.CREATE_ALL) db.execSQL(sql);
        long now = System.currentTimeMillis();
        db.execSQL("INSERT INTO monthly_quota(month_key,used,limit_count,updated_at) VALUES(?,?,?,?)",
                new Object[]{"2026-11", 2, 3, now});
        db.execSQL("INSERT INTO audit_log(ts,action,detail) VALUES(?,?,?)",
                new Object[]{now, "M0_TEST", "preserve"});
        db.setVersion(1);
        db.close();

        SQLiteDatabase reopened = SQLiteDatabase.openOrCreateDatabase(dbFile, null);
        DatabaseManager.migrateV1ToV2(reopened, ctx);

        try (Cursor c = reopened.rawQuery("SELECT used FROM monthly_quota WHERE month_key='2026-11'", null)) {
            assertTrue(c.moveToFirst());
            assertEquals(2, c.getInt(0));
        }
        try (Cursor c = reopened.rawQuery("SELECT COUNT(*) FROM audit_log WHERE action='M0_TEST'", null)) {
            assertTrue(c.moveToFirst());
            assertEquals(1, c.getInt(0));
        }
        try (Cursor c = reopened.rawQuery("SELECT bed_min,wake_min,status,is_default FROM sleep_plans", null)) {
            assertTrue(c.moveToFirst());
            assertEquals(23 * 60 + 30, c.getInt(0));
            assertEquals(7 * 60, c.getInt(1));
            assertEquals("ACTIVE", c.getString(2));
            assertEquals(1, c.getInt(3));
            assertEquals(1, c.getCount());
        }
        try (Cursor c = reopened.rawQuery("SELECT COUNT(*) FROM plan_runtime", null)) {
            assertTrue(c.moveToFirst());
            assertEquals(1, c.getInt(0));
        }
        android.content.SharedPreferences sp = ctx.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE);
        assertEquals(23 * 60 + 30, sp.getInt("start_min", -1));
        assertEquals(7 * 60, sp.getInt("end_min", -1));

        // 幂等：重复迁移不重复插入默认计划
        DatabaseManager.migrateV1ToV2(reopened, ctx);
        try (Cursor c = reopened.rawQuery("SELECT COUNT(*) FROM sleep_plans", null)) {
            assertTrue(c.moveToFirst());
            assertEquals(1, c.getInt(0));
        }
        reopened.close();
    }
}
