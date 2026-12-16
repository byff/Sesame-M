package io.github.byff.sesamey.model.task.antOrchard;

import io.github.byff.sesamey.hook.ApplicationHook;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.MessageUtil;
import io.github.byff.sesamey.util.Status;
import io.github.byff.sesamey.util.idMap.UserIdMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 小队亲密度肥料礼包：查礼包列表 → 逐个领取肥料礼包。
 * <p>队长/队员统一流程；每轮最多领 3 个礼包；已领的自动跳过。
 */
public final class OrchardTeamIntimacy {
    private OrchardTeamIntimacy() {
    }

    private static final String INTIMACY_DONE_PREFIX = "orchard::intimacyClaimed::";

    /** 角色标记：队长/队员，用于换种让路判定 */
    public static String roleTag(boolean captain, String userId) {
        return "orchard::teamRole::" + (captain ? "captain" : "member") + "::" + userId;
    }

    public static int claimFertilizer(int intimacyLevel, String intimacyLevelName,
                                      String userId, String sceneCode) {
        if (userId == null || userId.isEmpty()) {
            Log.record("小队亲密度⏭️[未取到用户ID，跳过]");
            return 0;
        }
        if (intimacyLevel <= 0) {
            Log.record("小队亲密度⏭️[亲密度等级" + intimacyLevel + "无效，跳过]");
            return 0;
        }
        JSONObject body = new JSONObject();
        try {
            body.put("diversionSource", "DEFAULT");
            body.put("intimacyLevel", intimacyLevel);
            body.put("source", sceneCode == null ? "ch_appcenter__chsub_9patch" : sceneCode);
        } catch (Exception e) {
            Log.record("小队亲密度⏭️[参数构造异常：" + e.getMessage() + "]");
            return 0;
        }
        String result = ApplicationHook.requestString(
                "com.alipay.antorchard.teamIntimacyGift", new JSONArray().put(body).toString());
        if (result == null || result.isEmpty()) {
            Log.record("小队亲密度⏭️[无响应，跳过]");
            return 0;
        }
        JSONObject jo;
        try {
            jo = new JSONObject(result);
        } catch (Exception e) {
            Log.record("小队亲密度⏭️[响应解析失败，跳过：" + result + "]");
            return 0;
        }
        if (!MessageUtil.checkResultCode("AntOrchard", jo)) {
            Log.record("小队亲密度⏭️[查询失败：" + jo.optString("resultDesc", "") + "]");
            return 0;
        }
        JSONArray giftList = jo.optJSONArray("giftList");
        if (giftList == null || giftList.length() == 0) {
            Log.record("小队亲密度⏭️[无礼包可领]");
            return 0;
        }
        int claimed = 0;
        for (int i = 0; i < giftList.length() && claimed < 3; i++) {
            JSONObject gift = giftList.optJSONObject(i);
            if (gift == null) {
                continue;
            }
            String giftId = gift.optString("giftId");
            String giftName = gift.optString("giftName", "礼包" + (i + 1));
            boolean claimedFlag = gift.optBoolean("claimed", false);
            if (claimedFlag || giftId.isEmpty()) {
                continue;
            }
            if (Status.hasFlagToday(INTIMACY_DONE_PREFIX + giftId)) {
                continue;
            }
            JSONObject claimBody = new JSONObject();
            try {
                claimBody.put("giftId", giftId);
                claimBody.put("source", sceneCode == null ? "ch_appcenter__chsub_9patch" : sceneCode);
            } catch (Exception e) {
                Log.record("小队亲密度⏭️[领取参数异常：" + e.getMessage() + "]");
                continue;
            }
            String claimResult = ApplicationHook.requestString(
                    "com.alipay.antorchard.claimTeamIntimacyGift",
                    new JSONArray().put(claimBody).toString());
            if (claimResult == null || claimResult.isEmpty()) {
                continue;
            }
            JSONObject claimJo;
            try {
                claimJo = new JSONObject(claimResult);
            } catch (Exception e) {
                continue;
            }
            if (MessageUtil.checkResultCode("AntOrchard", claimJo)) {
                Status.flagToday(INTIMACY_DONE_PREFIX + giftId);
                claimed++;
                Log.farm("小队亲密度🎁[领取" + giftName + "]");
            } else {
                Log.record("小队亲密度⏭️[领取" + giftName + "失败："
                        + claimJo.optString("resultDesc", "") + "]");
            }
        }
        if (claimed > 0) {
            Log.record("小队亲密度📊[本轮领取" + claimed + "个礼包]");
        }
        return claimed;
    }
}
