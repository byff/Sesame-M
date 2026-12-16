package io.github.byff.sesamey.ui.miuix

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.byff.sesamey.data.AccountSwitchFields
import io.github.byff.sesamey.ui.HostBridge
import io.github.byff.sesamey.util.ToastUtil
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 多账号切换统一设置页。
 *
 * <p>这里集中管理所有与「多账号」有关的配置：自动切号开关与间隔、账号切换顺序、
 * 常态保持账号、定时切号，以及相关的滑块验证与账号数量限制。
 *
 * <p>这些配置都是全局的（值统一存在 config/config_common.json，不随当前登录账号变化），
 * 所以不挂在任何账号的独立设置里 —— 否则每个账号下都会出现一份内容相同的设置，
 * 改哪一份都会让人困惑。
 *
 * <p>入口在一级页的「设置」标签页，与「扩展功能」同级。
 */
class MiuixAccountSwitchActivity : MiuixBaseActivity() {

    /**
     * 每次回到前台都 +1，用来触发页面重算摘要。
     * <p>账号顺序页保存完是 finish() 返回的，页面状态不会自动更新，
     * 但公共配置文件里的账号列表已经变了。
     */
    val resumeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setAppContent {
            AccountSwitchScreen(this)
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
    }

    override fun onDestroy() {
        super.onDestroy()
        // 退出页面时才提示「已保存」：改动是逐键触发的，边改边弹会刷屏
        flushSavedToast(this)
    }

    companion object {
        /** 输入停顿多久后才通知宿主：够覆盖一次连续输入，又不至于让状态栏滞后太久 */
        private const val REFRESH_NOTICE_DELAY_MILLIS = 1500L

        /**
         * 防抖任务放在 companion 里，不随 Activity 销毁被取消：
         * 用户改完时间点马上退出页面时，刷新也必须发出去。
         */
        private val noticeHandler = Handler(Looper.getMainLooper())
        private var noticeRunnable: Runnable? = null

        /** 有改动但还没提示过：退出页面时补一条「已保存」 */
        @Volatile
        private var pendingSavedToast = false

        /**
         * 标记有改动。
         * <p>文本框里每敲一个字符都会触发一次改动，逐次弹 Toast 会刷屏，
         * 所以提示推迟到退出页面时才弹一次。
         */
        fun markChanged() {
            pendingSavedToast = true
        }

        /** 退出页面时提示一次「已保存」：没有改动过就不提示 */
        fun flushSavedToast(context: Context) {
            if (!pendingSavedToast) {
                return
            }
            pendingSavedToast = false
            ToastUtil.show(context.applicationContext, "已保存")
        }

        /**
         * 通知宿主刷新状态栏的「下次执行」。
         * <p>多账号设置页的改动是「即时写盘、不走重载」，宿主进程完全不知情，
         * 不通知的话状态栏要等下一次任务跑完才更新。
         */
        fun notifyScheduleTimesChanged(context: Context) {
            val app = context.applicationContext
            // 先撤掉上一次还没发出去的：连续输入只保留最后一次
            noticeRunnable?.let { noticeHandler.removeCallbacks(it) }
            val runnable = Runnable {
                noticeRunnable = null
                HostBridge.send(app, "refreshNotice", null, null, false)
            }
            noticeRunnable = runnable
            noticeHandler.postDelayed(runnable, REFRESH_NOTICE_DELAY_MILLIS)
        }
    }
}

@Composable
fun AccountSwitchScreen(activity: MiuixAccountSwitchActivity) {
    val context = LocalContext.current
    // 全局字段的值存在公共配置文件里，不是 Compose 状态：
    // 改完之后摘要不会自己刷新，用一个版本号触发重算
    var version by remember { mutableStateOf(0) }
    // 读一下这个值：回到前台时账号列表可能已变，触发重算
    activity.resumeTick.intValue

    Scaffold(
        topBar = {
            LogTopBar(
                title = "多账号切换",
                onBack = { activity.finish() }
            )
        },
        containerColor = MiuixTheme.colorScheme.surface
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SmallTitle(text = "切号")
            CardColumn {
                // 全局字段的改动即时写进公共配置文件，不走账号配置的落盘流程
                AccountSwitchFields.getFields().values.forEach { field ->
                    if (field.type == "ACCOUNT_LIST") {
                        // 账号顺序有专门的编辑页（上下移动 + 刷新 + 保存）
                        ArrowPreference(
                            title = field.name ?: "",
                            summary = accountOrderSummary(),
                            onClick = {
                                context.startActivity(
                                    Intent(context, MiuixAccountOrderActivity::class.java)
                                )
                            }
                        )
                    } else {
                        FieldItem(
                            field = field,
                            onGlobalChanged = {
                                version++
                                // 文本框里每敲一个键都会触发一次，逐次弹 Toast 会刷屏，
                                // 提示推迟到退出页面时才弹一次
                                MiuixAccountSwitchActivity.markChanged()
                                // 定时执行时间点变了要让宿主进程重算状态栏的「下次执行」：
                                // 这些改动是即时写盘、不走重载，宿主那边完全不知情，
                                // 不通知的话状态栏要等下一次任务跑完才更新
                                if (field.code == "accountSwitchScheduleTimes") {
                                    MiuixAccountSwitchActivity.notifyScheduleTimesChanged(context)
                                }
                            },
                            refreshKey = version
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
