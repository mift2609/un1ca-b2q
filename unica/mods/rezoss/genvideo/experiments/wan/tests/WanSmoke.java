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
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercises the actual donor classes in an isolated app_process; no installation. */
public final class WanSmoke {
    private static void run(String name, Bitmap photo, String directory, int seconds,
            boolean cancelFirst, boolean multiple, AIDelegate.Callback.RESULT_CODE expected) throws Exception {
        GenVideoRequestContent content = GenVideoRequestContent.forPreset(
                multiple ? Arrays.asList(photo, photo) : Collections.singletonList(photo),
                "good_vibes", new GenVideoOptions("16:9", seconds), directory);
        VgmConnData data = (VgmConnData) Class.forName(
                "com.samsung.android.lvmmanager.ai.direct.scs.vgm.GenVideoRequestMaker")
                .getMethod("make", GenVideoRequestContent.class).invoke(null, content);
        RequestCancellation cancellation = new RequestCancellation();
        if (cancelFirst) cancellation.cancel();
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger finished = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();
        final AIDelegate.Callback.RESULT_CODE[] actual = new AIDelegate.Callback.RESULT_CODE[1];
        final boolean[] error = new boolean[1];
        boolean accepted = WanVideoClient.tryStart(new Object(), data, (code, result) -> {
            actual[0] = code;
            error[0] = result != null && result.isError;
            calls.incrementAndGet();
            done.countDown();
        }, cancellation, finished::incrementAndGet);
        if (!accepted || !done.await(150, TimeUnit.SECONDS)) throw new AssertionError(name + " did not finish");
        if (actual[0] != expected || calls.get() != 1 || finished.get() != 1)
            throw new AssertionError(name + " callback=" + actual[0] + " callbacks=" + calls + " finished=" + finished);
        if ((expected == AIDelegate.Callback.RESULT_CODE.ERROR) != error[0])
            throw new AssertionError(name + " incorrect response error flag");
        System.out.println("PASS " + name + " callback=" + actual[0] + " finished=" + finished);
    }

    public static void main(String[] args) throws Exception {
        // Samsung's FileUtils/MediaMetadataRetriever requires a real application
        // context, which a raw shell app_process otherwise lacks. This context
        // exists only inside this temporary test process.
        android.os.Looper.prepareMainLooper();
        Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        Bitmap photo = BitmapFactory.decodeFile(args[0]);
        if (photo == null) throw new AssertionError("Missing test image");
        run("already-cancelled", photo, args[1], 3, true, false, AIDelegate.Callback.RESULT_CODE.CANCEL);
        run("unsupported-duration", photo, args[1], 10, false, false, AIDelegate.Callback.RESULT_CODE.ERROR);
        run("multiple-photos", photo, args[1], 3, false, true, AIDelegate.Callback.RESULT_CODE.ERROR);
        if (args.length > 2 && "live".equals(args[2]))
            run("live-wan-and-donor-output-store", photo, args[1], 3, false, false, AIDelegate.Callback.RESULT_CODE.DONE);
        if (args.length > 3 && "store".equals(args[2])) {
            GenVideoRequestContent content = GenVideoRequestContent.forPreset(
                    Collections.singletonList(photo), "good_vibes", new GenVideoOptions("16:9", 3), args[1]);
            VgmConnData data = (VgmConnData) Class.forName(
                    "com.samsung.android.lvmmanager.ai.direct.scs.vgm.GenVideoRequestMaker")
                    .getMethod("make", GenVideoRequestContent.class).invoke(null, content);
            boolean success = false;
            try {
                data.transfer.prepare(() -> {});
                AIDelegate.ResponseResult result;
                try (java.io.InputStream video = new java.io.FileInputStream(args[3])) {
                    result = data.transfer.receive(video);
                }
                if (result == null || result.isError) throw new AssertionError("MP4 validation failed");
                String path = (String) result.getClass().getField("filePath").get(result);
                System.out.println("PASS donor-output-store file=" + path);
                success = true;
            } finally { data.transfer.close(success); }
        }
        System.out.println("ALL REQUESTED CHECKS PASSED");
    }
}
