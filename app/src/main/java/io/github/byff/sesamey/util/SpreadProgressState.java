package io.github.byff.sesamey.util;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 施肥进度（跨进程共享文件，UI 只读当天）。
 * <p>每个场景存：stageText（阶段文案）、totalValue（当前进度）、level（等级）、
 * currentLevelProgressPercentage（当前等级进度百分比）、seedCode（作物身份）。
 * <p>今日增长 = 累计增量：同等级推进记「新进度−旧进度」；升级记「旧等级剩余+新等级已走」
 * （如等级7的87% → 等级8的23% = 46%）；换种回炉不计入。
 */
public final class SpreadProgressState {

    private static final String TAG = SpreadProgressState.class.getSimpleName();
    private static final String FILE_NAME = "spread_progress.json";

    /** uid@date → (场景 → {stageText, totalValue, startValue}) */
    private static final Map<String, Map<String, JSONObject>> PROGRESS = new LinkedHashMap<>();

    private SpreadProgressState() {
    }

    private static File file() {
        return new File(FileUtil.MAIN_DIRECTORY_FILE, FILE_NAME);
    }

    private static String today() {
        return Log.DATE_FORMAT_THREAD_LOCAL.get().format(new Date());
    }

    private static void load() {
        File f = file();
        if (!f.exists()) {
            return;
        }
        try {
            String json = FileUtil.readFromFile(f);
            if (json.isEmpty()) {
                return;
            }
            // 兼容两种格式：新版 JSONObject（uid@date → scenes），旧版 JSONArray（[{uid,date,scenes}]）
            if (json.trim().startsWith("[")) {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject entry = arr.optJSONObject(i);
                    if (entry == null) continue;
                    String uid = entry.optString("uid", "");
                    String date = entry.optString("date", "");
                    JSONObject scenes = entry.optJSONObject("scenes");
                    if (uid.isEmpty() || scenes == null) continue;
                    String key = uid + "@" + date;
                    Map<String, JSONObject> map = new LinkedHashMap<>();
                    Iterator<String> sit = scenes.keys();
                    while (sit.hasNext()) {
                        String scene = sit.next();
                        Object val = scenes.get(scene);
                        JSONObject data = new JSONObject();
                        if (val instanceof Integer) {
                            // 旧格式：纯整数 totalValue，迁移到新格式
                            data.put("totalValue", (Integer) val);
                            data.put("startValue", (Integer) val);
                            data.put("stageText", "");
                            data.put("level", -1);
                            data.put("currentLevelProgressPercentage", -1.0);
                            data.put("currentProgress", -1);
                            data.put("happyPoint", -1);
                        } else if (val instanceof JSONObject) {
                            map.put(scene, (JSONObject) val);
                            continue;
                        }
                        map.put(scene, data);
                    }
                    PROGRESS.put(key, map);
                }
            } else {
                JSONObject root = new JSONObject(json);
                Iterator<String> it = root.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    JSONObject scenes = root.optJSONObject(key);
                    if (scenes != null) {
                        Map<String, JSONObject> map = new LinkedHashMap<>();
                        Iterator<String> sit = scenes.keys();
                        while (sit.hasNext()) {
                            String scene = sit.next();
                            JSONObject data = scenes.optJSONObject(scene);
                            if (data != null) {
                                map.put(scene, data);
                            }
                        }
                        PROGRESS.put(key, map);
                    }
                }
            }
        } catch (Throwable t) {
            Log.err(TAG, "load err:", t);
        }
    }

    private static void save() {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, Map<String, JSONObject>> e : PROGRESS.entrySet()) {
                JSONObject scenes = new JSONObject();
                for (Map.Entry<String, JSONObject> s : e.getValue().entrySet()) {
                    scenes.put(s.getKey(), s.getValue());
                }
                root.put(e.getKey(), scenes);
            }
            FileUtil.write2File(root.toString(), file());
        } catch (Throwable t) {
            Log.err(TAG, "save err:", t);
        }
    }

    /**
     * 记录某账号某场景的进度。
     * <p>存：stageText（阶段文案）、totalValue（当前进度）、level（当前等级 stageLevel）、
     * currentLevelProgressPercentage（当前等级进度百分比）、currentProgress（当前等级内进度值）、
     * happyPoint（肥料余额）、seedCode（作物身份，检测换种）。
     * <p>今日增长累计口径：
     * <ul>
     *   <li>同等级推进：增量 = 新进度 − 旧进度</li>
     *   <li>升级（level+1）：增量 = 旧等级剩余 + 新等级已走，
     *       如等级7的87% → 等级8的23% = (100−87) + 23 = 46%</li>
     *   <li>换种（seedCode 变化）：果树回炉重长，旧进度作废，不计入今日增长</li>
     * </ul>
     */
    public static synchronized void put(String uid, String scene, String stageText, int totalValue,
                                        int level, double currentLevelProgressPercentage, int currentProgress,
                                        int happyPoint, String seedCode) {
        if (uid == null || scene == null) {
            return;
        }
        load();
        resetIfNewDay();
        String key = uid + "@" + today();
        Map<String, JSONObject> scenes = PROGRESS.computeIfAbsent(key, k -> new LinkedHashMap<>());
        JSONObject existing = scenes.get(scene);
        JSONObject data = new JSONObject();
        try {
            data.put("stageText", stageText == null ? "" : stageText);
            data.put("totalValue", totalValue);
            data.put("level", level);
            data.put("currentLevelProgressPercentage", currentLevelProgressPercentage);
            data.put("currentProgress", currentProgress);
            data.put("happyPoint", happyPoint >= 0 ? happyPoint
                    : (existing != null ? existing.optInt("happyPoint", -1) : -1));
            data.put("seedCode", seedCode == null ? "" : seedCode);
            if (existing != null) {
                int oldLevel = existing.optInt("level", -1);
                double oldProgress = normalizePercent(
                        existing.optDouble("currentLevelProgressPercentage", -1));
                double newProgress = normalizePercent(currentLevelProgressPercentage);
                double accumulated = existing.optDouble("growthAccumulated", 0.0);
                String oldSeed = existing.optString("seedCode", "");
                boolean seedChanged = !oldSeed.isEmpty()
                        && !oldSeed.equals(seedCode == null ? "" : seedCode);
                if (seedChanged) {
                    // 换种：果树回炉重长，旧进度作废，不计入今日增长
                    data.put("startValue", totalValue);
                    data.put("growthAccumulated", accumulated);
                } else if ((level > oldLevel && oldLevel >= 0) || level < oldLevel) {
                    // 升级（或等级异常下降）：增量 = 旧等级剩余 + 新等级已走
                    accumulated += (100.0 - oldProgress) + newProgress;
                    data.put("growthAccumulated", accumulated);
                    data.put("startValue", totalValue);
                } else {
                    // 同等级推进
                    if (newProgress - oldProgress > 0.01) {
                        accumulated += newProgress - oldProgress;
                        data.put("growthAccumulated", accumulated);
                    }
                    data.put("startValue", existing.optInt("startValue", totalValue));
                    // level 字段缺失（oldLevel<0 且未升级）时，totalValue 回落兜底记一次升级
                    if (oldLevel < 0 && totalValue < existing.optInt("startValue", totalValue)) {
                        accumulated += 100.0;
                        data.put("growthAccumulated", accumulated);
                        data.put("startValue", totalValue);
                    }
                }
            } else {
                data.put("startValue", totalValue);
                data.put("growthAccumulated", 0.0);
            }
        } catch (Throwable t) {
            Log.err(TAG, "put err:", t);
            return;
        }
        scenes.put(scene, data);
        save();
    }

    /** 百分比归一：兼容服务端 0-1 小数与 0-100 两种口径，负值与超界钳制。 */
    private static double normalizePercent(double p) {
        if (p < 0) {
            return 0.0;
        }
        if (p <= 1.0) {
            return p * 100.0;
        }
        if (p > 100.0) {
            return 100.0;
        }
        return p;
    }

    /** 今日进度原始表：uid → (场景 → {stageText, totalValue, startValue})，供 UI 侧做账号名映射与进度计算。 */
    public static synchronized Map<String, Map<String, JSONObject>> entriesOfToday() {
        load();
        resetIfNewDay();
        Map<String, Map<String, JSONObject>> result = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, JSONObject>> e : PROGRESS.entrySet()) {
            String key = e.getKey();
            int at = key.indexOf('@');
            String uid = at > 0 ? key.substring(0, at) : key;
            result.put(uid, new LinkedHashMap<>(e.getValue()));
        }
        return result;
    }

    /** 跨天重置：只保留今天，删除更早的。 */
    public static synchronized void resetIfNewDay() {
        String today = today();
        boolean changed = false;
        // 必须用迭代器 remove：边遍历边 map.remove 会抛 ConcurrentModificationException
        Iterator<Map.Entry<String, Map<String, JSONObject>>> it = PROGRESS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Map<String, JSONObject>> e = it.next();
            if (!e.getKey().endsWith("@" + today)) {
                changed = true;
                it.remove();
            }
        }
        if (changed) {
            save();
        }
    }
}
