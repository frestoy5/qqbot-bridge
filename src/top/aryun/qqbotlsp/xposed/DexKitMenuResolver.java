package top.aryun.qqbotlsp.xposed;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.ClassDataList;

/**
 * 用 DexKit 从 QQ 的 dex 里找混淆过的菜单基类。
 *
 * 特征串取自 HeyMod：`QQCustomMenuItem{title=` 是 AbstractQQCustomMenuItem.toString()
 * 里的拼接字符串，版本间相当稳定。找不到就返回 null，不影响其它功能。
 */
final class DexKitMenuResolver {

    private static final String MARKER = "QQCustomMenuItem{title=";

    private DexKitMenuResolver() {
    }

    static Class<?> search(ClassLoader loader) throws Exception {
        return searchByString(loader, MARKER, "com.tencent.qqnt");
    }

    /** 按任意特征串搜类；QFun 用的是 `CopyMenuItem`。 */
    static Class<?> searchByString(ClassLoader loader, String marker) throws Exception {
        return searchByString(loader, marker, null);
    }

    static Class<?> searchByString(ClassLoader loader, String marker, String pkg)
            throws Exception {
        loadNative();
        String apkPath = apkPath();
        if (apkPath == null) {
            return null;
        }
        try (DexKitBridge bridge = DexKitBridge.Companion.create(apkPath)) {
            FindClass query = FindClass.create()
                    .matcher(ClassMatcher.create().usingStrings(marker));
            if (pkg != null) {
                query = query.searchPackages(pkg);
            }
            ClassDataList list = bridge.findClass(query);
            XLog.log("dexkit: 命中 " + list.size());
            for (ClassData data : list) {
                try {
                    Class<?> type = data.getInstance(loader);
                    // 菜单项不是抽象类；基类才是。这里两种都接受，调用方自己判断。
                    return type;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static void loadNative() {
        try {
            System.loadLibrary("dexkit");
            return;
        } catch (Throwable ignored) {
        }
        try {
            android.app.Application app = currentApplication();
            if (app == null) {
                return;
            }
            String apk = app.getPackageManager().getApplicationInfo(app.getPackageName(), 0).sourceDir;
            java.util.zip.ZipFile zip = new java.util.zip.ZipFile(apk);
            java.util.zip.ZipEntry entry = null;
            for (java.util.zip.ZipEntry candidate : java.util.Collections.list(zip.entries())) {
                if (candidate.getName().endsWith("/libdexkit.so")) {
                    entry = candidate;
                    break;
                }
            }
            if (entry == null) {
                zip.close();
                return;
            }
            java.io.File out = new java.io.File(app.getCacheDir(), "libdexkit.so");
            java.io.InputStream in = zip.getInputStream(entry);
            java.io.FileOutputStream stream = new java.io.FileOutputStream(out);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                stream.write(buffer, 0, read);
            }
            in.close();
            stream.close();
            zip.close();
            System.load(out.getAbsolutePath());
        } catch (Throwable t) {
            XLog.log("dexkit native 加载失败 " + t);
        }
    }

    private static android.app.Application currentApplication() {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object current = thread.getMethod("currentApplication").invoke(null);
            return (android.app.Application) current;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String apkPath() {
        try {
            android.app.Application app = currentApplication();
            return app == null ? null
                    : app.getPackageManager().getApplicationInfo(app.getPackageName(), 0).sourceDir;
        } catch (Throwable t) {
            return null;
        }
    }
}
