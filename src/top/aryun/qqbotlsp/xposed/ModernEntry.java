package top.aryun.qqbotlsp.xposed;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** LSPosed API 100+ 入口；legacy 入口仍保留给旧管理器。 */
public class ModernEntry extends XposedModule {

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        if (!"com.tencent.mobileqq".equals(param.getPackageName())) {
            return;
        }
        try {
            ModernChatHook.install(this, param.getClassLoader());
        } catch (Throwable t) {
            log(android.util.Log.ERROR, "QQBotLSP", "modern install failed", t);
        }
    }
}
