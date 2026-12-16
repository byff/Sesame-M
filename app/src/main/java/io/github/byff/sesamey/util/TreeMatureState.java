package io.github.byff.sesamey.util;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 果树成熟（可兑换）的账号列表（跨进程共享文件）。
 * <p>模块进程（支付宝内）查询到 {@code plantInfo.canExchange} 后写入；
 * UI 进程首页红字提醒用户去兑换。当日有效：没兑换掉第二天查询时会重新标记。
 */
public final class TreeMatureState {

    private static final String FILE_NAME = "tree_mature.json";

    private TreeMatureState() {
    }

    public static File file() {
        return new File(FileUtil.MAIN_DIRECTORY_FILE, FILE_NAME);
    }

    /** 当日果树已成熟的 uid 列表 */
    public static List<String> readToday() {
        List<String> result = new ArrayList<>();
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
                if (!today.equals(item.optString("date", ""))) {
                    continue;
                }
                String uid = item.optString("uid", "");
                if (!uid.isEmpty()) {
                    result.add(uid);
                }
            }
        } catch (Throwable t) {
            Log.printStackTrace("读取果树成熟状态失败", t);
        }
        return result;
    }

    /** 模块侧：标记某账号当日果树已成熟 */
    public static void mark(String uid) {
        if (uid == null || uid.isEmpty()) {
            return;
        }
        try {
            String today = new SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(new java.util.Date());
            List<String> current = readToday();
            if (!current.contains(uid)) {
                current.add(uid);
            }
            JSONArray array = new JSONArray();
            for (String existing : current) {
                JSONObject item = new JSONObject();
                item.put("uid", existing);
                item.put("date", today);
                array.put(item);
            }
            File dir = file().getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            FileUtil.write2File(array.toString(), file());
        } catch (Throwable t) {
            Log.printStackTrace("写入果树成熟状态失败", t);
        }
    }
}
