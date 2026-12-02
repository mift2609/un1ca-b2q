/* SPDX-License-Identifier: GPL-3.0-or-later */
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import com.samsung.android.connsource.connector.RequestCancellation;
import com.samsung.android.connsource.direct.scs.vgm.VgmConnData;
import com.samsung.android.lvmcommon.ai.AIDelegate;
import com.samsung.android.lvmmanager.ai.type.GenVideoOptions;
import com.samsung.android.lvmmanager.ai.type.GenVideoRequestContent;
import com.unica.genvideo.RomVideoClient;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual donor callback types; synthetic Samsung outcomes, no network required. */
public final class SamsungRouteSmoke {
    static final class Test {
        final Object owner = new Object();
        final RequestCancellation cancellation = new RequestCancellation();
        final AtomicInteger finished = new AtomicInteger(), callbacks = new AtomicInteger();
        final CountDownLatch done = new CountDownLatch(1);
        volatile AIDelegate.Callback.RESULT_CODE code;
        volatile AIDelegate.ResponseResult result;
        final AIDelegate.Callback samsung;
        Test(VgmConnData data) { this(data,null); }
        Test(VgmConnData data, android.content.Context context) {
            samsung = RomVideoClient.samsungFirst(owner, data, (c, r) -> {
                code = c; result = r; callbacks.incrementAndGet(); done.countDown();
            }, cancellation, finished::incrementAndGet, context);
        }
        void verify(String name, AIDelegate.Callback.RESULT_CODE expected) throws Exception {
            if (!done.await(10, TimeUnit.SECONDS)) throw new AssertionError(name + " callback missing");
            samsung.onResponse(AIDelegate.Callback.RESULT_CODE.ERROR, null);
            if (code != expected || finished.get() != 1 || callbacks.get() != 1)
                throw new AssertionError(name + " code=" + code + " cleanup=" + finished + " callbacks=" + callbacks);
            java.lang.reflect.Field f = RomVideoClient.class.getDeclaredField("ROUTES"); f.setAccessible(true);
            if (((java.util.Map<?, ?>) f.get(null)).containsKey(owner)) throw new AssertionError("Route leaked");
            System.out.println("PASS " + name + " -> " + code + "; callback/cleanup once; route removed");
        }
    }
    public static void main(String[] args) throws Exception {
        android.os.Looper.prepareMainLooper();
        Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        Bitmap image = Bitmap.createBitmap(32,24,Bitmap.Config.ARGB_8888);
        // Use the actual donor content/connection classes without touching media files.
        GenVideoRequestContent content = GenVideoRequestContent.forPreset(Collections.singletonList(image),
                "collage", new GenVideoOptions("9:16", 10), "/data/local/tmp");
        VgmConnData data = (VgmConnData) Class.forName("com.samsung.android.lvmmanager.ai.direct.scs.vgm.GenVideoRequestMaker")
                .getMethod("make", GenVideoRequestContent.class).invoke(null, content);
        AIDelegate.ResponseResult success = new AIDelegate.ResponseResult();
        Test a = new Test(data);
        RomVideoClient.deferredFinish().run();
        if (a.finished.get() != 0) throw new AssertionError("Samsung cleanup ended the whole request early");
        a.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.DONE, success);
        a.verify("Samsung success preserved", AIDelegate.Callback.RESULT_CODE.DONE);
        if (a.result != success) throw new AssertionError("Samsung response replaced");
        Test b = new Test(data);
        b.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.ERROR, null);
        b.verify("disabled fallback preserves Samsung error", AIDelegate.Callback.RESULT_CODE.ERROR);
        Test c = new Test(data);
        c.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.TIMEOUT, null);
        c.verify("disabled fallback preserves Samsung timeout", AIDelegate.Callback.RESULT_CODE.TIMEOUT);
        Test d = new Test(data);
        d.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.CANCEL, null);
        d.verify("Samsung cancel stops chain", AIDelegate.Callback.RESULT_CODE.CANCEL);
        Test e = new Test(data); RomVideoClient.cancel(e.owner);
        e.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.ERROR, null);
        e.verify("cancel during transition stops chain", AIDelegate.Callback.RESULT_CODE.CANCEL);
        Test f = new Test(data); f.cancellation.cancel();
        f.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.DONE, success);
        f.verify("cancelled request suppresses Samsung success", AIDelegate.Callback.RESULT_CODE.CANCEL);
        Test g = new Test(data);
        g.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.DONE, null);
        g.verify("empty Samsung success becomes error when fallback disabled", AIDelegate.Callback.RESULT_CODE.ERROR);

        testEnabled(data);
        System.out.println("ALL SAMSUNG ROUTING CHECKS PASSED; fake bridge only, no generation submitted");
    }
    static final class FakeBridge extends android.content.ContentProvider {
        final AtomicInteger posts=new AtomicInteger(),received=new AtomicInteger();
        public boolean onCreate(){return true;}
        public android.os.Bundle call(String method,String id,android.os.Bundle extras){
            android.os.Bundle out=new android.os.Bundle();
            if("config".equals(method)){out.putBoolean("enabled",true);return out;}
            if("cancel".equals(method))return out;
            if(!"generate".equals(method))throw new AssertionError(method);
            posts.incrementAndGet();
            try {
                android.os.ParcelFileDescriptor in=extras.getParcelable("input"),output=extras.getParcelable("output");
                final android.os.ParcelFileDescriptor read=android.os.ParcelFileDescriptor.dup(in.getFileDescriptor()),write=android.os.ParcelFileDescriptor.dup(output.getFileDescriptor());
                new Thread(()->{
                    try(java.io.InputStream source=new android.os.ParcelFileDescriptor.AutoCloseInputStream(read);
                        java.io.DataOutputStream result=new java.io.DataOutputStream(new android.os.ParcelFileDescriptor.AutoCloseOutputStream(write))){
                        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;
                        while((n=source.read(buffer))!=-1)bytes.write(buffer,0,n);
                        org.json.JSONObject request=new org.json.JSONObject(bytes.toString("UTF-8"));
                        if(!"collage".equals(request.getString("preset"))||request.getInt("seconds")!=5||!"720p".equals(request.getString("resolution")))throw new AssertionError("Gallery mapping changed");
                        received.incrementAndGet();result.writeInt(0);result.writeInt(12);result.write(new byte[]{0,0,0,12,'f','t','y','p',0,0,0,0});result.flush();
                    }catch(Exception e){throw new RuntimeException(e);}
                }).start();
            }catch(java.io.IOException e){throw new RuntimeException(e);}
            out.putBoolean("accepted",true);return out;
        }
        public String getType(android.net.Uri u){return null;}
        public android.database.Cursor query(android.net.Uri u,String[] p,String s,String[] a,String o){return null;}
        public android.net.Uri insert(android.net.Uri u,android.content.ContentValues v){return null;}
        public int update(android.net.Uri u,android.content.ContentValues v,String s,String[] a){return 0;}
        public int delete(android.net.Uri u,String s,String[] a){return 0;}
    }
    static void testEnabled(VgmConnData ignored)throws Exception {
        FakeBridge bridge=new FakeBridge();
        android.content.Context system=(android.content.Context)Class.forName("android.app.ActivityThread").getMethod("getSystemContext").invoke(Class.forName("android.app.ActivityThread").getMethod("currentActivityThread").invoke(null));
        android.content.pm.ProviderInfo info=new android.content.pm.ProviderInfo();info.authority="io.mesalabs.rezoss.qwen.video";info.exported=true;
        bridge.attachInfo(system,info);
        android.content.ContentResolver resolver=android.content.ContentResolver.wrap(bridge);
        android.content.Context workerContext=new android.content.ContextWrapper(null){
            public android.content.Context getApplicationContext(){return this;}
            public android.content.ContentResolver getContentResolver(){return resolver;}
        };
        // Use the donor request maker for data layout, then replace only its transfer.
        android.graphics.Bitmap image=android.graphics.Bitmap.createBitmap(32,24,android.graphics.Bitmap.Config.ARGB_8888);
        GenVideoRequestContent content=GenVideoRequestContent.forPreset(Collections.singletonList(image),"collage",new GenVideoOptions("9:16",5),"/data/local/tmp");
        VgmConnData data=(VgmConnData)Class.forName("com.samsung.android.lvmmanager.ai.direct.scs.vgm.GenVideoRequestMaker").getMethod("make",GenVideoRequestContent.class).invoke(null,content);
        java.lang.reflect.Field transfer=VgmConnData.class.getDeclaredField("transfer");transfer.setAccessible(true);
        AtomicInteger prepared=new AtomicInteger(),saved=new AtomicInteger(),closed=new AtomicInteger();
        transfer.set(data,new VgmConnData.Transfer(){
            public void prepare(Runnable check){check.run();prepared.incrementAndGet();}
            public AIDelegate.ResponseResult receive(java.io.InputStream in){try{if(in.read()!=0)throw new AssertionError("MP4");}catch(Exception e){throw new RuntimeException(e);}saved.incrementAndGet();return new AIDelegate.ResponseResult();}
            public void close(boolean success){if(success)closed.incrementAndGet();}
        });
        Test t=new Test(data,workerContext);
        t.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.ERROR,null);
        t.verify("Samsung error -> configured Omni bridge -> Gallery result",AIDelegate.Callback.RESULT_CODE.DONE);
        if(bridge.posts.get()!=1||bridge.received.get()!=1||prepared.get()!=1||saved.get()!=1||closed.get()!=1)throw new AssertionError("Fallback not delivered exactly once");
        Test ok=new Test(data,workerContext);ok.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.DONE,new AIDelegate.ResponseResult());ok.verify("Samsung success skips enabled Omni bridge",AIDelegate.Callback.RESULT_CODE.DONE);
        Test stop=new Test(data,workerContext);stop.samsung.onResponse(AIDelegate.Callback.RESULT_CODE.CANCEL,null);stop.verify("Samsung cancel skips enabled Omni bridge",AIDelegate.Callback.RESULT_CODE.CANCEL);
        if(bridge.posts.get()!=1)throw new AssertionError("Unexpected fallback POST");
    }
}
