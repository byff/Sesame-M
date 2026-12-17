package io.github.byff.sesamey.model.task.antOrchard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

import io.github.byff.sesamey.hook.ApplicationHook;
import io.github.byff.sesamey.mtop.bridge.MtopCaller;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.Status;

/**
 * 芭芭农场「兔子自产肥料」收取：兔子每秒产 0.5g、满 50g 封顶。
 * <p>快照优先取支付宝 RPC 回包里的 selfProduct，缺失时用淘宝 H5 接口补查；
 * 6 点前不动作，每天最多收 {@value #MAX_PER_DAY} 次（成功才计数，失败可重试）。
 * <p>移植自 love（Dragon813/Sesame-Lovesky）OrchardRabbitGain，口径一致。
 */
public final class OrchardRabbitGain {
    private OrchardRabbitGain() {
    }

    private static final String TAG = "OrchardRabbitGain";

    private static final String API_SNAPSHOT = "mtop.tmall.farm.orchard.extra.get";
    private static final String VERSION = "20260721.01";
    private static final String SOURCE = "ch_appcenter__chsub_9patch";
    private static final String REFERER = "https://pages-fast.m.taobao.com/wow/z/hdwk/farm-ssr/tmfarm";

    private static final String FLAG_COUNT = "orchardRabbitGain::count";

    private static final int START_HOUR = 6;
    private static final int MAX_PER_DAY = 8;
    private static final double EPS = 0.01;

    private static String snapshotBody() {
        return "{\"from\":\"entry\",\"requestType\":\"NORMAL\",\"sceneCode\":\"FUGUO\",\"source\":\""
                + SOURCE + "\",\"version\":\"" + VERSION + "\"}";
    }

    /** 快照缺失时的补查（淘宝 H5 通道） */
    private static double[] fetchSnapshot() {
        try {
            String raw = MtopCaller.call(ApplicationHook.getClassLoader(), API_SNAPSHOT, "1.0",
                    snapshotBody(), "{\"referer\":\"" + REFERER + "\"}", "android", false, true, 15000);
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            JSONObject data = new JSONObject(raw).optJSONObject("data");
            if (data == null) {
                return null;
            }
            JSONObject self = data.optJSONObject("selfProduct");
            if (self == null) {
                JSONObject extra = data.optJSONObject("extraData");
                self = extra == null ? null : extra.optJSONObject("selfProduct");
            }
            if (self == null) {
                return null;
            }
            double amount = parseAmount(self);
            int maxAmount = self.optInt("maxAmount", -1);
            return new double[]{amount, maxAmount};
        } catch (Throwable t) {
            Log.i(TAG, "快照补查失败: " + t);
            return null;
        }
    }

    private static double parseAmount(JSONObject self) {
        String raw = self.optString("amount", "");
        if (raw.isEmpty()) {
            return -1;
        }
        try {
            return Double.parseDouble(raw);
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 按本轮快照决定收不收；快照缺失时先补查一次。
     *
     * @param rabbitAmount    本轮快照 selfProduct.amount，&lt;=0 表示缺失
     * @param rabbitMaxAmount 本轮快照 selfProduct.maxAmount
     */
    public static boolean claimIfFull(int rabbitAmount, int rabbitMaxAmount, String userId) {
        try {
            double amount = rabbitAmount;
            int maxAmount = rabbitMaxAmount;
            if (amount <= 0 || maxAmount <= 0) {
                double[] snap = fetchSnapshot();
                if (snap != null) {
                    amount = snap[0];
                    maxAmount = (int) snap[1];
                }
            }
            if (amount >= 0 && maxAmount > 0 && amount + EPS < maxAmount) {
                Log.record("兔子肥料⏭️[未满" + (int) amount + "/" + maxAmount + "g，跳过]");
                return false;
            }
            if (amount <= 0 || maxAmount <= 0) {
                Log.record("兔子肥料⏭️[快照未返回有效克数，跳过]");
                return false;
            }
            if (userId == null || userId.isEmpty()) {
                Log.record("兔子肥料⏭️[未取到用户ID，跳过]");
                return false;
            }
            if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < START_HOUR) {
                Log.record("兔子肥料⏭️[未到" + START_HOUR + "点，跳过]");
                return false;
            }
            int used = Status.getIntFlagToday(FLAG_COUNT);
            if (used >= MAX_PER_DAY) {
                Log.record("兔子肥料⏭️[今日已收" + used + "次，达上限" + MAX_PER_DAY + "次，跳过]");
                return false;
            }

            JSONObject body = new JSONObject();
            try {
                body.put("source", SOURCE);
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
                Log.record("兔子肥料⏭️[响应解析失败，跳过]");
                return false;
            }
            if (!"100000000".equals(jo.optString("code"))
                    && !"0".equals(jo.optString("resultCode", "0"))) {
                Log.record("兔子肥料⏭️[收取失败：" + jo.optString("resultDesc", jo.optString("memo", "")) + "]");
                return false;
            }
            Status.setIntFlagToday(FLAG_COUNT, used + 1);
            Log.farm("兔子肥料✅[已收取" + (int) amount + "g，今日第" + (used + 1) + "次]");
            return true;
        } catch (Throwable t) {
            Log.i(TAG, "claimIfFull err: " + t);
            return false;
        }
    }
}
