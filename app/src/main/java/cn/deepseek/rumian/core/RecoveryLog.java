package cn.deepseek.rumian.core;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 恢复通道专用文件日志：不依赖数据库、不依赖普通业务代码。
 * 单文件上限 256KB，超过后轮转一份 recovery.log.1。
 */
public final class RecoveryLog {

    private static final String FILE = "recovery.log";
    private static final long MAX_BYTES = 256 * 1024;

    private RecoveryLog() {}

    public static synchronized void write(Context c, String tag, String msg) {
        try {
            File dir = c.getFilesDir();
            if (dir == null) return;
            File f = new File(dir, FILE);
            if (f.exists() && f.length() > MAX_BYTES) {
                File old = new File(dir, FILE + ".1");
                if (old.exists()) old.delete();
                f.renameTo(old);
            }
            String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
            try (FileWriter w = new FileWriter(f, true)) {
                w.write(ts + " [" + tag + "] " + msg + "\n");
            }
        } catch (Throwable ignored) {
            // 日志失败不影响恢复主流程
        }
    }
}
