package io.github.byff.sesamey.hook;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.byff.sesamey.data.AccountSwitchConfig;
import io.github.byff.sesamey.data.ModelGroup;
import io.github.byff.sesamey.data.task.ModelTask;
import io.github.byff.sesamey.model.normal.base.BaseModel;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.NetworkUtil;
import io.github.byff.sesamey.util.NotificationUtil;
import io.github.byff.sesamey.util.ReloginState;
import io.github.byff.sesamey.util.StringUtil;
import io.github.byff.sesamey.util.TimeUtil;

/**
 * 自动切换登录账号调度器。
 *
 * 触发条件：开关开启 + 当前账号任务全部结束（不含未来到点的定时子任务）
 *          + 当前账号运行时长达到「切号等待间隔」。
 * 轮次：一轮 = 所有可用账号各访问一次，收尾在「轮次收尾账号」上；走完后等轮次间隔再开始下一轮。
 *          轮次收尾账号 = 常态保持账号；没配常态保持账号（或它没有登录记录）时，
 *          退回列表里第一个可用账号 —— 早先收尾只认常态保持账号，
 *          导致没配常态账号时一轮永远走不完、轮次间隔永远不触发。
 * 切号顺序：按 config_common.json 中的账号列表顺序循环；
 *          本轮所有可用账号都访问过、且当前账号或切号目标就是轮次收尾账号时，这一轮才算走完，
 *          随即切回收尾账号并**不启动任务**，等「切号轮次间隔」到了再开始下一轮；
 *          轮次间隔的计时起点是「本轮走完的那一刻」，不是切入第一个账号时。
 * 轮次状态：本轮已访问的账号、轮次收尾时刻、轮次等待到期时刻都落在 config_common.json 里，
 *          支付宝进程重启后接着上一轮继续，不会因为重启把正在等的轮次间隔作废、
 *          也不会让同一个账号连跑两轮任务。
 * 定时切号：config_common.json 中配置的「切换账号定时执行」到点后，立即终止当前账号任务，
 *          固定等待 20 秒后切换到常态保持账号并执行一轮（设置方式与定时执行相同：HH/HHmm/HHmmss，逗号分隔）。
 *          「已触发但还没切完」这个状态也落在 config_common.json 里：
 *          切号本身要十几秒（等支付宝真正切过去），这期间进程被杀是常事，
 *          状态只在内存里的话这次定时切号就永久丢了 ——
 *          支付宝会一直停在非常态保持账号上，直到下一个定时点。
 */
public final class AccountSwitchController {

    public interface Host {
        String currentUid();

        boolean isReadyForSwitch();

        /** 初始化指定账号；startMain=false 时只加载配置，不启动任务 */
        boolean initialize(String uid, boolean startMain);

        void pause();

        void resume();
    }

    private static final String TAG = "AccountSwitch";

    /** 任务刚结束时留一点缓冲，避免任务链切换间隙误判为全部完成 */
    private static final long IDLE_GRACE_MILLIS = 5_000L;
    private static final long SWITCH_POLL_INTERVAL_MILLIS = 500L;
    private static final int SWITCH_POLL_COUNT = 40;
    private static final long FAILED_RETRY_MILLIS = 60_000L;
    /** 目标账号需要重新登录时，重试没有意义，拉长到 10 分钟再试一次 */
    private static final long MANUAL_LOGIN_RETRY_MILLIS = 10 * 60_000L;
    /** 轮次等待期间输出等待状态的间隔 */
    private static final long ROUND_WAIT_LOG_INTERVAL_MILLIS = 30 * 60_000L;
    /** 账号列表不足时补充读取支付宝账号的最小间隔 */
    private static final long ACCOUNT_SYNC_INTERVAL_MILLIS = 30_000L;
    /** 账号列表够用时的定期复核间隔：新登录的账号会自动追加到列表末尾 */
    private static final long ACCOUNT_RESYNC_INTERVAL_MILLIS = 30 * 60_000L;
    /** 启动后延迟读取支付宝账号，等宿主框架就绪，避免和宿主启动流程抢服务 */
    private static final long STARTUP_SYNC_DELAY_MILLIS = 10_000L;
    /** 进程启动后的冷却时间，期间不切号，避免干扰支付宝自身的启动/登录流程 */
    private static final long STARTUP_SETTLE_MILLIS = 60_000L;
    /**
     * 两次切号之间的最小间隔：防止「一轮跑完就切」切得过快。
     * <p>切号会重载账号配置、重新登录支付宝并再跑一轮，
     * 间隔太短会让支付宝反复切换登录态，容易触发风控；
     * 同时也保证新旧账号的登录态有足够时间稳定下来。
     */
    private static final long MIN_SWITCH_GAP_MILLIS = 3 * 60_000L;
    /**
     * 切号前等待旧账号任务真正退出的超时。
     * <p>不等待就会让旧账号的收尾动作与新账号的任务重叠（两个账号同时处理同一个任务）。
     */
    private static final long WAIT_TASK_STOPPED_MILLIS = 30_000L;
    /** 定时切号：终止当前任务后到切换之间的固定间隔（20 秒） */
    private static final long SCHEDULE_SWITCH_DELAY_MILLIS = 20_000L;
    /** 定时切号失败后的最大重试次数（每次间隔 FAILED_RETRY_MILLIS） */
    private static final int SCHEDULED_MAX_RETRY = 3;
    /**
     * 因网络不可用导致的定时切号失败：重试间隔。
     * <p>比普通失败（60 秒）长一些：网络不通时重试再快也没用，
     * 反而会白耗重试次数、把落盘标记提前作废。
     */
    private static final long NETWORK_FAILED_RETRY_MILLIS = 3 * 60_000L;
    /**
     * 网络类失败可重试的上限。
     * <p>网络不通属于临时故障，不该因为它把当天这一轮切号作废；
     * 但也不能无限重试，故给一个比普通重试（3 次）宽松的上限。
     */
    private static final int NETWORK_MAX_RETRY = 5;
    /**
     * 落盘的「待执行定时切号」最长保留多久：超过就当作过期，丢弃。
     * <p>
     * 定时切号触发后有 20 秒的切换窗口，这期间进程被杀是常事；
     * 恢复它是为了不让「到点切回常态账号」这个动作凭空消失。
     * 但隔了一夜再打开支付宝还去执行昨天的定时切号就没意义了（那一轮早过去了），
     * 所以给个上限：超过 6 小时就丢弃。
     */
    private static final long SCHEDULED_SWITCH_MAX_AGE_MILLIS = 6 * 60 * 60_000L;
    /**
     * 落盘的轮次状态最长保留多久：超过就当作过期，重新起算一轮。
     * <p>一轮的最长跨度是「执行间隔 + 轮次间隔」，两项各自上限都是 24 小时，
     * 这里给一天多的余量。定这个上限是为了挡住「支付宝关了两天后再打开」——
     * 那种情况下把两天前的访问进度接回来，会让本轮跳过几个账号。
     */
    private static final long ROUND_STATE_MAX_AGE_MILLIS = 30 * 60 * 60_000L;

    private static final Object LOCK = new Object();

    private static volatile Host host;
    private static volatile boolean paused;
    private static volatile boolean switching;

    /** 时段拦截日志只记一次，避免每秒重复刷屏 */
    private static boolean switchWindowBlockedLogged = false;

    /**
     * 当前时刻是否在「切号锁定时段」内。
     * <p>时段格式「HHMM-HHMM」如 2200-0600；结束不早于开始视为跨零点（结束落在次日）。
     * 留空或非法写法表示全天都能切。
     */
    private static boolean isInSwitchWindow(long now) {
        String window = AccountSwitchConfig.getAccountSwitchLockWindow();
        if (window == null || window.trim().isEmpty()) {
            return true;
        }
        String[] parts = window.trim().split("-");
        if (parts.length != 2) {
            return true;
        }
        Integer start = parseClockMinutes(parts[0].trim());
        Integer end = parseClockMinutes(parts[1].trim());
        if (start == null || end == null || start == end) {
            // 非法或起止相同：按全天可切处理
            return true;
        }
        long dayStart = now - (now % 86400000L);
        long startMs = dayStart + start * 60000L;
        long endMs;
        if (end > start) {
            endMs = startMs + (end - start) * 60000L;
        } else {
            // 跨零点：结束在次日
            endMs = startMs + (24 * 60 - start + end) * 60000L;
        }
        return now >= startMs && now < endMs;
    }

    /** 「HHMM」→ 当日分钟数；非法返回 null */
    private static Integer parseClockMinutes(String time) {
        if (time == null || time.length() != 4) {
            return null;
        }
        for (int i = 0; i < 4; i++) {
            if (!Character.isDigit(time.charAt(i))) {
                return null;
            }
        }
        try {
            int hour = Integer.parseInt(time.substring(0, 2));
            int minute = Integer.parseInt(time.substring(2, 4));
            if (hour > 23 || minute > 59) {
                return null;
            }
            return hour * 60 + minute;
        } catch (Exception e) {
            return null;
        }
    }
    private static volatile boolean awaitingResume;
    private static volatile long resumeAt;
    /** 轮次等待结束后要切入的账号；为空表示等待结束直接恢复当前账号 */
    private static volatile String pendingSwitchUid;
    /**
     * pendingSwitchUid 是否已解析。
     * <p>进程重启恢复的轮次等待没有记录下一轮起点，需要到点时补算一次；
     * 这个标志保证只补算一次，不会在每秒的 tick 里反复调反射读支付宝账号。
     */
    private static volatile boolean pendingSwitchResolved = true;
    private static volatile long runStartTime;
    private static volatile long tasksStartedAt;
    private static volatile long idleSince;
    private static volatile long nextAttemptAt;
    /**
     * 落盘里是否存在轮次状态。
     * <p>tick 每秒跑一次，若每次都去写磁盘清状态，开关关闭时会变成每秒一次写盘。
     * 用这个标志记住「落盘里确实有东西」，没有就不写。
     */
    private static volatile boolean roundStatePersisted = false;
    /**
     * 当前驻留账号的 uid：用于判断「是不是换账号了」。
     * <p>只有换账号才重置 {@link #residentSince}，重载配置不算换号。
     */
    private static volatile String residentUid;
    /**
     * 切入当前账号的时刻：切号判定「这个账号已经待了多久」的基准。
     * <p>与 {@link #runStartTime} 的区别：runStartTime 是「本轮任务开始运行」，
     * 每次重载/恢复都会刷新；residentSince 是「切入这个账号」，只有换账号才刷新。
     */
    private static volatile long residentSince;
    /** 本账号是否已经输出过「等待切号间隔」的提示，避免重复刷日志 */
    private static volatile boolean intervalWaitLogged;
    /** 上一次输出轮次等待状态的时间 */
    private static volatile long roundWaitLastLogAt;
    /** 轮次切号连续网络失败次数：超过上限就放弃本次切换，转入轮次等待 */
    private static volatile int resumeNetworkRetryCount = 0;

    private static volatile long lastAccountSync;
    private static volatile long lastSwitchEndAt;
    /**
     * 本轮已访问过的账号 uid 集合。
     * <p>一轮 = 把所有可用账号各访问一次。用集合记录进度，
     * 比「锚点 + 下标推算」稳得多：启动时停在哪个账号、
     * 中途账号登录记录失效、列表顺序调整，都不会把访问进度算错。
     * <p>切走账号 X 说明 X 这一轮的任务已跑完，X 计入本集合；
     * 目标是常态保持账号、且本集合已覆盖所有可用账号时，这一轮才算走完。
     */
    private static final Set<String> roundVisited = new HashSet<>();

    /**
     * 清空本轮访问记录。
     * <p>只清集合本身：轮次计时（roundFinishedAt）与落盘状态由各调用点按语义自行处理——
     * 新一轮开始时两者都要清，而 restoreRoundState 加载进度时只清集合再回填，
     * 不能连带清掉刚读进来的轮次进度。
     */
    private static void clearRoundVisited() {
        roundVisited.clear();
    }
    /**
     * 本轮所有账号都跑完的时刻：轮次间隔从这里起算。
     * <p>0 表示本轮还没走完。轮次间隔的语义是「所有账号轮完一圈后等多久」，
     * 计时起点必须是圈跑完的那一刻，不能从切入第一个账号时算
     * （那会把各账号自己跑任务的时间白白吃掉）。
     */
    private static volatile long roundFinishedAt;
    /** 定时切号已触发并终止任务，到该时刻后切换到保持账号；0 表示没有待执行的定时切号 */
    private static volatile long scheduledSwitchAt;
    /**
     * 有一次「定时切号」已触发但还没切完。
     * <p>
     * 切号本身要十几秒（等支付宝真正切过去），这期间进程可能被杀（清后台、系统回收、支付宝自己重启）。
     * 这个标志配合磁盘上的 accountSwitchScheduledSwitchAt，
     * 保证「进程死在切号中途」时这次定时切号不会丢 ——
     * 否则支付宝会一直停在非常态保持账号上，直到下一个定时点。
     */
    private static volatile boolean scheduledSwitchPending = false;
    /**
     * 落盘里是否存在「已触发但还没切完」的定时切号。
     * <p>用来避免每秒都去写盘清它：只有确实标记过才写。
     */
    private static volatile boolean scheduledSwitchPersisted = false;
    /**
     * 当前这次待执行的定时切号是从落盘恢复出来的。
     * <p>恢复出来的切号失败时也要重试：它是上一进程没做完的事，
     * 不能因为这一次读不到账号就丢掉（丢掉就等于回到「永久丢失」的老问题）。
     */
    private static volatile boolean scheduledSwitchRestored = false;
    /** 上一次检查定时切号时间点的时刻，用于判断时间点是否落在两次检查之间 */
    private static volatile long lastScheduleCheckAt;
    /** 定时切号失败后的重试计数，成功后清零 */
    private static volatile int scheduledRetryCount;
    /** 已触发过的定时切号时间点（日期+时间），避免同一个时间点重复触发 */
    private static final Set<String> firedSchedulePoints = new HashSet<>();
    private static volatile long scheduleDayStart;

    private static volatile long processStartAt;

    private static final AtomicBoolean syncRequested = new AtomicBoolean();

    /**
     * 跨账号执行正在进行（切到别的账号跑模块，再切回来）。
     * <p>
     * 不复用 switching：那个标志会被 doSwitch / resumeSwitch / switchToHoldAndRun
     * 的 finally 清掉，跨账号执行结束时顺手把它清掉，
     * 别的流程还在跑却以为没人在切号，账号就会来回横跳。
     */
    private static volatile boolean crossAccountBusy = false;
    /**
     * 跨账号执行的代际号：每次发起 +1。
     * <p>
     * 排队等待时账号可能已经变了，执行时要用当前实际状态判断，
     * 用代际号确认「我仍是最新发起的那一次」，防止旧请求覆盖新请求的结果。
     */
    private static volatile long crossAccountSeq = 0L;
    /**
     * 跨账号执行的中止请求：被定时切号抢占时置位，让在途的事务在下一个检查点退出。
     */
    private static volatile boolean crossAbort = false;
    /** 跨账号执行抢占轮次切号中：置位后切号流程提前退出，轮次状态作废 */
    private static volatile boolean manualPreempt = false;
    /** 跨账号执行的最大等待时长：模块卡住时不至于永远占着账号 */
    private static final long CROSS_EXECUTE_TIMEOUT_MILLIS = 10 * 60_000L;
    /** 抢占轮次切号的等待上限：等不到就放弃这次跨账号执行 */
    private static final long PREEMPT_WAIT_MILLIS = 30_000L;
    /** 跨账号执行轮询任务是否结束的间隔 */
    private static final long CROSS_EXECUTE_POLL_MILLIS = 500L;

    private static ScheduledExecutorService scheduler;
    private static ExecutorService switchExecutor;
    private static ExecutorService syncExecutor;

    /**
     * 跨账号执行的独立线程池：不能复用 switchExecutor。
     * <p>
     * switchExecutor 是单线程的，跨账号执行一旦占住它，
     * 定时切号就只能排队等着，「到点抢占当前任务」的语义直接失效。
     */
    private static ExecutorService crossExecutor;

    private AccountSwitchController() {
    }

    public static void configure(Host newHost) {
        synchronized (LOCK) {
            host = newHost;
            if (processStartAt <= 0) {
                processStartAt = System.currentTimeMillis();
                // 进程刚起：把上一进程留下的轮次状态接回来。
                // 不接回来的话，正在等的轮次间隔会被作废，模块按「刚启动」立刻再跑一轮任务，
                // 轮次间隔一次都没生效过，同一个账号还会连跑两轮。
                restoreRoundState();
            }
            if (scheduler == null) {
                scheduler = Executors.newSingleThreadScheduledExecutor(new DaemonThreadFactory());
                scheduler.scheduleWithFixedDelay(AccountSwitchController::tick,
                        0, 1, TimeUnit.SECONDS);
            }
            if (switchExecutor == null) {
                switchExecutor = Executors.newSingleThreadExecutor(new DaemonThreadFactory());
            }
            if (syncExecutor == null) {
                syncExecutor = Executors.newSingleThreadExecutor(new DaemonThreadFactory());
            }
            if (crossExecutor == null) {
                crossExecutor = Executors.newSingleThreadExecutor(new DaemonThreadFactory());
            }
            // 独立定时调度器：与切号调度器互不干扰，幂等启动
            AccountTaskScheduler.start();
        }
    }

    /** 主任务被暂停（切号中/轮次等待中）时，ApplicationHook 不应执行新一轮任务 */
    public static boolean isPaused() {
        return paused;
    }

    /**
     * 切号是否正在执行。
     * <p>比 {@link #isPaused()} 更精确：paused 在「切号中」和「轮次等待中」都为真，
     * 而只有切号真正在跑时，外部的重载请求才需要被拦下。
     */
    public static boolean isSwitching() {
        return switching;
    }

    /**
     * 是否处于「轮次等待」中：一轮已走完并切回了常态保持账号，
     * 正等着「切号轮次间隔」再开始下一轮。
     * <p>等待期间常态保持账号**不执行任务** —— 切回来就再跑一轮不是期望的行为。
     */
    public static boolean isRoundWaiting() {
        return awaitingResume;
    }

    /**
     * 是否有跨账号执行正在进行（切到别的账号跑模块）。
     * <p>
     * 主任务链要用它让路：跨账号执行期间当前账号的任务不该起跑，
     * 否则会跑在错误的账号上。
     */
    public static boolean isCrossAccountBusy() {
        return crossAccountBusy;
    }

    /**
     * 轮次等待的到期时刻：下一轮真正开始的时刻。
     * <p>轮次等待期间状态栏要显示的「下次执行」应该用它，而不是执行间隔排出来的时刻 ——
     * 两者不是一回事：执行间隔是任务链自己的排期，轮次到期才是下一轮开跑的时间。
     */
    public static long getRoundResumeAt() {
        return awaitingResume ? resumeAt : 0L;
    }

    /**
     * 找出落在 {@code (from, to]} 区间内的最近一个「切换账号定时执行」时间点。
     * <p>状态栏的「下次执行」要用它：本轮执行结束到下次执行之间，
     * 如果正好有一个定时切号时间点，那一刻就会终止当前任务并切到保持账号重跑一轮 ——
     * 也就是说这一轮里不会有别的动作了，状态栏该显示那个定时点，
     * 而不是更晚的「下次执行」时刻。
     * <p>已经过去的时间点不参与：定时触发的判定要求时间点落在「上次检查之后」，
     * 过去的时间点当天不会再触发，显示它等于骗人（比如 07:30 才新增 0720）。
     * 所以下界取「区间起点」与「当前时刻」的较大者 ——
     * 这样区间里有多个时间点时，选出的是还没过的最近那个。
     *
     * @param from 区间起点（不含），通常是本轮执行结束的时刻
     * @param to   区间终点（含），通常是执行间隔排出来的下次执行时刻
     * @return 命中的时间点；区间内没有时间点时返回 0
     */
    public static long findSchedulePointIn(long from, long to) {
        long now = System.currentTimeMillis();
        if (from < now) {
            // 下界推到当前时刻：已过去的时间点不会再触发
            from = now;
        }
        if (to <= from) {
            return 0L;
        }
        try {
            // 用 readFresh 绕过读缓存：公共配置是 App 进程写的，
            // 宿主这边缓存里可能还是改之前的时间点
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled()) {
                Log.record("定时点匹配：切号功能未开启，跳过");
                return 0L;
            }
            List<String> times = config.getAccountSwitchScheduleTimes();
            if (times == null || times.isEmpty()) {
                Log.record("定时点匹配：配置里没有时间点，跳过");
                return 0L;
            }
            long best = 0L;
            StringBuilder detail = new StringBuilder();
            for (String time : times) {
                if (StringUtil.isEmpty(time)) {
                    continue;
                }
                // 今天与明天各算一次：区间可能跨零点（如 23:00 → 次日 08:55），
                // 跨天时真正会到点的是明天那一次
                long today = schedulePointMillis(time, false);
                long tomorrow = schedulePointMillis(time, true);
                detail.append(time).append("→今天")
                        .append(today > 0 ? TimeUtil.getTimeStr(today) : "无效")
                        .append("/明天")
                        .append(tomorrow > 0 ? TimeUtil.getTimeStr(tomorrow) : "无效")
                        .append(" ");
                // 今天与明天都要参与匹配：漏掉今天那一次的话，
                // 「今天下午 15:50」永远匹配不上（只剩明天 15:50，超出区间终点）
                best = pickInRange(today, from, to, best);
                best = pickInRange(tomorrow, from, to, best);
            }
            Log.record("定时点匹配：区间=(" + TimeUtil.getTimeStr(from) + ", "
                    + TimeUtil.getTimeStr(to) + "] " + detail + "命中="
                    + (best > 0 ? TimeUtil.getTimeStr(best) : "无"));
            return best;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#定时点匹配失败", t);
            return 0L;
        }
    }

    /** 取某个时间点在今天（或明天）的时刻；{@code nextDay} 为真时取明天那一次 */
    private static long schedulePointMillis(String time, boolean nextDay) {
        try {
            Calendar base = TimeUtil.getToday();
            if (nextDay) {
                base.add(Calendar.DATE, 1);
            }
            Calendar calendar = TimeUtil.getCalendarByTimeStr(base, time);
            return calendar == null ? 0L : calendar.getTimeInMillis();
        } catch (Throwable t) {
            return 0L;
        }
    }

    /** 时刻落在 {@code (from, to]} 内就取它，否则保持原值 */
    private static long pickInRange(long at, long from, long to, long current) {
        if (at <= 0 || at <= from || at > to) {
            return current;
        }
        return current == 0L || at < current ? at : current;
    }

    /**
     * 账号开始运行（没有换账号）：刷新运行起点即可。
     * <p>驻留计时与轮次等待状态**不能**在这里重置：
     * 重载配置（{@code runInit}）也会走到这里，那不是换账号。
     * 原实现在这里清空了 awaitingResume / pendingSwitchUid，
     * 于是「保存配置」恰好落在轮次等待中时，等待被静默取消，常态保持账号再也不会切走。
     */
    public static void onRunResumed(String uid) {
        long now = System.currentTimeMillis();
        runStartTime = now;
        tasksStartedAt = 0;
        idleSince = 0;
        intervalWaitLogged = false;
        if (!StringUtil.isEmpty(uid) && !uid.equals(residentUid)) {
            // 以支付宝实际登录账号为准复核一次：切号过程中传进来的 uid 可能还是旧账号，
            // 那时若直接重置驻留计时，会把「刚切入新账号」的计时清零，切号间隔永远不满。
            String actual = AlipayAccountSwitchBridge.currentUid();
            if (!StringUtil.isEmpty(actual) && !actual.equals(residentUid)) {
                residentUid = actual;
                residentSince = now;
                Log.record("自动切号🔄️ 检测到登录账号变化为 " + label(actual) + "，重新开始计时");
            }
        }
        Log.record("自动切号🔄️ 账号开始运行: " + label(uid));
    }

    /**
     * 切号完成：登录账号已经换成 {@code uid}。
     * <p>驻留计时从这里重新开始 —— 「切号等待间隔」的语义就是「每个账号至少待多久」，
     * 必须从切入该账号的时刻算起，而不是从任务跑完那刻算。
     */
    public static void onAccountSwitched(String uid) {
        long now = System.currentTimeMillis();
        residentUid = uid;
        residentSince = now;
        runStartTime = now;
        tasksStartedAt = 0;
        idleSince = 0;
        nextAttemptAt = 0;
        awaitingResume = false;
        resumeAt = 0;
        pendingSwitchUid = null;
        pendingSwitchResolved = true;
        intervalWaitLogged = false;
        roundWaitLastLogAt = 0;
        Log.record("自动切号🔄️ 账号开始运行: " + label(uid));
    }

    /**
     * 进程启动时恢复上一进程留下的轮次状态。
     * <p>
     * 轮次状态（本轮已访问的账号、轮次收尾时刻、轮次等待到期时刻）原先只存在内存里，
     * 支付宝进程一重启（切号后重启、被系统回收、手动强停）就全丢了：
     * 正在等的轮次间隔被作废，模块按「刚启动」立刻再跑一轮任务，
     * 于是「切号轮次间隔」形同虚设、同一个账号还会连跑两轮。
     * 现在这些状态落在公共配置文件里，这里把它们接回来。
     */
    private static void restoreRoundState() {
        AccountSwitchConfig.Snapshot config;
        try {
            config = AccountSwitchConfig.readFresh();
        } catch (Throwable t) {
            return;
        }
        long persistedScheduledSwitchAt = config.getAccountSwitchScheduledSwitchAt();
        if (persistedScheduledSwitchAt > 0) {
            long now = System.currentTimeMillis();
            /*
             * 上一进程在「定时切号」的 20 秒切换窗口里被杀了：
             * 到点切回常态保持账号的动作还没做完就丢了，这里把它接回来。
             */
            scheduledSwitchPersisted = true;
            if (!config.isAccountSwitchEnabled()) {
                // 开关已经关掉，这次定时切号不再需要
                clearPersistedScheduledSwitch();
            } else if (now - persistedScheduledSwitchAt > SCHEDULED_SWITCH_MAX_AGE_MILLIS) {
                // 隔太久才再打开支付宝，昨天的定时切号早该作废了
                clearPersistedScheduledSwitch();
                Log.record("自动切号🔄️ 上次定时切号已过期，丢弃");
            } else {
                /*
                 * 切号锁定时段外：重启恢复也不执行定时切号，
                 * 直接丢弃这次过期待切号（时段内不会补触发）。
                 */
                if (!isInSwitchWindow(now)) {
                    clearPersistedScheduledSwitch();
                    Log.record("多账号切换⏸️重启恢复的定时切号不在切号时段["
                            + AccountSwitchConfig.getAccountSwitchLockWindow() + "]内，已跳过");
                    return;
                }
                /*
                 * 抢占式语义：定时切号会打断当前轮次、从常态账号重新走一轮，
                 * 恢复时同样要把轮次状态清掉，再重新走一次 20 秒窗口
                 * （宿主刚起来可能还没就绪，不能立即切）。
                 */
                clearRoundVisited();
                roundFinishedAt = 0L;
                clearPersistedRoundState();
                scheduledSwitchAt = now + SCHEDULE_SWITCH_DELAY_MILLIS;
                scheduledSwitchPending = true;
                scheduledSwitchRestored = true;
                persistScheduledSwitch(scheduledSwitchAt);
                Log.record("自动切号🔄️ 恢复未完成的定时切号，20 秒后切到保持账号");
            }
            return;
        }
        long persistedFinishedAt = config.getAccountSwitchRoundFinishedAt();
        long persistedResumeAt = config.getAccountSwitchRoundResumeAt();
        List<String> persistedVisited = config.getAccountSwitchRoundVisited();
        boolean hasVisited = persistedVisited != null && !persistedVisited.isEmpty();
        if (persistedResumeAt <= 0 && persistedFinishedAt <= 0 && !hasVisited) {
            return;
        }
        // 落盘里确实有轮次状态
        roundStatePersisted = true;
        if (!config.isAccountSwitchEnabled()) {
            // 开关关着时留着旧进度没意义：下次开启会从当前账号重新起算一轮
            clearPersistedRoundState();
            return;
        }
        long now = System.currentTimeMillis();
        long savedAt = config.getAccountSwitchRoundSavedAt();
        if (savedAt > 0 && now - savedAt > ROUND_STATE_MAX_AGE_MILLIS) {
            // 这份轮次状态放太久了（支付宝关了很久才再打开），不是当前这一轮的进度，丢掉重来
            roundStatePersisted = true;
            clearPersistedRoundState();
            Log.record("自动切号🔄️ 上次轮次状态已过期，重新起算一轮");
            return;
        }
        roundFinishedAt = persistedFinishedAt;
        clearRoundVisited();
        if (persistedVisited != null) {
            for (String uid : persistedVisited) {
                if (!StringUtil.isEmpty(uid)) {
                    roundVisited.add(uid);
                }
            }
        }
        if (persistedResumeAt <= 0) {
            /*
             * 上一进程是在一轮进行中退出的：只接回访问进度，等这一轮的任务跑完再切号。
             * <p>落盘里可能带着一个「本轮收尾时刻」：切号过程中（切号要十几秒）被杀时，
             * 访问进度已经记下来了，但轮次等待还没开始写。那个时刻属于**上一轮**，
             * 拿来当这一轮的计时起点会让轮次间隔被算短甚至算成负数（间隔直接失效），
             * 所以这里清掉，等这一轮真正走完时再重新记。
             */
            roundFinishedAt = 0L;
            Log.record("自动切号🔄️ 恢复上一轮的访问进度，已访问 " + roundVisited.size() + " 个账号");
            return;
        }
        if (now >= persistedResumeAt) {
            // 等待期已经过去（支付宝关了很久才再打开）：不再等待，直接恢复正常轮转
            Log.record("自动切号🔄️ 轮次等待期已过，恢复执行");
            roundFinishedAt = 0L;
            clearRoundVisited();
            clearPersistedRoundState();
            return;
        }
        // 还在等待期：常态保持账号停着不跑任务，等到期再开始下一轮
        awaitingResume = true;
        resumeAt = persistedResumeAt;
        pendingSwitchUid = null;
        pendingSwitchResolved = false;
        roundWaitLastLogAt = now;
        Log.record("自动切号🔄️ 恢复轮次等待状态，还需 "
                + ((persistedResumeAt - now + 59_999L) / 60_000L) + " 分钟后开始下一轮");
    }

    /**
     * 把当前轮次进度落盘：进程重启后能接着这一轮继续，而不是从头再来。
     * <p>轮次等待期间（resumeAt &gt; 0）不在这里写，由进入等待的那段单独写。
     */
    private static void persistRoundProgress() {
        try {
            AccountSwitchConfig.setRoundState(roundFinishedAt, 0L, new ArrayList<>(roundVisited));
            roundStatePersisted = true;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#保存轮次进度失败", t);
        }
    }

    /** 清除落盘的轮次状态：轮次已恢复、开关关闭或切号流程作废时调用 */
    private static void clearPersistedRoundState() {
        if (!roundStatePersisted) {
            // 落盘里本来就是空的，别每秒都去写一次磁盘
            return;
        }
        try {
            AccountSwitchConfig.clearRoundState();
            roundStatePersisted = false;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#清除轮次状态失败", t);
        }
    }

    /** 落盘「待执行的定时切号」：进程死在切号中途时，重启后能接着把它做完 */
    private static void persistScheduledSwitch(long at) {
        try {
            AccountSwitchConfig.setScheduledSwitchAt(at);
            scheduledSwitchPersisted = true;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#保存定时切号失败", t);
        }
    }

    /** 清除落盘的「待执行的定时切号」：切号已完成或已放弃时调用 */
    private static void clearPersistedScheduledSwitch() {
        if (!scheduledSwitchPersisted) {
            return;
        }
        try {
            AccountSwitchConfig.clearScheduledSwitchAt();
            scheduledSwitchPersisted = false;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#清除定时切号失败", t);
        }
    }

    /** 落盘「正在轮次等待」的状态：收尾时刻 + 等待到期时刻 */
    private static void persistRoundWait(long finishedAt, long waitUntil) {
        try {
            AccountSwitchConfig.setRoundState(finishedAt, waitUntil, new ArrayList<>());
            roundStatePersisted = true;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#保存轮次等待状态失败", t);
        }
    }

    /**
     * 本轮走完：进入轮次等待，间隔到了再开始下一轮。
     * <p>严格按配置顺序轮转：下一轮从配置列表**第一个可用账号**开始，
     * 依次走完所有账号，收尾时切回常态保持账号。
     * 原先用「轮次收尾账号」（常态保持账号）作为下一轮起点，
     * 常态账号排在列表中间时（[账号1, 账号3, 账号4]，常态是账号3），
     * 下一轮从账号3开始，账号1 一轮会被执行两次、顺序也与配置不符。
     *
     * @param holdUsable           收尾账号是否为配置的常态保持账号（仅影响日志文案）
     * @param roundIntervalMinutes 轮次间隔（分钟）
     */
    private static void enterRoundWait(boolean holdUsable, long roundIntervalMinutes) {
        /*
         * 解析配置列表第一个可用账号作为下一轮起点。
         * 轮次结束时才调用（不在每秒的 tick 里调），反射读支付宝账号列表可以接受。
         */
        AccountSwitchConfig.Account startAccount = null;
        try {
            AccountSwitchConfig.Snapshot fresh = AccountSwitchConfig.readFresh();
            LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> hostMap =
                    new LinkedHashMap<>();
            for (AlipayAccountSwitchBridge.HostAccount account : AlipayAccountSwitchBridge.accounts()) {
                if (account != null) {
                    hostMap.put(account.uid, account);
                }
            }
            for (AccountSwitchConfig.Account account : fresh.getAccountSwitchAccounts()) {
                if (account != null && !StringUtil.isEmpty(account.getUid())
                        && !StringUtil.isEmpty(resolveLoginId(account, hostMap))) {
                    startAccount = account;
                    break;
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#解析下一轮起点账号失败", t);
        }
        long waitRemainMillis = roundFinishedAt + roundIntervalMinutes * 60_000L
                - System.currentTimeMillis();
        if (waitRemainMillis <= 0 || startAccount == null) {
            // 轮次间隔算下来已经用完（或没有可用账号）：不等待，直接进下一轮
            persistRoundProgress();
            return;
        }
        awaitingResume = true;
        pendingSwitchUid = startAccount.getUid();
        pendingSwitchResolved = true;
        roundWaitLastLogAt = System.currentTimeMillis();
        resumeAt = System.currentTimeMillis() + waitRemainMillis;
        // 落盘「正在轮次等待」：进程重启后要把这个等待接回来。
        // 不落盘的话，支付宝一重启等待就被作废，模块立刻再跑一轮任务，
        // 轮次间隔一次都没生效过。
        persistRoundWait(roundFinishedAt, resumeAt);
        Log.record("自动切号🔄️ 本轮所有账号已执行完"
                + (holdUsable ? "，已切回常态保持账号 " : "，已切回本轮收尾账号 ")
                + label(host != null ? host.currentUid() : "")
                + "，等待约 "
                + ((waitRemainMillis + 59_999L) / 60_000L) + " 分钟后从 "
                + label(startAccount.getUid()) + " 开始下一轮");
        /*
         * 轮次等待期间不跑任务 ⇒ 没人刷新通知正文，状态栏会停在「启动中」或
         * 上一轮的「等待执行」。这里显式写「等待执行 + 下次执行」，
         * 下次执行用轮次到期时刻（resumeAt），不是执行间隔排出来的时刻。
         */
        NotificationUtil.updateIdleText(resumeAt);
    }

    /**
     * 下一轮的起点账号：配置列表里**第一个可用账号**（严格按配置顺序轮转）。
     * <p>轮次等待结束时才调用（不在每秒的 tick 里调）：反射读支付宝账号列表比较重。
     */
    private static String resolveNextRoundStartUid() {
        try {
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.readFresh();
            LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> hostMap =
                    new LinkedHashMap<>();
            for (AlipayAccountSwitchBridge.HostAccount account : AlipayAccountSwitchBridge.accounts()) {
                if (account != null) {
                    hostMap.put(account.uid, account);
                }
            }
            return firstAvailableUid(config.getAccountSwitchAccounts(), hostMap);
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#解析下一轮起点账号失败", t);
            return null;
        }
    }

    /**
     * 在配置顺序中找到 target 之后的下一个可用账号（跳过本轮已访问和已跳过的账号）。
     * <p>遇 1014 跳过一个账号后调用：继续切换配置顺序中的下一个账号，
     * 而不是卡死重试同一个目标。
     *
     * @param target    当前跳过的账号（可能为 null）
     * @param effective 配置中的账号列表（按顺序）
     * @param hostMap   支付宝本地登录账号映射
     * @param currentUid 当前驻留账号 uid（跳过）
     * @return 下一个可用账号；返回 null 表示没有更多账号可切
     */
    private static AccountSwitchConfig.Account findNextAccountAfter(
            AccountSwitchConfig.Account target,
            List<AccountSwitchConfig.Account> effective,
            LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> hostMap,
            String currentUid) {
        if (effective == null || effective.isEmpty()) {
            return null;
        }
        int targetIndex = -1;
        for (int i = 0; i < effective.size(); i++) {
            AccountSwitchConfig.Account a = effective.get(i);
            if (a != null && target != null && target.getUid().equals(a.getUid())) {
                targetIndex = i;
                break;
            }
        }
        if (targetIndex < 0) {
            return null;
        }
        for (int step = 1; step <= effective.size(); step++) {
            int index = (targetIndex + step) % effective.size();
            AccountSwitchConfig.Account candidate = effective.get(index);
            if (candidate == null || StringUtil.isEmpty(candidate.getUid())) {
                continue;
            }
            if (candidate.getUid().equals(currentUid)) {
                continue;
            }
            if (roundVisited.contains(candidate.getUid())) {
                continue;
            }
            if (StringUtil.isEmpty(resolveLoginId(candidate, hostMap))) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    /** 一轮任务已下发，允许开始判断任务是否全部结束 */
    public static void onTasksStarted() {
        tasksStartedAt = System.currentTimeMillis();
        idleSince = 0;
    }

    /**
     * 请求在后台线程同步支付宝登录账号。
     * 反射调用支付宝服务比较重，禁止在宿主主线程直接执行（会造成支付宝卡死）。
     */
    public static void requestAccountSync() {
        ExecutorService executor = syncExecutor;
        if (executor == null) {
            return;
        }
        if (!syncRequested.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    Thread.sleep(STARTUP_SYNC_DELAY_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } finally {
                    syncRequested.set(false);
                }
                syncAccountsFromHost();
            });
        } catch (Throwable t) {
            syncRequested.set(false);
            Log.printStackTrace(TAG + "#提交账号同步失败", t);
        }
    }

    /**
     * 立即同步支付宝登录账号（界面点「刷新」时用）。
     * <p>与 {@link #requestAccountSync()} 的区别是不等启动延迟：用户刚在支付宝里登录了新账号，
     * 希望马上在列表里看到。
     */
    public static void requestAccountSyncNow() {
        ExecutorService executor = syncExecutor;
        if (executor == null) {
            // 调度器还没起来（宿主刚启动）：另起一条线程跑，
            // 反射调用较重，绝不能在调用方（广播接收的主线程）上直接执行
            try {
                new Thread(() -> syncAccountsFromHost(true), "sesame-account-sync").start();
            } catch (Throwable t) {
                Log.printStackTrace(TAG + "#提交账号同步失败", t);
                ApplicationHook.replyAccountSync(false, 0, "提交账号同步失败");
            }
            return;
        }
        try {
            executor.execute(() -> syncAccountsFromHost(true));
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#提交账号同步失败", t);
            ApplicationHook.replyAccountSync(false, 0, "提交账号同步失败");
        }
    }

    /** 模块启动时把支付宝登录账号合并到公共配置，已有顺序不变，新账号追加 */
    public static void syncAccountsFromHost() {
        syncAccountsFromHost(false);
    }

    /**
     * 同步支付宝登录账号。
     *
     * @param notifyApp 是否给界面回一条结果。界面点「刷新账号列表」时为 true：
     *                   回包是界面区分「同步成功但列表没变化」与「支付宝没响应」的唯一依据，
     *                   只看列表内容变化会把「本来就没有新账号」误报成刷新超时。
     */
    public static void syncAccountsFromHost(boolean notifyApp) {
        lastAccountSync = System.currentTimeMillis();
        try {
            List<AccountSwitchConfig.Account> accounts =
                    AlipayAccountSwitchBridge.fetchAccountsForConfig();
            if (accounts.isEmpty()) {
                Log.record("自动切号🔄️ 未读取到支付宝登录账号");
                if (notifyApp) {
                    ApplicationHook.replyAccountSync(false, 0, "未读取到支付宝登录账号");
                }
                return;
            }
            if (!AccountSwitchConfig.mergeHostAccounts(accounts)) {
                Log.record("自动切号🔄️ 账号列表写回失败");
                if (notifyApp) {
                    ApplicationHook.replyAccountSync(false, 0, "账号列表写回失败");
                }
                return;
            }
            int total = AccountSwitchConfig.getAccountSwitchAccounts().size();
            Log.record("自动切号🔄️ 账号列表已同步，共 " + total + " 个账号");
            if (notifyApp) {
                ApplicationHook.replyAccountSync(true, total, null);
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#同步登录账号失败", t);
            if (notifyApp) {
                ApplicationHook.replyAccountSync(false, 0, "同步失败，请查看模块日志");
            }
        }
    }

    private static void tick() {
        try {
            Host currentHost = host;
            if (currentHost == null) {
                return;
            }
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.read();
            if (!config.isAccountSwitchEnabled()) {
                scheduledSwitchAt = 0;
                // 开关关闭期间不参与时间点判定，重新开启后也不补触发关闭期间错过的时间点
                lastScheduleCheckAt = 0;
                if (paused || awaitingResume) {
                    paused = false;
                    awaitingResume = false;
                    pendingSwitchUid = null;
                    pendingSwitchResolved = true;
                    roundWaitLastLogAt = 0;
                    // 轮次状态一并复位：重新开启时从当前账号重新起算一轮
                    clearRoundVisited();
                    roundFinishedAt = 0L;
                    currentHost.resume();
                }
                // 落盘的轮次状态也要清：开关关着时留着旧进度没意义，
                // 否则重新开启时会把上一次残留的进度当成这一轮的进度
                clearPersistedRoundState();
                return;
            }
            long now = System.currentTimeMillis();
            // 定时切号优先：不管当前处于什么状态，到点立即终止任务，20 秒后切到保持账号
            if (checkScheduleTrigger(config, now)) {
                beginScheduledSwitch(currentHost);
                return;
            }
            if (switching) {
                return;
            }

            /*
             * 跨账号执行进行中：常规切号要让路。
             * <p>这里在 checkScheduleTrigger 之后 —— 定时切号是抢占式的，
             * 到点仍能打断跨账号执行（跨账号执行会在下一个检查点中止并让位）。
             */
            if (crossAccountBusy) {
                return;
            }
            // 定时切号：任务已终止，固定等待 20 秒后切到保持账号
            if (scheduledSwitchAt > 0) {
                if (now < scheduledSwitchAt) {
                    return;
                }
                scheduledSwitchAt = 0;
                paused = true;
                switching = true;
                try {
                    switchExecutor.execute(AccountSwitchController::switchToHoldAndRun);
                } catch (Throwable t) {
                    Log.printStackTrace(TAG + "#定时切号提交失败", t);
                    switching = false;
                    paused = false;
                }
                return;
            }
            if (awaitingResume) {
                if (now >= resumeAt) {
                    /*
                     * 进程重启恢复的轮次等待没有记录下一轮起点（那一项不落盘），
                     * 到点时按当前配置补算一次。只算一次，不在每秒的 tick 里反复反射读支付宝。
                     */
                    if (!pendingSwitchResolved) {
                        pendingSwitchResolved = true;
                        String resolved = resolveNextRoundStartUid();
                        if (!StringUtil.isEmpty(resolved)) {
                            pendingSwitchUid = resolved;
                        }
                    }
                    String pendingUid = pendingSwitchUid;
                    if (!ModelTask.isAllTaskFinished()) {
                        /*
                         * 保持账号还在按自己的执行间隔跑任务，等这一轮跑完再切号，避免中途打断。
                         * <p>注意不要把 resumeAt 往后推：resumeAt 是「等待结束的时刻」，
                         * 推它就等于把轮次间隔无限延长，等待永远等不到头。
                         * 这里只挪动「下次检查的时刻」，用单独变量记。
                         */
                        return;
                    }
                    pendingSwitchUid = null;
                    awaitingResume = false;
                    roundWaitLastLogAt = 0;
                    // 轮次已经恢复执行，落盘状态不再需要
                    clearPersistedRoundState();
                    if (!StringUtil.isEmpty(pendingUid) && !pendingUid.equals(currentHost.currentUid())) {
                        /*
                         * 切号锁定时段外：轮次等待到期也不切，稳定停留在当前账号，
                         * 时段内 tick 会再次进入这里补切（resumeAt 已过，不会被反复推后）。
                         */
                        if (!isInSwitchWindow(System.currentTimeMillis())) {
                            if (!switchWindowBlockedLogged) {
                                switchWindowBlockedLogged = true;
                                Log.record("多账号切换⏸️轮次切号等待结束，但当前不在切号时段["
                                        + AccountSwitchConfig.getAccountSwitchLockWindow()
                                        + "]内，停留在当前账号");
                            }
                            return;
                        }
                        switchWindowBlockedLogged = false;
                        /*
                         * 锚点不在这里改：切换可能失败（账号无登录记录/被支付宝拒绝），
                         * 提前改了会让锚点指向一个没切过去的账号，
                         * 下一轮就会被误判成「已走完」，那个账号整轮被跳过。
                         * 由 resumeSwitch 在切换成功后统一设。
                         */
                        roundFinishedAt = 0L;
                        // 轮次等待结束：从保持账号切入下一轮账号并立即开始执行。
                        // 先暂停再提交切号，避免提交到真正执行之间又拉起新一轮任务
                        final String targetUid = pendingUid;
                        try {
                            paused = true;
                            switching = true;
                            switchExecutor.execute(() -> resumeSwitch(targetUid));
                            return;
                        } catch (Throwable t) {
                            Log.printStackTrace(TAG + "#轮次切号提交失败", t);
                            switching = false;
                            paused = false;
                        }
                    }
                    /*
                     * 走「恢复当前账号」这条路时同样要清 roundFinishedAt：
                     * 它是「本轮走完的时刻」，下一轮收尾时用它算轮次间隔。
                     * 不清的话下一轮会拿上一轮的时刻去算，等待时长被算短甚至算成负数，
                     * 表现为「轮次间隔从第二轮开始就不生效」。
                     * 访问记录也要一并清掉：新一轮从当前账号直接开始时，
                     * 带着上一轮的已访问集合会让 allVisited 一上来就是 true，
                     * 本轮刚开头就被判成已走完，只剩当前账号执行、不再轮询其余账号。
                     */
                    roundFinishedAt = 0L;
                    clearRoundVisited();
                    paused = false;
                    onRunResumed(currentHost.currentUid());
                    currentHost.resume();
                    Log.record("自动切号🔄️ 轮次等待结束，开始运行");
                } else if (now - roundWaitLastLogAt >= ROUND_WAIT_LOG_INTERVAL_MILLIS) {
                    roundWaitLastLogAt = now;
                    long remainMinutes = (resumeAt - now + 59_999L) / 60_000L;
                    Log.record("自动切号🔄️ 轮次等待中，当前保持账号: "
                            + label(currentHost.currentUid())
                            + "，预计还需 " + remainMinutes + " 分钟");
                }
                return;
            }
            // 账号列表不足（例如先在设置界面建了配置文件）时定期从支付宝补全，新登录的账号会追加到末尾
            if (config.getAccountSwitchAccounts().size() < 2) {
                if (processStartAt > 0 && now - processStartAt < STARTUP_SYNC_DELAY_MILLIS) {
                    return;
                }
                if (now - lastAccountSync >= ACCOUNT_SYNC_INTERVAL_MILLIS) {
                    syncAccountsFromHost();
                }
                return;
            }
            // 列表够用时也定期复核：新登录的账号会自动追加到末尾（顺序不变）
            if (now - lastAccountSync >= ACCOUNT_RESYNC_INTERVAL_MILLIS) {
                syncAccountsFromHost();
            }
            if (!currentHost.isReadyForSwitch()) {
                idleSince = 0;
                return;
            }
            // 进程刚启动时先让支付宝自己的启动/登录流程跑完
            if (processStartAt > 0 && now - processStartAt < STARTUP_SETTLE_MILLIS) {
                return;
            }
            if (runStartTime <= 0) {
                runStartTime = now;
                return;
            }
            if (tasksStartedAt <= 0) {
                return;
            }
            if (!ModelTask.isAllTaskFinished()) {
                idleSince = 0;
                intervalWaitLogged = false;
                return;
            }
            if (idleSince <= 0) {
                idleSince = now;
            }
            if (now - idleSince < IDLE_GRACE_MILLIS) {
                return;
            }
            if (nextAttemptAt > now) {
                return;
            }
            if (lastSwitchEndAt > 0 && now - lastSwitchEndAt < MIN_SWITCH_GAP_MILLIS) {
                return;
            }
            /*
             * 切号条件：
             *   1) 当前账号这一轮的所有模块任务已经全部跑完（主条件）；
             *   2) 「切号等待间隔」> 0 时，还要满足驻留时长下限（可选，用户没要求时为 0）。
             *
             * 语义：「一个账号把所有操作做完 → 切到下一个账号 → 下一个做完 → 切回预设账号」。
             *
             * 「切号等待间隔」现在是**可选的驻留下限**：
             *   - 0（默认）：这一轮跑完就切，完全按用户期望的节奏走；
             *   - > 0：跑完之后还要在这个账号上至少待这么久才切，用于控制切号频率。
             *
             * 防连击靠的是 MIN_SWITCH_GAP_MILLIS（两次切号之间的硬性最小间隔），
             * 不再拿「执行间隔」兜底 —— 那会让账号白等一整个周期。
             */
            long intervalMillis = config.getAccountSwitchIntervalMinutes() * 60_000L;
            if (intervalMillis > 0) {
                /*
                 * residentSince 理论上由 onAccountSwitched / onRunResumed 写入。
                 * 但两处都要能拿到登录账号才写得上，启动早期或读不到账号时它一直是 0，
                 * 于是 residentMillis 恒为 0，驻留条件永远不满足 → 永不切号。
                 * 这里用运行起点兜底，保证「至少待了这么久」这个语义始终成立。
                 */
                long residentBase = residentSince > 0 ? residentSince : runStartTime;
                long residentMillis = residentBase > 0 ? now - residentBase : 0;
                if (residentMillis < intervalMillis) {
                    // 驻留时间还不够，任务虽已跑完也先不切
                    if (!intervalWaitLogged) {
                        intervalWaitLogged = true;
                        long remainMinutes = (intervalMillis - residentMillis + 59_999L) / 60_000L;
                        Log.record("自动切号🔄️ 当前账号任务已全部完成，" + label(currentHost.currentUid())
                                + " 已驻留 " + (residentMillis / 60_000L) + " 分钟，"
                                + "距离切号间隔还需 " + remainMinutes + " 分钟，等待中");
                    }
                    return;
                }
            }
            intervalWaitLogged = false;
            // 切号锁定时段外：任务已跑完，稳定停留在当前账号，时段内再切（不打断任务）
            if (!isInSwitchWindow(now)) {
                if (!switchWindowBlockedLogged) {
                    switchWindowBlockedLogged = true;
                    Log.record("多账号切换⏸️当前不在切号时段["
                            + AccountSwitchConfig.getAccountSwitchLockWindow()
                            + "]停留在当前账号，时段内自动切号");
                }
                return;
            }
            switchWindowBlockedLogged = false;
            switching = true;
            try {
                switchExecutor.execute(() -> doSwitch(config));
            } catch (Throwable t) {
                // 提交失败必须复位，否则 switching 会一直为 true，后续所有切号检查都会被挡住
                Log.printStackTrace(TAG + "#提交切号失败", t);
                switching = false;
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#自动切号检查失败", t);
        }
    }

    private static void doSwitch(AccountSwitchConfig.Snapshot config) {
        Host currentHost = host;
        boolean completed = false;
        boolean stoppedTasks = false;
        try {
            if (currentHost == null) {
                return;
            }
            // 用磁盘上的最新配置，避免切号过程中用户在设置里改了账号/顺序仍按旧快照执行
            config = AccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled()) {
                Log.record("自动切号🔄️ 自动切换登录账号已关闭，取消本次切号");
                return;
            }
            if (scheduledSwitchAt > 0) {
                // 定时切号已接管，当前任务已终止，直接交给定时流程
                Log.record("自动切号🔄️ 定时切号已接管，取消本次切号");
                return;
            }
            String currentUid = AlipayAccountSwitchBridge.currentUid();
            if (StringUtil.isEmpty(currentUid)) {
                // 读不到当前账号时不能盲目切号，避免切到错误账号或把登录态切丢
                Log.record("自动切号🔄️ 读取当前登录账号失败，稍后重试");
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }
            List<AlipayAccountSwitchBridge.HostAccount> hostAccounts =
                    AlipayAccountSwitchBridge.accounts();
            LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> hostMap =
                    new LinkedHashMap<>();
            for (AlipayAccountSwitchBridge.HostAccount account : hostAccounts) {
                hostMap.put(account.uid, account);
            }
            List<AccountSwitchConfig.Account> ordered = config.getAccountSwitchAccounts();
            if (ordered.size() < 2) {
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }

            int holdIndex = indexOf(ordered, config.getAccountSwitchFinalAccountUid());
            AccountSwitchConfig.Account holdAccount = holdIndex >= 0 ? ordered.get(holdIndex) : null;
            // 常态保持账号必须有登录记录，否则退回"回到列表第一个账号"的逻辑
            boolean holdUsable = holdIndex >= 0 && holdAccount != null
                    && !StringUtil.isEmpty(resolveLoginId(holdAccount, hostMap));

            /*
            /*
             * 切号顺序：**完全按配置里的账号顺序**。
             * <p>常态保持账号就待在它配置的位置，不把它挪到末尾 ——
             * 挪走会让访问顺序与用户配置不一致
             * （配置 [账号1, 账号3(常态), 账号5] 时会变成 账号1 → 账号5 → 账号3）。
             *
             * 一轮 = 从轮次收尾账号起，依次访问其余账号，最后回到轮次收尾账号收尾；
             * 收尾后该账号停着等轮次间隔，间隔到了从它开始下一轮。
             * 每个账号在一轮里只该执行一次任务。
             */
            List<AccountSwitchConfig.Account> effective = ordered;
            if (effective.size() < 2) {
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }
            /*
             * 轮次收尾账号：优先用常态保持账号；没配常态账号、或者它没有登录记录时，
             * 退回列表里第一个可用账号。
             * <p>早先收尾只认常态保持账号，导致**没配常态账号时一轮永远走不完**：
             * 轮次间隔永远不触发，账号就一直循环切号、中间没有间隔。
             */
            AccountSwitchConfig.Account roundEndAccount = holdUsable ? holdAccount : null;
            int roundEndIndex = holdUsable ? holdIndex : -1;
            if (roundEndAccount == null) {
                int firstIndex = indexOf(effective, firstAvailableUid(effective, hostMap));
                if (firstIndex >= 0) {
                    roundEndAccount = effective.get(firstIndex);
                    roundEndIndex = firstIndex;
                }
            }
            int currentIndex = indexOf(effective, currentUid);
            // 常态保持账号在生效顺序里的下标：轮次收尾与下一轮起点都以它为基准
            // 目标起点：当前账号之后的下一个账号
            int start = currentIndex >= 0 ? currentIndex + 1 : 0;

            AccountSwitchConfig.Account target = null;
            int targetIndex = -1;
            // 诊断：dump 每个账号的 loginId 解析结果，定位「跳过账号2」的原因
            StringBuilder diag = new StringBuilder("自动切号🔄️ 账号诊断: ");
            for (int i = 0; i < effective.size(); i++) {
                AccountSwitchConfig.Account a = effective.get(i);
                if (a == null || StringUtil.isEmpty(a.getUid())) {
                    continue;
                }
                String lid = resolveLoginId(a, hostMap);
                diag.append(label(a.getUid())).append("=")
                        .append(lid != null ? "有loginId" : "无loginId");
                if (a.getUid().equals(currentUid)) {
                    diag.append("(当前)");
                }
                if (StringUtil.isEmpty(lid)) {
                    diag.append("→跳过");
                }
                diag.append(" ");
            }
            Log.record(diag.toString());
            for (int step = 0; step < effective.size(); step++) {
                int index = (start + step) % effective.size();
                AccountSwitchConfig.Account candidate = effective.get(index);
                if (candidate == null || StringUtil.isEmpty(candidate.getUid())) {
                    continue;
                }
                if (candidate.getUid().equals(currentUid)) {
                    continue;
                }
                if (StringUtil.isEmpty(resolveLoginId(candidate, hostMap))) {
                    // 该账号在支付宝本地已无登录记录，跳过
                    continue;
                }
                target = candidate;
                targetIndex = index;
                break;
            }

            if (target == null) {
                Log.record("自动切号🔄️ 没有可切换的账号，稍后重试");
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }

            /*
            /*
             * 本轮是否走完：常态保持账号在本轮的任务已经跑完，且本轮已访问过所有可用账号。
             *
             * <p>判定分两种落点，缺一不可：
             * <ul>
             *   <li><b>当前账号就是常态保持账号</b>：常态账号排在列表靠后时（[账号3, 账号4, 账号1]），
             *       轮到它时它这一轮的任务刚跑完，这里收尾；</li>
             *   <li><b>切号目标就是常态保持账号</b>：常态账号排在列表最前时（[账号1, 账号3, 账号4]），
             *       轮到它之前本轮就已访问过所有账号，这里就该收尾。</li>
             * </ul>
             *
             * <p>早先只认「当前账号」这一种，漏掉了第二种：列表最前是常态账号时，
             * 轮转会绕回常态账号、让它**再跑一轮任务**，然后才轮到收尾 ——
             * 常态账号一轮跑两次，同一批每日任务被重复执行。
             *
             * <p>两种落点都只判「轮次收尾」，切号本身照常执行：
             * 切号目标改成常态保持账号、切过去、但**不启动任务**（startMain=false），
             * 常态账号停着等轮次间隔。早先那种「判定成立就直接进入轮次等待、没执行切号」
             * 的写法会让账号停在最后跑完的那个账号上，已改成先切再等。
             *
             * <p>用「已访问集合」而不是按下标推算：无论从哪个账号启动、
             * 中途账号是否失效，访问进度都不会算错。
             */
            Set<String> available = new HashSet<>();
            for (AccountSwitchConfig.Account account : effective) {
                if (account == null || StringUtil.isEmpty(account.getUid())) {
                    continue;
                }
                if (!StringUtil.isEmpty(resolveLoginId(account, hostMap))) {
                    available.add(account.getUid());
                }
            }
            /*
             * 判定时把当前账号也算上：它这一轮的任务已经跑完，属于本轮已访问。
             * 不算上的话，最后一个账号永远凑不齐「已访问全部账号」，
             * 一轮永远走不完、轮次间隔永远不触发。
             */
            Set<String> visitedNow = new HashSet<>(roundVisited);
            visitedNow.add(currentUid);
            /*
             * 「已访问全部可用账号」意味着轮次收尾账号这一轮的任务也跑完了
             * （它在集合里，说明它已经被切走过一次，任务早已结束），
             * 所以收尾时让它停着不跑任务不会漏掉任何任务。
             */
            boolean allVisited = visitedNow.containsAll(available);
            /*
             * 一轮走完的判定只看 allVisited：当前账号或切号目标是否为常态保持账号
             * 不影响「本轮是否走完」—— 常态账号排在列表中间时（[账号1,账号2,账号3(常态),账号4,账号5]），
             * 最后一个账号跑完后 currentUid 和 target 都不是常态账号，
             * 若仍要求 endIsCurrent || endIsTarget，roundEnd 永远为 false，
             * 轮次不收尾、切回第一个账号再跑一轮，账号1/账号2 被重复执行，
             * 常态账号若遇 1014 则每轮都跳过 → 无限循环。
             * allVisited 为 true 时所有账号（含常态账号）本轮已访问过，直接收尾即可。
             */
            boolean roundEnd = roundEndAccount != null && allVisited;

            String loginId = resolveLoginId(target, hostMap);
            boolean sameAccount = target.getUid().equals(currentUid);
            if (!sameAccount && StringUtil.isEmpty(loginId)) {
                Log.record("自动切号🔄️ 没有可切换的账号，稍后重试");
                nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
                return;
            }

            /*
             * 轮次等待：本轮所有账号都执行完之后，等「轮次间隔」再开始下一轮。
             * <p>计时起点是「本轮走完的那一刻」，不是切入第一个账号时 ——
             * 否则各账号自己跑任务的时间会被白白吃掉，轮次间隔形同虚设。
             *
             * <p>轮次间隔为 0 时回落到「执行间隔」（基础设置里的执行间隔，默认 50 分钟）：
             * 一轮走完就该歇一会儿再开始下一轮，否则只剩两次切号之间的硬性最小间隔（3 分钟），
             * 表现就是「切号 → 跑一轮 → 切号」的三分钟无限循环。
             */
            long roundIntervalMinutes = config.getAccountSwitchRoundIntervalMinutes();
            if (roundIntervalMinutes <= 0) {
                // checkInterval 的值是毫秒（MultiplyIntegerModelField 带 60000 倍率），换算成分钟
                roundIntervalMinutes = Math.max(BaseModel.getCheckInterval().getValue() / 60_000L, 1L);
            }
            /*
             * 本轮走完：立刻切回**常态保持账号**，然后等轮次间隔再开始下一轮。
             *
             * <p>切回常态账号这一步必须**立即执行**，不能推到轮次等待结束：
             * 之前是先等完轮次间隔才切，切过去后 initialize(uid, true) 会立刻重跑一轮，
             * 于是「切回账号1 → 账号1 又执行一次任务」，
             * 而用户期望的是切回常态账号后**停着**等间隔，间隔到了才开始下一轮。
             *
             * <p>所以这里：切号目标改成常态保持账号 → 切过去 → 不启动任务（startMain=false）
             * → 进入轮次等待 → 间隔到了再启动下一轮。
             */
            if (roundEnd) {
                // 本轮刚走完：记下这个时刻作为轮次间隔的计时起点
                if (roundFinishedAt <= 0) {
                    roundFinishedAt = System.currentTimeMillis();
                }
                // 切号目标改成轮次收尾账号（常态保持账号，或没配时列表里第一个可用账号）
                if (roundEndIndex >= 0 && roundEndIndex != targetIndex) {
                    target = effective.get(roundEndIndex);
                    targetIndex = roundEndIndex;
                    loginId = resolveLoginId(target, hostMap);
                    sameAccount = target.getUid().equals(currentUid);
                }
            }
            Log.record("自动切号🔄️ 开始切换: " + label(currentUid) + " -> " + label(target)
                    + (roundEnd ? "（本轮所有账号已执行完，切回常态保持账号）" : ""));
            paused = true;
            stoppedTasks = true;
            currentHost.pause();
            // 等旧账号的任务线程真正退出再换登录态：
            // pause() 只是通知线程作废，线程要到下一个检查点才结束，
            // 不等它退出会让旧账号的收尾动作与新账号的任务重叠（两个账号同时处理同一个任务）
            if (!ModelTask.waitForAllTaskStopped(WAIT_TASK_STOPPED_MILLIS)) {
                Log.record("自动切号🔄️ 旧账号任务未在 " + (WAIT_TASK_STOPPED_MILLIS / 1000)
                        + " 秒内完全退出，仍继续切换");
            }

            if (manualPreempt) {
                Log.record("自动切号🔄️ 轮次切号被跨账号执行抢占，取消本次切换");
                return;
            }

            /*
             * 记账必须**在切号之前**：切号本身要花十几秒（等支付宝真正切过去），
             * 这段时间里进程被杀掉（用户清后台、系统回收、支付宝自己重启），
             * 支付宝就停在非常态保持账号上。
             * <p>原先是切完再记账：被杀时这一轮的进度丢了一个账号，
             * 重启后那个账号会在这轮里**再跑一遍**，同一批任务被执行两次。
             * 提前记账后，被杀时落盘里已经是「这个账号跑完了」，
             * 重启接着走这一轮不会重跑。
             */
            // 当前账号这一轮的任务已跑完，计入本轮已访问
            roundVisited.add(currentUid);
            // 落盘访问进度：进程重启后能接着这一轮继续，而不是从头再来
            persistRoundProgress();

            if (!sameAccount) {
                /*
                 * 遇到需要手动登录的账号（1014）：跳过该账号，
                 * 继续切换配置顺序中的下一个可用账号。
                 * 不跳过的话会一直卡在前一个账号不断执行，目标账号永远不被访问。
                 */
                while (!AlipayAccountSwitchBridge.switchTo(target.getUid(), loginId)) {
                    logSwitchRejected();
                    if (!AlipayAccountSwitchBridge.isManualLoginRequired()) {
                        // 非 1014 失败：保持原有行为
                        if (!roundEnd) {
                            return;
                        }
                        /*
                         * 轮次收尾账号切不过去（支付宝要求手动登录）：
                         * 本轮照样收尾进等待，下一轮再试。
                         * 不收尾的话 allVisited 一直为 true，下一次检查又卡在这同一次
                         * 失败切换上，轮转永久中断。
                         */
                        roundFinishedAt = System.currentTimeMillis();
                        clearRoundVisited();
                        enterRoundWait(holdUsable, roundIntervalMinutes);
                        return;
                    }
                    // 1014：跳过该账号，写 error 日志并落盘标记（首页红字提醒）
                    Log.error("自动切号🔄️ 账号 " + label(target.getUid())
                            + " 需要手动登录，本轮跳过");
                    ReloginState.markNeedsRelogin(target.getUid());
                    roundVisited.add(target.getUid());
                    persistRoundProgress();
                    if (roundEnd) {
                        // 轮次收尾账号（常态保持账号）需要重新登录：
                        // 不切回常态账号，保持当前账号（最后一个跑完的账号）收尾进等待
                        Log.record("自动切号🔄️ 常态保持账号需重新登录，"
                                + "保持当前账号 " + label(currentUid) + " 进入轮次等待");
                        roundFinishedAt = System.currentTimeMillis();
                        clearRoundVisited();
                        enterRoundWait(false, roundIntervalMinutes);
                        return;
                    }
                    // 轮转中（非收尾）遇到 1014：跳过该账号，找下一个可用账号
                    AccountSwitchConfig.Account next = findNextAccountAfter(
                            target, effective, hostMap, currentUid);
                    if (next == null) {
                        // 没有更多账号可切，本轮收尾
                        roundFinishedAt = System.currentTimeMillis();
                        clearRoundVisited();
                        enterRoundWait(holdUsable, roundIntervalMinutes);
                        return;
                    }
                    target = next;
                    loginId = resolveLoginId(target, hostMap);
                }
                // 切号成功：凭证已恢复，清除「需要重新登录」标记（首页红字提醒随之消失）
                ReloginState.clearRelogin(target.getUid());
                // switchTo 返回 true 即信任切号已受理；uid 刷新可能慢于 20 秒，
                // 不在此处超时恢复旧账号（否则切号被撤销、同一账号无限循环）。
                // initialize 内部会校验 uid，不一致时自行返回 false。
            }

            if (manualPreempt) {
                // 已切到轮次目标账号：不再跑任务，直接退出，由跨账号执行接管
                Log.record("自动切号🔄️ 轮次切号被跨账号执行抢占，跳过任务执行");
                return;
            }

            if (scheduledSwitchAt <= 0) {
                paused = false;
            }
            // 先记驻留起点，再初始化：初始化里会回调 onRunResumed，
            // 顺序反了会被当成「外部换了账号」，把驻留计时清零
            onAccountSwitched(target.getUid());
            /*
             * 一轮走完切回常态账号后**不要立刻跑任务**：
             * 常态账号先停着，等轮次间隔到了再开始下一轮。
             * 用 startMain=false 只加载配置、不启动任务。
             */
            completed = currentHost.initialize(target.getUid(), !roundEnd);
            if (!completed) {
                Log.record("自动切号🔄️ 切换后加载账号失败");
            }
            Log.record("自动切号🔄️ 已切换到账号: " + label(target)
                    + (roundEnd ? "（本轮所有账号已执行完）" : ""));
            if (roundEnd) {
                // 本轮走完：清空访问记录，进入轮次等待，间隔到了再开始下一轮
                clearRoundVisited();
                enterRoundWait(holdUsable, roundIntervalMinutes);
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#切换账号失败", t);
        } finally {
            if (manualPreempt) {
                // 跨账号执行抢占：轮次作废，由跨账号执行结束后重新对齐
                clearRoundVisited();
                roundFinishedAt = 0L;
                clearPersistedRoundState();
                manualPreempt = false;
            }
            /*
             * awaitingResume=true 表示切号失败但已排好轮次等待（收尾账号切不过去、
             * 本轮照样收尾的情况）：任务保持停止，等 tick 在 resumeAt 恢复，
             * 这里不能恢复、也不能清等待标志，否则轮次等待立刻被作废。
             */
            if (!completed && stoppedTasks && host != null && !awaitingResume) {
                if (scheduledSwitchAt > 0) {
                    // 定时切号已接管，保持任务停止，等定时流程处理
                    paused = true;
                } else {
                    // 切号失败：恢复当前账号运行，避免任务一直停着
                    awaitingResume = false;
                    pendingSwitchUid = null;
                    pendingSwitchResolved = true;
                    paused = false;
                    // 等待被作废了，落盘状态必须一起清，
                    // 否则进程重启后会把一个已经不成立的轮次等待接回来
                    roundFinishedAt = 0L;
                    clearPersistedRoundState();
                    try {
                        host.resume();
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#恢复任务失败", t);
                    }
                    // resume 会重置 nextAttemptAt，这里要放在后面设置才能生效
                    nextAttemptAt = System.currentTimeMillis() + failedRetryMillis();
                }
            }
            if (stoppedTasks) {
                lastSwitchEndAt = System.currentTimeMillis();
            }
            switching = false;
        }
    }

    /**
     * 轮次等待结束后执行：从保持账号切换到下一轮账号，并立即开始执行任务。
     */
    private static void resumeSwitch(String targetUid) {
        Host currentHost = host;
        boolean completed = false;
        boolean stoppedTasks = false;
        Throwable lastFailure = null;
        try {
            if (currentHost == null) {
                return;
            }
            // 等待期间配置可能已变，按磁盘最新内容确认开关与登录记录
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled()) {
                Log.record("自动切号🔄️ 自动切换登录账号已关闭，取消本次切号");
                return;
            }
            if (scheduledSwitchAt > 0) {
                Log.record("自动切号🔄️ 定时切号已接管，取消本次轮次切号");
                return;
            }
            String loginId = null;
            for (AlipayAccountSwitchBridge.HostAccount account : AlipayAccountSwitchBridge.accounts()) {
                if (account != null && targetUid.equals(account.uid)) {
                    loginId = account.loginId;
                    break;
                }
            }
            if (StringUtil.isEmpty(loginId)) {
                Log.record("自动切号🔄️ 目标账号已无登录记录，取消本次切号");
                return;
            }
            Log.record("自动切号🔄️ 轮次等待结束，开始切换: "
                    + label(currentHost.currentUid()) + " -> " + label(targetUid));
            paused = true;
            stoppedTasks = true;
            currentHost.pause();
            // 等旧账号任务真正退出，避免两个账号的任务重叠
            if (!ModelTask.waitForAllTaskStopped(WAIT_TASK_STOPPED_MILLIS)) {
                Log.record("自动切号🔄️ 旧账号任务未在 " + (WAIT_TASK_STOPPED_MILLIS / 1000)
                        + " 秒内完全退出，仍继续切换");
            }
            /*
             * 遇到需要手动登录的账号（1014）：跳过该账号，
             * 继续切换配置顺序中的下一个可用账号。
             */
            while (!AlipayAccountSwitchBridge.switchTo(targetUid, loginId)) {
                logSwitchRejected();
                if (!AlipayAccountSwitchBridge.isManualLoginRequired()) {
                    return;
                }
                // 1014：跳过该账号，写 error 日志并落盘标记（首页红字提醒）
                Log.error("自动切号🔄️ 账号 " + label(targetUid)
                        + " 需要手动登录，本轮跳过");
                ReloginState.markNeedsRelogin(targetUid);
                roundVisited.add(targetUid);
                // 找配置顺序中目标之后的下一个可用账号
                AccountSwitchConfig.Snapshot freshConfig = AccountSwitchConfig.readFresh();
                LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> resumeHostMap =
                        new LinkedHashMap<>();
                for (AlipayAccountSwitchBridge.HostAccount account :
                        AlipayAccountSwitchBridge.accounts()) {
                    if (account != null) {
                        resumeHostMap.put(account.uid, account);
                    }
                }
                List<AccountSwitchConfig.Account> ordered = freshConfig.getAccountSwitchAccounts();
                AccountSwitchConfig.Account targetAccount = null;
                for (AccountSwitchConfig.Account a : ordered) {
                    if (a != null && targetUid.equals(a.getUid())) {
                        targetAccount = a;
                        break;
                    }
                }
                AccountSwitchConfig.Account next = findNextAccountAfter(
                        targetAccount, ordered, resumeHostMap, currentHost.currentUid());
                if (next == null) {
                    // 没有更多账号可切，本轮收尾
                    long roundIntervalMinutes = freshConfig.getAccountSwitchRoundIntervalMinutes();
                    if (roundIntervalMinutes <= 0) {
                        roundIntervalMinutes = Math.max(
                                BaseModel.getCheckInterval().getValue() / 60_000L, 1L);
                    }
                    roundFinishedAt = System.currentTimeMillis();
                    clearRoundVisited();
                    enterRoundWait(true, roundIntervalMinutes);
                    return;
                }
                targetUid = next.getUid();
                loginId = resolveLoginId(next, resumeHostMap);
            }
            // 切号成功：凭证已恢复，清除「需要重新登录」标记（首页红字提醒随之消失）
            ReloginState.clearRelogin(targetUid);
            // 同 doSwitch：switchTo 返回 true 即信任，不超时恢复旧账号
            if (scheduledSwitchAt <= 0) {
                paused = false;
            }
            onAccountSwitched(targetUid);
            completed = currentHost.initialize(targetUid, true);
            if (completed) {
                // 新一轮开始：清空访问记录
                clearRoundVisited();
                roundFinishedAt = 0L;
                // 新一轮从零开始，落盘里的旧轮次状态一并清掉
                clearPersistedRoundState();
                Log.record("自动切号🔄️ 已切换到账号: " + label(targetUid) + "，开始新一轮");
            } else {
                Log.record("自动切号🔄️ 切换后加载账号失败");
            }
        } catch (Throwable t) {
            lastFailure = t;
            Log.printStackTrace(TAG + "#轮次切号失败", t);
        } finally {
            if (manualPreempt) {
                clearRoundVisited();
                roundFinishedAt = 0L;
                clearPersistedRoundState();
                manualPreempt = false;
            }
            if (completed) {
                resumeNetworkRetryCount = 0;
            }
            if (!completed && host != null) {
                if (scheduledSwitchAt > 0) {
                    // 定时切号已接管，保持任务停止
                    paused = true;
                } else {
                    // 切号失败/取消：恢复当前保持账号运行，避免任务一直停着
                    paused = false;
                    try {
                        host.resume();
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#恢复任务失败", t);
                    }
                }
                /*
                 * 失败后不能就这么算了：轮次等待已经结束、resumeAt 也过期了，
                 * 若只恢复运行就再也没人触发这次切换，下一轮会被整个跳过。
                 * 这里把等待重新排上，等 failedRetryMillis 后再试一次。
                 *
                 * pendingSwitchUid 在进入 resumeSwitch 前被清空了，
                 * 这里从账号配置里还原目标 —— 它就是这一轮要切过去的账号。
                 */
                /*
                 * 网络不通（UnknownHostException 等）重试再快也没用：每分钟一次
                 * 会把轮次等待刷成无限循环（夜间深睡眠下 DNS 解析失败就是典型场景）。
                 * 网络类失败拉长到 3 分钟，且最多 5 次；超过就放弃本次轮次切号，
                 * 进入轮次等待，等下一轮网络恢复再试。
                 */
                boolean networkFailure = lastFailure != null
                        && AlipayAccountSwitchBridge.isNetworkFailure(lastFailure);
                long retryDelay;
                if (!networkFailure) {
                    resumeNetworkRetryCount = 0;
                    retryDelay = failedRetryMillis();
                } else {
                    /*
                     * 网络不通先唤醒：requestNetwork + 点亮屏幕（设置开关），
                     * 实测亮屏后约 1.6 秒系统就分配可用网络，唤醒后 10 秒即重试。
                     */
                    boolean recovered = NetworkUtil.recoverNetworkThenReady(20_000L);
                    if (recovered) {
                        resumeNetworkRetryCount = 0;
                        retryDelay = 10_000L;
                    } else if (resumeNetworkRetryCount >= NETWORK_MAX_RETRY) {
                        AccountSwitchConfig.Snapshot fresh = AccountSwitchConfig.readFresh();
                        long roundIntervalMinutes = fresh.getAccountSwitchRoundIntervalMinutes();
                        if (roundIntervalMinutes <= 0) {
                            roundIntervalMinutes = Math.max(
                                    BaseModel.getCheckInterval().getValue() / 60_000L, 1L);
                        }
                        roundFinishedAt = System.currentTimeMillis();
                        clearRoundVisited();
                        enterRoundWait(true, roundIntervalMinutes);
                        Log.record("自动切号🔄️ 轮次切号连续网络失败 " + NETWORK_MAX_RETRY
                                + " 次，放弃本次切换，进入轮次等待");
                        retryDelay = -1L;
                    } else {
                        resumeNetworkRetryCount++;
                        retryDelay = NETWORK_FAILED_RETRY_MILLIS;
                    }
                }
                if (retryDelay >= 0) {
                    /*
                     * 清掉上一轮的访问记录：这一轮还没真正开始（切换失败在重试），
                     * 带着旧集合会让重试成功后的新一轮一开头就 allVisited，
                     * 只剩重试目标一个账号执行。清完与 persistRoundWait 落盘的
                     * 空集合保持一致，进程重启后两边不会打架。
                     */
                    clearRoundVisited();
                    awaitingResume = true;
                    resumeAt = System.currentTimeMillis() + retryDelay;
                    roundWaitLastLogAt = System.currentTimeMillis();
                    // 重试等待也要落盘：进程重启后不能把这个待重试的切换丢掉
                    persistRoundWait(roundFinishedAt, resumeAt);
                    if (StringUtil.isEmpty(pendingSwitchUid)) {
                        // 重试目标：账号列表里的第一个账号（登录记录在重试时再校验）
                        for (AccountSwitchConfig.Account account :
                                AccountSwitchConfig.getAccountSwitchAccounts()) {
                            if (account != null && !StringUtil.isEmpty(account.getUid())) {
                                pendingSwitchUid = account.getUid();
                                break;
                            }
                        }
                    }
                    Log.record("自动切号🔄️ 轮次切号失败，" + (retryDelay / 60_000L)
                            + " 分钟后重试");
                }
            }
            if (stoppedTasks) {
                lastSwitchEndAt = System.currentTimeMillis();
            }
            switching = false;
        }
    }


    /**
     * 抢占正在进行的轮次切号（手动执行优先，切换是主需求）。
     * <p>
     * 轮次切号（doSwitch / resumeSwitch / switchToHoldAndRun）在 switchExecutor
     * 上跑：先暂停任务、等任务线程退出，再置 manualPreempt —— 三条切号流程在各自
     * 的检查点看到这个标志就提前退出（不跑任务、不做恢复分支），finally 里把轮次
     * 状态作废。轮次进度丢了可以接受：手动执行是用户主动干预，结束后
     * initialize(originUid, false) 会从执行前的账号重新开始对齐新一轮。
     */
    private static boolean preemptRoundSwitch() {
        Host currentHost = host;
        try {
            if (currentHost != null) {
                currentHost.pause();
            }
            if (!ModelTask.waitForAllTaskStopped(WAIT_TASK_STOPPED_MILLIS)) {
                Log.record("自动切号🔄️ 旧账号任务未在 "
                        + (WAIT_TASK_STOPPED_MILLIS / 1000)
                        + " 秒内完全退出，仍继续抢占");
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#抢占轮次切号失败", t);
        }
        manualPreempt = true;
        long deadline = System.currentTimeMillis() + PREEMPT_WAIT_MILLIS;
        while (switching && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (switching) {
            manualPreempt = false;
            Log.record("自动切号🔄️ 轮次切号未在 " + (PREEMPT_WAIT_MILLIS / 1000)
                    + " 秒内结束，跨账号执行已放弃");
            return false;
        }
        Log.record("自动切号🔄️ 已抢占轮次切号，跨账号执行接管");
        return true;
    }

    public static boolean requestCrossAccountExecute(String targetUid, List<String> groupCodes) {
        Host currentHost = host;
        if (currentHost == null) {
            Log.record("自动切号🔄️ 宿主未就绪，跨账号执行未受理");
            return false;
        }
        if (crossAccountBusy) {
            // 已在途：直接拒绝，不排队。排队会让两次点击变成串行跑两遍，
            // 而用户以为第二次是「又点了一次」。
            Log.record("自动切号🔄️ 已有跨账号执行在进行，本次请求已忽略");
            return false;
        }
        if (switching) {
            // 手动执行优先（切换是主需求）：抢占当前轮次切号——
            // 终止本轮任务执行，本轮切号跳到哪算哪，不跑任务，
            // 轮次状态作废，由跨账号执行结束后重新对齐。
            if (!preemptRoundSwitch()) {
                return false;
            }
        }
        List<String> groups = groupCodes == null ? new ArrayList<>() : new ArrayList<>(groupCodes);
        // 受理即置位：执行前的窗口期里不能再受理第二个请求，
        // 否则两个跨账号执行会在单线程池里排队，账号横跳。
        crossAccountBusy = true;
        final long seq = ++crossAccountSeq;
        crossAbort = false;
        ExecutorService executor = crossExecutor;
        if (executor == null) {
            // 调度器还没起来（宿主刚启动）：另起一条线程跑
            try {
                new Thread(() -> runCrossAccountExecute(seq, targetUid, groups),
                        "sesame-cross-exec").start();
            } catch (Throwable t) {
                Log.printStackTrace(TAG + "#提交跨账号执行失败", t);
                crossAccountBusy = false;
                return false;
            }
            return true;
        }
        try {
            executor.execute(() -> runCrossAccountExecute(seq, targetUid, groups));
            return true;
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#提交跨账号执行失败", t);
            crossAccountBusy = false;
            return false;
        }
    }

    /**
     * 跨账号执行事务：切到目标账号，跑指定模块，再切回执行前的账号。
     * <p>
     * 不碰 roundVisited / roundFinishedAt / awaitingResume / resumeAt /
     * pendingSwitchUid / 落盘的轮次状态：手动执行不该打断自动切号的轮次进度。
     * <p>
     * 也不能调 {@link #onAccountSwitched(String)}：它会清掉轮次等待状态，
     * 轮次间隔中的常态账号被手动执行打断后，等待就静默取消了。
     */
    private static void runCrossAccountExecute(long seq, String targetUid, List<String> groupCodes) {
        Host currentHost = host;
        if (currentHost == null) {
            return;
        }
        boolean switched = false;
        String originUid = null;
        String originLoginId = null;
        /*
         * 中断前是不是有任务在跑：决定切回原账号后怎么收尾。
         * <p>必须在切走之前判断 —— 切号会停掉那些任务，之后就看不出来了。
         */
        boolean hadRunningTask = ModelTask.isAnyTaskRunning();
        try {
            if (seq != crossAccountSeq) {
                // 已被更新的请求取代（代际号对不上），直接退出
                return;
            }
            crossAccountBusy = true;
            /*
             * 执行前的账号与它的 loginId 必须在切走之前取好：
             * 等切走后再取，拿到的会是目标账号的 loginId，切回就切错了。
             */
            originUid = AlipayAccountSwitchBridge.currentUid();
            if (StringUtil.isEmpty(originUid)) {
                Log.record("自动切号🔄️ 读取当前登录账号失败，跨账号执行取消");
                return;
            }
            LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> hostMap =
                    new LinkedHashMap<>();
            for (AlipayAccountSwitchBridge.HostAccount account : AlipayAccountSwitchBridge.accounts()) {
                if (account != null) {
                    hostMap.put(account.uid, account);
                }
            }
            List<AccountSwitchConfig.Account> ordered =
                    AccountSwitchConfig.readFresh().getAccountSwitchAccounts();
            AccountSwitchConfig.Account originAccount = accountOf(ordered, originUid);
            originLoginId = resolveLoginId(originAccount, hostMap);

            boolean sameAccount = !StringUtil.isEmpty(targetUid) && targetUid.equals(originUid);
            if (!sameAccount) {
                if (StringUtil.isEmpty(targetUid)) {
                    Log.record("自动切号🔄️ 未指定目标账号，跨账号执行取消");
                    return;
                }
                AccountSwitchConfig.Account target = accountOf(ordered, targetUid);
                String targetLoginId = resolveLoginId(target, hostMap);
                if (StringUtil.isEmpty(targetLoginId)) {
                    Log.record("自动切号🔄️ 目标账号在支付宝没有登录记录，无法切换执行");
                    return;
                }
                if (isCrossAborted(seq)) {
                    return;
                }
                Log.record("自动切号🔄️ 跨账号执行：切换到 " + label(targetUid));
                if (!switchToAccount(currentHost, targetUid, targetLoginId)) {
                    Log.record("自动切号🔄️ 切换到目标账号失败，跨账号执行取消");
                    return;
                }
                switched = true;
            }

            if (isCrossAborted(seq)) {
                return;
            }
            /*
             * 加载目标账号的配置但不启动任务链（exec=false）：
             * 这里只要跑指定的那几个模块，让任务链自己起跑会跑一整轮全部模块。
             * 调用前必须把 paused 置 false：initHandler 在 paused 时直接拒绝重载。
             */
            if (switched) {
                paused = false;
                if (!currentHost.initialize(targetUid, false)) {
                    Log.record("自动切号🔄️ 目标账号配置加载失败，跨账号执行取消");
                    return;
                }
            }

            if (isCrossAborted(seq)) {
                return;
            }
            int count = startCrossGroups(groupCodes);
            if (count <= 0) {
                Log.record("自动切号🔄️ 指定模块无可执行任务，跨账号执行结束");
            } else {
                waitCrossGroupsFinished(seq);
            }
            if (isCrossAborted(seq)) {
                return;
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#跨账号执行失败", t);
        } finally {
            /*
             * 切回执行前的账号。
             * <p>被定时切号抢占时不切回：定时切号自己会切到常态保持账号，
             * 这时再切回去会跟它打架。
             */
            if (switched && !isCrossAborted(seq) && !StringUtil.isEmpty(originUid)
                    && !originUid.equals(AlipayAccountSwitchBridge.currentUid())) {
                try {
                    Log.record("自动切号🔄️ 跨账号执行结束，切回 " + label(originUid));
                    switchToAccount(currentHost, originUid, originLoginId);
                    paused = false;
                    if (hadRunningTask) {
                        /*
                         * 中断前有任务在跑 → 切回来接着跑这一轮剩下的。
                         * <p>先 onRunResumed：它把 tasksStartedAt 清零，
                         * 自动切号的判定见「任务还没起跑」就会让路，
                         * 不会在我们还没把任务接上时就切走。
                         * <p>再放开跨账号标记：主任务链见「跨账号执行中」会拒绝起跑，
                         * 标记没放开的话这一轮就接不上。
                         * <p>最后 exec=true 起跑主任务链：当天已完成的模块
                         * 靠各自的当日标记跳过，接着跑的是没做完的那部分。
                         */
                        onRunResumed(originUid);
                        crossAccountBusy = false;
                        currentHost.initialize(originUid, true);
                        Log.record("自动切号🔄️ 切回后接着执行原账号这一轮");
                    } else {
                        /*
                         * 中断前没有任务在跑 → 不起跑，等下一轮。
                         * <p>轮次还没走完时，自动切号会接着往下轮；
                         * 这一轮已经走完时，它会切回收尾账号并等轮次间隔。
                         * <p>这里用 exec=false：只加载配置、不起跑任务链。
                         */
                        currentHost.initialize(originUid, false);
                        Log.record("自动切号🔄️ 切回后等待下一轮开始");
                    }
                } catch (Throwable t) {
                    Log.printStackTrace(TAG + "#切回原账号失败", t);
                }
            }
            crossAccountBusy = false;
            /*
             * 防止执行完立刻被常规切号接走：手动执行刚结束时当前账号的任务已跑完，
             * 自动切号的判定会立刻满足，立刻切走，用户根本没时间看到切回来的状态。
             */
            lastSwitchEndAt = System.currentTimeMillis();
            nextAttemptAt = System.currentTimeMillis() + FAILED_RETRY_MILLIS;
            if (scheduledSwitchAt <= 0) {
                paused = false;
            }
        }
    }

    /**
     * 跨账号执行是否已被中止（被定时切号抢占，或被更新的请求取代）。
     */
    private static boolean isCrossAborted(long seq) {
        return crossAbort || seq != crossAccountSeq || scheduledSwitchAt > 0;
    }

    /**
     * 执行指定的模块，返回实际起跑的任务数。
     * <p>BASE 表示「全部模块」；其余按分组逐个执行。
     */
    private static int startCrossGroups(List<String> groupCodes) {
        int count = 0;
        if (groupCodes == null || groupCodes.isEmpty()) {
            ModelTask.stopAllTask();
            Log.record("自动切号🔄️ 开始执行全部任务");
            ModelTask.startAllTask(false);
            return 1;
        }
        for (String groupCode : groupCodes) {
            if (StringUtil.isEmpty(groupCode)) {
                continue;
            }
            ModelTask.stopAllTask();
            if (ModelGroup.BASE == ModelGroup.getByCode(groupCode)) {
                Log.record("自动切号🔄️ 开始执行全部任务");
                ModelTask.startAllTask(false);
                count++;
                continue;
            }
            Log.record("自动切号🔄️ 开始执行分组【" + ModelGroup.getName(groupCode) + "】任务");
            int groupCount = ModelTask.startGroupTask(groupCode);
            if (groupCount == 0) {
                // 一个都没起跑：不能进入等待循环，否则会误判成「立刻执行完」
                Log.record("自动切号🔄️ 分组【" + ModelGroup.getName(groupCode) + "】无可执行任务");
                continue;
            }
            count += groupCount;
        }
        return count;
    }

    /**
     * 等待跨账号执行的模块跑完。
     * <p>带超时与中止检查：模块卡住时不至于永远占着账号，被抢占时能及时退出。
     */
    private static void waitCrossGroupsFinished(long seq) {
        long deadline = System.currentTimeMillis() + CROSS_EXECUTE_TIMEOUT_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            if (isCrossAborted(seq)) {
                Log.record("自动切号🔄️ 跨账号执行被中止");
                return;
            }
            if (ModelTask.isAllTaskFinished()) {
                Log.record("自动切号🔄️ 跨账号执行：模块任务已结束");
                return;
            }
            try {
                Thread.sleep(CROSS_EXECUTE_POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        Log.record("自动切号🔄️ 跨账号执行等待超时（" + (CROSS_EXECUTE_TIMEOUT_MILLIS / 60_000L)
                + " 分钟），放弃等待");
    }

    /**
     * 切到指定账号并等它真正切过去。
     */
    private static boolean switchToAccount(Host currentHost, String uid, String loginId) {
        if (StringUtil.isEmpty(uid) || StringUtil.isEmpty(loginId)) {
            return false;
        }
        paused = true;
        currentHost.pause();
        // 等旧账号的任务线程真正退出，避免两个账号的任务重叠
        if (!ModelTask.waitForAllTaskStopped(WAIT_TASK_STOPPED_MILLIS)) {
            Log.record("自动切号🔄️ 旧账号任务未在 " + (WAIT_TASK_STOPPED_MILLIS / 1000)
                    + " 秒内完全退出，仍继续切换");
        }
        try {
            if (!AlipayAccountSwitchBridge.switchTo(uid, loginId)) {
                logSwitchRejected();
                return false;
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#切换账号失败", t);
            return false;
        }
        if (!waitForAccount(uid)) {
            Log.record("自动切号🔄️ 等待账号切换超时");
            return false;
        }
        return true;
    }

    /** 在账号列表里找到指定 uid 的账号 */
    private static AccountSwitchConfig.Account accountOf(List<AccountSwitchConfig.Account> accounts,
            String uid) {
        if (accounts == null || StringUtil.isEmpty(uid)) {
            return null;
        }
        for (AccountSwitchConfig.Account account : accounts) {
            if (account != null && uid.equals(account.getUid())) {
                return account;
            }
        }
        return null;
    }

    /**
     * 定时切号第一步：不管当前处于什么状态，立即终止当前账号任务，
     * 终止完成后固定等待 20 秒，再切到保持账号重新执行。
     */
    private static void beginScheduledSwitch(Host currentHost) {
        paused = true;
        awaitingResume = false;
        pendingSwitchUid = null;
        pendingSwitchResolved = true;
        roundWaitLastLogAt = 0;
        /*
         * 定时切号是抢占式的：跨账号执行（手动执行、账号定时任务）必须让位。
         * 置中止标志后，在途的事务会在下一个检查点退出，不再切回来。
         */
        crossAbort = true;
        /*
         * 定时切号是抢占式的：它打断当前轮次、从常态账号重新走一轮。
         * 轮次状态必须一起清掉，否则落盘里还留着被这一轮打断的访问进度，
         * 进程重启后会把它接回来，下一轮的收尾就会被误判。
         */
        clearRoundVisited();
        roundFinishedAt = 0L;
        clearPersistedRoundState();
        if (currentHost != null) {
            try {
                currentHost.pause();
            } catch (Throwable t) {
                Log.printStackTrace(TAG + "#定时切号终止任务失败", t);
            }
        }
        // 每次到点都重新计时，若上一次定时切号还在执行，直接以本次为准
        scheduledRetryCount = 0;
        scheduledSwitchAt = System.currentTimeMillis() + SCHEDULE_SWITCH_DELAY_MILLIS;
        scheduledSwitchPending = true;
        scheduledSwitchRestored = false;
        /*
         * 把待执行的定时切号落盘：这 20 秒窗口里进程被杀是常事，
         * 不落盘的话重启后这次定时切号就永久丢了（支付宝停在非常态保持账号上）。
         */
        persistScheduledSwitch(scheduledSwitchAt);
        Log.record("自动切号🔄️ 定时切号时间到，已终止当前账号任务，20 秒后切换到保持账号");
    }

    /**
     * 判断是否有「切换账号定时执行」时间点落在上一次检查到现在之间。
     * 命中后记录该时间点，避免同一天同一时间重复触发；进程刚启动时只记录起点，不补触发历史时间点。
     */
    private static boolean checkScheduleTrigger(AccountSwitchConfig.Snapshot config, long now) {
        long previous = lastScheduleCheckAt;
        lastScheduleCheckAt = now;
        List<String> times = config.getAccountSwitchScheduleTimes();
        if (times.isEmpty() || previous <= 0 || now <= previous) {
            return false;
        }
        long todayStart = TimeUtil.getToday().getTimeInMillis();
        if (todayStart != scheduleDayStart) {
            scheduleDayStart = todayStart;
            firedSchedulePoints.clear();
        }
        for (String time : times) {
            Calendar calendar = TimeUtil.getCalendarByTimeStr(now, time);
            if (calendar == null) {
                continue;
            }
            long scheduledAt = calendar.getTimeInMillis();
            if (scheduledAt <= previous || scheduledAt > now) {
                continue;
            }
            if (firedSchedulePoints.add(todayStart + "|" + time)) {
                // 切号锁定时段外：到点但不在时段内，跳过该时间点（不补到时段内再切）
                if (!isInSwitchWindow(now)) {
                    Log.record("多账号切换⏸️定时切号时间 " + time + " 不在切号时段["
                            + AccountSwitchConfig.getAccountSwitchLockWindow() + "]内，跳过");
                    return false;
                }
                return true;
            }
        }
        return false;
    }

    /**
     * 定时切号：任务已终止且等待结束后，切换到常态保持账号并立即执行一轮；
     * 未配置可用的保持账号时，退回列表第一个可用账号。
     */
    private static void switchToHoldAndRun() {
        Host currentHost = host;
        boolean completed = false;
        boolean retryable = false;
        boolean networkFailure = false;
        try {
            if (currentHost == null) {
                return;
            }
            AccountSwitchConfig.Snapshot config = AccountSwitchConfig.readFresh();
            if (!config.isAccountSwitchEnabled()) {
                Log.record("自动切号🔄️ 自动切换登录账号已关闭，取消定时切号");
                return;
            }
            String currentUid = AlipayAccountSwitchBridge.currentUid();
            if (StringUtil.isEmpty(currentUid)) {
                Log.record("自动切号🔄️ 读取当前登录账号失败，取消定时切号");
                return;
            }
            LinkedHashMap<String, AlipayAccountSwitchBridge.HostAccount> hostMap =
                    new LinkedHashMap<>();
            for (AlipayAccountSwitchBridge.HostAccount account : AlipayAccountSwitchBridge.accounts()) {
                if (account != null) {
                    hostMap.put(account.uid, account);
                }
            }
            List<AccountSwitchConfig.Account> ordered = config.getAccountSwitchAccounts();
            /*
             * 严格按配置顺序轮转：新一轮从配置列表**第一个可用账号**开始，
             * 依次走完所有账号，收尾时再切回常态保持账号。
             * 原先优先切到常态保持账号再从它出发走，常态账号排在列表中间时
             * （[账号1, 账号3, 账号4]，常态是账号3），一轮就从账号3开始，
             * 与配置顺序不符。
             */
            AccountSwitchConfig.Account target = null;
            for (AccountSwitchConfig.Account account : ordered) {
                if (account != null && !StringUtil.isEmpty(account.getUid())
                        && !StringUtil.isEmpty(resolveLoginId(account, hostMap))) {
                    target = account;
                    break;
                }
            }
            if (target == null) {
                Log.record("自动切号🔄️ 定时切号未找到可切换的账号");
                return;
            }
            final String targetUid = target.getUid();
            final String loginId = resolveLoginId(target, hostMap);
            boolean sameAccount = targetUid.equals(currentUid);
            retryable = true;
            Log.record("自动切号🔄️ 定时切号开始: " + label(currentUid) + " -> " + label(targetUid));
            if (!sameAccount) {
                paused = true;
                currentHost.pause();
                // 等旧账号任务真正退出，避免两个账号的任务重叠
                if (!ModelTask.waitForAllTaskStopped(WAIT_TASK_STOPPED_MILLIS)) {
                    Log.record("自动切号🔄️ 旧账号任务未在 " + (WAIT_TASK_STOPPED_MILLIS / 1000)
                            + " 秒内完全退出，仍继续切换");
                }
                if (!AlipayAccountSwitchBridge.switchTo(targetUid, loginId)) {
                    logSwitchRejected();
                    return;
                }
                if (!waitForAccount(targetUid)) {
                    Log.record("自动切号🔄️ 等待账号切换超时");
                    return;
                }
            }
            if (scheduledSwitchAt > 0) {
                // 执行期间又有新的定时点到达：放弃本次，等新的定时流程重新执行
                Log.record("自动切号🔄️ 新的定时切号已接管，取消本次切换");
                return;
            }
            paused = false;
            /*
             * 清空本轮访问记录：定时切号后这一轮从配置列表第一个账号出发，
             * 依次走完所有账号，收尾时切回常态保持账号 —— 一轮里所有账号都执行到，
             * 而不是只跑第一个账号一个就结束。
             */
            clearRoundVisited();
            roundFinishedAt = 0L;
            onAccountSwitched(targetUid);
            completed = currentHost.initialize(targetUid, true);
            if (completed) {
                Log.record("自动切号🔄️ 定时切号完成，已切换到 " + label(targetUid)
                        + "，本轮将依次执行其余账号");
            } else {
                Log.record("自动切号🔄️ 切换后加载账号失败");
            }
        } catch (Throwable t) {
            Log.printStackTrace(TAG + "#定时切号失败", t);
            // 网络不可用是临时故障：单独归因，不消耗普通重试次数，
            // 避免半夜一次网络抖动就把当天这一轮定时切号永久作废
            networkFailure = AlipayAccountSwitchBridge.isNetworkFailure(t);
            if (networkFailure) {
                Log.record("自动切号🔄️ 定时切号失败判定为网络不可用（不消耗普通重试次数）: " + t);
            }
        } finally {
            if (manualPreempt) {
                clearRoundVisited();
                roundFinishedAt = 0L;
                clearPersistedRoundState();
                manualPreempt = false;
            }
            if (!completed && host != null) {
                if (scheduledSwitchAt > 0) {
                    // 新的定时切号已接管，保持任务停止
                    paused = true;
                } else {
                    // 取消/失败：先恢复当前账号运行，避免任务一直停着
                    paused = false;
                    try {
                        host.resume();
                    } catch (Throwable t) {
                        Log.printStackTrace(TAG + "#恢复任务失败", t);
                    }
                    nextAttemptAt = System.currentTimeMillis() + failedRetryMillis();
                    // 定时切号是硬需求：失败后自动重试，避免当天这个时间点直接作废
                    // 网络不可用是临时故障：不消耗普通重试次数，用更长间隔单独重试
                    boolean shouldRetry;
                    long retryDelay;
                    if (networkFailure) {
                        // 网络不通先唤醒：requestNetwork + 点亮屏幕（设置开关），再按原节奏重试
                        NetworkUtil.recoverNetworkThenReady(20_000L);
                        retryDelay = NETWORK_FAILED_RETRY_MILLIS;
                        shouldRetry = (retryable || scheduledSwitchRestored)
                                && scheduledRetryCount < NETWORK_MAX_RETRY;
                    } else {
                        shouldRetry = (retryable || scheduledSwitchRestored)
                                && scheduledRetryCount < SCHEDULED_MAX_RETRY;
                        retryDelay = FAILED_RETRY_MILLIS;
                    }
                    if (shouldRetry) {
                        scheduledRetryCount++;
                        scheduledSwitchAt = System.currentTimeMillis() + retryDelay;
                        scheduledSwitchPending = true;
                        persistScheduledSwitch(scheduledSwitchAt);
                        if (networkFailure) {
                            Log.record("自动切号🔄️ 定时切号因网络不可用失败，"
                                    + (retryDelay / 1000 / 60) + " 分钟后重试（第 "
                                    + scheduledRetryCount + " 次，网络类重试不占用普通重试次数）");
                        } else {
                            Log.record("自动切号🔄️ 定时切号失败，60 秒后重试（第 "
                                    + scheduledRetryCount + " 次）");
                        }
                    } else if (retryable || scheduledSwitchRestored) {
                        scheduledRetryCount = 0;
                        scheduledSwitchPending = false;
                        scheduledSwitchRestored = false;
                        clearPersistedScheduledSwitch();
                        Log.record("自动切号🔄️ 定时切号重试次数已达上限，放弃本次");
                    } else {
                        // 非重试场景（开关被关、读不到账号等）：这次切号已取消，落盘标记不再需要
                        scheduledSwitchPending = false;
                        scheduledSwitchRestored = false;
                        clearPersistedScheduledSwitch();
                    }
                }
            } else if (completed) {
                scheduledRetryCount = 0;
                if (scheduledSwitchAt <= 0) {
                    // 成功完成，且期间没有新的定时切号接管：清掉落盘标记
                    scheduledSwitchPending = false;
                    scheduledSwitchRestored = false;
                    clearPersistedScheduledSwitch();
                }
            }
            lastSwitchEndAt = System.currentTimeMillis();
            switching = false;
        }
    }

    private static boolean waitForAccount(String targetUid) {
        for (int i = 0; i < SWITCH_POLL_COUNT; i++) {
            try {
                Thread.sleep(SWITCH_POLL_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            String currentUid = AlipayAccountSwitchBridge.currentUid();
            if (targetUid.equals(currentUid)) {
                return true;
            }
        }
        return false;
    }

    private static String resolveLoginId(AccountSwitchConfig.Account account,
                                         Map<String, AlipayAccountSwitchBridge.HostAccount> hostMap) {
        if (account == null) {
            return null;
        }
        AlipayAccountSwitchBridge.HostAccount hostAccount = hostMap.get(account.getUid());
        if (hostAccount != null && !StringUtil.isEmpty(hostAccount.loginId)) {
            return hostAccount.loginId;
        }
        return account.getLoginId();
    }

    private static int indexOf(List<AccountSwitchConfig.Account> accounts, String uid) {
        if (StringUtil.isEmpty(uid)) {
            return -1;
        }
        for (int i = 0; i < accounts.size(); i++) {
            AccountSwitchConfig.Account account = accounts.get(i);
            if (account != null && uid.equals(account.getUid())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 列表里第一个可用的账号 uid。
     * <p>「可用」= 在支付宝本地还有登录记录。取不到返回 null。
     */
    private static String firstAvailableUid(List<AccountSwitchConfig.Account> effective,
                                             Map<String, AlipayAccountSwitchBridge.HostAccount> hostMap) {
        if (effective == null) {
            return null;
        }
        for (AccountSwitchConfig.Account candidate : effective) {
            if (candidate == null || StringUtil.isEmpty(candidate.getUid())) {
                continue;
            }
            if (!StringUtil.isEmpty(resolveLoginId(candidate, hostMap))) {
                return candidate.getUid();
            }
        }
        return null;
    }


    /** 切号被拒时的日志：1014 说明目标账号凭证失效，需要用户手动登录一次 */
    private static void logSwitchRejected() {
        if (AlipayAccountSwitchBridge.isManualLoginRequired()) {
            Log.record("自动切号🔄️ 支付宝要求重新输入账号密码，本次切换跳过，请手动登录该账号一次");
        } else {
            Log.record("自动切号🔄️ 支付宝未受理切号请求");
        }
    }

    /** 失败重试间隔：需要重新登录时拉长间隔，避免无意义地反复尝试 */
    private static long failedRetryMillis() {
        return AlipayAccountSwitchBridge.isManualLoginRequired()
                ? MANUAL_LOGIN_RETRY_MILLIS : FAILED_RETRY_MILLIS;
    }

    private static boolean isSameAccount(AccountSwitchConfig.Account left,
                                         AccountSwitchConfig.Account right) {
        return left != null && right != null
                && !StringUtil.isEmpty(left.getUid())
                && left.getUid().equals(right.getUid());
    }

    /** 日志统一用登录名(loginId)显示账号，查不到再退回 uid */
    private static String label(String uid) {
        if (StringUtil.isEmpty(uid)) {
            return "未知";
        }
        for (AccountSwitchConfig.Account account : AccountSwitchConfig.getAccountSwitchAccounts()) {
            if (account != null && uid.equals(account.getUid())) {
                if (!StringUtil.isEmpty(account.getLoginId())) {
                    return account.getLoginId();
                }
                break;
            }
        }
        return uid;
    }

    private static String label(AccountSwitchConfig.Account account) {
        if (account == null) {
            return "未知";
        }
        if (!StringUtil.isEmpty(account.getLoginId())) {
            return account.getLoginId();
        }
        if (!StringUtil.isEmpty(account.getName())) {
            return account.getName();
        }
        return StringUtil.isEmpty(account.getUid()) ? "未知" : account.getUid();
    }

    private static final class DaemonThreadFactory implements ThreadFactory {

        private int index;

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "AccountSwitch-" + (++index));
            thread.setDaemon(true);
            return thread;
        }
    }
}
