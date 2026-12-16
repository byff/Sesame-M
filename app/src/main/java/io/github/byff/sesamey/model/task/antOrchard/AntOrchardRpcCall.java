package io.github.byff.sesamey.model.task.antOrchard;

import android.util.Base64;

import java.util.List;

import io.github.byff.sesamey.hook.ApplicationHook;
import io.github.byff.sesamey.model.base.TaskAlternative;
import io.github.byff.sesamey.util.RandomUtil;
import io.github.byff.sesamey.util.StringUtil;
import io.github.byff.sesamey.util.idMap.UserIdMap;

public class AntOrchardRpcCall {

    private static final String VERSION = "20250812.01";

    public static String orchardIndex() {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardIndex", "[{\"inHomepage\":\"true\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String mowGrassInfo() {
        return ApplicationHook.requestString("com.alipay.antorchard.mowGrassInfo", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"showRanking\":true,\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String batchHireAnimalRecommend(String orchardUserId) {
        return ApplicationHook.requestString("com.alipay.antorchard.batchHireAnimalRecommend", "[{\"orchardUserId\":\"" + orchardUserId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"sceneType\":\"weed\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String batchHireAnimal(List<String> recommendGroupList) {
        return ApplicationHook.requestString("com.alipay.antorchard.batchHireAnimal", "[{\"recommendGroupList\":[" + String.join(",", recommendGroupList) + "],\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"sceneType\":\"weed\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String extraInfoGet() {
        return ApplicationHook.requestString("com.alipay.antorchard.extraInfoGet", "[{\"from\":\"entry\",\"requestType\":\"NORMAL\",\"sceneCode\":\"FUGUO\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String extraInfoSet() {
        return ApplicationHook.requestString("com.alipay.antorchard.extraInfoSet", "[{\"bizCode\":\"fertilizerPacket\",\"bizParam\":{\"action\":\"queryCollectFertilizerPacket\"},\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String querySubplotsActivity(String treeLevel) {
        return ApplicationHook.requestString("com.alipay.antorchard.querySubplotsActivity", "[{\"activityType\":[\"WISH\",\"BATTLE\",\"HELP_FARMER\",\"DEFOLIATION\",\"CAMP_TAKEOVER\"],\"inHomepage\":false,\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\"," + "\"source" + "\":\"ch_appcenter__chsub_9patch\",\"treeLevel\":\"" + treeLevel + "\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String triggerSubplotsActivity(String activityId, String activityType, String optionKey) {
        return ApplicationHook.requestString("com.alipay.antorchard.triggerSubplotsActivity", "[{\"activityId\":\"" + activityId + "\",\"activityType\":\"" + activityType + "\",\"optionKey\":\"" + optionKey + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\"," + "\"source" + "\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String receiveOrchardRights(String activityId, String activityType) {
        return ApplicationHook.requestString("com.alipay.antorchard.receiveOrchardRights", "[{\"activityId\":\"" + activityId + "\",\"activityType\":\"" + activityType + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    /* 七日礼包 */
    public static String drawLottery() {
        return ApplicationHook.requestString("com.alipay.antorchard.drawLottery", "[{\"lotteryScene\":\"receiveLotteryPlus\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String orchardSyncIndex() {
        return ApplicationHook.requestString("com.alipay.antorchard.orchardSyncIndex", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"syncIndexTypes\":\"QUERY_MAIN_ACCOUNT_INFO\",\"version\":\"" + VERSION + "\"}]");
    }

    /**
     * 施肥。{@code plantScene} 必须是当前已切换到的场景（{@code main}/{@code yeb}）：
     * 报文里声明成别的场景，服务端会回 P03「平行场景信息异常」，余额宝(摇钱树)场景就施肥失败。
     */
    public static String orchardSpreadManure(String plantScene, Boolean useBatchSpread, String wua) {
        String useBatchSpreadStr = Boolean.TRUE.equals(useBatchSpread) ? "true" : "false";
        String scene = (plantScene == null || plantScene.isEmpty()) ? "main" : plantScene;
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSpreadManure", "[{\"plantScene\":\"" + scene + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"useBatchSpread\":" + useBatchSpreadStr + ",\"version\":\"" + VERSION + "\",\"wua\":\"" + (wua != null ? wua : "") + "\"}]");
    }

    public static String receiveTaskAward(String sceneCode, String taskType) {
        return ApplicationHook.requestString("com.alipay.antiep.receiveTaskAward", "[{\"ignoreLimit\":false,\"requestType\":\"NORMAL\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"ch_appcenter__chsub_9patch\",\"taskType\":\"" + taskType + "\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String orchardListTask() {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardListTask", "[{\"plantHiddenMMC\":\"false\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String orchardSign() {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSign", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"signScene\":\"ANTFARM_ORCHARD_SIGN_V2\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String finishTask(String sceneCode, String taskType) {
        String userId = UserIdMap.getCurrentUid();
        String args = "[{\"outBizNo\":\"" + userId + System.currentTimeMillis() + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"ANTFARM_ORCHARD\",\"taskType\":\"" + taskType + "\",\"userId\":\"" + userId + "\",\"version\":\"" + VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.antiep.finishTask", args);
    }

    /**
     * 按 bizKey 完成任务（{@code com.alipay.antfarm.doFarmTask}）。
     * <p>乐园游戏类任务（taskId 形如 {@code ORCHARD_NCLY_*}、groupId {@code ORCHARD_NCLY_GAME_IAA} 等）
     * 服务端拒绝 {@code com.alipay.antiep.finishTask}（400000040 不支持rpc调用），与庄园抽抽乐同型；
     * 庄园的正解就是这条接口（2026-09-22 实测 cclyx / ipccl 前缀的游戏任务走它全部成功）。
     */
    public static String doFarmTask(String bizKey, String taskSceneCode) {
        // 另一种实现方案 payload 只剩一份实现，见 TaskAlternative.request（version 沿用本模块的 VERSION）。
        // 场景码必须传本模组的 ORCHARD：兜底默认是庄园的 ANTFARM，会被判"场景不合法"
        return TaskAlternative.request(bizKey, taskSceneCode, VERSION, "ORCHARD");
    }

    public static String triggerTbTask(String taskId, String taskPlantType) {
        return ApplicationHook.requestString("com.alipay.antfarm.triggerTbTask", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"taskId\":\"" + taskId + "\",\"taskPlantType\":\"" + taskPlantType + "\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String orchardSeedList() {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSeedList", "[{\"from\":\"SEED_LIST\",\"page\":0,\"pvuuid\":\"" + System.currentTimeMillis() + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcollect__chsub_my-recentlyUsed\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String orchardSelectSeed(String seedCode) {
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSelectSeed", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"seedCode\":\"" + seedCode + "\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    /* 砸金蛋 */
    public static String queryGameCenter() {
        return ApplicationHook.requestString("com.alipay.antorchard.queryGameCenter", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String noticeGame(String appId) {
        return ApplicationHook.requestString("com.alipay.antorchard.noticeGame", "[{\"appId\":\"" + appId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    public static String submitUserAction(String gameId) {
        return ApplicationHook.requestString("com.alipay.gamecenteruprod.biz.rpc.v3.submitUserAction", "[{\"actionCode\":\"enterGame\",\"gameId\":\"" + gameId + "\",\"paladinxVersion\":\"2.0.13\",\"source\":\"gameFramework\"}]");
    }

    public static String submitUserPlayDurationAction(String gameAppId, String source) {
        return ApplicationHook.requestString("com.alipay.gamecenteruprod.biz.rpc.v3.submitUserPlayDurationAction", "[{\"gameAppId\":\"" + gameAppId + "\",\"playTime\":32,\"source\":\"" + source + "\",\"statisticTag\":\"\"}]");
    }

    public static String smashedGoldenEgg() {
        return ApplicationHook.requestString("com.alipay.antorchard.smashedGoldenEgg", "[{\"requestType\":\"NORMAL\",\"seneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }

    /* 助力好友 */
    public static String achieveBeShareP2P(String friendUserId) {
        String shareId = Base64.encodeToString((friendUserId + "-" + RandomUtil.getRandom(5) + "ANTFARM_ORCHARD_SHARE_P2P").getBytes(), Base64.NO_WRAP);
        String args = "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ANTFARM_ORCHARD_SHARE_P2P\",\"shareId\":\"" + shareId + "\",\"source\":\"share\"}]";
        return ApplicationHook.requestString("com.alipay.antiep.achieveBeShareP2P", args);
    }

    public static String switchPlantScene(String sceneName) {
        return ApplicationHook.requestString("com.alipay.antorchard.switchPlantScene", "[{\"plantScene\":\"" + StringUtil.escapeJson(sceneName) + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ANTFARM_ORCHARD\"}]");
    }

    public static String choosePrize(String orderId) {
        return ApplicationHook.requestString("com.alipay.antfarmlite.choosePrize", "[{\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"sendOrderId\":\"" + orderId + "\",\"source\":\"ANTFARM_ORCHARD\"}]");
    }

    public static String yebPlantSceneRevenuePage() {
        // gamecenteruprod 系列接口不吃 sceneCode（那是 antorchard 系列的参数），传 ORCHARD 会被服务端
        // 判为 error 3000「系统出错」；同系列的 queryPointBallList 用极简参数即可
        return ApplicationHook.requestString("com.alipay.gamecenteruprod.biz.rpc.v3.yebPlantSceneRevenuePage", "[{}]");
    }

    public static String triggerYebMoneyTree() {
        return ApplicationHook.requestString("com.alipay.yebbffweb.needle.yebHome.moneyTree.trigger", "[{\"sceneType\":\"default\",\"type\":\"trigger\"}]");
    }

    /**
     * 领取回访奖励
     */
    public static String receiveOrchardVisitAward() {
        // 2026-09-22 抓包（logs/chk_orchard 14:20:10）：官方报文带 diversionSource=DEFAULT；
        // 缺这个字段服务端回 102「参数异常」（模块 14:23 实测命中）
        return ApplicationHook.requestString("com.alipay.antorchard.receiveOrchardVisitAward", "[{\"diversionSource\":\"DEFAULT\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_9patch\",\"version\":\"" + VERSION + "\"}]");
    }


    public static String queryOptionalPlay() {
        String args1 = "[{\"bizType\":\"ANTORCHARD\",\"commonDegradeFilterRequest\":{\"appMode\":\"normal\",\"deviceLevel\":\"high\",\"initialized\":true,\"platform\":\"Android\",\"unityDeviceLevel\":\"high\"},\"playTypeList\":[\"TASK_TRIGGER\",\"TOP_UP_COUPON\"],\"recentAppRecordList\":[],\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"H5\",\"version\":\"" + VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.charitygamecenter.queryOptionalPlay", args1);
    }

    public static String receiveTaskAwardantorchard(int awardCountForReceive, String sceneCode, String taskType) {
        String args1 = "[{\"awardCountForReceive\":" + awardCountForReceive + ",\"ignoreLimit\":true,\"requestType\":\"RPC\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"antorchard\",\"taskType\":\"" + taskType + "\"}]";
        return ApplicationHook.requestString("com.alipay.antieptask.receiveTaskAwardantorchard", args1);
    }

    /**
     * 领取农场任务奖励（不带 awardCountForReceive）。
     *
     * @param taskType 任务类型
     * @param taskSceneCode 任务场景码，如 ANTORCHARD_DRAW_TIMES_TASK
     */
    public static String receiveTaskAwardantorchard(String taskType, String taskSceneCode) {
        String args1 = "[{\"ignoreLimit\":true,\"requestType\":\"RPC\",\"sceneCode\":\"" + taskSceneCode + "\",\"source\":\"antorchard\",\"taskType\":\"" + taskType + "\"}]";
        return ApplicationHook.requestString("com.alipay.antieptask.receiveTaskAwardantorchard", args1);
    }

    /**
     * 农场抽抽乐任务列表（阿肥寻宝记等按次抽奖任务）。
     */
    public static String orchardDrawListTask() {
        String args = "[{\"extend\":{\"appMode\":\"normal\"},\"requestType\":\"RPC\",\"sceneCode\":\"ANTORCHARD_DRAW_TIMES_TASK\",\"source\":\"antorchard\"}]";
        return ApplicationHook.requestString("com.alipay.antieptask.listTaskantorchard", args);
    }

    /* ============ 农场抽抽乐（阿肥寻宝记 / 农场抽抽乐普通版） ============ */

    /**
     * 农场抽抽乐-进入/查询活动
     */
    public static String enterDrawActivityantorchard(String activityId, String sceneCode, String source) {
        String args = "[{\"activityId\":\"" + activityId + "\",\"context\":{\"appMode\":\"normal\"},\"requestType\":\"RPC\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"" + source + "\"}]";
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.enterDrawActivityantorchard", args);
    }

    /**
     * 农场抽抽乐-请求任务列表
     */
    public static String listTaskantorchard(String sceneCode, String source) {
        String args = "[{\"extend\":{\"appMode\":\"normal\"},\"requestType\":\"RPC\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"" + source + "\"}]";
        return ApplicationHook.requestString("com.alipay.antieptask.listTaskantorchard", args);
    }

    /**
     * 农场抽抽乐-领取任务奖励（与 {@link #receiveTaskAwardantorchard} 区分：抽抽乐场景无 awardCountForReceive 字段）
     */
    public static String receiveDrawTaskAwardantorchard(String sceneCode, String taskType) {
        String args = "[{\"ignoreLimit\":true,\"requestType\":\"RPC\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"antorchard\",\"taskType\":\"" + taskType + "\"}]";
        return ApplicationHook.requestString("com.alipay.antieptask.receiveTaskAwardantorchard", args);
    }

    /**
     * 农场抽抽乐-抽奖
     */
    public static String drawantorchard(String activityId, String sceneCode, String source, String userId) {
        String args = "[{\"activityId\":\"" + activityId + "\",\"requestType\":\"RPC\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"" + source + "\",\"userId\":\"" + userId + "\"}]";
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.drawantorchard", args);
    }

    /**
     * 农场抽抽乐-同步抽奖次数
     */
    public static String drawSyncantorchard(String activityId, String source) {
        String args = "[{\"activityId\":\"" + activityId + "\",\"context\":{\"appMode\":\"INT\"},\"requestType\":\"RPC\",\"sceneCode\":\"ANTORCHARD_DRAW_TIMES\",\"source\":\"" + source + "\"}]";
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.drawSyncantorchard", args);
    }

    /* ============ 助农刮刮乐（好农货抽抽乐 ORCHARD_GOODS_DRAW） ============ */

    /** 助农活动接口版本：与农场首页（20250812.01）不同，勿混用 */
    public static final String SUPPORT_AGRI_VERSION = "20261022.01";

    /**
     * 助农刮刮乐-查询活动信息与可刮次数。
     * periodId 为活动期标识，会随活动更换（当前 ZHAOTONG_APPLE 昭通苹果），换活动后需同步更新。
     */
    public static String querySupportAgriActivity(String periodId) {
        String args = "[{\"periodId\":\"" + periodId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_commonapp\",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.antorchard.querySupportAgriActivity", args);
    }

    /**
     * 助农刮刮乐-领取助农成就奖励（按阶段领，一个阶段一次）。
     * <p>阶段奖励在查询响应里以 {@code personal.stages[].claimable=true} 标记可领，
     * 领完服务端把该标记置回 false，故按阶段逐个调用天然幂等。
     */
    public static String claimSupportAgriReward(String periodId, String stageId) {
        String args = "[{\"periodId\":\"" + periodId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\",\"source\":\"ch_appcenter__chsub_commonapp\",\"stageId\":\"" + stageId + "\",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.antorchard.claimSupportAgriReward", args);
    }

    /**
     * 助农刮刮乐-进入活动（返回本轮可刮次数 drawAsset.blance）。
     * <p>与农场抽抽乐（ANTORCHARD_DRAW_TIMES）是两个活动，sceneCode 必须用 ORCHARD_GOODS_DRAW。
     */
    public static String enterDrawActivityGoodsDraw(String activityId) {
        String args = "[{\"activityId\":\"" + activityId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD_GOODS_DRAW\",\"source\":\"antorchard\",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.enterDrawActivityantorchard", args);
    }

    /**
     * 助农刮刮乐-单次刮刮乐（余额不足 5 次时用于清零）。
     */
    public static String drawGoodsDraw(String activityId) {
        String args = "[{\"activityId\":\"" + activityId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD_GOODS_DRAW\",\"source\":\"antorchard\",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.drawantorchard", args);
    }

    /**
     * 助农刮刮乐-批量刮刮乐（一次刮 times 次，奖励直接到账）。
     */
    public static String batchDrawantorchard(String activityId, int times) {
        String args = "[{\"activityId\":\"" + activityId + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD_GOODS_DRAW\",\"source\":\"antorchard\",\"times\":" + times + ",\"version\":\"" + SUPPORT_AGRI_VERSION + "\"}]";
        return ApplicationHook.requestString("com.alipay.antiepdrawprod.batchDrawantorchard", args);
    }

    /**
     * 农场抽抽乐-完成任务（小游戏/广告等 TODO 任务，尝试自动完成，失败由调用方拉黑）
     * 与 listTaskantorchard 同 facade(antieptask)，参数格式参照庄园 finishTaskopengreen
     */
    public static String finishTaskantorchard(String taskType, String sceneCode) {
        String taskTypeRandom = taskType + "_" + System.currentTimeMillis() + "_" + RandomUtil.getRandomString(8);
        String requestData = "[{\"outBizNo\":\"" + taskTypeRandom + "\",\"requestType\":\"RPC\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"antorchard\",\"taskType\":\"" + taskType + "\"}]";
        return ApplicationHook.requestString("com.alipay.antieptask.finishTaskantorchard", requestData);
    }

    /**
     * 农场抽抽乐-完成任务（互备腿：基于抓包证据，果园任务完成走 com.alipay.antiep.finishTask，NORMAL+userId+version 格式）
     */
    public static String finishTaskantorchardV2(String taskType, String sceneCode, String userId) {
        String outBizNo = userId + System.currentTimeMillis();
        String requestData = "[{\"outBizNo\":\"" + outBizNo + "\",\"requestType\":\"NORMAL\",\"sceneCode\":\"" + sceneCode + "\",\"source\":\"antorchard\",\"taskType\":\"" + taskType + "\",\"userId\":\"" + userId + "\",\"version\":\"20250812.01\"}]";
        return ApplicationHook.requestString("com.alipay.antiep.finishTask", requestData);
    }


    /**
     * 带参数的 orchardSyncIndex（适配第二个文件中的调用）
     * 注意：这里参数被忽略，调用无参版本
     */
    public static String orchardSyncIndex(String param) {
        return orchardSyncIndex();
    }

    /* ============ 农场广告类肥料领取 ============ */

    /** 申请一次可领肥料的广告播放位 */
    public static String openAdSlot() {
        org.json.JSONArray args = new org.json.JSONArray();
        org.json.JSONObject body = new org.json.JSONObject();
        try {
            body.put("spaceCode", "BABA_FARM_EXPAND_FEEDS");
            body.put("source", "staticLinkFeed");
            args.put(body);
        } catch (Exception ignored) {
        }
        return ApplicationHook.requestString(
                "com.alipay.adtask.biz.mobilegw.service.interaction.create", args.toString());
    }

    /** 结束一次广告播放位并结算肥料奖励 */
    public static String settleAdSlot(String playBizId) {
        org.json.JSONArray args = new org.json.JSONArray();
        org.json.JSONObject body = new org.json.JSONObject();
        try {
            body.put("playBizId", playBizId == null ? "" : playBizId);
            body.put("source", "staticLinkFeed");
            args.put(body);
        } catch (Exception ignored) {
        }
        return ApplicationHook.requestString(
                "com.alipay.adtask.biz.mobilegw.service.interaction.finish", args.toString());
    }

    /** 查询 feeds 广告播放位，拿播放凭证和事件奖励信息 */
    public static String fetchAdSlotInfo(String spaceCode, String session) {
        try {
            org.json.JSONObject pos = new org.json.JSONObject();
            pos.put("extMap", new org.json.JSONObject());
            pos.put("referInfo", new org.json.JSONObject());
            pos.put("searchInfo", new org.json.JSONObject());
            pos.put("spaceCode", spaceCode);

            org.json.JSONObject page = new org.json.JSONObject();
            page.put("adComponentType", "FEEDS");
            page.put("adComponentVersion", "4.28.66");
            page.put("enableFusion", true);
            page.put("networkType", "WIFI");
            page.put("pageFrom", "ch_url-https://render.alipay.com/p/yuyan/180020010001263018/game.html");
            page.put("pageNo", 1);
            page.put("pageUrl", "https://render.alipay.com/p/yuyan/180020010001256918/multi-stage-task.html"
                    + "?caprMode=sync&spaceCodeFeeds=" + spaceCode + "&usePlayLink=true");
            page.put("session", session);
            page.put("unionAppId", "2060090000304921");
            page.put("usePlayLink", "true");
            page.put("xlightRuntimeSDKversion", "4.28.66");
            page.put("xlightSDKType", "h5");
            page.put("xlightSDKVersion", "4.28.66");

            org.json.JSONObject req = new org.json.JSONObject();
            req.put("positionRequest", pos);
            req.put("sdkPageInfo", page);
            return ApplicationHook.requestString("com.alipay.adexchange.ad.facade.xlightPlugin",
                    new org.json.JSONArray().put(req).toString());
        } catch (Exception ignored) {
            return "";
        }
    }

    /** 结算 feeds 广告播放位，携带播放事件信息 */
    public static String settleAdSlotWithEvent(String playBizId, String taskSceneCode,
                                              String taskType, org.json.JSONObject event) {
        try {
            org.json.JSONObject ext = new org.json.JSONObject();
            ext.put("iepTaskSceneCode", taskSceneCode == null ? "" : taskSceneCode);
            ext.put("iepTaskType", taskType == null ? "" : taskType);

            org.json.JSONObject body = new org.json.JSONObject();
            body.put("extendInfo", ext);
            body.put("playBizId", playBizId == null ? "" : playBizId);
            if (event != null) {
                body.put("playEventInfo", event);
            }
            body.put("source", "staticLinkFeed");
            return ApplicationHook.requestString("com.alipay.adtask.biz.mobilegw.service.interaction.finish",
                    new org.json.JSONArray().put(body).toString());
        } catch (Exception ignored) {
            return "";
        }
    }

    /* ============ 互通美食 / 小队亲密度 ============ */

    private static final String RPC_VERSION_NEW = "20260721.01";

    /** 互通美食联动任务查询 */
    public static String orchardLazyIndexForCuisine() {
        return ApplicationHook.requestString("com.alipay.antorchard.orchardLazyIndex",
                "[{\"appMode\":\"normal\",\"canAddHome\":false,\"currentPlantScene\":\"main\","
                        + "\"diversionSource\":\"DEFAULT\",\"hasWaitExchange\":false,"
                        + "\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\","
                        + "\"source\":\"ZHUANGYUAN_QIPAO_GJSL\",\"version\":\"" + RPC_VERSION_NEW + "\"}]");
    }

    /** 互通美食任务专用施肥：单次、非批量 */
    public static String spreadManureForCuisine(String wua) {
        String wuaField = (wua == null || wua.isEmpty()) ? "" : ",\"wua\":\"" + wua + "\"";
        return ApplicationHook.requestString("com.alipay.antfarm.orchardSpreadManure",
                "[{\"plantScene\":\"main\",\"requestType\":\"NORMAL\",\"sceneCode\":\"ORCHARD\","
                        + "\"source\":\"ZHUANGYUAN_QIPAO_GJSL\",\"useBatchSpread\":false,"
                        + "\"version\":\"" + RPC_VERSION_NEW + "\"" + wuaField + "}]");
    }

}