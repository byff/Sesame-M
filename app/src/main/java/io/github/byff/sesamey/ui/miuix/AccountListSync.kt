package io.github.byff.sesamey.ui.miuix

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import io.github.byff.sesamey.data.AccountSwitchConfig
import io.github.byff.sesamey.ui.HostBridge
import io.github.byff.sesamey.util.Log
import kotlinx.coroutines.delay

/**
 * 「刷新账号列表」的公共流程：宿主进程读支付宝账号需要走反射，只能在宿主进程里做，
 * 这里发一条控制指令过去，再等宿主回一条同步结果。
 *
 * <p>结果以宿主的回包为准，不以「列表内容有没有变」为准：
 * 列表本来就没有新账号时内容不变，等多久都不会变，
 * 早期版本因此把「同步成功但无新增」误报成「刷新超时，请确认支付宝正在运行」。
 * 回包里带成功与否、账号总数和失败原因，三种情况能分开提示。
 */
object AccountListSync {

    /** 等待宿主回包的最长时间 */
    private const val WAIT_TIMEOUT_MILLIS = 15_000L

    /** 等待间隔 */
    private const val WAIT_INTERVAL_MILLIS = 500L

    /**
     * 刷新账号列表并等待结果。
     *
     * @return 刷新结果，供界面提示
     */
    suspend fun refresh(context: Context): Result {
        var replied = false
        var success = false
        var count = 0
        var replyMessage: String? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                // 回包必须带本机已配对的令牌：对不上就是别人伪造的，忽略
                val token = intent?.getStringExtra("token")
                if (token == null || token != HostBridge.getToken(context)) {
                    Log.i("account sync reply without valid token, ignored")
                    return
                }
                replied = true
                success = intent.getBooleanExtra("success", false)
                count = intent.getIntExtra("count", 0)
                replyMessage = intent.getStringExtra("message")
            }
        }
        val filter = IntentFilter("io.github.byff.sesamey.accountsync")
        var registered = false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            registered = true
        } catch (t: Throwable) {
            Log.i("register account sync receiver failed: $t")
        }
        var sent = false
        var pairRequested = false
        try {
            val deadline = WAIT_TIMEOUT_MILLIS / WAIT_INTERVAL_MILLIS
            for (attempt in 0 until deadline) {
                delay(WAIT_INTERVAL_MILLIS)
                if (!sent) {
                    // 没配对时先配对，配上后再发控制指令：
                    // 直接 send 在没令牌时只会触发配对，指令本身发不出去，界面必然等到超时
                    if (HostBridge.isPaired(context)) {
                        HostBridge.send(context, "syncAccounts", null, null, false)
                        sent = true
                    } else if (!pairRequested) {
                        // 只发一次配对请求：宿主对配对有 60 秒频控，反复发没有意义
                        HostBridge.ensurePaired(context)
                        pairRequested = true
                    }
                    continue
                }
                // 列表有变化就先把界面更新上，回包可能稍晚才到
                val fresh = AccountSwitchConfig.readFresh().accountSwitchAccounts
                if (replied) {
                    break
                }
            }
        } finally {
            if (registered) {
                try {
                    context.unregisterReceiver(receiver)
                } catch (ignored: Throwable) {
                }
            }
        }
        return Result(
            replied = replied,
            success = success,
            count = count,
            message = replyMessage,
            sent = sent
        )
    }

    /** 刷新结果 */
    data class Result(
        val replied: Boolean,
        val success: Boolean,
        val count: Int,
        val message: String?,
        val sent: Boolean
    ) {
        /** 结果对应的提示语 */
        fun tip(): String = when {
            replied && success -> "账号列表已刷新，共 $count 个账号"
            replied -> message ?: "同步失败，请查看模块日志"
            !sent -> "未与支付宝配对，请重新打开支付宝后重试"
            else -> "未收到支付宝响应，请确认支付宝正在运行"
        }
    }
}
