package top.aryun.qqbotlsp.xposed;

import android.app.Activity;
import android.view.View;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;

/** 只依赖 libxposed 现代 API，绝不引用 legacy 类。 */
final class ModernChatHook {

    private ModernChatHook() {
    }

    static void install(XposedInterface xposed, ClassLoader loader) {
        XLog.log("modern loaded pid=" + android.os.Process.myPid()
                + " api=" + xposed.getApiVersion());
        // 尽早装「机器人消息左右侧」hook：QQHook 也是在 Application 阶段装的
        try {
            Object app = QqPacketSender.currentApp();
            if (app instanceof android.content.Context) {
                BotMsgSide.primeFromConfig((android.content.Context) app);
                BotMsgSide.install((android.content.Context) app);
                    try { AioSelfProbe.install(((android.content.Context) app).getClassLoader()); } catch (Throwable ignored) {}
            } else {
                BotMsgSide.install(loader);
            }
        } catch (Throwable t) {
            XLog.log("BotMsgSide early install failed: " + t);
        }
        QqMessageMenuHook.hookMenuItemClicks(loader, true, method -> {
            try {
                xposed.hook(method).intercept(chain -> {
                    QqMessageMenuHook.onMenuItemClicked(chain.getThisObject());
                    return chain.proceed();
                });
            } catch (Throwable t) {
                XLog.log("menu click hook failed: " + t);
            }
        }, null);
        QqMessageMenuHook.install(loader, true, method -> {
            try {
                xposed.hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    if (!(result instanceof java.util.List)) {
                        return result;
                    }
                    java.util.List<Object> list = new java.util.ArrayList<>();
                    for (Object item : (java.util.List<?>) result) {
                        list.add(item);
                    }
                    Object item = QqMessageMenuHook.buildMenuItem(
                            QqMessageMenuHook.resolveMenuType(chain.getThisObject().getClass()
                                    .getClassLoader()), chain.getThisObject(), "机器人撤回",
                            () -> OverlayController.menuRobotRecall(chain.getThisObject()),
                            OverlayController.foreground());
                    if (item != null) {
                        list.add(item);
                    }
                    return list;
                });
            } catch (Throwable t) {
                XLog.log("menu hook failed: " + t);
            }
        }, null, msgItem -> OverlayController.menuRobotRecall(msgItem));
        QqSendInterceptor.hookClassLoader(loader, method -> {
            try {
                xposed.hook(method).intercept(chain -> {
                    if (OverlayController.interceptSend(chain.getArgs().toArray())) {
                        return null;
                    }
                    return chain.proceed();
                });
            } catch (Throwable t) {
                XLog.log("hook sendMsg failed: " + t);
            }
        });
        HttpProbe.install(ModernChatHook.class.getClassLoader(), method -> {
            try {
                xposed.hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    HttpProbe.capture(chain.getThisObject(), result);
                    return result;
                });
            } catch (Throwable t) {
                XLog.log("http probe hook failed: " + t);
            }
        });
        hookReceiver(xposed);
        hookResume(xposed);
        hookDestroy(xposed);
        hookBack(xposed);
        hookClicks(xposed);
        hookLongPress(xposed);
    }

    /**
     * 捕获本机收到的原始事件：QQ 里别的模块/插件把 JSON 打在广播上时，原样存下来。
     * 只收看起来像事件 JSON 的广播，且只取「有 t 且有 d」这种形状，避免把无关广播塞进详细。
     */
    private static void hookReceiver(XposedInterface xposed) {
        try {
            Method method = android.content.BroadcastReceiver.class.getDeclaredMethod(
                    "onReceive", android.content.Context.class, android.content.Intent.class);
            xposed.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Object context = chain.getArg(0);
                    Object intent = chain.getArg(1);
                    if (context instanceof android.content.Context
                            && intent instanceof android.content.Intent) {
                        CapturedEvents.captureIntent((android.content.Context) context,
                                (android.content.Intent) intent);
                    }
                } catch (Throwable ignored) {
                }
                return result;
            });
        } catch (Throwable t) {
            XLog.log("receiver hook failed: " + t);
        }
    }

    private static void hookResume(XposedInterface xposed) {
        try {
            Method method = Activity.class.getDeclaredMethod("onResume");
            xposed.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                Object self = chain.getThisObject();
                if (self instanceof Activity) {
                    OverlayController.onActivityResumed((Activity) self);
                }
                return result;
            });
        } catch (Throwable t) {
            XLog.log("modern hook onResume failed: " + t);
        }
    }

    private static void hookDestroy(XposedInterface xposed) {
        try {
            Method method = Activity.class.getDeclaredMethod("onDestroy");
            xposed.hook(method).intercept(chain -> {
                Object self = chain.getThisObject();
                if (self instanceof Activity) {
                    OverlayController.onActivityDestroyed((Activity) self);
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            XLog.log("modern hook onDestroy failed: " + t);
        }
    }

    private static void hookBack(XposedInterface xposed) {
        try {
            Method method = Activity.class.getDeclaredMethod("onBackPressed");
            xposed.hook(method).intercept(chain -> {
                Object self = chain.getThisObject();
                if (self instanceof Activity
                        && OverlayController.onActivityBack((Activity) self)) {
                    return null;
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            XLog.log("modern hook onBackPressed failed: " + t);
        }
    }

    /** 长按：补装菜单 hook，并在菜单弹出后从屏幕上插一项。 */
    private static void hookLongPress(XposedInterface xposed) {
        try {
            java.lang.reflect.Method method = android.view.View.class
                    .getDeclaredMethod("performLongClick");
            xposed.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                Object self = chain.getThisObject();
                if (self instanceof android.view.View) {
                    QFunMenuHook.poke();
                    MenuItemClassPicker.afterLongPress((android.view.View) self);
                }
                return result;
            });
        } catch (Throwable t) {
            XLog.log("long press hook failed: " + t);
        }
    }

    private static void hookClicks(XposedInterface xposed) {
        try {
            Method method = View.class.getDeclaredMethod("performClick");
            xposed.hook(method).intercept(chain -> {
                Object result = chain.proceed();
                Object self = chain.getThisObject();
                if (self instanceof View) {
                    QqControlHook.observe((View) self);
                }
                return result;
            });
        } catch (Throwable t) {
            XLog.log("modern hook performClick failed: " + t);
        }
    }
}
