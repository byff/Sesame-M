package io.github.byff.sesamey.ui.miuix

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.github.byff.sesamey.ui.HostBridge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.byff.sesamey.R
import io.github.byff.sesamey.data.Agreement
import io.github.byff.sesamey.data.AppConfig
import io.github.byff.sesamey.data.ConfigV2
import io.github.byff.sesamey.data.RunType
import io.github.byff.sesamey.data.ViewAppInfo
import io.github.byff.sesamey.util.FileUtil
import io.github.byff.sesamey.util.GitHubUpdateChecker
import io.github.byff.sesamey.util.LanguageUtil
import io.github.byff.sesamey.util.Log
import io.github.byff.sesamey.util.PermissionUtil
import io.github.byff.sesamey.util.Statistics
import io.github.byff.sesamey.util.Statistics.DataType
import io.github.byff.sesamey.util.Statistics.TimeType
import io.github.byff.sesamey.util.ToastUtil
import io.github.byff.sesamey.util.idMap.UserIdMap
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import kotlin.math.roundToInt

/** GitHub 检测到新版更新：首页 banner 版本号后显示「有新版」；检测回调置位触发重组 */
private val hasUpdateState = mutableStateOf(false)

class MiuixMainActivity : MiuixBaseActivity() {


    var runTypeText by mutableStateOf("")

    /** 可观察的激活状态：HomeTab 等页面订阅它，onServiceBind/广播更新时自动重组刷新 */
    var uiRunType by mutableStateOf<RunType>(RunType.DISABLE)
    var hasPermission by mutableStateOf(false)

    /** 是否已同意条款：界面与 onResume 共用同一份状态，避免两处判断不一致 */
    private var agreed by mutableStateOf(Agreement.isAccepted())

    /** 统计分页：首项是「全部账号合计」，其后按账号；由 refreshStatistics() 重新读取 */
    var statisticsPages by mutableStateOf<List<StatisticsPage>>(emptyList())

    /** 统计版本号：load / 广播刷新后自增,首页 StatisticsTable 订阅它来触发重组 */
    var statisticsVersion by mutableStateOf(0)

    /**
     * 需要手动重新登录的账号简称列表（模块切号遇 1014 时落盘）。
     * 只在回到前台时读一次文件：日常不轮询，模块遇到才写、首页才显示。
     */
    var reloginAccounts by mutableStateOf<List<String>>(emptyList())

    /**
     * 当日施肥触发风控（进度完全不动 / 场景拒绝）的账号简称列表（模块落盘）。
     * 只显示当天的：当日标记随 status.json 跨天重置自动失效，提醒一并过期。
     */
    var spreadLimitAccounts by mutableStateOf<List<String>>(emptyList())

    /** 当日果树成熟可兑换的账号简称列表（模块落盘），红字提醒 */
    var treeMatureAccounts by mutableStateOf<List<String>>(emptyList())

    private val handler = Handler(Looper.getMainLooper())
    private var isClick = false
    // 标记是否已通过系统设置页请求过权限，用于 onResume 中检测用户是否已授权
    var hasRequestedPermission by mutableStateOf(false)

    /** 激活探测已重试次数,上限见 MAX_RUN_TYPE_PROBE_TIMES */
    private var runTypeProbeTimes = 0

    private lateinit var titleRunner: Runnable

    init {
        /** 激活探测:仅当状态仍为 DISABLE 才显示未激活并周期性重试,避免覆盖晚到的 onServiceBind */
        titleRunner = Runnable {
            if (ViewAppInfo.getRunType() == RunType.DISABLE) {
                runTypeProbeTimes++
                updateSubTitle(RunType.DISABLE)
                if (runTypeProbeTimes < MAX_RUN_TYPE_PROBE_TIMES) {
                    sendQueryBroadcast()
                    handler.postDelayed(titleRunner, 3000)
                }
            } else {
                runTypeProbeTimes = 0
            }
        }
    }

    companion object {
        /** 最多探测次数:每次间隔 3 秒,共约 15 秒,覆盖 XposedService 冷启动绑定晚于 Activity 的情况 */
        private const val MAX_RUN_TYPE_PROBE_TIMES = 5


        /**
         * 新版下载：打开最新 Release 里通用版 APK 的下载地址（交给系统浏览器，
         * WebView 无法下载文件）；检测还没跑完或没拿到地址时退回打开 Release 页面。
         */
        fun openLatestApk(context: Context) {
            val apk = GitHubUpdateChecker.getLatestApkUrl()
            val release = GitHubUpdateChecker.getLatestReleaseUrl()
            openUrl(context, apk ?: release ?: "https://github.com/byff/Sesame-Y/releases/latest")
        }

        private fun openUrl(context: Context, url: String) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Exception) {
                ToastUtil.show(context, "打开失败: $url")
            }
        }

        /**
         * 设备显示名:优先读 ro.product.marketname。
         * 小米/红米及多数模拟器的 ro.product.model 只是内部型号,多设备会重复。
         */
        fun getDeviceDisplayName(): String {
            try {
                val clazz = Class.forName("android.os.SystemProperties")
                val get = clazz.getMethod("get", String::class.java)
                val market = get.invoke(null, "ro.product.marketname") as? String
                if (!market.isNullOrBlank()) {
                    return market
                }
            } catch (e: Throwable) {
                // 取不到市场名就退回内部型号：显示会退化（小米/红米尤其明显），异常要留痕
                Log.debug("getDeviceDisplayName: " + e)
            }
            return Build.MODEL ?: Build.DEVICE ?: ""
        }
    }

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action
            if (action != null) {
                when (action) {
                    "io.github.byff.sesamey.status" -> {
                        // 回包必须带本机已配对的令牌：缺失或对不上就是别人伪造的探活，忽略
                        val token = intent.getStringExtra("token")
                        if (token == null || token != HostBridge.getToken(context)) {
                            Log.i("status reply without valid token, ignored")
                            return
                        }
                        // 模块已被 LSPosed 启用并注入支付宝，标记为已激活
                        ViewAppInfo.setRunTypeByCode(RunType.MODEL.getCode())
                        runTypeProbeTimes = 0
                        handler.removeCallbacks(titleRunner)
                        updateSubTitle(RunType.MODEL)
                        if (isClick) {
                            ToastUtil.show(context, "芝麻粒加载状态正常")
                            isClick = false
                        }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // runType 被模块置为 MODEL（onModuleLoaded）时立即刷新界面，无需手动加载配置
        ViewAppInfo.setRunTypeListener {
            runOnUiThread {
                handler.removeCallbacks(titleRunner)
                updateSubTitle(ViewAppInfo.getRunType())
            }
        }
        ViewAppInfo.checkRunType()
        updateSubTitle(ViewAppInfo.getRunType())
        // GitHub 更新检测：发现新版时置位 hasUpdate，首页版本号后提示「有新版」
        GitHubUpdateChecker.checkUpdate {
            runOnUiThread { hasUpdateState.value = true }
        }
        val intentFilter = IntentFilter()
        intentFilter.addAction("io.github.byff.sesamey.status")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(broadcastReceiver, intentFilter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(broadcastReceiver, intentFilter)
        }
        setAppContent {
            // 未同意协议只渲染门禁页：此阶段不碰宿主、不读统计，已同意的用户行为完全不变
            if (agreed) {
                MainScreen(this)
            } else {
                AgreementScreen(
                    onAgree = {
                        agreed = true
                        // onResume 在未同意时提前返回，这里补一次配对、激活探测与统计读取
                        HostBridge.ensurePaired(this)
                        probeRunType()
                        checkPermissionAndRefresh()
                    },
                    onExit = { finishAffinity() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 界面与副作用共用同一份判断：同意状态若在运行期被改变，界面随之退回门禁页
        agreed = Agreement.isAccepted()
        // 未同意协议前不产生任何副作用：不配对宿主、不探测激活状态、不刷统计
        if (!agreed) {
            handler.removeCallbacks(titleRunner)
            return
        }
        // 回到前台补一次配对：首次启动时宿主多半没在跑，用户开完支付宝再回来就通了
        HostBridge.ensurePaired(this)
        probeRunType()
        checkPermissionAndRefresh()
        // 需要重新登录的账号：只在回前台时读一次模块落盘的状态，日常不轮询
        reloginAccounts = io.github.byff.sesamey.util.ReloginState.read().keys
            .map { UserIdMap.getAccountLabel(it) ?: it }
            .sorted()
        // 施肥风控受限账号：只在回前台时读一次模块落盘的状态，日常不轮询
        spreadLimitAccounts = io.github.byff.sesamey.util.SpreadLimitState.readToday().entries
            .sortedBy { (_, scenes) -> scenes.joinToString() }
            .map { (uid, scenes) -> "${UserIdMap.getAccountLabel(uid) ?: uid}[${scenes.joinToString()}]" }
        // 果树成熟可兑换：红字提醒去兑换
        treeMatureAccounts = io.github.byff.sesamey.util.TreeMatureState.readToday()
            .map { UserIdMap.getAccountLabel(it) ?: it }
            .sorted()
    }

    /** 各账号今日施肥进度数据（uid → 场景 → {stageText, totalValue, startValue}），供 SpreadProgressView 展示 */
    fun spreadProgressData(): Map<String, Map<String, org.json.JSONObject>> {
        return try {
            val raw = io.github.byff.sesamey.util.SpreadProgressState.entriesOfToday()
            raw.entries.sortedBy { it.key }.associate { (uid, scenes) -> uid to scenes }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /** 激活状态探测独立于存储权限：先清空旧回调，避免 titleRunner 重复累积 */
    private fun probeRunType() {
        if (RunType.DISABLE != ViewAppInfo.getRunType()) return
        handler.removeCallbacks(titleRunner)
        runTypeProbeTimes = 0
        sendQueryBroadcast()
        handler.postDelayed(titleRunner, 3000)
    }

    /**
     * 检查文件权限：已授权也要重读统计，否则从配置页或后台返回首页仍是旧值。
     */
    private fun checkPermissionAndRefresh() {
        hasRequestedPermission = false
        if (PermissionUtil.checkFilePermissions(this)) {
            hasPermission = true
            refreshStatistics()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            hasPermission = granted
            if (granted) refreshStatistics()
        }
    }

    /**
     * 重新加载统计并刷新首页。
     * <p>靠可观察的 statisticsVersion 触发重组:静态单例变化不会重组,首页会一直是 0。
     */
    fun refreshStatistics() {
        if (!hasPermission) return
        try {
            // 统计按账号分文件，界面一次读全部账号：首项是合计（默认显示），其后是各账号。
            // 不再读单例：界面进程没有「当前账号」的概念，读单例只会拿到没有归属的那一份。
            val perAccount = FileUtil.listAccountStatisticsUids().map { uid ->
                StatisticsPage(uid, UserIdMap.getAccountLabel(uid) ?: uid, Statistics.readFrom(uid))
            }
            val total = Statistics.aggregate(perAccount.map { it.statistics })
            statisticsPages = listOf(StatisticsPage(null, "全部账号合计", total)) + perAccount
            statisticsVersion++
        } catch (e: Exception) {
            Log.printStackTrace(e)
        }
    }

    fun updateSubTitle(runType: RunType) {
        uiRunType = runType
        runTypeText = when (runType) {
            RunType.DISABLE -> ViewAppInfo.getAppTitle() + "【" + getString(R.string.disable) + "】"
            RunType.MODEL -> ViewAppInfo.getAppTitle() + "【" + getString(R.string.activated) + "】"
            RunType.PACKAGE -> ViewAppInfo.getAppTitle() + "【" + getString(R.string.loading) + "】"
        }
    }

    fun sendStatus() {
        isClick = true
        HostBridge.send(this, "status", null, null, false)
    }

    /** 向支付宝进程查询本模块注入状态（不弹 Toast），由 titleRunner 周期性调用 */
    fun sendQueryBroadcast() {
        HostBridge.send(this, "status", null, null, false)
    }

    /**
     * 让注入进程整体重启（重新初始化并重挂 hook），用于必须重挂的开关如「使用新接口」；
     * 只重载 AppConfig 的 broadcastReloadConfig() 不够。
     */
    fun broadcastRestart() {
        HostBridge.send(this, "restart", null, null, false)
    }

    /** 通知支付宝进程重载共享配置（日志开关等），使开关在注入进程中即时生效 */
    fun broadcastReloadConfig() {
        HostBridge.send(this, "reloadConfig", null, null, false)
    }

    fun openUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        } catch (e: Exception) {
            ToastUtil.show(this, "无法打开链接")
        }
    }

    fun toggleLanguage() {
        val appConfig = AppConfig.INSTANCE
        appConfig.languageSimplifiedChinese = !appConfig.languageSimplifiedChinese
        if (AppConfig.save()) {
            LanguageUtil.setLocal(this)
            recreate()
        }
    }

    fun isIconHidden(): Boolean {
        val alias = ComponentName(this, "io.github.byff.sesamey.ui.MainActivityAlias")
        return packageManager.getComponentEnabledSetting(alias) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    fun toggleHideIcon() {
        val alias = ComponentName(this, "io.github.byff.sesamey.ui.MainActivityAlias")
        val state = packageManager.getComponentEnabledSetting(alias)
        val newState = if (state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        packageManager.setComponentEnabledSetting(alias, newState, PackageManager.DONT_KILL_APP)
    }

    override fun onPause() {
        super.onPause()
        // 离开前台即停止状态轮询，避免后台无谓广播与泄漏
        handler.removeCallbacks(titleRunner)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(titleRunner)
        try {
            unregisterReceiver(broadcastReceiver)
        } catch (e: Exception) {
            // 未注册成功时注销会抛，属正常路径，留痕即可
            Log.debug("unregisterReceiver: " + e)
        }
    }
}

@Composable
fun MainScreen(activity: MiuixMainActivity) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    // 切回首页时刷新数据统计，避免停留在旧值
                    onClick = {
                        selectedTab = 0
                        activity.refreshStatistics()
                    },
                    icon = Icons.Filled.Home,
                    label = "首页"
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = Icons.Filled.Description,
                    label = "日志"
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = Icons.Filled.Tune,
                    label = "配置"
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = Icons.Filled.Settings,
                    label = "设置"
                )
            }
        },
        containerColor = MiuixTheme.colorScheme.surface
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            when (selectedTab) {
                0 -> HomeTab(activity)
                1 -> LogsTab(activity)
                2 -> ConfigTab(activity)
                3 -> SettingsTab(activity)
            }
        }
    }
}

@Composable
fun HomeTab(activity: MiuixMainActivity) {
    val context = LocalContext.current
    // 订阅 Compose state：onServiceBind / 状态广播到达时会自动重组刷新首页状态
    val activated = activity.uiRunType == RunType.MODEL
    val appTitle = ViewAppInfo.getAppTitle()
    val version = ViewAppInfo.getAppVersion()

    Text(
        text = "芝麻粒-Y",
        fontSize = 32.sp,
        fontWeight = FontWeight.Bold,
        color = MiuixTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
    )
    Spacer(Modifier.height(16.dp))

    Box(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFFE8F5E9), RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = if (activated) "已激活" else "已关闭",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF2E7D32)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "$version (${io.github.byff.sesamey.BuildConfig.VERSION_CODE})"
                        + (if (hasUpdateState.value) ViewAppInfo.UPDATE_SUFFIX else ""),
                    style = MiuixTheme.textStyles.body2,
                    color = Color(0xFF2E7D32)
                )
                Text(
                    text = "API 102",
                    style = MiuixTheme.textStyles.body2,
                    color = Color(0xFF2E7D32)
                )
                // 轮转切号时模块遇到 1014（账号凭证失效）会落盘，回到首页红字提醒手动登录
                if (activity.reloginAccounts.isNotEmpty()) {
                    Text(
                        text = "以下账号需要重新登录: ${activity.reloginAccounts.joinToString()}",
                        style = MiuixTheme.textStyles.body2,
                        color = Color(0xFFD32F2F)
                    )
                }
                // 施肥触发风控（进度完全不动 / 场景拒绝）会落盘，回到首页红字提醒
                if (activity.spreadLimitAccounts.isNotEmpty()) {
                    Text(
                        text = "以下账号施肥触发风控，今日停止: ${activity.spreadLimitAccounts.joinToString()}",
                        style = MiuixTheme.textStyles.body2,
                        color = Color(0xFFD32F2F)
                    )
                }
                // 果树成熟可兑换：红字提醒去兑换
                if (activity.treeMatureAccounts.isNotEmpty()) {
                    Text(
                        text = "以下账号果树已成熟，可兑换: ${activity.treeMatureAccounts.joinToString()}",
                        style = MiuixTheme.textStyles.body2,
                        color = Color(0xFFD32F2F)
                    )
                }
            }
            if (activated) {
                Image(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    alignment = Alignment.Center,
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color(0xFF2E7D32))
                )
            }
        }
    }
    Spacer(Modifier.height(16.dp))

    SmallTitle(text = "运行环境")
    CardColumn {
        // 不再放「模块状态」「版本」两行：顶部绿色 banner 已经显示激活状态与版本，重复
        StatusRow("SDK API", Build.VERSION.SDK_INT.toString())
        StatusRow("设备", MiuixMainActivity.getDeviceDisplayName())
        StatusRow("系统架构", Build.SUPPORTED_ABIS?.firstOrNull() ?: "")
    }
    Spacer(Modifier.height(16.dp))

    SmallTitle(text = "数据统计")
    CardColumn {
        StatisticsTable(activity)
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
fun StatusRow(label: String, value: String) {
    // 左右补 16dp，对齐设置页的行（SwitchPreference/ArrowPreference 自带 insideMargin 的左右留白）；
    // 上下**故意**保持 8dp：首页 5 行的行距拉到 16dp 会多出 ~80dp，首屏又会显示不全
    // 字号字重取 miuix 行样式 token（标题 headline1、摘要 body2），与配置/设置页的 preference 行一致
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.headline1,
            color = MiuixTheme.colorScheme.onBackground
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.primary
        )
    }
}

/** 首页「数据统计」的一块：标签 + 该账号的数据；列表首项是全部账号合计 */
data class StatisticsPage(val userId: String?, val label: String, val statistics: Statistics)

@Composable
fun StatisticsTable(activity: MiuixMainActivity) {
    // 订阅 statisticsVersion：load / 广播刷新后自增,触发本表重组读取最新数据
    activity.statisticsVersion
    val pages = activity.statisticsPages
    if (pages.isEmpty()) {
        return
    }
    // 左右滑动切换账号，默认停在首项（全部账号合计）。
    // 循环滑动：页数取超大值、真实下标取模，滑到最后一页继续滑就回到第一页（两个方向都能一直滑）。
    // 起始页对齐到 0（合计），并放在中间，使左右两侧都有足够页可滑。
    val initialPage = remember(pages.size) {
        val base = Int.MAX_VALUE / 2
        base - base % pages.size
    }
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { Int.MAX_VALUE })
    // 每次进入首页都回到首项（合计）：pagerState 自身会记住上次页码，不归位就不算「默认显示合计」
    LaunchedEffect(pages.size) {
        pagerState.scrollToPage(initialPage)
    }
    val current = pagerState.currentPage % pages.size
    Column(
        Modifier
            .fillMaxWidth()
            // 左右补 16dp：卡片( CardColumn )自带的 16dp 之外，再补上行内边距，
            // 让表格文字与「模块状态」那些行的标签左边界对齐（都是 48dp），否则整块会贴着卡片边缘更靠左
            // 上下补 16dp：卡片本身不带内边距（各部分自备留白），不补的话表头会贴住卡片上边缘
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = pages[current].label,
                style = MiuixTheme.textStyles.headline1,
                color = MiuixTheme.colorScheme.primary
            )
            Spacer(Modifier.weight(1f))
            if (pages.size > 1) {
                // 明示这一块可以左右滑动，否则用户不知道还有别的账号
                Text(
                    text = "${current + 1}/${pages.size}  左右滑动",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
        }
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
            StatisticsGrid(pages[page % pages.size].statistics)
        }
        // 施肥进度表：remember 带 statisticsVersion key，回前台/刷新时重新读磁盘（避免缓存旧数据）
        val progressData = remember(activity.statisticsVersion) { activity.spreadProgressData() }
        SpreadProgressView(progressData)
    }
}

/** 施肥进度表：首页展示所有账号汇总（左滑进入各账号详情） */
@Composable
private fun SpreadProgressView(
    data: Map<String, Map<String, org.json.JSONObject>>
) {
    if (data.isEmpty()) return
    // uid → 账号简称
    val labelOf = { uid: String -> UserIdMap.getAccountLabel(uid) ?: uid }
    val accounts = data.entries.sortedBy { labelOf(it.key) }

    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(
            text = "果树状态",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        SpreadSummaryTable(accounts)
    }
}

/** 全部账号汇总表：账号 | 当前进度 | 今日增长 | 当前状态 */
@Composable
private fun SpreadSummaryTable(accounts: List<Map.Entry<String, Map<String, org.json.JSONObject>>>) {
    val headers = listOf("账号", "当前进度", "当前等级", "今日增长", "当前状态")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            headers.forEach { header ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        text = header,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        accounts.forEach { (uid, scenes) ->
            if (scenes.isEmpty()) return@forEach
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val cell = { getter: (org.json.JSONObject) -> String ->
                    if (scenes.size == 1) {
                        getter(scenes.entries.first().value)
                    } else {
                        scenes.entries.joinToString("  ") { "${it.key}:${getter(it.value)}" }
                    }
                }
                val values = listOf(
                    cell { levelProgressText(it) },
                    cell { levelText(it) },
                    cell { growthText(it) },
                    cell { it.optString("stageText", "").ifEmpty { "—" } }
                )
                // 第一列账号标签
                Box(Modifier.weight(1.2f), contentAlignment = Alignment.Center) {
                    Text(
                        text = UserIdMap.getAccountLabel(uid) ?: uid,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onBackground
                    )
                }
                values.forEach { value ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            text = value,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onBackground
                        )
                    }
                }
            }
        }
    }
}

/** 当前等级：服务端下发了数字等级时显示「14级」，没有该字段时留「—」 */
private fun levelText(json: org.json.JSONObject): String {
    val level = json.optInt("level", -1)
    return if (level >= 0) "${level}级" else "—"
}

/** 增长进度：当前等级进度百分比，如 66.89% */
private fun levelProgressText(json: org.json.JSONObject): String {
    val pct = json.optDouble("currentLevelProgressPercentage", -1.0)
    return if (pct >= 0) String.format("%.2f%%", pct) else "—"
}

/** 今日增长 = 升级次数×100% + 当前等级进度（如今天升2级、等级进度21.33% → 221.33%）；旧数据无该字段时回退旧公式 */
private fun growthText(json: org.json.JSONObject): String {
    val accumulated = json.optDouble("growthAccumulated", -1.0)
    if (accumulated >= 0) {
        val levelProgress = json.optDouble("currentLevelProgressPercentage", 0.0)
        return String.format("%.2f%%", accumulated + levelProgress)
    }
    val total = json.optInt("totalValue", 0)
    val start = json.optInt("startValue", total)
    val growth = if (start > 0) (total - start) * 100.0 / start else 0.0
    return if (growth < 0) "0.00%" else String.format("%.2f%%", growth)
}

/** 单个账号（或合计）的统计表：行=项目、列=今日/本月/今年 */
@Composable
private fun StatisticsGrid(statistics: Statistics) {
    val rows = listOf(
        "收" to listOf(DataType.COLLECTED),
        "帮" to listOf(DataType.HELPED),
        "浇" to listOf(DataType.WATERED),
        "被水" to listOf(DataType.WATEREDCOUNT),
        "浇水" to listOf(DataType.WATERINGCOUNT),
        "施肥" to listOf(DataType.SPREAD),
        "喂鸡" to listOf(DataType.FEED)
    )
    val columns = listOf(TimeType.DAY, TimeType.MONTH, TimeType.YEAR)
    val headers = listOf("今日", "本月", "今年")

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f))
            headers.forEach { header ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    // 列标题：与行内说明同级（body2），不再用硬编码 13sp
                    Text(
                        text = header,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        rows.forEach { (label, types) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    Text(text = label, style = MiuixTheme.textStyles.headline1, color = MiuixTheme.colorScheme.onBackground)
                }
                columns.forEach { timeType ->
                    val value = types.sumOf { statistics.dataOf(timeType, it) }.toString()
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(text = value, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onBackground)
                    }
                }
            }
        }
    }
}

@Composable
fun LogsTab(activity: MiuixMainActivity) {
    Text(
        text = "日志",
        fontSize = 32.sp,
        fontWeight = FontWeight.Bold,
        color = MiuixTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
    )

    SmallTitle(text = "分类记录")
    CardColumn {
        var forest by remember { mutableStateOf(AppConfig.INSTANCE.enableForestLog ?: true) }
        LogSwitchRow("森林记录", forest, onClick = { openLog(activity, LogType.FOREST) }) {
            forest = it
            AppConfig.INSTANCE.enableForestLog = it
            AppConfig.save()
            activity.broadcastReloadConfig()
            if (!it) FileUtil.clearLog("forest")
        }
        var farm by remember { mutableStateOf(AppConfig.INSTANCE.enableFarmLog ?: true) }
        LogSwitchRow("庄园记录", farm, onClick = { openLog(activity, LogType.FARM) }) {
            farm = it
            AppConfig.INSTANCE.enableFarmLog = it
            AppConfig.save()
            activity.broadcastReloadConfig()
            if (!it) FileUtil.clearLog("farm")
        }
        var goldenBeans by remember { mutableStateOf(AppConfig.INSTANCE.enableGoldenBeansLog ?: true) }
        LogSwitchRow("金豆记录", goldenBeans, onClick = { openLog(activity, LogType.GOLDENBEANS) }) {
            goldenBeans = it
            AppConfig.INSTANCE.enableGoldenBeansLog = it
            AppConfig.save()
            activity.broadcastReloadConfig()
            if (!it) FileUtil.clearLog("goldenbeans")
        }
        var other by remember { mutableStateOf(AppConfig.INSTANCE.enableOtherLog ?: true) }
        LogSwitchRow("其他记录", other, onClick = { openLog(activity, LogType.OTHER) }) {
            other = it
            AppConfig.INSTANCE.enableOtherLog = it
            AppConfig.save()
            activity.broadcastReloadConfig()
            if (!it) FileUtil.clearLog("other")
        }
    }
    Spacer(Modifier.height(16.dp))

    SmallTitle(text = "系统记录")
    CardColumn {
        var debug by remember { mutableStateOf(AppConfig.INSTANCE.enableDebugLog ?: false) }
        LogSwitchRow(
            "抓包记录", debug,
            onClick = { openLog(activity, LogType.DEBUG) },
            // 同时是 /debugHandler 的门禁：开了等于允许 PC 端打任意 RPC
            summary = "同时允许 PC 调试"
        ) {
            debug = it
            AppConfig.INSTANCE.enableDebugLog = it
            AppConfig.save()
            if (it) {
                // 副本由宿主写入，未配对时只能等它下次加载
                if (!HostBridge.isPaired(activity)) {
                    ToastUtil.show(activity, "已开启，打开支付宝后生效")
                }
            } else {
                // 关闭即撤销副本：宿主那条 reloadConfig 在未配对、宿主未运行或频控命中时都不生效
                HostBridge.revokeMirrorToken(activity)
            }
            activity.broadcastReloadConfig()
            // 关闭时**不清空** debug 日志：抓到的包是排查证据，要清空请到日志页点「删除」
        }
        var error by remember { mutableStateOf(AppConfig.INSTANCE.enableViewErrorLog ?: true) }
        LogSwitchRow("查看异常日志", error, onClick = { openLog(activity, LogType.ERROR) }) {
            error = it
            AppConfig.INSTANCE.enableViewErrorLog = it
            AppConfig.save()
            activity.broadcastReloadConfig()
            if (!it) FileUtil.clearLog("error")
        }
        var runtime by remember { mutableStateOf(AppConfig.INSTANCE.enableViewRuntimeLog ?: true) }
        LogSwitchRow("查看运行日志", runtime, onClick = { openLog(activity, LogType.RUNTIME) }) {
            runtime = it
            AppConfig.INSTANCE.enableViewRuntimeLog = it
            AppConfig.save()
            activity.broadcastReloadConfig()
            if (!it) FileUtil.clearLog("runtime")
        }
    }
    Spacer(Modifier.height(16.dp))

    SmallTitle(text = "日志设置")
    CardColumn {
        // 保留天数：一级界面没有整数控件，用 ArrowPreference 展开输入框，输入即保存
        var keepDays by remember { mutableStateOf((AppConfig.INSTANCE.logKeepDays ?: 3).toString()) }
        var keepDaysExpanded by remember { mutableStateOf(false) }
        val keepDaysFocus = remember { FocusRequester() }
        LaunchedEffect(keepDaysExpanded) {
            // 展开即聚焦并弹输入法，省去再点一次输入框
            if (keepDaysExpanded) keepDaysFocus.requestFocus()
        }
        ArrowPreference(
            title = "日志保留天数",
            summary = "超过 ${AppConfig.INSTANCE.logKeepDays ?: 3} 天的日志自动清理",
            onClick = { keepDaysExpanded = !keepDaysExpanded }
        )
        if (keepDaysExpanded) {
            top.yukonga.miuix.kmp.basic.TextField(
                value = keepDays,
                onValueChange = { text ->
                    val filtered = text.filter { it.isDigit() }
                    keepDays = filtered
                    filtered.toIntOrNull()?.let { value ->
                        val clamped = value.coerceIn(1, 30)
                        AppConfig.INSTANCE.logKeepDays = clamped
                        AppConfig.save()
                        activity.broadcastReloadConfig()
                    }
                },
                label = "",
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(keepDaysFocus)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        // 日志窗口显示条数：同样的展开输入模式
        var maxEntries by remember { mutableStateOf((AppConfig.INSTANCE.logMaxEntries ?: 500).toString()) }
        var maxEntriesExpanded by remember { mutableStateOf(false) }
        val maxEntriesFocus = remember { FocusRequester() }
        LaunchedEffect(maxEntriesExpanded) {
            if (maxEntriesExpanded) maxEntriesFocus.requestFocus()
        }
        ArrowPreference(
            title = "日志窗口显示条数",
            summary = "当前 ${AppConfig.INSTANCE.logMaxEntries ?: 500} 条（改后重新打开日志生效）",
            onClick = { maxEntriesExpanded = !maxEntriesExpanded }
        )
        if (maxEntriesExpanded) {
            top.yukonga.miuix.kmp.basic.TextField(
                value = maxEntries,
                onValueChange = { text ->
                    val filtered = text.filter { it.isDigit() }
                    maxEntries = filtered
                    filtered.toIntOrNull()?.let { value ->
                        val clamped = value.coerceIn(50, 10000)
                        AppConfig.INSTANCE.logMaxEntries = clamped
                        AppConfig.save()
                        activity.broadcastReloadConfig()
                    }
                },
                label = "",
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(maxEntriesFocus)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    }
    Spacer(Modifier.height(16.dp))
}

/**
 * 日志条目行：点按整行进详情，右侧开关控制是否记录；用库的 SwitchPreference 保证字体与设置页一致。
 * <p>insideMargin 覆写为 8dp（库默认 16dp）贴合原行距；它没有 onClick，外层再套一层可点区域。
 */
@Composable
fun LogSwitchRow(
    title: String,
    checked: Boolean,
    onClick: () -> Unit,
    summary: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Box(Modifier.fillMaxWidth()) {
        SwitchPreference(
            title = title,
            summary = summary,
            checked = checked,
            onCheckedChange = onCheckedChange,
            // 覆写库默认的 16dp 上下内边距，尽量贴近日志页原来的行距（左右仍是 16dp，与设置页一致）
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
        )
        // 库的 preference 行自带 clickable/ripple，会把触摸吞掉（实测套在外层的 clickable 收不到事件），
        // 所以压在它**上层**盖一层透明可点区域：只盖标题侧，右侧给开关留出 72dp，
        // 这样"点标题进日志、点开关只切开关"
        Box(
            Modifier
                .matchParentSize()
                .padding(end = 72.dp)
                .clickable(onClick = onClick)
                // 这层盖在库的 SwitchPreference 之上，miuix 0.9.4 的 semantics 合并会把下层的行标题吞掉
                // （无障碍树里读不到「森林记录」等标题），这里把标题补回语义
                .semantics { contentDescription = title }
        )
    }
}

/** 打开日志查看器(显示指定日志类型的全部条目) */
fun openLog(activity: MiuixMainActivity, logType: LogType) {
    try {
        activity.startActivity(
            Intent(activity, MiuixLogViewerActivity::class.java)
                .putExtra(LogType.EXTRA_LOG_TYPE, logType.name)
        )
    } catch (t: Throwable) {
        Log.printStackTrace(t)
    }
}

/**
 * 可左滑露出「删除」的账号行。
 * <p>miuix 0.9.4 没有滑动组件，这里用 Animatable + detectHorizontalDragGestures 自绘：
 * 内容整体左移、露出底层的删除区；同一时间只允许一行展开（由外部 revealedKey 控制）。
 * <p>行里的 ArrowPreference 自带 clickable，只消费点按、不消费移动，所以父级仍能拿到拖动事件。
 */
@Composable
private fun SwipeRevealRow(
    rowKey: String,
    revealedKey: String?,
    onRevealChange: (String?) -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit
) {
    val actionWidth = 88.dp
    val actionWidthPx = with(LocalDensity.current) { actionWidth.toPx() }
    val offsetX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val revealed = revealedKey == rowKey

    LaunchedEffect(revealed) {
        offsetX.animateTo(if (revealed) -actionWidthPx else 0f, tween(180))
    }

    Box(
        Modifier
            .fillMaxWidth()
            .clipToBounds()
    ) {
        // 底层：删除操作区。只有开始左滑后才组合出来——miuix 的 preference 行本身不画背景，
        // 常驻的话会从卡片底色里透出来，看起来像「没滑动就展开」
        if (offsetX.value < -0.5f) {
            Row(
                Modifier.matchParentSize(),
                horizontalArrangement = Arrangement.End
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .width(actionWidth)
                        .background(Color(0xFFD93A3A))
                        .clickable {
                            onRevealChange(null)
                            onDelete()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("删除", color = Color.White)
                }
            }
        }
        // 上层：行内容，跟着手指平移
        Box(
            Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(rowKey) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            scope.launch {
                                offsetX.snapTo((offsetX.value + dragAmount).coerceIn(-actionWidthPx, 0f))
                            }
                        },
                        onDragEnd = {
                            val shouldReveal = offsetX.value <= -actionWidthPx / 2f
                            onRevealChange(if (shouldReveal) rowKey else null)
                            scope.launch {
                                offsetX.animateTo(if (shouldReveal) -actionWidthPx else 0f, tween(180))
                            }
                        },
                        onDragCancel = {
                            val shouldReveal = offsetX.value <= -actionWidthPx / 2f
                            onRevealChange(if (shouldReveal) rowKey else null)
                            scope.launch {
                                offsetX.animateTo(if (shouldReveal) -actionWidthPx else 0f, tween(180))
                            }
                        }
                    )
                }
        ) {
            content()
        }
    }
}

@Composable
fun ConfigTab(activity: MiuixMainActivity) {
    val context = LocalContext.current
    // 删除账号后自增，触发重新扫描账号目录
    var refreshKey by remember { mutableIntStateOf(0) }
    val items = remember(refreshKey) {
        // (userId, 标题, 副标题)：标题固定为「账号N」保证单行不换行，昵称/账号放副标题
        val list = ArrayList<Triple<String?, String, String?>>()
        list.add(Triple(null, "默认", null))
        try {
            val dir = FileUtil.CONFIG_DIRECTORY_FILE
            dir.listFiles()?.forEach { configDir ->
                if (configDir.isDirectory) {
                    val userId = configDir.name
                    UserIdMap.loadSelf(userId)
                    val userEntity = UserIdMap.get(userId)
                    val label = UserIdMap.getAccountLabel(userId) ?: userId
                    // 副标题优先显示「昵称:账号」；新用户尚未被模块钩子同步资料（self.json 不存在）时
                    // 回退显示 userId 本身，避免空白且仍能区分账号
                    // 副标题优先显示「昵称:账号」；昵称缺失时只显示账号，不再出现字面 "null"
                    val summary = userEntity?.let { ue ->
                        ue.showName?.let { name -> "$name: ${ue.account}" } ?: (ue.account ?: userId)
                    } ?: userId
                    list.add(Triple(userId, label, summary))
                }
            }
        } catch (e: Exception) {
            Log.printStackTrace(e)
        }
        list
    }

    // 删除确认：只有点了左滑露出的「删除」才弹，避免误触不可恢复操作
    var pendingDelete by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
    // 同一时间只允许展开一行
    var revealedUid by remember { mutableStateOf<String?>(null) }

    Text(
        text = "配置",
        fontSize = 32.sp,
        fontWeight = FontWeight.Bold,
        color = MiuixTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
    )

    SmallTitle(text = "配置管理")
    CardColumn {
        items.forEach { (userId, title, summary) ->
            val openSettings = {
                val intent = Intent(context, MiuixSettingsActivity::class.java)
                if (userId != null) intent.putExtra("userId", userId)
                context.startActivity(intent)
            }
            if (userId == null) {
                // 「默认」不是账号，只提供进入配置
                ArrowPreference(title = title, summary = summary, onClick = openSettings)
            } else {
                SwipeRevealRow(
                    rowKey = userId,
                    revealedKey = revealedUid,
                    onRevealChange = { revealedUid = it },
                    onDelete = {
                        revealedUid = null
                        // 宿主运行中它的注入进程会持续写账号目录，删完立刻被重建，所以直接拒绝
                        if (FileUtil.isHostRunning()) {
                            ToastUtil.show(context, "支付宝正在运行，请先在系统里强制停止支付宝，再删除账号")
                        } else {
                            pendingDelete = Triple(userId, title, summary)
                        }
                    }
                ) {
                    ArrowPreference(title = title, summary = summary, onClick = openSettings)
                }
            }
        }
    }
    pendingDelete?.let { target ->
        val display = if (target.third.isNullOrBlank()) target.second else "${target.second}（${target.third}）"
        ConfirmDialog(
            title = "删除账号",
            text = "将删除 $display 的配置、状态与备份，无法恢复。该账号下次登录时会重新出现，并从默认配置开始。",
            onConfirm = {
                pendingDelete = null
                revealedUid = null
                val deleted = FileUtil.deleteAccount(target.first)
                // 模块 App 若正持有该账号配置，卸载掉，避免继续往已删除的目录写
                ConfigV2.unload()
                refreshKey++
                ToastUtil.show(context, if (deleted) "已删除账号 ${target.second}" else "删除失败，请检查存储权限")
            },
            onDismiss = { pendingDelete = null }
        )
    }
    Spacer(Modifier.height(16.dp))

    // 模块功能：全局配置（不分账号），与上面的「按账号配置」并列放在配置页更合理
    SmallTitle(text = "模块功能")
    CardColumn {
        // 多账号切换相关配置都是全局的，集中在这一处设置，不再分散到每个账号的独立设置里
        ArrowPreference(
            title = "多账号切换",
            summary = "自动切号、账号顺序、常态保持账号等（全局生效）",
            onClick = { context.startActivity(Intent(context, MiuixAccountSwitchActivity::class.java)) }
        )
        // 账号定时任务：按账号单独指定什么时刻跑哪些功能模块
        ArrowPreference(
            title = "账号定时任务",
            summary = "按账号设置功能模块的独立定时（全局生效）",
            onClick = { context.startActivity(Intent(context, MiuixTaskScheduleActivity::class.java)) }
        )
        // 这几项原先是「按账号」存在账号配置里，现改为全局配置 AppConfig（模块级，不分账号）
        var newRpc by remember { mutableStateOf(AppConfig.INSTANCE.newRpc ?: true) }
        BooleanSwitch("使用新接口", newRpc, summary = "最低支持 v10.3.96.8100") {
            AppConfig.INSTANCE.newRpc = it
            AppConfig.save()
            newRpc = it
            // 换接口要重挂 RPC bridge，必须让注入进程整体重启（只重载配置不够）
            activity.broadcastRestart()
        }
        var showToast by remember { mutableStateOf(AppConfig.INSTANCE.showToast ?: true) }
        BooleanSwitch("气泡提示", showToast) {
            AppConfig.INSTANCE.showToast = it
            AppConfig.save()
            showToast = it
            activity.broadcastReloadConfig()
        }
        // 气泡纵向偏移：一级界面没有整数控件，用 ArrowPreference 展开输入框，输入即保存
        var toastOffsetY by remember { mutableStateOf((AppConfig.INSTANCE.toastOffsetY ?: 0).toString()) }
        var offsetExpanded by remember { mutableStateOf(false) }
        ArrowPreference(
            title = "气泡纵向偏移",
            summary = if (toastOffsetY.isEmpty()) "0 px（正数向下）" else "$toastOffsetY px（正数向下）",
            onClick = { offsetExpanded = !offsetExpanded }
        )
        if (offsetExpanded) {
            top.yukonga.miuix.kmp.basic.TextField(
                value = toastOffsetY,
                onValueChange = { text ->
                    // 只接受整数（允许开头一个负号），改完立刻写回并让注入进程重载
                    val filtered = text.filterIndexed { index, c -> c.isDigit() || (c == '-' && index == 0) }
                    toastOffsetY = filtered
                    filtered.toIntOrNull()?.let { value ->
                        AppConfig.INSTANCE.toastOffsetY = value
                        AppConfig.save()
                        activity.broadcastReloadConfig()
                    }
                },
                // 不要 label：它会作为浮动小标题显示在输入框内部（与上方行标题重复）；单位说明放到上面的 summary 里
                label = "",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        var enableOnGoing by remember { mutableStateOf(AppConfig.INSTANCE.enableOnGoing ?: false) }
        BooleanSwitch("开启状态栏禁删", enableOnGoing) {
            AppConfig.INSTANCE.enableOnGoing = it
            AppConfig.save()
            enableOnGoing = it
            activity.broadcastReloadConfig()
        }
        var closeCaptchaDialog by remember { mutableStateOf(AppConfig.INSTANCE.closeCaptchaDialog ?: true) }
        BooleanSwitch("屏蔽部分弹窗", closeCaptchaDialog) {
            AppConfig.INSTANCE.closeCaptchaDialog = it
            AppConfig.save()
            closeCaptchaDialog = it
            activity.broadcastReloadConfig()
        }
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
fun SettingsTab(activity: MiuixMainActivity) {
    val context = LocalContext.current

    Text(
        text = "设置",
        fontSize = 32.sp,
        fontWeight = FontWeight.Bold,
        color = MiuixTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
    )

    SmallTitle(text = "功能设置")
    CardColumn {
        ArrowPreference(
            title = "好友统计",
            onClick = { context.startActivity(Intent(context, MiuixFriendStatsActivity::class.java)) }
        )
        ArrowPreference(
            title = "扩展功能",
            onClick = { context.startActivity(Intent(context, MiuixExtensionsActivity::class.java)) }
        )
    }
    Spacer(Modifier.height(16.dp))

    SmallTitle(text = "系统设置")
    CardColumn {
        // 文件权限申请引导
        val hasFilePerm = activity.hasPermission
        if (!hasFilePerm) {
            ArrowPreference(
                title = "申请文件权限",
                summary = "模块需要文件权限才能正常运行",
                onClick = {
                    try {
                        PermissionUtil.checkOrRequestFilePermissions(activity)
                        activity.hasRequestedPermission = true
                    } catch (e: Exception) {
                        ToastUtil.show(context, "申请权限失败")
                    }
                }
            )
        }
        var iconHidden by remember { mutableStateOf(activity.isIconHidden()) }
        BooleanSwitch("隐藏图标", iconHidden) {
            activity.toggleHideIcon()
            iconHidden = activity.isIconHidden()
        }
        var logViewByRun by remember { mutableStateOf(AppConfig.INSTANCE.logViewByRun ?: false) }
        BooleanSwitch("日志查看方式切换", logViewByRun) {
            AppConfig.INSTANCE.logViewByRun = it
            AppConfig.save()
            logViewByRun = it
        }
        var darkMode by remember { mutableStateOf(AppConfig.INSTANCE.darkMode ?: false) }
        BooleanSwitch("深色模式", darkMode) {
            AppConfig.INSTANCE.darkMode = it
            AppConfig.save()
            darkMode = it
            activity.recreate()
        }
        var followSystem by remember { mutableStateOf(AppConfig.INSTANCE.followSystem ?: true) }
        BooleanSwitch("跟随系统设置", followSystem) {
            AppConfig.INSTANCE.followSystem = it
            AppConfig.save()
            followSystem = it
            activity.recreate()
        }
        var batteryPerm by remember { mutableStateOf(AppConfig.INSTANCE.batteryPerm ?: true) }
        BooleanSwitch("为支付宝申请后台运行权限", batteryPerm) {
            AppConfig.INSTANCE.batteryPerm = it
            AppConfig.save()
            batteryPerm = it
        }
        if (batteryPerm) {
            val hasPerm = try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                pm?.isIgnoringBatteryOptimizations("com.eg.android.AlipayGphone") == true
            } catch (e: Exception) {
                false
            }
            if (!hasPerm) {
                ArrowPreference(
                    title = "立即申请权限",
                    onClick = {
                        try {
                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                data = Uri.parse("package:" + "com.eg.android.AlipayGphone")
                            }
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            ToastUtil.show(context, "申请权限失败")
                        }
                    }
                )
            }
        }
        var keepWifiOnWake by remember { mutableStateOf(AppConfig.INSTANCE.keepWifiOnWake ?: true) }
        BooleanSwitch("定时唤醒时保持 WiFi 连接", keepWifiOnWake) {
            AppConfig.INSTANCE.keepWifiOnWake = it
            AppConfig.save()
            keepWifiOnWake = it
        }
        var wakeScreenOnNetworkFail by remember { mutableStateOf(AppConfig.INSTANCE.wakeScreenOnNetworkFail ?: false) }
        BooleanSwitch("网络失败时点亮屏幕", wakeScreenOnNetworkFail, "夜间深度睡眠下亮屏可打断深度休眠，给网络重连一个机会") {
            AppConfig.INSTANCE.wakeScreenOnNetworkFail = it
            AppConfig.save()
            wakeScreenOnNetworkFail = it
        }
    }
    Spacer(Modifier.height(16.dp))

    SmallTitle(text = "关于")
    CardColumn {
        ArrowPreference(
            title = "新版下载",
            summary = "打开最新通用版 APK 的下载地址",
            onClick = { MiuixMainActivity.openLatestApk(context) }
        )
        ArrowPreference(
            title = "关于应用",
            onClick = { context.startActivity(Intent(context, MiuixAboutActivity::class.java)) }
        )
    }
    Spacer(Modifier.height(16.dp))

}

@Composable
fun BooleanSwitch(title: String, checked: Boolean, summary: String? = null, onCheckedChange: (Boolean) -> Unit) {
    SwitchPreference(
        title = title,
        summary = summary,
        checked = checked,
        onCheckedChange = onCheckedChange
    )
}

@Composable
fun CardColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // Card 只传 modifier：preference 行直接作为子项，行的左右缩进交给行自身的 insideMargin。
    // 之前给 Card 传 insideMargin 会把所有行整体往里缩，行自带的方形按压高亮就成了"悬在卡片里的方框"；
    // 让行顶满卡片宽度后，高亮是一条通栏色带，圆角由卡片自身裁剪处理。
    Card(modifier = modifier.fillMaxWidth()) {
        content()
    }
}
