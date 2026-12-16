package io.github.byff.sesamey.util;

import android.content.Context;
import android.widget.Toast;


public class ToastUtil {

    public static void show(Context context, int resId) {
        show(context, context.getText(resId));
    }

    public static void show(Context context, CharSequence text) {
        Toast toast = Toast.makeText(context, text, Toast.LENGTH_SHORT);
        show(toast);
    }

    private static void show(Toast toast) {
        toast.setGravity(toast.getGravity(), toast.getXOffset(), io.github.byff.sesamey.data.AppConfig.INSTANCE.getToastOffsetY());
        toast.show();
    }
}
