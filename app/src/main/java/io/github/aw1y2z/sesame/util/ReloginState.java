package io.github.aw1y2z.sesame.util;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 需要手动重新登录的账号状态（跨进程共享文件）。
 * <p>模块进程（支付宝内）切号遇到 1014 时写入；UI 进程首页读取后红字提醒用户去手动登录。
 * 切号成功（switchTo 返回 true）后清除该账号的标记——用户手动登录一次后，
 * 下次切号成功就说明凭证已恢复，不再提醒。
 */
public final class ReloginState {

    private static final String FILE_NAME = "relogin_accounts.json";

    private ReloginState() {
    }

    public static File file() {
        return new File(FileUtil.MAIN_DIRECTORY_FILE, FILE_NAME);
    }

    /** uid → 首次标记时间（毫秒），保持写入顺序 */
    public static Map<String, Long> read() {
        Map<String, Long> result = new LinkedHashMap<>();
        File file = file();
        if (!file.exists()) {
            return result;
        }
        try {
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
                String uid = item.optString("uid", "");
                if (uid.isEmpty()) {
                    continue;
                }
                result.put(uid, item.optLong("at", 0L));
            }
        } catch (Throwable t) {
            Log.printStackTrace("读取重新登录状态失败", t);
        }
        return result;
    }

    /** 模块侧：标记某账号需要手动登录（1014） */
    public static void markNeedsRelogin(String uid) {
        if (uid == null || uid.isEmpty()) {
            return;
        }
        try {
            Map<String, Long> current = read();
            if (current.containsKey(uid)) {
                return;
            }
            current.put(uid, System.currentTimeMillis());
            write(current);
        } catch (Throwable t) {
            Log.printStackTrace("写入重新登录状态失败", t);
        }
    }

    /** 模块侧：切号成功（凭证已恢复）后清除该账号的标记 */
    public static void clearRelogin(String uid) {
        if (uid == null || uid.isEmpty()) {
            return;
        }
        try {
            Map<String, Long> current = read();
            if (current.remove(uid) != null) {
                write(current);
            }
        } catch (Throwable t) {
            Log.printStackTrace("清除重新登录状态失败", t);
        }
    }

    private static void write(Map<String, Long> accounts) throws org.json.JSONException {
        JSONArray array = new JSONArray();
        for (Map.Entry<String, Long> entry : accounts.entrySet()) {
            JSONObject item = new JSONObject();
            item.put("uid", entry.getKey());
            item.put("at", entry.getValue());
            array.put(item);
        }
        File dir = file().getParentFile();
        if (dir != null && !dir.exists()) {
            dir.mkdirs();
        }
        FileUtil.write2File(array.toString(), file());
    }
}
