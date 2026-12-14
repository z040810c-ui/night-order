package cn.deepseek.rumian.core;

import android.content.Context;
import android.os.SystemClock;

import java.util.TimeZone;

import cn.deepseek.rumian.data.ClockEventDao;
import cn.deepseek.rumian.data.QuotaDao;
import cn.deepseek.rumian.data.QuotaStateDao;
import cn.deepseek.rumian.logic.MonthKey;
import cn.deepseek.rumian.logic.QuotaPolicy;

/**
 * 月度额度（阶段 1 步骤 2 最小实现）。
 * 月份推进使用 QuotaPolicy；启动实例校验在步骤 5 接入 BootSessionManager。
 */
public final class QuotaManager {

    public static final int LIMIT = 3;

    public static final class Quota {
        public String monthKey;
        public int used;
        public int limit;
        public int remaining;
        @Override public String toString() {
            return "month=" + monthKey + " used=" + used + "/" + limit + " remaining=" + remaining;
        }
    }

    private QuotaManager() {}

    /** 首次访问初始化 quota_state 与当月额度行；跨月时按策略推进。 */
    public static synchronized void ensureInitialized(Context c) {
        ensureInitialized(c, BootSessionManager.current(c));
    }

    public static synchronized void ensureInitialized(Context c, BootSessionManager.Info boot) {
        QuotaStateDao stateDao = new QuotaStateDao(c);
        QuotaDao quotaDao = new QuotaDao(c);
        QuotaStateDao.Row st = stateDao.load();
        long nowWall = System.currentTimeMillis();
        long nowElapsed = SystemClock.elapsedRealtime();
        String tz = TimeZone.getDefault().getID();
        String nowMonth = MonthKey.of(nowWall, tz);

        if (st == null) {
            QuotaStateDao.Row n = new QuotaStateDao.Row();
            n.lastConfirmedMonth = nowMonth;
            n.lastWallTs = nowWall;
            n.lastElapsedMs = nowElapsed;
            n.lastBootMarker = 0;
            n.bootToken = boot == null ? LockStateStore.currentBootToken() : boot.bootToken;
            n.tzId = tz;
            n.anomalyCount = 0;
            stateDao.save(n);
            quotaDao.ensureMonth(nowMonth, LIMIT);
            return;
        }

        QuotaPolicy.Inputs in = new QuotaPolicy.Inputs();
        in.lastConfirmedMonth = st.lastConfirmedMonth;
        in.lastConfirmedWall = st.lastWallTs;
        in.lastConfirmedElapsed = st.lastElapsedMs;
        in.nowMonth = nowMonth;
        in.nowWall = nowWall;
        in.nowElapsed = nowElapsed;
        in.sameBoot = boot != null && boot.sameBoot;
        in.bootIdentityUnverified = boot != null && boot.unverified;

        QuotaPolicy.Decision d = QuotaPolicy.decide(in);
        if (d.anomaly != null) {
            new ClockEventDao(c).append(d.anomaly, nowWall, nowElapsed, tz,
                    st.lastConfirmedMonth, nowMonth);
            stateDao.bumpAnomaly(tz);
        }
        quotaDao.ensureMonth(d.effectiveMonth, LIMIT);
        // 只有确实推进到当前月时才更新"最后确认月份"
        if (d.kind == QuotaPolicy.Kind.ADVANCE) {
            st.lastConfirmedMonth = d.effectiveMonth;
            st.lastWallTs = nowWall;
            st.lastElapsedMs = nowElapsed;
            st.tzId = tz;
            st.bootToken = LockStateStore.currentBootToken();
            stateDao.save(st);
        } else if (nowWall > st.lastWallTs) {
            st.lastWallTs = nowWall;
            st.lastElapsedMs = nowElapsed;
            stateDao.save(st);
        }
    }

    public static String effectiveMonth(Context c) {
        ensureInitialized(c);
        QuotaStateDao.Row st = new QuotaStateDao(c).load();
        if (st != null && st.lastConfirmedMonth != null) return st.lastConfirmedMonth;
        return MonthKey.of(System.currentTimeMillis(), TimeZone.getDefault().getID());
    }

    public static Quota quota(Context c) {
        ensureInitialized(c);
        String month = effectiveMonth(c);
        QuotaDao.Row row = new QuotaDao(c).get(month);
        Quota q = new Quota();
        q.monthKey = month;
        q.limit = LIMIT;
        q.used = row == null ? 0 : row.used;
        q.remaining = Math.max(0, q.limit - q.used);
        return q;
    }
}
