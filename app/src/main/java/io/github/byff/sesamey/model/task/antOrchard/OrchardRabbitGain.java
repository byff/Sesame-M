package io.github.byff.sesamey.model.task.antOrchard;

import io.github.byff.sesamey.hook.ApplicationHook;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.Status;
import io.github.byff.sesamey.util.idMap.UserIdMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 兔子肥料：每日满 50g 时收取一次。
 * <p>先查快照拿当前克数与上限，达到阈值才发收取请求；失败打当日标记当天不再重试。
 */
public final class OrchardRabbitGain {
    private OrchardRabbitGain() {
    }

    private static final String RABBIT_DONE_TAG = "orchard::rabbitGainDone";

    public static boolean claimIfFull(int rabbitAmount, int rabbitMaxAmount, String userId) {
        if (rabbitAmount <= 0 || rabbitMaxAmount <= 0) {
            Log.record("兔子肥料⏭️[快照未返回有效克数，跳过]");
            return false;
        }
        if (rabbitAmount < rabbitMaxAmount) {
            Log.record("兔子肥料⏭️[当前" + rabbitAmount + "g未满" + rabbitMaxAmount + "g，跳过]");
            return false;
        }
        if (userId == null || userId.isEmpty()) {
            Log.record("兔子肥料⏭️[未取到用户ID，跳过]");
            return false;
        }
        if (Status.hasFlagToday(RABBIT_DONE_TAG)) {
            Log.record("兔子肥料⏭️[今日已收取，跳过]");
            return false;
        }

        JSONObject body = new JSONObject();
        try {
            body.put("source", "ch_appcenter__chsub_9patch");
            body.put("taskType", "rabbitFertilizer");
        } catch (Exception e) {
            Log.record("兔子肥料⏭️[参数构造异常：" + e.getMessage() + "]");
            return false;
        }
        String result = ApplicationHook.requestString(
                "alipay.antfarm.orchardRabbitGain", new JSONArray().put(body).toString());
        if (result == null || result.isEmpty()) {
            Log.record("兔子肥料⏭️[无响应，跳过]");
            return false;
        }
        JSONObject jo;
        try {
            jo = new JSONObject(result);
        } catch (Exception e) {
            Log.record("兔子肥料⏭️[响应解析失败，跳过：" + result + "]");
            return false;
        }
        if (!"100000000".equals(jo.optString("code"))
                && !"0".equals(jo.optString("resultCode", "0"))) {
            Status.flagToday(RABBIT_DONE_TAG);
            Log.record("兔子肥料⏭️[收取失败（已标记当日不再重试）："
                    + jo.optString("resultDesc", jo.optString("memo", "")) + "]");
            return false;
        }
        Status.flagToday(RABBIT_DONE_TAG);
        Log.farm("兔子肥料✅[已收取" + rabbitAmount + "g]");
        return true;
    }
}
