/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.unica.genvideo;

import android.graphics.Bitmap;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import com.samsung.android.connsource.connector.RequestCancellation;
import com.samsung.android.connsource.direct.scs.vgm.VgmConnData;
import com.samsung.android.lvmcommon.ai.AIDelegate;
import com.samsung.android.lvmmanager.ai.type.GenVideoOptions;
import com.samsung.android.lvmmanager.ai.type.GenVideoRequestContent;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.CancellationException;
import org.json.JSONArray;
import org.json.JSONObject;

/** Samsung-first routing; optional ROM-owned Omni fallback keeps API keys outside Photo Editor. */
public final class RomVideoClient {
    private static final String TAG = "UN1CA_VIDEO";
    private static final android.net.Uri BRIDGE = android.net.Uri.parse("content://io.mesalabs.rezoss.qwen.video");
    private static final long DEADLINE_MS = 600000L;
    private static final ConcurrentHashMap<Object, Job> JOBS = new ConcurrentHashMap<>();
    private static final Semaphore SLOT = new Semaphore(1);
    private static final ConcurrentHashMap<Object, SamsungFirst> ROUTES = new ConcurrentHashMap<>();
    private static final Runnable DEFERRED_FINISH = () -> {};

    private RomVideoClient() {}

    public static AIDelegate.Callback samsungFirst(Object owner, VgmConnData data,
            AIDelegate.Callback callback, RequestCancellation cancellation, Runnable finished, Context context) {
        SamsungFirst route = new SamsungFirst(owner, data, callback, cancellation, finished, context);
        if (ROUTES.putIfAbsent(owner, route) != null)
            throw new IllegalStateException("Generation already active for this client");
        Log.i(TAG, "Samsung-first: starting original Samsung request");
        return route;
    }

    public static Runnable deferredFinish() { return DEFERRED_FINISH; }

    private static final class SamsungFirst implements AIDelegate.Callback {
        final Object owner;
        final VgmConnData data;
        final AIDelegate.Callback callback;
        final RequestCancellation cancellation;
        final Runnable finished;
        final Context context;
        final java.util.concurrent.atomic.AtomicBoolean samsungReturned = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicBoolean delivered = new java.util.concurrent.atomic.AtomicBoolean();
        volatile boolean cancelled;

        SamsungFirst(Object owner, VgmConnData data, AIDelegate.Callback callback,
                RequestCancellation cancellation, Runnable finished, Context context) {
            this.owner = owner; this.data = data; this.callback = callback;
            this.cancellation = cancellation; this.finished = finished;
            this.context = context == null ? null : context.getApplicationContext();
        }

        @Override public void onResponse(AIDelegate.Callback.RESULT_CODE code, AIDelegate.ResponseResult result) {
            if (!samsungReturned.compareAndSet(false, true)) return;
            if (cancelled || cancellation.isCanceled() || code == AIDelegate.Callback.RESULT_CODE.CANCEL) {
                complete(AIDelegate.Callback.RESULT_CODE.CANCEL, null);
            } else if (code == AIDelegate.Callback.RESULT_CODE.DONE && result != null && !result.isError) {
                Log.i(TAG, "Samsung-first: Samsung succeeded; Google Omni not submitted");
                complete(code, result);
            } else if (!backendEnabled(context)) {
                if(code==AIDelegate.Callback.RESULT_CODE.DONE)
                    complete(AIDelegate.Callback.RESULT_CODE.ERROR,
                        AIDelegate.ResponseResult.makeError(AIDelegate.ERROR_TYPE.ERROR_WRONG_RESPONSE,"Samsung returned no valid video","VIDEO_SAMSUNG_RESPONSE"));
                else complete(code, result);
            } else {
                Log.i(TAG, "Samsung-first: Samsung failed (" + code + "); starting one Google Omni fallback");
                if (context != null) new Handler(Looper.getMainLooper()).post(() ->
                        Toast.makeText(context, "Samsung generation failed. Trying Google Omni…", Toast.LENGTH_SHORT).show());
                try {
                    if (!tryStart(owner, data, this::complete, cancellation, DEFERRED_FINISH, context))
                        complete(code, result);
                    if (cancelled) RomVideoClient.cancel(owner);
                } catch (RuntimeException error) {
                    complete(AIDelegate.Callback.RESULT_CODE.ERROR,
                            AIDelegate.ResponseResult.makeError(AIDelegate.ERROR_TYPE.ERROR_WRONG_RESPONSE,
                                    "Cannot start Google Omni fallback", "VIDEO_START"));
                }
            }
        }

        void complete(AIDelegate.Callback.RESULT_CODE code, AIDelegate.ResponseResult result) {
            if (!delivered.compareAndSet(false, true)) return;
            ROUTES.remove(owner, this);
            if (cancelled || cancellation.isCanceled()) {
                code = AIDelegate.Callback.RESULT_CODE.CANCEL;
                result = null;
            }
            try { finished.run(); }
            finally { callback.onResponse(code, result); }
        }
    }

    public static boolean tryStart(Object owner, VgmConnData data,
            AIDelegate.Callback callback, RequestCancellation cancellation, Runnable finished) {
        return tryStart(owner, data, callback, cancellation, finished, null);
    }

    public static boolean tryStart(Object owner, VgmConnData data,
            AIDelegate.Callback callback, RequestCancellation cancellation, Runnable finished, Context context) {
        if (!(data.getRequestContent() instanceof GenVideoRequestContent)) return false;
        Job job = new Job(owner, data, callback, cancellation, finished, context);
        if (JOBS.putIfAbsent(owner, job) != null) {
            throw new IllegalStateException("Google Omni request already active for this client");
        }
        new Thread(job, "UN1CA-Google Omni-request").start();
        return true;
    }

    public static void cancel(Object owner) {
        SamsungFirst route = ROUTES.get(owner);
        if (route != null) route.cancelled = true;
        Job job = JOBS.get(owner);
        if (job != null) job.cancel();
    }

    static boolean backendEnabled(Context context) {
        if(context==null)return false;
        try {
            android.os.Bundle config=context.getContentResolver().call(BRIDGE,"config",null,null);
            return config!=null&&config.getBoolean("enabled",false);
        }catch(RuntimeException unavailable){Log.i(TAG,"Video fallback unavailable or disabled");return false;}
    }

    private static String imageFor(Bitmap input) throws IOException {
        if(input==null||input.isRecycled())throw new IllegalArgumentException("Invalid reference photo");
        Bitmap readable=input,scaled=null;
        try {
            if(input.getConfig()==Bitmap.Config.HARDWARE){readable=input.copy(Bitmap.Config.ARGB_8888,false);if(readable==null)throw new IOException("Cannot read photo");}
            double scale=Math.min(1.0,1280.0/Math.max(readable.getWidth(),readable.getHeight()));
            scaled=Bitmap.createScaledBitmap(readable,Math.max(1,(int)Math.round(readable.getWidth()*scale)),Math.max(1,(int)Math.round(readable.getHeight()*scale)),true);
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            if(!scaled.compress(Bitmap.CompressFormat.JPEG,92,bytes)||bytes.size()>2*1024*1024)throw new IOException("Reference photo exceeds video limit");
            return Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP);
        }finally{if(scaled!=null&&scaled!=readable&&scaled!=input)scaled.recycle();if(readable!=input)readable.recycle();}
    }

    private static final class Job implements Runnable {
        final Object owner;final VgmConnData data;final AIDelegate.Callback callback;
        final RequestCancellation cancellation;final Runnable finished;final Context context;
        final String id=java.util.UUID.randomUUID().toString();
        final Runnable cancelAction=this::cancel,check=this::checkActive;
        volatile boolean cancelled,terminal;volatile java.io.Closeable input,output;
        long deadline;
        Job(Object owner,VgmConnData data,AIDelegate.Callback callback,RequestCancellation cancellation,Runnable finished,Context context){
            this.owner=owner;this.data=data;this.callback=callback;this.cancellation=cancellation;this.finished=finished;this.context=context==null?null:context.getApplicationContext();
        }
        void close(java.io.Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
        void cancel(){
            if(terminal)return;cancelled=true;close(input);close(output);
            if(context!=null)new Thread(()->{try{context.getContentResolver().call(BRIDGE,"cancel",id,null);}catch(RuntimeException ignored){}},"UN1CA-Video-cancel").start();
        }
        void checkActive(){if(cancelled||cancellation.isCanceled())throw new CancellationException();if(SystemClock.elapsedRealtime()>=deadline)throw new DeadlineException();}
        @Override public void run(){
            AIDelegate.ResponseResult result=null;AIDelegate.Callback.RESULT_CODE code=AIDelegate.Callback.RESULT_CODE.ERROR;
            boolean slot=false,stored=false;deadline=SystemClock.elapsedRealtime()+DEADLINE_MS;
            Thread watchdog=new Thread(()->{while(!terminal){try{Thread.sleep(250);}catch(InterruptedException e){return;}if(SystemClock.elapsedRealtime()>=deadline){cancel();return;}}},"UN1CA-Video-deadline");
            watchdog.start();cancellation.attach(cancelAction);
            try {
                checkActive();if(!backendEnabled(context))throw new IOException("Enable Google Omni fallback in AI backend settings");
                slot=SLOT.tryAcquire();if(!slot)throw new IOException("Another video generation is running");
                GenVideoRequestContent content=(GenVideoRequestContent)data.getRequestContent();
                List<Bitmap> images=content.getImages();if(images==null||images.isEmpty()||images.size()>6)throw new IllegalArgumentException("Omni supports 1 to 6 photos");
                JSONArray refs=new JSONArray();for(Bitmap photo:images){checkActive();refs.put(imageFor(photo));}
                GenVideoOptions options=content.getOptions();int seconds=options.getDurationSeconds()==null?5:options.getDurationSeconds();
                seconds=ApiVideoOptions.seconds(context,content.getStyle(),seconds);
                JSONObject request=new JSONObject().put("images",refs).put("mode",content.getMode().name())
                    .put("preset",content.getStyle()==null?"":content.getStyle()).put("prompt",content.getPrompt()==null?"":content.getPrompt())
                    .put("seconds",seconds).put("aspect",options.getAspectRatio()).put("resolution",ApiVideoOptions.resolution(context,options.getResolution()));
                byte[] body=request.toString().getBytes(StandardCharsets.UTF_8);checkActive();data.transfer.prepare(check);
                android.os.ParcelFileDescriptor[] in=android.os.ParcelFileDescriptor.createPipe(),out=android.os.ParcelFileDescriptor.createPipe();
                try {
                    android.os.Bundle args=new android.os.Bundle();args.putParcelable("input",in[0]);args.putParcelable("output",out[1]);
                    java.io.DataInputStream response=new java.io.DataInputStream(new android.os.ParcelFileDescriptor.AutoCloseInputStream(out[0]));input=response;
                    java.io.OutputStream writer=new android.os.ParcelFileDescriptor.AutoCloseOutputStream(in[1]);output=writer;
                    android.os.Bundle accepted=context.getContentResolver().call(BRIDGE,"generate",id,args);
                    close(in[0]);close(out[1]);if(accepted==null||!accepted.getBoolean("accepted"))throw new IOException("Video backend did not accept request");
                    checkActive();writer.write(body);writer.close();output=null;
                    int status=response.readInt();if(status!=0)throw new IOException(response.readUTF());
                    int length=response.readInt();if(length<12||length>96*1024*1024)throw new IOException("Invalid video length");
                    byte[] bytes=new byte[length];response.readFully(bytes);checkActive();
                    if(bytes[4]!='f'||bytes[5]!='t'||bytes[6]!='y'||bytes[7]!='p')throw new IOException("Invalid MP4 response");
                    try(ByteArrayInputStream video=new ByteArrayInputStream(bytes)){result=data.transfer.receive(video);}
                    checkActive();data.transfer.close(true);stored=true;code=AIDelegate.Callback.RESULT_CODE.DONE;
                    Log.i(TAG,"Google Omni fallback returned MP4 to Photo Editor");
                }finally{for(android.os.ParcelFileDescriptor fd:in)close(fd);for(android.os.ParcelFileDescriptor fd:out)close(fd);}
            }catch(Exception failure){
                if(SystemClock.elapsedRealtime()>=deadline){code=AIDelegate.Callback.RESULT_CODE.TIMEOUT;result=AIDelegate.ResponseResult.makeError(AIDelegate.ERROR_TYPE.ERROR_TIMEOUT,"Google video timed out; remote work may continue","VIDEO_TIMEOUT");}
                else if(cancelled||cancellation.isCanceled()||failure instanceof CancellationException)code=AIDelegate.Callback.RESULT_CODE.CANCEL;
                else {
                    String message=failure instanceof IOException||failure instanceof IllegalArgumentException?failure.getMessage():"Google video backend unavailable";
                    if(message==null)message="Google video backend unavailable";
                    result=AIDelegate.ResponseResult.makeError(AIDelegate.ERROR_TYPE.ERROR_WRONG_RESPONSE,message,"VIDEO_BACKEND");
                    Log.e(TAG,message);final String visible=message;
                    if(context!=null)new Handler(Looper.getMainLooper()).post(()->{
                        try {
                            context.startActivity(new android.content.Intent()
                                .setClassName("io.mesalabs.rezoss.qwen","io.mesalabs.rezoss.qwen.VideoErrorActivity")
                                .putExtra("message",visible).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                        }catch(RuntimeException error){Log.e(TAG,"Cannot display video error dialog",error);}
                    });
                }
            }finally{
                terminal=true;watchdog.interrupt();close(input);close(output);
                if(!stored){try{data.transfer.close(false);}catch(Exception ignored){}try{context.getContentResolver().call(BRIDGE,"cancel",id,null);}catch(Exception ignored){}}
                cancellation.detach(cancelAction);JOBS.remove(owner,this);if(slot)SLOT.release();try{finished.run();}catch(RuntimeException cleanup){Log.e(TAG,"Video cleanup failed");}
            }
            callback.onResponse(code,result);
        }
    }
    private static final class DeadlineException extends RuntimeException {}
}
