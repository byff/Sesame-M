package io.github.byff.sesamey.data.modelFieldExt;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.github.byff.sesamey.data.AccountSwitchConfig;
import io.github.byff.sesamey.data.GlobalConfigField;
import io.github.byff.sesamey.util.Log;
import io.github.byff.sesamey.util.StringUtil;

/**
 * 切号锁定时段（全局配置）。
 * <p>格式「HHMM-HHMM」，如 2200-0600；结束不早于开始视为跨零点（结束+1天）。
 * 留空表示全天都能切。时段外的轮次切号、定时切号与重启恢复都会被拦下，
 * 不会打断正在跑的任务。
 */
public class AccountSwitchLockWindowModelField extends StringModelField
        implements GlobalConfigField {

    public AccountSwitchLockWindowModelField(String code, String name, String value) {
        super(code, name, value);
    }

    @Override
    @JsonIgnore
    public String getConfigValue() {
        return AccountSwitchConfig.getAccountSwitchLockWindow();
    }

    @Override
    @JsonIgnore
    public void setConfigValue(String configValue) {
        if (configValue == null) {
            return;
        }
        try {
            applyGlobalValue(configValue.trim());
        } catch (Throwable t) {
            Log.printStackTrace("AccountSwitchLockWindowModelField#保存切号锁定时段失败", t);
        }
    }

    /**
     * 只更新内存副本，不落盘：公共配置文件的写入只发生在 {@link #applyGlobalValue(Object)}，
     * 避免字段构造时（模型初始化）就把默认值写进文件、覆盖用户设置。
     */
    @Override
    public void setObjectValue(Object objectValue) {
        value = objectValue == null ? "" : String.valueOf(objectValue);
    }

    @Override
    public void applyGlobalValue(Object value) {
        String raw = value == null ? "" : String.valueOf(value).trim();
        if (!StringUtil.isEmpty(raw) && !isValidWindow(raw)) {
            // 非法写法不落盘，保持原值
            Log.record("多账号切换⚠️ 切号锁定时段写法非法（应为 HHMM-HHMM，如 2200-0600），已忽略");
            return;
        }
        AccountSwitchConfig.setAccountSwitchLockWindow(raw);
        this.value = raw;
    }

    /** 校验「HHMM-HHMM」格式：两边都是合法时刻 */
    private static boolean isValidWindow(String window) {
        String[] parts = window.split("-");
        if (parts.length != 2) {
            return false;
        }
        return isValidTime(parts[0].trim()) && isValidTime(parts[1].trim());
    }

    private static boolean isValidTime(String time) {
        if (time.length() != 4) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            if (!Character.isDigit(time.charAt(i))) {
                return false;
            }
        }
        try {
            int hour = Integer.parseInt(time.substring(0, 2));
            int minute = Integer.parseInt(time.substring(2, 4));
            return hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59;
        } catch (Exception e) {
            return false;
        }
    }
}
