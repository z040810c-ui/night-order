package cn.deepseek.rumian.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.concurrent.Callable;

/**
 * 阶段 1 数据层入口。
 * 版本唯一来源 = DATABASE_VERSION（底层 PRAGMA user_version），不额外建 schema_version 表。
 */
public final class DatabaseManager extends SQLiteOpenHelper {

    public static final String DB_NAME = "nightorder.db";
    public static final int DATABASE_VERSION = 2;

    private static volatile DatabaseManager instance;
    private final Context appContext;

    public static DatabaseManager get(Context c) {
        if (instance == null) {
            synchronized (DatabaseManager.class) {
                if (instance == null) {
                    instance = new DatabaseManager(c.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private DatabaseManager(Context c) {
        super(c, DB_NAME, null, DATABASE_VERSION);
        this.appContext = c.getApplicationContext();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.beginTransaction();
        try {
            for (String sql : Schema.CREATE_ALL) db.execSQL(sql);
            for (String sql : Phase2Schema.CREATE_ALL) db.execSQL(sql);
            Phase2Schema.seedIfEmpty(db, System.currentTimeMillis());
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        // quota_state 初始行由 QuotaStateDao 首次访问时写入
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) migrateV1ToV2(db, appContext);
    }

    /**
     * v1→v2：只新增表/索引与默认计划，不删除旧表数据。
     * 事务提交成功后才更新 Prefs 作息镜像；事务失败不改变 Prefs。
     */
    static void migrateV1ToV2(SQLiteDatabase db, Context context) {
        boolean committed = false;
        db.beginTransaction();
        try {
            for (String sql : Phase2Schema.CREATE_ALL) db.execSQL(sql);
            Phase2Schema.seedIfEmpty(db, System.currentTimeMillis());
            db.setTransactionSuccessful();
            committed = true;
        } finally {
            db.endTransaction();
        }
        if (committed) {
            // 只重置作息配置镜像；其他 Prefs 键一律不动。
            context.getSharedPreferences("rumian_prefs", Context.MODE_PRIVATE).edit()
                    .putInt("start_min", Phase2Schema.DEFAULT_BED_MIN)
                    .putInt("end_min", Phase2Schema.DEFAULT_WAKE_MIN)
                    .commit();
        }
    }

    /** 事务封装：异常回滚并向上抛出。 */
    public <T> T tx(Callable<T> body) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            T r = body.call();
            db.setTransactionSuccessful();
            return r;
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            db.endTransaction();
        }
    }

    public int dbVersion() {
        try {
            return getReadableDatabase().getVersion();
        } catch (Exception e) {
            return -1;
        }
    }
}
