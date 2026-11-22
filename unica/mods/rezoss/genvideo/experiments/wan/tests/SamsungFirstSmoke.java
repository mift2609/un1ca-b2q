/* SPDX-License-Identifier: GPL-3.0-or-later */
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import com.samsung.android.connsource.connector.RequestCancellation;
import com.samsung.android.connsource.direct.scs.vgm.VgmConnData;
import com.samsung.android.lvmcommon.ai.AIDelegate;
import com.samsung.android.lvmmanager.ai.type.GenVideoOptions;
import com.samsung.android.lvmmanager.ai.type.GenVideoRequestContent;
import com.unica.genvideo.WanVideoClient;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual donor callback types; synthetic Samsung outcomes, no network required. */
public final class SamsungFirstSmoke {
    static final class Test {
        final Object owner = new Object();
        final RequestCancellation cancellation = new RequestCancellation();
        final AtomicInteger finished = new AtomicInteger(), callbacks = new AtomicInteger();
        final CountDownLatch done = new CountDownLatch(1);
        volatile AIDelegate.Callback.RESULT_CODE code;
        volatile AIDelegate.ResponseResult result;
        final AIDelegate.Callback samsung;
        Test(VgmConnData data) {
            samsung = WanVideoClient.samsungFirst(owner, data, (c, r) -> {
                code = c; result = r; callbacks.incrementAndGet(); done.countDown();
            }, cancellation, finished::incrementAndGet, null);
        }
        void verify(String name, AIDelegate.Callback.RESULT_CODE expected) throws Exception {
            if (!done.await(10, TimeUnit.SECONDS)) throw new AssertionError(name + " callback missing");
            samsung.onResponse(AIDelegate.Callback.RESULT_CODE.ERROR, null);
            if (code != expected || finished.get() != 1 || callbacks.get() != 1)
                throw new AssertionError(name + " code=" + code + " cleanup=" + finished + " callbacks=" + callbacks);
            java.lang.reflect.Field f = WanVideoClient.class.getDeclaredField("ROUTES"); f.setAccessible(true);
            if (((java.util.Map<?, ?>) f.get(null)).containsKey(owner)) throw new AssertionError("Route leaked");
            System.out.println("PASS " + name + " -> " + code + "; callback/cleanup once; route removed");
        }
    }
    public static void main(String[] args) throws Exception {
        android.os.Looper.prepareMainLooper();
        Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        Bitmap image = BitmapFactory.decodeFile(args[0]);
        // 10 seconds is intentionally outside Wan's supported range. A fallback
        // attempt yields a deterministic WAN_BACKEND error without any upload.
        GenVideoRequestContent content = GenVideoRequestContent.forPreset(Collections.singletonList(image),
                "collage", new GenVideoOptions("9:16", 10), args[1]);
        VgmConnData data = (VgmConnData) Class.forName("com.samsung.android.lvmmanager.ai.direct.scs.vgm.GenVideoRequestMaker")
                .getMethod("make", GenVideoRequestContent.class).invoke(null, content);
        AIDelegate.ResponseResult success = new AIDelegate.ResponseResult();
        Test a = new Test(data);
        WanVideoClient.deferredFinish().run();
        if (a.finished.get() != 0) throw new AssertionError("Samsung cleanup ended the whole request early");
        a.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.DONE, success);
        a.verify("Samsung success preserved", AIDelegate.Callback.RESULT_CODE.DONE);
        if (a.result != success) throw new AssertionError("Samsung response replaced");
        Test b = new Test(data);
        b.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.ERROR, null);
        b.verify("Samsung error triggers Wan", AIDelegate.Callback.RESULT_CODE.ERROR);
        if (!"WAN_BACKEND".equals(b.result.getClass().getField("errorCode").get(b.result))) throw new AssertionError("No Wan attempt");
        Test c = new Test(data);
        c.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.TIMEOUT, null);
        c.verify("Samsung timeout triggers Wan", AIDelegate.Callback.RESULT_CODE.ERROR);
        Test d = new Test(data);
        d.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.CANCEL, null);
        d.verify("Samsung cancel stops chain", AIDelegate.Callback.RESULT_CODE.CANCEL);
        Test e = new Test(data); WanVideoClient.cancel(e.owner);
        e.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.ERROR, null);
        e.verify("cancel during transition stops chain", AIDelegate.Callback.RESULT_CODE.CANCEL);
        Test f = new Test(data); f.cancellation.cancel();
        f.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.DONE, success);
        f.verify("cancelled request suppresses Samsung success", AIDelegate.Callback.RESULT_CODE.CANCEL);
        Test g = new Test(data);
        g.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.DONE, null);
        g.verify("empty Samsung success triggers Wan", AIDelegate.Callback.RESULT_CODE.ERROR);
        MethodCheck.verify(content);
        System.out.println("ALL SAMSUNG-FIRST CHECKS PASSED; no generation submitted");
    }
    static class MethodCheck {
        static void verify(GenVideoRequestContent ignored) throws Exception {
            java.lang.reflect.Method method = WanVideoClient.class.getDeclaredMethod("promptFor", GenVideoRequestContent.class);
            method.setAccessible(true);
            java.util.Set<String> prompts = new java.util.HashSet<>();
            for (String style : new String[]{"retro_game","diorama","birthday","good_vibes","snap_cuts","doodle_deco","collage","photo_booth"}) {
                GenVideoRequestContent input = GenVideoRequestContent.forPreset(Collections.emptyList(), style,
                        new GenVideoOptions("9:16", 5), "/data/local/tmp");
                String prompt = (String) method.invoke(null, input);
                if (prompt.length() < 250 || !prompts.add(prompt)) throw new AssertionError("Missing/distinct preset " + style);
            }
            System.out.println("PASS eight distinct detailed preset prompts");
        }
    }
}
