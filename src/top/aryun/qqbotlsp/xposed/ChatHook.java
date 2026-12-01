package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.view.View;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** 旧版 LSPosed / Xposed 入口，只依赖 legacy API。 */
final class ChatHook {

    private ChatHook() {
    }

    static void install(XC_LoadPackage.LoadPackageParam lpparam) {
        log("legacy loaded in " + lpparam.processName + ", pid=" + android.os.Process.myPid());
        HttpProbe.install(lpparam.classLoader, method -> {
            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        HttpProbe.capture(param.thisObject, param.getResult());
                    }
                });
            } catch (Throwable t) {
                log("http probe hook failed: " + t);
            }
        });
        try {
            XposedBridge.hookAllMethods(android.content.BroadcastReceiver.class, "onReceive",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                if (param.args.length > 1
                                        && param.args[0] instanceof android.content.Context
                                        && param.args[1] instanceof android.content.Intent) {
                                    CapturedEvents.captureIntent(
                                            (android.content.Context) param.args[0],
                                            (android.content.Intent) param.args[1]);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
        } catch (Throwable t) {
            log("receiver hook failed: " + t);
        }
        QqMessageMenuHook.hookMenuItemClicks(lpparam.classLoader, false, null,
                (method, handler) -> hookExecutable(method, handler));
        QqMessageMenuHook.install(lpparam.classLoader, false, null,
                (method, handler) -> hookExecutable(method, handler),
                msgItem -> OverlayController.menuRobotRecall(msgItem));
        try {
            // 尽早装「机器人消息左右侧」hook
            try {
                Object app = QqPacketSender.currentApp();
                if (app instanceof android.content.Context) {
                    BotMsgSide.primeFromConfig((android.content.Context) app);
                    BotMsgSide.install((android.content.Context) app);
                    try { AioSelfProbe.install(((android.content.Context) app).getClassLoader()); } catch (Throwable ignored) {}
                } else {
                    // currentApp 为空时无法装，等打开悬浮窗再装
                }
            } catch (Throwable t) {
                XLog.log("BotMsgSide early install failed: " + t);
            }
            XposedBridge.hookAllMethods(android.app.Activity.class, "onActivityResult",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                MultiSend.onActivityResult((Integer) param.args[0],
                                        (Integer) param.args[1],
                                        (android.content.Intent) param.args[2]);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            XposedBridge.hookAllMethods(View.class, "performLongClick", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object self = param.thisObject;
                    if (self instanceof View) {
                        try {
                            QFunMenuHook.poke();
                            MenuItemClassPicker.afterLongPress((View) self);
                        } catch (Throwable t) {
                            log("long press handler failed: " + t);
                        }
                    }
                }
            });
        } catch (Throwable t) {
            log("long press hook failed: " + t);
        }
        QqSendInterceptor.hookClassLoader(lpparam.classLoader, method ->
                hookExecutable(method, chain -> {
                    // 接管时 chain 不被调用：原方法不会执行，消息不会以用户身份发出。
                    if (OverlayController.interceptSend(chain.argArray())) {
                        return chain.proceed();
                    }
                    return TAKEN;
                }));
        try {
            XposedBridge.hookAllMethods(Activity.class, "onResume", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    OverlayController.onActivityResumed((Activity) param.thisObject);
                }
            });
        } catch (Throwable t) {
            log("legacy hook onResume failed: " + t);
        }
        try {
            XposedBridge.hookAllMethods(Activity.class, "onDestroy", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    OverlayController.onActivityDestroyed((Activity) param.thisObject);
                }
            });
        } catch (Throwable t) {
            log("legacy hook onDestroy failed: " + t);
        }
        try {
            XposedBridge.hookAllMethods(Activity.class, "onBackPressed", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (OverlayController.onActivityBack((Activity) param.thisObject)) {
                        param.setResult(null);
                    }
                }
            });
        } catch (Throwable t) {
            log("legacy hook onBackPressed failed: " + t);
        }
        try {
            XposedBridge.hookAllMethods(View.class, "performClick", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object self = param.thisObject;
                    if (self instanceof View) {
                        QqControlHook.observe((View) self);
                    }
                }
            });
        } catch (Throwable t) {
            log("legacy hook performClick failed: " + t);
        }
    }

    /** 通用 hook：handler 返回 [TAKEN] 表示已接管，原方法不再执行。 */
    private static final Object TAKEN = new Object();

    static void hookExecutable(Executable executable, OverlayController.Handler handler) {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                final Object[] args = param.args;
                OverlayController.setHookedThis(param.thisObject);
                OverlayController.Chain chain = new OverlayController.Chain() {
                    @Override
                    public Object[] argArray() {
                        return args;
                    }

                    @Override
                    public Object getThisObject() {
                        return args == null ? null
                                : OverlayController.currentHookedThis();
                    }

                    @Override
                    public void setHolder(Object[] holder) {
                        if (holder != null && holder.length > 0) {
                            holder[0] = param.thisObject;
                        }
                    }

                    @Override
                    public Object proceed() {
                        return TAKEN;
                    }
                };
                Object result = handler.handle(chain);
                if (result == TAKEN) {
                    param.setResult(null);
                }
            }
        };
        try {
            XposedBridge.hookMethod(executable, hook);
        } catch (Throwable t) {
            log("hookExecutable failed: " + t);
        }
    }

    private static void log(String message) {
        XposedBridge.log("[QQBotLSP] " + message);
    }
}
