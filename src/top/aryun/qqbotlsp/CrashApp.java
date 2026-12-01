package top.aryun.qqbotlsp;

import android.app.Application;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 把启动崩溃写到应用私有目录，便于用户把日志发回来。 */
public class CrashApp extends Application {

    private static final String TAG = "QQBotLSP";

    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            record(this, error);
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }

    public static void record(android.content.Context context, Throwable error) {
        try {
            StringWriter buffer = new StringWriter();
            PrintWriter writer = new PrintWriter(buffer);
            writer.println("time=" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                    .format(new Date()));
            writer.println("device=" + Build.MANUFACTURER + " " + Build.MODEL
                    + " sdk=" + Build.VERSION.SDK_INT);
            writer.println("package=" + context.getPackageName());
            writer.println();
            error.printStackTrace(writer);
            writer.flush();
            String text = buffer.toString();
            Log.e(TAG, text);

            write(new File(context.getFilesDir(), "crash.txt"), text);
            File external = context.getExternalFilesDir(null);
            if (external != null) {
                write(new File(external, "crash.txt"), text);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void write(File file, String text) {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileWriter writer = new FileWriter(file, false);
            writer.write(text);
            writer.close();
        } catch (Throwable ignored) {
        }
    }
}
