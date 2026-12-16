package io.github.byff.sesamey.ui.miuix

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.byff.sesamey.data.AccountSwitchConfig
import io.github.byff.sesamey.data.ModelGroup
import io.github.byff.sesamey.util.ToastUtil
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 账号定时任务页：按「账号 × 功能模块 × 时间点」配置独立定时。
 *
 * <p>到点后自动切到该账号执行选中的功能模块，执行完切回执行前的账号。
 *
 * <p>与「多账号切换」里的「切换账号定时执行」是两件事：
 * 那个是全局一份、到点后把所有账号依次跑一遍；这里每个账号单独指定跑什么、什么时刻跑。
 *
 * <p>与各账号设置里的「定时唤醒」「定时执行」也不是一回事：
 * 那两个存在各账号自己的配置里，只对当时登录的那个账号生效。
 */
class MiuixTaskScheduleActivity : MiuixBaseActivity() {

    // 编辑状态用 Compose 状态：Composable 读取才会订阅变化（普通 var 改了界面不刷新）
    var version by mutableStateOf(0)
    var editingUid by mutableStateOf<String?>(null)
    val checkedMap = mutableStateMapOf<String, Boolean>()
    val timesMap = mutableStateMapOf<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setAppContent {
            TaskScheduleScreen(this)
        }
    }

    override fun onBackPressed() {
        saveEditing()
        super.onBackPressed()
    }

    /** 顶部返回按钮与系统返回统一入口：先保存再退出（与其它页面一致）。 */
    fun saveAndFinish() {
        saveEditing()
        finish()
    }

    /**
     * 保存当前编辑面板的勾选与时间；没打开编辑面板时无操作。
     * 保存后收起面板（editingUid 置空），页面不退出。
     */
    internal fun saveEditing() {
        val uid = editingUid ?: return
        val rest = AccountSwitchConfig.getAccountTaskSchedules().filterNot { it.uid == uid }
        val added = ModelGroup.entries.mapNotNull { group ->
            val code = group.getCode()
            if (checkedMap[code] == true) {
                val times = (timesMap[code] ?: "")
                    .split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (times.isEmpty()) null else AccountSwitchConfig.TaskSchedule(uid, code, times)
            } else null
        }
        if (added.isEmpty()) {
            editingUid = null
            return
        }
        if (AccountSwitchConfig.setAccountTaskSchedules(rest + added)) {
            version++
            editingUid = null
            ToastUtil.show(this, "已保存")
        } else {
            ToastUtil.show(this, "保存失败，请检查存储权限")
        }
    }
}

@Composable
fun TaskScheduleScreen(activity: MiuixTaskScheduleActivity) {
    val context = LocalContext.current
    // 规则与账号列表都存在公共配置文件里，不是 Compose 状态：
    // 改完之后摘要不会自己刷新，用版本号触发重算（状态在 Activity 层，返回键保存也要用）
    val version = activity.version
    var refreshing by remember { mutableStateOf(false) }
    val editingUid = activity.editingUid

    val accounts = remember(version) { AccountSwitchConfig.getAccountSwitchAccounts() }
    val schedules = remember(version) { AccountSwitchConfig.getAccountTaskSchedules() }

    /*
     * 刷新账号列表：宿主进程读支付宝账号要走反射，只能在宿主进程里做。
     */
    LaunchedEffect(refreshing) {
        if (!refreshing) {
            return@LaunchedEffect
        }
        val result = AccountListSync.refresh(context)
        refreshing = false
        activity.version++
        ToastUtil.show(context, result.tip())
    }

    Scaffold(
        topBar = {
            LogTopBar(
                title = "账号定时任务",
                onBack = { activity.saveAndFinish() }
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
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    text = if (refreshing) "刷新中…" else "刷新账号列表",
                    enabled = !refreshing,
                    onClick = { refreshing = true }
                )
            }
            Text(
                text = "到点后自动切到对应账号执行选中的功能模块，执行完切回执行前的账号。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Spacer(Modifier.height(8.dp))
            if (accounts.isEmpty()) {
                SmallTitle(text = "暂无账号")
                Text(
                    text = "启动模块后会自动读取支付宝已登录账号；也可先在支付宝登录多个账号再回到本页，或点上方「刷新账号列表」。",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
                Spacer(Modifier.height(12.dp))
            } else {
                accounts.forEach { account ->
                    val uid = account.uid
                    // 该账号已配的规则
                    val rules = schedules.filter { it.uid == uid }
                    SmallTitle(text = account.displayName)
                    CardColumn {
                        if (rules.isEmpty()) {
                            Text(
                                text = "未设置定时任务",
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        } else {
                            rules.forEach { rule ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = (ModelGroup.getName(rule.groupCode) ?: rule.groupCode)
                                                + "：" + rule.times.joinToString(","),
                                        style = MiuixTheme.textStyles.headline1,
                                        color = MiuixTheme.colorScheme.onBackground,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(text = "删除", onClick = {
                                        val rest = schedules.filterNot {
                                            it.uid == uid && it.groupCode == rule.groupCode
                                        }
                                        if (AccountSwitchConfig.setAccountTaskSchedules(rest)) {
                                            activity.version++
                                            ToastUtil.show(context, "已删除")
                                        } else {
                                            ToastUtil.show(context, "保存失败，请检查存储权限")
                                        }
                                    })
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            text = if (editingUid == uid) "收起" else "添加定时",
                            onClick = {
                                if (editingUid == uid) {
                                    activity.editingUid = null
                                } else {
                                    // 打开面板前把该账号已有规则灌进编辑状态
                                    activity.checkedMap.clear()
                                    activity.timesMap.clear()
                                    ModelGroup.entries.forEach { group ->
                                        val code = group.getCode()
                                        val rule = rules.firstOrNull { it.groupCode == code }
                                        activity.checkedMap[code] = rule != null
                                        activity.timesMap[code] = rule?.times?.joinToString(",") ?: ""
                                    }
                                    activity.editingUid = uid
                                }
                            }
                        )
                    }
                    if (editingUid == uid) {
                        ScheduleEditor(
                            context = context,
                            accountName = account.displayName,
                            checkedMap = activity.checkedMap,
                            timesMap = activity.timesMap,
                            onCancel = { activity.editingUid = null },
                            onSave = { activity.saveEditing() }
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * 定时编辑面板：每个功能模块各自独立的时间点（森林 07:30、庄园 08:20 …）。
 * 勾选模块后，时间框跟在该模块名称后面同一行；多个时间点用逗号分隔（07:30,20:00）。
 */
@Composable
private fun ScheduleEditor(
    context: android.content.Context,
    accountName: String,
    checkedMap: MutableMap<String, Boolean>,
    timesMap: MutableMap<String, String>,
    onCancel: () -> Unit,
    onSave: () -> Unit
) {

    SmallTitle(text = "$accountName 的功能模块（各设各的时间）")
    CardColumn {
        ModelGroup.entries.forEach { group ->
            val code = group.getCode()
            // 勾选后焦点自动落到时间框（LaunchedEffect 等时间框挂载完再聚焦）
            val timeFocus = remember { FocusRequester() }
            LaunchedEffect(checkedMap[code]) {
                if (checkedMap[code] == true) {
                    timeFocus.requestFocus()
                }
            }
            // 名称与勾选框占左侧，勾选后时间框紧跟名称在同一行
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CheckboxPreference(
                    title = group.getName(),
                    checked = checkedMap[code] == true,
                    onCheckedChange = { checked ->
                        checkedMap[code] = checked
                    },
                    modifier = Modifier.weight(1f)
                )
                if (checkedMap[code] == true) {
                    TextField(
                        value = timesMap[code] ?: "",
                        onValueChange = { timesMap[code] = it },
                        label = "执行时间",
                        modifier = Modifier
                            .width(150.dp)
                            .padding(start = 8.dp)
                            .focusRequester(timeFocus)
                    )
                }
            }
            // 「基础」会把所有任务跑一遍，备注免得被当成普通配置项
            if (group == ModelGroup.BASE) {
                Text(
                    text = "「基础」勾选后会把所有任务跑一遍",
                    modifier = Modifier.padding(start = 24.dp, top = 2.dp),
                    color = androidx.compose.ui.graphics.Color.Gray
                )
            }
        }
    }
    Text(
        text = "时间支持 HH、HHmm、HHmmss。到点后切到该账号依次执行勾选模块，执行完切回。",
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
    )
    Spacer(Modifier.height(12.dp))
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        TextButton(text = "取消", onClick = onCancel)
        Spacer(Modifier.width(8.dp))
        TextButton(text = "保存", onClick = {
            // 每个勾选模块都必须填了时间才能保存（校验在这里，落盘在 Activity.saveEditing()）
            ModelGroup.entries.forEach { group ->
                val code = group.getCode()
                if (checkedMap[code] == true && (timesMap[code] ?: "").isBlank()) {
                    ToastUtil.show(context, "「${group.getName()}」请填写执行时间")
                    return@TextButton
                }
            }
            onSave()
        })
    }
}
