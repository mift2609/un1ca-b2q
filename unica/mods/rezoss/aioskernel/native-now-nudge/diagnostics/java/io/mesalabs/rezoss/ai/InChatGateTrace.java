package io.mesalabs.rezoss.ai;

import android.content.Context;
import android.util.Log;
import java.lang.reflect.Field;
import java.util.Map;

/** Temporary diagnostics: no message, title, sender, prompt or credentials. */
public final class InChatGateTrace {
    public static void start(Object handler, Context context, Object session, String pkg) {
        try {
            StringBuilder row = new StringBuilder("start package=").append(pkg)
                    .append(" sessionIdentity=").append(System.identityHashCode(session));
            Class<?> type = handler.getClass();
            for (String name : new String[]{"isKeyboardVisible", "isSmartReplyOn", "isNowNudgeOn", "isNowNudgeFTU"}) {
                Field field = type.getDeclaredField(name); field.setAccessible(true);
                row.append(' ').append(name).append('=').append(field.get(null));
            }
            for (String name : new String[]{"isPackageEnabledMap", "replySentMap", "newMessagesSessionMap"}) {
                Field field = type.getDeclaredField(name); field.setAccessible(true);
                Object value = field.get(null);
                if (value instanceof Map) {
                    Map<?, ?> map = (Map<?, ?>) value;
                    row.append(' ').append(name).append("Count=").append(map.size());
                    if (!"newMessagesSessionMap".equals(name)) {
                        Object flag = map.get("isPackageEnabledMap".equals(name) ? pkg : session);
                        row.append(" flag=").append(flag instanceof Boolean ? flag : "absent");
                    }
                }
            }
            Log.i("RezossInChatGate", row.toString());
        } catch (Throwable unavailable) {
            Log.i("RezossInChatGate", "snapshot unavailable=" + unavailable.getClass().getSimpleName());
        }
    }
    public static void reason(String literal) {
        try { Log.i("RezossInChatGate", literal); } catch (Throwable ignored) { }
    }
}
