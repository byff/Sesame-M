package io.github.aw1y2z.sesame.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.PowerManager;

import io.github.aw1y2z.sesame.data.AppConfig;
import io.github.aw1y2z.sesame.hook.ApplicationHook;

/**
 * 网络就绪探测与唤醒。
 *
 * <p><b>为什么需要它</b>：设备深睡后系统的省电策略会关掉 WiFi 射频、把移动数据挂起，
 * 闹钟唤醒只保证 CPU 醒（{@code PARTIAL_WAKE_LOCK}），不保证无线电已恢复。
 * 此时进程立刻发 RPC，请求正好打在链路空档上，宿主会弹「连接失败，请确认网络设置」。
 *
 * <p>判据用 {@code NET_CAPABILITY_VALIDATED} 而不是「有活动网络」：
 * 已连上但没通过连通性验证（WiFi 刚关联、还在 DHCP 或代理探测中）同样不可用。
 *
 * <p><b>锁屏下判据会失真</b>：深睡期间系统可能把活动网络摘掉（{@code getActiveNetwork()} 为 null），
 * 而进程实际仍能发包（日志里出现过「判未就绪但拿到了网关响应」）。
 * 故「判未就绪」只用来决定<b>等不等</b>，不作为「放弃本轮」的依据。
 */
public final class NetworkUtil {

    /** 单次探测的轮询间隔 */
    private static final long POLL_INTERVAL_MS = 1000L;

    /** 主动拉起网络的请求；等待窗口结束后要主动撤掉，否则会一直占着系统资源 */
    private static ConnectivityManager.NetworkCallback wakeCallback;

    private NetworkUtil() {
    }

    /**
     * 当前网络是否已就绪（能正常收发数据）。
     * <p>取不到任何信息时按「已就绪」处理：宁可照常跑一轮，也不能因为探测失败就不执行。
     */
    public static boolean isNetworkReady() {
        try {
            Context context = ApplicationHook.getContext();
            if (context == null) {
                return true;
            }
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return true;
            }
            Network network = cm.getActiveNetwork();
            if (network == null) {
                return false;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            if (caps == null) {
                return false;
            }
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return false;
            }
            // VALIDATED 表示系统已确认这条链路真的能出去；
            // 部分定制系统不回报这个标志，此时退回「有网络就绪」的宽松判定
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                return true;
            }
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
        } catch (Throwable ignored) {
            return true;
        }
    }

    /**
     * 诊断用：当前网络状态的可读描述。
     * <p>夜间「判未就绪」的原因有多种（系统把活动网络摘掉、缺 INTERNET、没通过连通性验证、
     * 支付宝被 Doze 限制），只看 true/false 无法定位。这里把关键事实一次打全：
     * 白名单是否生效、活动网络是否存在、走的是哪种链路、缺哪些能力。
     */
    public static String describeNetworkState() {
        try {
            Context context = ApplicationHook.getContext();
            if (context == null) {
                return "context=null";
            }
            StringBuilder sb = new StringBuilder();
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return "ConnectivityManager=null";
            }
            Network network = cm.getActiveNetwork();
            sb.append("活动网络=").append(network == null ? "无" : "有");
            if (network != null) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                if (caps == null) {
                    sb.append(" capabilities=null");
                } else {
                    sb.append(" 链路=");
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        sb.append("WiFi");
                    } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        sb.append("移动数据");
                    } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                        sb.append("以太网");
                    } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        sb.append("VPN");
                    } else {
                        sb.append("未知");
                    }
                    sb.append(" INTERNET=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
                    sb.append(" VALIDATED=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
                }
            }
            // 设备是否在 Doze：整夜为 true 是正常的，只有「在 Doze 且支付宝未被豁免」才需要用户处理
            sb.append(" 设备Doze=").append(isDeviceIdle());
            sb.append(" 白名单豁免=").append(isIgnoringBatteryOptimizations());
            return sb.toString();
        } catch (Throwable t) {
            return "诊断异常=" + t;
        }
    }

    /**
     * 宿主是否已被加入电池优化白名单（不受 Doze 网络限制）。
     * <p>取不到信息时按「已豁免」处理：宁可少提示，也不要误报干扰判断。
     */
    public static boolean isIgnoringBatteryOptimizations() {
        try {
            Context context = ApplicationHook.getContext();
            if (context == null) {
                return true;
            }
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                return true;
            }
            return pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (Throwable ignored) {
            return true;
        }
    }

    /**
     * 连通性实测：直连支付宝网关域名，看 TCP 能否建连。
     * <p><b>为什么需要它</b>：{@link #isNetworkReady()} 读的是系统视角的状态，
     * 锁屏深睡时会被系统摘掉而失真；而支付宝 RPC 回「当前网络不可用」又是宿主视角。
     * 两者对不上时，只有真实建连能给出结论 —— 到底是不通，还是只是慢。
     *
     * @return 可读结果，形如「网关可达(耗时120ms)」或「网关不可达#超时」；异常同样返回描述
     */
    public static String pingGateway() {
        String host = "mobilegw.alipay.com";
        int port = 443;
        long start = System.currentTimeMillis();
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress(host, port), 5_000);
            return "网关可达#耗时" + (System.currentTimeMillis() - start) + "ms";
        } catch (java.net.SocketTimeoutException timeout) {
            return "网关不可达#建连超时5s";
        } catch (Throwable t) {
            return "网关不可达#" + t.getClass().getSimpleName() + ":" + t.getMessage();
        }
    }

    /**
     * 网络不通时的一次恢复：唤醒 WiFi/移动数据 + 点亮屏幕，然后等网络就绪。
     * <p>夜间深睡下切号 RPC 抛 UnknownHostException 就是典型场景——
     * requestNetwork 在深睡下未必拉得回网络，亮屏实测约 1.6 秒系统就分配可用网络。
     * 唤醒后调用方应当立即重试切号。
     *
     * @param timeoutMillis 最长等待毫秒数
     * @return true=网络已就绪；false=超时仍未就绪（调用方仍可照常重试，不当作放弃依据）
     */
    public static boolean recoverNetworkThenReady(long timeoutMillis) {
        try {
            if (isNetworkReady()) {
                return true;
            }
            wakeNetwork();
            if (Boolean.TRUE.equals(AppConfig.INSTANCE.getWakeScreenOnNetworkFail())) {
                wakeScreen(timeoutMillis);
            }
            Log.record("网络恢复#已唤醒 WiFi/移动数据与屏幕，等待网络就绪#" + describeNetworkState());
            return awaitNetworkReady(timeoutMillis);
        } catch (Throwable t) {
            Log.record("网络恢复失败#" + t.getClass().getSimpleName() + ":" + t.getMessage());
            return false;
        }
    }

    /**
     * 设备是否处于 Doze（深度休眠）模式。
     * <p><b>注意</b>：这里查的是<b>设备</b>状态。手机整夜处于 Doze 是正常的，
     * 加白名单只是让支付宝不受其限制，设备照样进 Doze —— 所以不能单凭它提示用户去加白名单，
     * 必须配合 {@link #isIgnoringBatteryOptimizations()} 一起判断。
     * <p>取不到信息时按「不在 Doze」处理，避免误报干扰判断。
     */
    public static boolean isDeviceIdle() {
        try {
            Context context = ApplicationHook.getContext();
            if (context == null) {
                return false;
            }
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm == null) {
                return false;
            }
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm.isDeviceIdleMode();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 点亮屏幕，把设备从深度睡眠里拽出来。
     * <p><b>为什么有效</b>：澎湃 OS 的深度休眠会在整夜锁屏下连应用的网络请求一起停掉，
     * {@code requestNetwork} 也未必拉得回来；亮屏会打断深度休眠，给网络重连一个机会。
     * <p>用 {@code SCREEN_BRIGHT_WAKE_LOCK | ACQUIRE_CAUSES_WAKEUP} 点亮并保持
     * [holdMillis]，到点自动释放（{@code acquire(timeout)} 自带兜底，不会泄漏）。
     * 需要宿主（支付宝）持有的 {@code WAKE_LOCK} 权限；失败只留痕不影响主流程。
     */
    /** 上次亮屏时间戳：45 秒内不重复点（awaitNetworkBeforeExec 与网络不可用收尾都会调，防叠加唤醒锁） */
    private static long lastWakeScreenAt = 0L;

    public static void wakeScreen(long holdMillis) {
        try {
            Context context = ApplicationHook.getContext();
            if (context == null) {
                Log.record("亮屏#context 为空，放弃");
                return;
            }
            long now = System.currentTimeMillis();
            if (now - lastWakeScreenAt < 45_000L) {
                Log.record("亮屏#" + (45_000L - (now - lastWakeScreenAt)) / 1000L + " 秒前刚点亮过，跳过");
                return;
            }
            lastWakeScreenAt = now;
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm == null) {
                Log.record("亮屏#PowerManager 为空，放弃");
                return;
            }
            // ACQUIRE_CAUSES_WAKEUP：获取锁的同时立刻点亮屏幕
            PowerManager.WakeLock lock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "sesame-M:networkFailWakeScreen");
            lock.setReferenceCounted(false);
            lock.acquire(holdMillis);
            Log.record("亮屏#已点亮，保持" + holdMillis + "ms");
        } catch (Throwable t) {
            Log.record("亮屏失败#" + t.getClass().getSimpleName() + ":" + t.getMessage());
        }
    }

    /**
     * 主动请求系统把网络拉起来：唤醒 WiFi 射频 / 重新激活移动数据。
     * <p><b>为什么必须主动做</b>：闹钟（{@code RTC_WAKEUP}）只唤醒 CPU，
     * 夜间深睡时 WiFi 与移动数据的无线电都被省电策略关掉，进程干等是等不回来的。
     * {@code requestNetwork} 会让系统立刻去建立满足条件的网络，
     * 相当于替用户「点一下」重连。
     * <p>需要宿主（支付宝）持有的 {@code CHANGE_NETWORK_STATE} 权限；
     * 拿不到或系统不支持时静默放弃，等同于原来的行为。
     */
    public static synchronized void wakeNetwork() {
        try {
            Context context = ApplicationHook.getContext();
            if (context == null) {
                Log.record("网络唤醒#context 为空，放弃");
                return;
            }
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                Log.record("网络唤醒#ConnectivityManager 为空，放弃");
                return;
            }
            releaseWakeRequest(cm);
            NetworkRequest request = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            // 回调只用来持有请求（系统在请求存续期间维持网络），不关心具体事件
            wakeCallback = new ConnectivityManager.NetworkCallback() {
                /** 网络变化时 onAvailable 可能多次回调，只记首次，避免刷屏 */
                private volatile boolean availableLogged = false;

                @Override
                public void onAvailable(Network network) {
                    // 网络已拉起：请求继续持有到 releaseWakeRequest，避免立刻又掉回省电
                    if (!availableLogged) {
                        availableLogged = true;
                        Log.record("网络唤醒#系统已分配可用网络");
                    }
                }

                @Override
                public void onUnavailable() {
                    // 系统明确告知拉不起来（常见于 Doze 下未豁免、或没有任何可用的数据链路）
                    Log.record("网络唤醒#系统无法建立网络（onUnavailable）");
                }
            };
            cm.requestNetwork(request, wakeCallback);
            Log.record("网络唤醒#已向系统请求建立网络");
        } catch (Throwable t) {
            // 静默吞掉异常会让「唤醒到底有没有生效」永远无法定位，必须留痕
            wakeCallback = null;
            Log.record("网络唤醒失败#" + t.getClass().getSimpleName() + ":" + t.getMessage());
        }
    }

    /** 撤掉 {@link #wakeNetwork()} 的网络请求；幂等，可重复调用 */
    public static synchronized void releaseWakeRequest() {
        try {
            Context context = ApplicationHook.getContext();
            if (context == null) {
                wakeCallback = null;
                return;
            }
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                wakeCallback = null;
                return;
            }
            releaseWakeRequest(cm);
        } catch (Throwable ignored) {
            wakeCallback = null;
        }
    }

    private static void releaseWakeRequest(ConnectivityManager cm) {
        if (wakeCallback == null) {
            return;
        }
        try {
            cm.unregisterNetworkCallback(wakeCallback);
        } catch (Throwable ignored) {
            // 已注册过或系统已回收，都无需处理
        } finally {
            wakeCallback = null;
        }
    }

    /**
     * 等网络就绪，最长等 {@code timeoutMillis} 毫秒。
     *
     * @param timeoutMillis 最长等待时间；小于等于 0 表示不等待
     * @return true=已就绪；false=超时仍未就绪（调用方通常仍应继续执行）
     */
    public static boolean awaitNetworkReady(long timeoutMillis) {
        if (timeoutMillis <= 0 || isNetworkReady()) {
            return isNetworkReady();
        }
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            TimeUtil.sleep(POLL_INTERVAL_MS);
            if (isNetworkReady()) {
                return true;
            }
        }
        return false;
    }
}
