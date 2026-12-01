package top.aryun.qqbotlsp.data;

/** QQ 进程与模块 App 之间的最小接口约定，故意只依赖字符串。 */
public final class RelayContract {
    public static final String AUTHORITY = "top.aryun.qqbotlsp.images";
    public static final String URI = "content://" + AUTHORITY;
    public static final String METHOD_RECOGNIZE = "recognize";
    public static final String METHOD_SEND = "send";
    public static final String METHOD_STATUS = "status";

    private RelayContract() {
    }
}
