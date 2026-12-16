package io.github.byff.sesamey.util;

import org.json.JSONObject;

import io.github.byff.sesamey.util.idMap.UserIdMap;

import java.io.File;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 庄园饲料收益统计（跨进程共享文件，UI 只读当天）。
 * <p>与 {@link FarmFertilizerStats} 同构：按账号 + 日期记录当日饲料总克数。
 */
public final class FarmFeedStats {

    private static final String TAG = FarmFeedStats.class.getSimpleName();
    private static final String FILE_NAME = "farm_feed_stats.json";

    /** uid@date → 当日饲料总克数 */
    private static final Map<String, Integer> feedGain = new LinkedHashMap<>();

    private FarmFeedStats() {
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
            JSONObject root = new JSONObject(json);
            Iterator<String> it = root.keys();
            while (it.hasNext()) {
                String key = it.next();
                feedGain.put(key, root.getInt(key));
            }
        } catch (Throwable t) {
            Log.err(TAG, "load err:", t);
        }
        resetIfNewDay();
    }

    private static void save() {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, Integer> e : feedGain.entrySet()) {
                root.put(e.getKey(), e.getValue());
            }
            FileUtil.write2File(root.toString(), file());
        } catch (Throwable t) {
            Log.err(TAG, "save err:", t);
        }
    }

    /** 记录一次饲料收益（单位：克）。 */
    public static synchronized void add(int grams) {
        if (grams <= 0) {
            return;
        }
        load();
        resetIfNewDay();
        String uid = UserIdMap.getCurrentUid();
        if (uid == null || uid.isEmpty()) {
            uid = "当前账号";
        }
        String key = uid + "@" + today();
        feedGain.merge(key, grams, Integer::sum);
        save();
    }

    /** 记录一次饲料收益，来源是字符串（庄园答题等接口返回非数字时用）。 */
    public static void add(String gramsText) {
        if (gramsText == null) {
            return;
        }
        try {
            add(Integer.parseInt(gramsText.trim()));
        } catch (NumberFormatException ignored) {
        }
    }

    /** 跨天重置：删除所有非当天的记录。 */
    public static synchronized void resetIfNewDay() {
        String today = today();
        boolean changed = false;
        // 必须用迭代器 remove：边遍历边 map.remove 会抛 ConcurrentModificationException
        Iterator<Map.Entry<String, Integer>> it = feedGain.entrySet().iterator();
        while (it.hasNext()) {
            String key = it.next().getKey();
            int at = key.indexOf('@');
            String day = at >= 0 ? key.substring(at + 1) : "";
            if (!today.equals(day)) {
                changed = true;
                it.remove();
            }
        }
        if (changed) {
            save();
        }
    }

}
