package io.github.byff.sesamey.model.task.antOrchard;

import io.github.byff.sesamey.hook.ApplicationHook;
import io.github.byff.sesamey.model.task.antFarm.AntFarmRpcCall;
import io.github.byff.sesamey.util.FileUtil;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.RandomUtil;
import io.github.byff.sesamey.util.Status;
import io.github.byff.sesamey.util.TimeUtil;
import io.github.byff.sesamey.util.idMap.UserIdMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 庄园互通美食：进庄园 → 查联动任务 → 施肥完成 → 领奖励。
 * <p>只在 219 模式剩最后 1 次施肥额度时触发（避免浪费普通额度）。
 */
public final class FarmOrchardLink {
    private FarmOrchardLink() {
    }

    private static final String LINK_DONE_TAG = "orchard::farmLinkDone";

    public static boolean executeIfNeeded(boolean isBreakthroughMode, int fertilizerProgress,
                                         int configuredCount, String userId) {
        if (userId == null || userId.isEmpty()) {
            Log.record("互通美食⏭️[未取到用户ID，跳过]");
            return false;
        }
        if (Status.hasFlagToday(LINK_DONE_TAG)) {
            Log.record("互通美食⏭️[今日已完成，跳过]");
            return false;
        }
        if (!isBreakthroughMode) {
            return false;
        }
        if (fertilizerProgress >= configuredCount) {
            return false;
        }
        if (fertilizerProgress < configuredCount - 1) {
            return false;
        }

        // 1. 进庄园（指定 source 触发联动任务下发）
        String enterResult = AntFarmRpcCall.enterFarmBySource(userId, "ZHUANGYUAN_QIPAO_GJSL");
        if (enterResult == null || enterResult.isEmpty()) {
            Log.record("互通美食⏭️[进庄园无响应，跳过]");
            return false;
        }
        JSONObject enterJo;
        try {
            enterJo = new JSONObject(enterResult);
        } catch (Exception e) {
            Log.record("互通美食⏭️[进庄园响应解析失败，跳过]");
            return false;
        }
        if (!"100000000".equals(enterJo.optString("code"))
                && !"0".equals(enterJo.optString("resultCode", "0"))) {
            Log.record("互通美食⏭️[进庄园失败："
                    + enterJo.optString("resultDesc", enterJo.optString("memo", "")) + "]");
            return false;
        }

        // 2. 查联动任务列表
        String lazyResult = AntOrchardRpcCall.orchardLazyIndexForCuisine();
        if (lazyResult == null || lazyResult.isEmpty()) {
            Log.record("互通美食⏭️[查联动任务无响应，跳过]");
            return false;
        }
        JSONObject lazyJo;
        try {
            lazyJo = new JSONObject(lazyResult);
        } catch (Exception e) {
            Log.record("互通美食⏭️[查联动任务解析失败，跳过]");
            return false;
        }
        if (!"100000000".equals(lazyJo.optString("code"))
                && !"0".equals(lazyJo.optString("resultCode", "0"))) {
            Log.record("互通美食⏭️[查联动任务失败："
                    + lazyJo.optString("resultDesc", lazyJo.optString("memo", "")) + "]");
            return false;
        }
        JSONArray taskList = lazyJo.optJSONArray("taskList");
        if (taskList == null || taskList.length() == 0) {
            Log.record("互通美食⏭️[无联动任务]");
            return false;
        }

        // 3. 逐个完成施肥任务
        String wua = new AntOrchard().getWua();
        for (int i = 0; i < taskList.length(); i++) {
            JSONObject task = taskList.optJSONObject(i);
            if (task == null) {
                continue;
            }
            String taskStatus = task.optString("taskStatus");
            if (!"TODO".equals(taskStatus)) {
                continue;
            }
            String taskId = task.optString("taskId");
            if (taskId.isEmpty()) {
                continue;
            }
            String spreadResult = AntOrchardRpcCall.spreadManureForCuisine(wua);
            if (spreadResult == null || spreadResult.isEmpty()) {
                Log.record("互通美食⏭️[施肥无响应，跳过]");
                continue;
            }
            JSONObject spreadJo;
            try {
                spreadJo = new JSONObject(spreadResult);
            } catch (Exception e) {
                continue;
            }
            if (!"100000000".equals(spreadJo.optString("code"))
                    && !"0".equals(spreadJo.optString("resultCode", "0"))) {
                Log.record("互通美食⏭️[施肥失败："
                        + spreadJo.optString("resultDesc", spreadJo.optString("memo", "")) + "]");
                continue;
            }
            Log.farm("互通美食🌳[施肥完成]");
            TimeUtil.sleep(RandomUtil.nextInt(500, 1200));
        }

        // 4. 领奖励
        String awardResult = AntOrchardRpcCall.receiveTaskAward("ORCHARD", "TASK");
        if (awardResult != null && !awardResult.isEmpty()) {
            JSONObject awardJo;
            try {
                awardJo = new JSONObject(awardResult);
                if ("100000000".equals(awardJo.optString("code"))
                        || "0".equals(awardJo.optString("resultCode", "0"))) {
                    Status.flagToday(LINK_DONE_TAG);
                    Log.farm("互通美食✅[已领取联动奖励]");
                }
            } catch (Exception ignored) {
            }
        }
        return true;
    }
}
