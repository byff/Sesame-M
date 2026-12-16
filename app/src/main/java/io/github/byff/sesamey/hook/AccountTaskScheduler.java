package io.github.byff.sesamey.hook;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import io.github.byff.sesamey.data.AccountSwitchConfig;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.TimeUtil;

/**
 * 账号定时任务调度器：按「账号 × 功能模块 × 时间点」到点执行。
 *
 * <p>与「切换账号定时执行」（{@code accountSwitchScheduleTimes}）是两件事：
 * 那个是全局一份，到点后终止当前任务、20 秒后切到常态保持账号，再把**所有**账号依次跑一遍；
 * 这里每个账号单独指定「什么时刻跑哪些功能模块」，到点只跑那些模块，跑完切回执行前的账号。
 *
 * <p>与账号设置里的「定时唤醒」「定时执行」也不是一回事：
 * 那两个存在各账号自己的配置里，只对当时登录的那个账号生效；
 * 这里是全局一份、明确指定账号的独立定时。
 *
 * <p>时间点判定沿用「切换账号定时执行」的做法：
 * 时间点落在 (上次检查, 本次检查] 区间内即命中，
 * 并按「日期|时间」去重，同一天同一时刻只触发一次；进程刚启动时只记起点，不补触发历史时间点。
 */
public final class AccountTaskScheduler {

    private static final String TAG = "AccountTaskScheduler";

    /** 已触发过的时间点（日期+账号+模块+时间），避免同一个时间点重复触发 */
    private static final Set<String> firedPoints = new HashSet<>();

    private static ScheduledExecutorService scheduler;

    /** 上一次检查的时刻，用于判断时间点是否落在两次检查之间 */
    private static volatile long lastCheckAt;

    /** 当前日期的零点毫秒数：跨天时清空去重集合 */
    private static volatile long dayStart;

    private AccountTaskScheduler() {
    }

    /**
     * 启动调度器（幂等）：宿主进程每次重载都会调一次，已在跑就不重复起。
     */
    public static synchronized void start() {
        if (scheduler != null) {
            return;
        }
        try {
            scheduler = Executors.newSingleThreadScheduledExecutor(new DaemonThreadFactory());
            scheduler.scheduleWithFixedDelay(AccountTaskScheduler::tick, 0, 1, TimeUnit.SECONDS);
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#启动失败", t);
        }
    }

    private static void tick() {
        try {
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.readFresh();
            List<AccountSwitchConfig.TaskSchedule> schedules = config.getAccountTaskSchedules();
            if (schedules == null || schedules.isEmpty()) {
                return;
            }
            long now = System.currentTimeMillis();
            long previous = lastCheckAt;
            lastCheckAt = now;
            if (previous <= 0 || now <= previous) {
                // 进程刚启动：只记起点，不补触发历史时间点
                return;
            }
            long todayStart = TimeUtil.getToday().getTimeInMillis();
            if (todayStart != dayStart) {
                dayStart = todayStart;
                firedPoints.clear();
            }
            // 同一账号的多个模块合并成一次切号执行：为一个模块切一次号代价太大
            Map<String, List<String>> groupsByUid = new LinkedHashMap<>();
            for (AccountSwitchConfig.TaskSchedule schedule : schedules) {
                if (schedule == null || schedule.getTimes() == null) {
                    continue;
                }
                for (String time : schedule.getTimes()) {
                    if (!isTriggered(schedule, time, previous, now, todayStart)) {
                        continue;
                    }
                    List<String> groups = groupsByUid.get(schedule.getUid());
                    if (groups == null) {
                        groups = new ArrayList<>();
                        groupsByUid.put(schedule.getUid(), groups);
                    }
                    if (!groups.contains(schedule.getGroupCode())) {
                        groups.add(schedule.getGroupCode());
                    }
                }
            }
            for (Map.Entry<String, List<String>> entry : groupsByUid.entrySet()) {
                List<String> groups = entry.getValue();
                Log.record("账号定时任务：准备切换到 " + entry.getKey()
                        + " 执行 " + groups.size() + " 个功能模块");
                AccountSwitchController.requestCrossAccountExecute(entry.getKey(), groups);
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#检查失败", t);
        }
    }

    /**
     * 判断这个时间点是否落在 (previous, now] 区间内，并且是今天还没触发过的。
     */
    private static boolean isTriggered(AccountSwitchConfig.TaskSchedule schedule, String time,
                                      long previous, long now, long todayStart) {
        if (schedule == null || schedule.getUid() == null || schedule.getGroupCode() == null
                || time == null || time.trim().isEmpty()) {
            return false;
        }
        Calendar calendar = TimeUtil.getCalendarByTimeStr(now, time.trim());
        if (calendar == null) {
            return false;
        }
        long scheduledAt = calendar.getTimeInMillis();
        if (scheduledAt <= previous || scheduledAt > now) {
            return false;
        }
        // 去重：同一天同一账号同一模块的同一时刻只触发一次
        String key = todayStart + "|" + schedule.getUid() + "|" + schedule.getGroupCode() + "|" + time.trim();
        return firedPoints.add(key);
    }

    /** 守护线程：宿主进程退出时不留残余线程 */
    private static final class DaemonThreadFactory implements ThreadFactory {

        @Override
        public Thread newThread(Runnable r) {
            Thread thread = new Thread(r, "sesame-account-task-scheduler");
            thread.setDaemon(true);
            return thread;
        }
    }
}
