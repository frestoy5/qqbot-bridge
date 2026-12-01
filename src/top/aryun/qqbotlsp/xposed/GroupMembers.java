package top.aryun.qqbotlsp.xposed;

import android.content.Context;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import top.aryun.qqbotlsp.data.BotApi;
import top.aryun.qqbotlsp.data.Prefs;

/**
 * 「群内所有人」：通过 QQ 内核拿到当前群成员，再逐个换成机器人视角的 member_openid。
 *
 * 内核接口：IKernelGroupService.getAllMemberList(群号, false, IGroupMemberListCallback)
 * 成员对象：MemberInfo.getUid() / getUin() / getCardName() / getNick()
 */
final class GroupMembers {

    /** 一个成员：显示名 + 能用来 @ 的 openid。 */
    static final class Member {
        final String name;
        final String uid;
        final String openid;

        Member(String name, String uid, String openid) {
            this.name = name;
            this.uid = uid;
            this.openid = openid;
        }

        boolean atable() {
            return openid != null && !openid.isEmpty();
        }
    }

    private GroupMembers() {
    }

    /** 拉当前群成员并解析 openid（能查平台的就查，查不到标记为不可 @）。 */
    static List<Member> load(Context context, boolean resolveOpenid) {
        List<Member> result = new ArrayList<>();
        String peer = QqChatContext.currentPeerId();
        if (peer == null) {
            return result;
        }
        String group = OpenIdDump.boundGroup(context);
        for (Object raw : rawMembers(peer)) {
            String uid = str(invoke(raw, "getUid"));
            String uin = str(invoke(raw, "getUin"));
            String name = str(invoke(raw, "getCardName"));
            if (name.isEmpty()) {
                name = str(invoke(raw, "getNick"));
            }
            if (name.isEmpty()) {
                name = uid.isEmpty() ? uin : uid;
            }
            String openid = null;
            if (group != null) {
                // 1) 内置机器人群收到事件时记下的映射（最可靠，不用请求平台）
                java.util.Map<String, String> indexed =
                        top.aryun.qqbotlsp.data.MsgIdIndex.openids(context);
                openid = indexed.get(group + "|" + uid);
                if (openid == null) {
                    openid = indexed.get(group + "|name|" + name);
                }
                // 2) 之前换过并缓存的
                if (openid == null) {
                    openid = OpenIdCache.get(context, group, uid);
                }
                // 3) 兜底才去问平台
                if (openid == null && resolveOpenid) {
                    openid = lookup(context, group, uid.isEmpty() ? uin : uid);
                }
            }
            result.add(new Member(name, uid, openid));
        }
        result.sort((a, b) -> {
            if (a.atable() != b.atable()) {
                return a.atable() ? -1 : 1;
            }
            return a.name.compareToIgnoreCase(b.name);
        });
        return result;
    }

    private static String lookup(Context context, String group, String uid) {
        try {
            Prefs prefs = new Prefs(context);
            if (prefs.appId().isEmpty() || prefs.appSecret().isEmpty()) {
                return null;
            }
            BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
            String openid = BotApi.userOpenid(token.accessToken, group, uid);
            if (openid != null) {
                OpenIdCache.put(context, group, uid, openid);
            }
            return openid;
        } catch (Throwable t) {
            XLog.log("member openid lookup failed " + uid + ": " + t);
            return null;
        }
    }

    /**
     * 直接用平台接口拿群成员 openid（机器人是群管理员/有权限时可用）。
     *
     * GET /v2/groups/{group_openid}/members 是白名单接口；
     * 普通应用拿不到就返回空，调用方继续走别的路。
     */
    static List<Member> platformMembers(Context context, String group) {
        List<Member> result = new ArrayList<>();
        if (group == null || group.isEmpty()) {
            return result;
        }
        try {
            Prefs prefs = new Prefs(context);
            if (prefs.appId().isEmpty() || prefs.appSecret().isEmpty()) {
                return result;
            }
            BotApi.Token token = BotApi.fetchToken(prefs.appId(), prefs.appSecret());
            java.util.List<BotApi.GroupMember> list = BotApi.groupMembers(token.accessToken, group);
            for (BotApi.GroupMember item : list) {
                OpenIdCache.put(context, group, item.uid, item.openid);
                result.add(new Member(item.nickname.isEmpty() ? item.openid : item.nickname,
                        item.uid, item.openid));
            }
        } catch (Throwable t) {
            XLog.log("platform members failed: " + t);
        }
        return result;
    }

    /** 内核成员列表（保持原始对象）。 */
    static List<Object> rawMembers(String groupUin) {
        List<Object> result = new ArrayList<>();
        if (groupUin == null) {
            return result;
        }
        try {
            Object app = QqPacketSender.currentApp();
            if (app == null) {
                return result;
            }
            ClassLoader loader = app.getClass().getClassLoader();
            Class<?> kernelApi = Class.forName("com.tencent.qqnt.kernel.api.IKernelService",
                    false, loader);
            Object kernel = null;
            for (Method method : app.getClass().getMethods()) {
                if (method.getName().equals("getRuntimeService")
                        && method.getParameterTypes().length == 2) {
                    kernel = method.invoke(app, kernelApi, "");
                    if (kernel != null) {
                        break;
                    }
                }
            }
            Object groupService = kernel == null ? null : invoke(kernel, "getGroupService");
            if (groupService == null) {
                return result;
            }
            long uin = Long.parseLong(groupUin.replaceAll("[^0-9]", ""));
            Method target = null;
            for (Method method : groupService.getClass().getMethods()) {
                if (method.getName().equals("getAllMemberList")
                        && method.getParameterTypes().length == 3) {
                    target = method;
                    break;
                }
            }
            if (target == null) {
                return result;
            }
            final java.util.concurrent.CountDownLatch latch =
                    new java.util.concurrent.CountDownLatch(1);
            Object callback = java.lang.reflect.Proxy.newProxyInstance(
                    target.getParameterTypes()[2].getClassLoader(),
                    new Class<?>[]{target.getParameterTypes()[2]},
                    (proxy, name, args) -> {
                        if ("onResult".equals(name) && args != null && args.length >= 2
                                && args[1] instanceof Iterable) {
                            for (Object member : (Iterable<?>) args[1]) {
                                result.add(member);
                            }
                            latch.countDown();
                        }
                        return null;
                    });
            target.invoke(groupService, uin, false, callback);
            // 回调在别的线程，等它把结果填进来（最多 5 秒）
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Throwable t) {
            XLog.log("members failed: " + t);
        }
        return result;
    }

    private static Object invoke(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
