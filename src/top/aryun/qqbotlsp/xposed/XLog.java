package top.aryun.qqbotlsp.xposed;

import android.util.Log;

/** 两个入口共用的日志，避免公共类直接引用 XposedBridge。 */
final class XLog {
    private static final String TAG = "QQBotLSP";

    private XLog() {
    }

    static void log(String message) {
        Log.i(TAG, message);
    }
}
