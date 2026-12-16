package io.github.byff.sesamey.util;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 施肥风控受限的账号状态（跨进程共享文件）。
 * <p>模块进程（支付宝内）判定施肥触发风控（进度完全不动 / 场景拒绝）后写入；
 * UI 进程首页读取后红字提醒用户。条目带日期，UI 只显示当天的——
 * 当日标记随 status.json 跨天重置自动失效，提醒也一并过期。
 */
public final class SpreadLimitState {

    private static final String FILE_NAME = "spread_limit.json";

    private SpreadLimitState() {
    }

    public static File file() {
        return new File(FileUtil.MAIN_DIRECTORY_FILE, FILE_NAME);
    }

    /** 当日受限：uid → 受限场景列表（保持写入顺序） */
    public static Map<String, List<String>> readToday() {
        Map<String, List<String>> result = new LinkedHashMap<>();
        File file = file();
        if (!file.exists()) {
            return result;
        }
        try {
            String today = new SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(new java.util.Date());
            String json = FileUtil.readFromFile(file);
            if (json == null) {
                return result;
            }
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                // 只认当天条目：跨天的当日标记已被 status.json 重置，提醒随之过期
                if (!today.equals(item.optString("date", ""))) {
                    continue;
                }
                String uid = item.optString("uid", "");
                if (uid.isEmpty()) {
                    continue;
                }
                JSONArray scenes = item.optJSONArray("scenes");
                if (scenes == null) {
                    continue;
                }
                List<String> list = new ArrayList<>();
                for (int j = 0; j < scenes.length(); j++) {
                    String scene = scenes.optString(j, "");
                    if (!scene.isEmpty()) {
                        list.add(scene);
                    }
                }
                if (!list.isEmpty()) {
                    result.put(uid, list);
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace("读取施肥风控状态失败", t);
        }
        return result;
    }

    /** 模块侧：标记某账号某场景当日施肥触发风控 */
    public static void mark(String uid, String scene) {
        if (uid == null || uid.isEmpty() || scene == null || scene.isEmpty()) {
            return;
        }
        try {
            String today = new SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(new java.util.Date());
            File file = file();
            // 读旧结构（uid → 场景列表），整份重建：条目按天过滤后写入，文件不会无限膨胀
            Map<String, List<String>> current = readToday();
            List<String> scenes = current.get(uid);
            if (scenes == null) {
                scenes = new ArrayList<>();
                current.put(uid, scenes);
            }
            if (!scenes.contains(scene)) {
                scenes.add(scene);
            }
            JSONArray array = new JSONArray();
            for (Map.Entry<String, List<String>> entry : current.entrySet()) {
                JSONObject item = new JSONObject();
                item.put("uid", entry.getKey());
                item.put("date", today);
                item.put("scenes", new JSONArray(entry.getValue()));
                array.put(item);
            }
            File dir = file.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            FileUtil.write2File(array.toString(), file);
        } catch (Throwable t) {
            Log.printStackTrace("写入施肥风控状态失败", t);
        }
    }
}
