package top.aryun.qqbotlsp.xposed;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 记录每次尝试往二级菜单里加项的结果，方便定位到底断在哪一步。 */
final class MenuProbe {

    private static final String PREFS = "qqbot_overlay";
    private static final String KEY = "menu_probe";
    private static final int MAX = 60;

    private MenuProbe() {
    }

    static void log(Context context, String step, String detail) {
        if (context == null) {
            return;
        }
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray array;
            try {
                array = new JSONArray(prefs.getString(KEY, "[]"));
            } catch (Throwable t) {
                array = new JSONArray();
            }
            array.put(new JSONObject()
                    .put("t", android.text.format.DateFormat.format("HH:mm:ss",
                            System.currentTimeMillis()))
                    .put("step", step)
                    .put("detail", detail == null ? "" : detail));
            while (array.length() > MAX) {
                array.remove(0);
            }
            prefs.edit().putString(KEY, array.toString()).apply();
        } catch (Throwable ignored) {
        }
        XLog.log("probe " + step + ": " + detail);
    }

    static List<String> all(Context context) {
        List<String> lines = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(context
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null) {
                    lines.add(item.optString("t") + "  " + item.optString("step")
                            + "  " + item.optString("detail"));
                }
            }
        } catch (Throwable ignored) {
        }
        return lines;
    }
}
