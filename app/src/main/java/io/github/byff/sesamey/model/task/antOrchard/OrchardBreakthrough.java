package io.github.byff.sesamey.model.task.antOrchard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Random;

import io.github.byff.sesamey.hook.ApplicationHook;
import io.github.byff.sesamey.mtop.bridge.MtopCaller;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.TimeUtil;

/**
 * 芭芭农场主场景「道具突破 219 次」（199 + 20 = 219）。
 *
 * <p>四步统一走淘宝 H5 通道，每步都带淘宝端 ttid 与 referer：
 * 1. 查背包与商店（extra.set + queryBagInfo）；
 * 2. 花肥料兑换「快速施肥20次」拿 outerInstanceId；
 * 3. 确认道具实例（仅确认，不覆盖 itemId）；
 * 4. 用道具一次性施肥 waterTimes=20。
 *
 * <p>返回语义：&gt;0 表示道具已消耗（watering 已成功执行）；-1 表示任一环节失败、道具未消耗。
 */
public final class OrchardBreakthrough {

    private static final String TAG = "OrchardBreakthrough";

    private static final String API_EXTRA_SET = "mtop.tmall.farm.orchard.extra.set";
    private static final String API_ISSUE = "mtop.latour2.strategy.issue";
    private static final String API_WATERING = "mtop.tmall.farm.orchard.plant.watering";

    private static final String ITEM_CODE = "watering_times_20";
    private static final String ITEM_NAME = "快速施肥20次";
    private static final int DEFAULT_COST = 600;
    private static final int ITEM_TIMES = 20;

    private static final String TAOBAO_TTID = "1568860058617@taobao_android_10.62.10";
    private static final String TAOBAO_REFERER = "https://pages-fast.m.taobao.com/wow/z/hdwk/farm-ssr/tmfarm";
    private static final String WATERING_ASAC = "2A19C16IJIE4Y2W1JV7FR3";

    private OrchardBreakthrough() {
    }

    private static String callTaobao(String api, String dataText) {
        try {
            JSONObject headers = new JSONObject();
            headers.put("referer", TAOBAO_REFERER);
            return MtopCaller.call(ApplicationHook.getClassLoader(), api, "1.0",
                    dataText, headers.toString(), TAOBAO_TTID, false, true, 15000);
        } catch (Throwable t) {
            Log.i(TAG, "callTaobao err api=" + api + ": " + t);
            return null;
        }
    }

    private static String queryBag() {
        try {
            JSONObject bizParam = new JSONObject();
            bizParam.put("action", "queryBagInfo");
            bizParam.put("resetTip", false);
            JSONObject data = new JSONObject();
            data.put("sceneCode", "FUGUO");
            data.put("bizCode", "farmItem");
            data.put("bizParam", bizParam.toString());
            return callTaobao(API_EXTRA_SET, data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "queryBag err: " + t);
            return null;
        }
    }

    private static String exchangeItem(String strategyCode, String benefitCode) {
        try {
            JSONObject extra = new JSONObject();
            extra.put("reason", "exchange_farm_item");
            JSONObject data = new JSONObject();
            data.put("sceneCode", "FUGUO");
            data.put("strategyCode", strategyCode == null ? "" : strategyCode);
            data.put("channel", "lafite_babafarm_beibao");
            data.put("asac", "");
            data.put("selectedBenefitCode", benefitCode == null ? "" : benefitCode);
            data.put("extraData", extra.toString());
            return callTaobao(API_ISSUE, data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "exchangeItem err: " + t);
            return null;
        }
    }

    private static String queryItem(String itemCode, String instanceId) {
        try {
            JSONObject bizParam = new JSONObject();
            bizParam.put("action", "queryItem");
            bizParam.put("itemCode", itemCode == null ? "" : itemCode);
            bizParam.put("itemId", instanceId == null ? "" : instanceId);
            JSONObject data = new JSONObject();
            data.put("sceneCode", "FUGUO");
            data.put("bizCode", "farmItem");
            data.put("bizParam", bizParam.toString());
            return callTaobao(API_EXTRA_SET, data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "queryItem err: " + t);
            return null;
        }
    }

    private static String useItemWatering(String itemId, int times) {
        try {
            JSONObject extra = new JSONObject();
            extra.put("itemId", itemId == null ? "" : itemId);
            JSONObject data = new JSONObject();
            data.put("sceneCode", "FUGUO");
            data.put("asac", WATERING_ASAC);
            data.put("from", "tmall_farm_shouye");
            data.put("bizType", "");
            data.put("bizToken", "");
            data.put("extraParams", extra.toString());
            data.put("waterTimes", String.valueOf(times));
            dump("watering.req times=" + times, data.toString());
            return callTaobao(API_WATERING, data.toString());
        } catch (Throwable t) {
            Log.i(TAG, "useItemWatering err: " + t);
            return null;
        }
    }

    /** 关键请求/响应写入 debug 日志，便于抓包排查，不占记录页 */
    private static void dump(String tag, String text) {
        String s = text == null ? "null" : text;
        try {
            Log.debug("[219] " + tag + " " + s);
        } catch (Throwable ignored) {
        }
    }

    private static JSONObject unpack(JSONObject jo) {
        if (jo == null) {
            return null;
        }
        if (jo.has("outerInstanceId") || jo.has("shopStrategyCode") || jo.has("currentCost")
                || jo.has("benefitCode") || jo.has("itemList")
                || jo.has("statistics") || jo.has("currentStage")) {
            return jo;
        }
        if (jo.has("api") || jo.has("data")) {
            return unpack(jo.optJSONObject("data"));
        }
        return jo;
    }

    /**
     * 主流程：查背包 → 有道具直接用 / 没有则兑换 → 确认实例 → 一次施肥 20 次。
     *
     * @return &gt;0 道具已消耗；-1 任一环节失败、道具未消耗
     */
    public static int breakthrough219() {
        try {
            String bagResp = queryBag();
            dump("queryBag.resp", bagResp);
            if (bagResp == null) {
                fail("查背包", "请求无返回");
                return -1;
            }
            JSONObject bag = unpack(new JSONObject(bagResp));
            if (bag == null || bag.length() == 0) {
                fail("查背包", "背包数据为空");
                return -1;
            }

            String strategyCode = bag.optString("shopStrategyCode", "");
            String benefitCode = "";
            String itemName = ITEM_NAME;
            int cost = DEFAULT_COST;

            JSONArray shopList = bag.optJSONArray("shopItemList");
            if (shopList == null) {
                fail("查商店", "列表为空");
                return -1;
            }
            for (int i = 0; i < shopList.length(); i++) {
                JSONObject item = shopList.optJSONObject(i);
                if (item == null || !ITEM_CODE.equals(item.optString("itemCode"))) {
                    continue;
                }
                JSONObject benefit = item.optJSONObject("benefitInfo");
                if (benefit == null) {
                    continue;
                }
                benefitCode = benefit.optString("code", "");
                JSONObject feature = benefit.optJSONObject("feature");
                if (feature != null && !feature.optString("itemName", "").isEmpty()) {
                    itemName = feature.optString("itemName");
                } else if (!benefit.optString("title", "").isEmpty()) {
                    itemName = benefit.optString("title");
                }
                JSONArray showRules = benefit.optJSONArray("showRules");
                if (showRules != null) {
                    for (int j = 0; j < showRules.length(); j++) {
                        JSONObject rule = showRules.optJSONObject(j);
                        if (rule == null || !"VIRTUAL_POINT".equals(rule.optString("type"))) {
                            continue;
                        }
                        JSONObject rf = rule.optJSONObject("feature");
                        if (rf != null) {
                            cost = rf.optInt("num", DEFAULT_COST);
                        }
                    }
                }
                break;
            }

            // 背包已有道具：直接用 itemList 的 id，不再兑换
            JSONArray itemList = bag.optJSONArray("itemList");
            if (itemList != null) {
                for (int i = 0; i < itemList.length(); i++) {
                    JSONObject item = itemList.optJSONObject(i);
                    if (item == null || !ITEM_CODE.equals(item.optString("itemCode"))) {
                        continue;
                    }
                    int owned = item.optInt("count", 0);
                    if (owned < 1) {
                        continue;
                    }
                    String id = item.optString("id", "");
                    if (id.isEmpty()) {
                        id = item.optString("outerInstanceId", "");
                    }
                    if (id.isEmpty()) {
                        fail("查背包", "背包已有道具但读不到实例标识，先停手避免重复兑换");
                        return -1;
                    }
                    Log.farm("芭芭农场🎯突破[背包已有][" + item.optString("itemName", itemName) + "x" + owned + "]");
                    String itemResp = queryItem(ITEM_CODE, id);
                    dump("queryItem.bag.resp", itemResp);
                    return attempt(id, ITEM_TIMES);
                }
            }

            if (benefitCode.isEmpty()) {
                fail("查商店", "没有「" + ITEM_NAME + "」这一项");
                return -1;
            }

            Log.farm("芭芭农场🎯突破[背包无" + itemName + "][开始兑换][预计" + cost + "g]");
            String issueResp = exchangeItem(strategyCode, benefitCode);
            dump("issue.resp", issueResp);
            if (issueResp == null) {
                fail("兑换道具", "请求无返回");
                return -1;
            }
            JSONObject rawIssue = new JSONObject(issueResp);
            JSONObject issued = unpack(rawIssue);
            String outerId = issued != null ? issued.optString("outerInstanceId", "") : "";
            if (outerId.isEmpty()) {
                String msg = rawIssue.optString("message", "");
                if (msg.isEmpty() && issued != null) {
                    msg = issued.optString("message", "");
                }
                if (msg.isEmpty()) {
                    JSONArray ret = rawIssue.optJSONArray("ret");
                    msg = ret != null && ret.length() > 0 ? ret.optString(0, "") : "";
                }
                fail("兑换道具", msg + "，未扣肥料");
                return -1;
            }
            Log.farm("芭芭农场🎯突破[兑换" + itemName + "][成功][消耗" + cost + "g]");

            String itemResp = queryItem(ITEM_CODE, outerId);
            dump("queryItem.issue.resp", itemResp);
            TimeUtil.sleep(new Random().nextInt(1000) + 2000);
            return attempt(outerId, ITEM_TIMES);
        } catch (Throwable t) {
            Log.i(TAG, "breakthrough219 err: " + t);
            fail("主流程", String.valueOf(t.getMessage()));
            return -1;
        }
    }

    private static int attempt(String itemId, int times) {
        try {
            if (itemId == null || itemId.isEmpty()) {
                fail("道具施肥", "道具实例为空");
                return -1;
            }
            String resp = useItemWatering(itemId, times);
            dump("watering.resp times=" + times, resp);
            if (resp == null) {
                fail("道具施肥", "请求无返回");
                return -1;
            }
            JSONObject jo = new JSONObject(resp);
            JSONArray ret = jo.optJSONArray("ret");
            if (ret != null && ret.length() > 0) {
                String first = ret.optString(0, "");
                if (!first.startsWith("SUCCESS")) {
                    fail("道具施肥", first);
                    if (isOverMaxError(first)) {
                        Log.farm("芭芭农场⚠️突破[仍被一键上限拦]");
                    }
                    return -1;
                }
            }
            String desc = jo.optString("resultDesc", "");
            if (isOverMaxError(desc)) {
                fail("道具施肥", desc);
                Log.farm("芭芭农场⚠️突破[仍被一键上限拦]");
                return -1;
            }
            int count = parseDailyCount(jo);
            if (count > 0) {
                Log.farm("芭芭农场🎯道具施肥[" + times + "次]");
                return count;
            }
            return 1;
        } catch (Throwable t) {
            Log.i(TAG, "attempt err: " + t);
            fail("道具施肥", String.valueOf(t.getMessage()));
            return -1;
        }
    }

    private static int parseDailyCount(JSONObject jo) {
        try {
            JSONObject payload = unpack(jo);
            if (payload == null) {
                return -1;
            }
            JSONObject stage = payload.optJSONObject("currentStage");
            if (stage != null) {
                int totalValue = stage.optInt("totalValue", AntOrchard.getFertilizerProgress());
                AntOrchard.setFertilizerProgress(Math.max(AntOrchard.getFertilizerProgress(), totalValue));
            }
            JSONObject statistics = payload.optJSONObject("statistics");
            if (statistics == null) {
                String td = payload.optString("taobaoData", "");
                if (!td.isEmpty()) {
                    JSONObject inner = new JSONObject(td);
                    statistics = inner.optJSONObject("statistics");
                }
            }
            return statistics == null ? -1 : statistics.optInt("dailyAppWateringCount", -1);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static boolean isOverMaxError(String s) {
        return s != null && (s.contains("OverMaxWaterCount") || s.contains("超过一键施肥最大次数"));
    }

    private static void fail(String step, String reason) {
        Log.farm("芭芭农场⚠️突破失败[" + step + "][" + (reason == null || reason.isEmpty() ? "无返回内容" : reason) + "]");
    }
}
