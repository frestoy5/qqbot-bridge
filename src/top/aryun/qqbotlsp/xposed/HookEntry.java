package top.aryun.qqbotlsp.xposed;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** LSPosed 入口，由 assets/xposed_init 指定。 */
public class HookEntry implements IXposedHookLoadPackage {

    private static final String QQ = "com.tencent.mobileqq";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!QQ.equals(lpparam.packageName)) {
            return;
        }
        try {
            ChatHook.install(lpparam);
        } catch (Throwable t) {
            XposedBridge.log("[QQBotLSP] install failed: " + t);
            XposedBridge.log(t);
        }
    }
}
