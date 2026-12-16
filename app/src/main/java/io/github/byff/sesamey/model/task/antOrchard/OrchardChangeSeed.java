package io.github.byff.sesamey.model.task.antOrchard;

import io.github.byff.sesamey.hook.ApplicationHook;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.Status;
import io.github.byff.sesamey.util.idMap.UserIdMap;
import org.json.JSONObject;

/**
 * 队长换种：把 20-30 元档作物换成 10-20 元档价值最高的种子。
 * <p>队长手动换过（当天标记）或接口回 canChangeSeed=false 时视为已换过，当天不再重复。
 * <p>本类只在队长账号上生效（调用方守卫），队员账号不应到达这里。
 */
public final class OrchardChangeSeed {
    private OrchardChangeSeed() {
    }

    private static final String CHANGE_SEED_TAG = "orchard::changeSeed";

    public static boolean changeSeedIfNeeded(int seedLevel, int seedTotalValue,
                                            double seedPercent, String seedValue, int seedPrice,
                                            String seedName, String seedCode,
                                            Boolean canChangeSeed) {
        String userId = UserIdMap.getCurrentUid();
        if (userId == null || userId.isEmpty()) {
            Log.record("队长换种⏭️[未取到用户ID，跳过]");
            return false;
        }
        if (Status.hasFlagToday(CHANGE_SEED_TAG)) {
            Log.record("队长换种⏭️[今日已换过，跳过]");
            return false;
        }
        if (Boolean.FALSE.equals(canChangeSeed)) {
            Log.record("队长换种⏭️[服务端返回不可换种，跳过]");
            return false;
        }
        if (!reachChangeLevel(seedLevel)) {
            Log.record("队长换种⏭️[等级" + seedLevel + "未达12级，跳过]");
            return false;
        }
        if (tierOfCurrent(seedValue, seedPrice) != 20) {
            Log.record("队长换种⏭️[当前" + seedName + "非20-30元档，跳过]");
            return false;
        }
        if (!inChangeWindow(seedTotalValue, seedPercent)) {
            Log.record("队长换种⏭️[进度" + String.format("%.2f", percentOf(seedTotalValue, seedPercent))
                    + "%未达30%，跳过]");
            return false;
        }

        JSONObject body = new JSONObject();
        try {
            body.put("seedCode", seedCode);
            body.put("seedName", seedName);
        } catch (Exception e) {
            Log.record("队长换种⏭️[参数构造异常：" + e.getMessage() + "]");
            return false;
        }
        String result = ApplicationHook.requestString(
                "com.alipay.antorchard.changeSeed", new org.json.JSONArray().put(body).toString());
        if (result == null || result.isEmpty()) {
            Log.record("队长换种⏭️[无响应，跳过]");
            return false;
        }
        JSONObject jo;
        try {
            jo = new JSONObject(result);
        } catch (Exception e) {
            Log.record("队长换种⏭️[响应解析失败，跳过：" + result + "]");
            return false;
        }
        if (!"100000000".equals(jo.optString("code"))
                && !"0".equals(jo.optString("resultCode", "0"))) {
            Log.record("队长换种⏭️[换种失败：" + jo.optString("resultDesc", jo.optString("memo", "")) + "]");
            return false;
        }
        Status.flagToday(CHANGE_SEED_TAG);
        Log.farm("队长换种✅[已把" + seedName + "换成10-20元档最高价值种子]");
        return true;
    }

    /** 20-30 元档作物：seedValue 在 20-30 之间（含边界），或 seedPrice 在 20-30 之间 */
    static int tierOfCurrent(String seedValue, int seedPrice) {
        double v = 0;
        try {
            v = Double.parseDouble(seedValue == null ? "0" : seedValue);
        } catch (Exception ignored) {
        }
        if (v >= 20 && v <= 30) {
            return 20;
        }
        if (seedPrice >= 20 && seedPrice <= 30) {
            return 20;
        }
        return 0;
    }

    /** 换种条件：等级 ≥ 12 */
    static boolean reachChangeLevel(int seedLevel) {
        return seedLevel >= 12;
    }

    /** 换种窗口：进度 ≥ 30% */
    static boolean inChangeWindow(int seedTotalValue, double seedPercent) {
        return percentOf(seedTotalValue, seedPercent) >= 30.0;
    }

    static double percentOf(int seedTotalValue, double seedPercent) {
        if (seedPercent > 0) {
            return seedPercent;
        }
        return seedTotalValue <= 0 ? 0 : seedTotalValue / 100.0;
    }
}
