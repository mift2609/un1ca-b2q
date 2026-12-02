// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/** Key-owning video bridge. Large images/videos use pipes, never Binder byte arrays. */
public final class VideoProvider extends ContentProvider {
    private static final String PHOTO="com.sec.android.mimage.photoretouching";
    private static final ConcurrentHashMap<String,Job> JOBS=new ConcurrentHashMap<>();
    private static final AtomicBoolean SLOT=new AtomicBoolean();
    static void cancelAll(){for(Job job:JOBS.values())job.cancel();}
    static Job findJob(String id){return id==null?null:JOBS.get(id);}
    @Override public boolean onCreate(){return true;}
    private void authorize(){
        try {
            PackageManager pm=getContext().getPackageManager();
            int caller=Binder.getCallingUid();
            if(caller!=pm.getApplicationInfo(PHOTO,0).uid
                    ||pm.checkSignatures(caller,getContext().getApplicationInfo().uid)!=PackageManager.SIGNATURE_MATCH)
                throw new SecurityException("Photo Editor signature/UID required");
        }catch(PackageManager.NameNotFoundException e){throw new SecurityException("Photo Editor unavailable");}
    }
    @Override public Bundle call(String method,String arg,Bundle extras){
        authorize();Bundle out=new Bundle();
        if("config".equals(method)){
            out.putBoolean("enabled",VideoSettingsStore.enabled(getContext())&&VideoSettingsStore.hasKey(getContext()));
            out.putString("model",VideoSettingsStore.model(getContext()));return out;
        }
        if(arg==null||!arg.matches("[a-f0-9-]{36}"))throw new IllegalArgumentException("Invalid request ID");
        if("cancel".equals(method)){Job job=JOBS.get(arg);if(job!=null)job.cancel();return out;}
        if(!"generate".equals(method)||extras==null)throw new IllegalArgumentException("Unknown video request");
        if(!VideoSettingsStore.enabled(getContext()))throw new IllegalStateException("Video fallback is disabled");
        if(!SLOT.compareAndSet(false,true))throw new IllegalStateException("Another video generation is running");
        ParcelFileDescriptor input=null,output=null;
        try {
            ParcelFileDescriptor receivedIn=extras.getParcelable("input"),receivedOut=extras.getParcelable("output");
            if(receivedIn==null||receivedOut==null)throw new IOException("Missing video pipes");
            try {
                input=ParcelFileDescriptor.dup(receivedIn.getFileDescriptor());
                output=ParcelFileDescriptor.dup(receivedOut.getFileDescriptor());
            } finally { close(receivedIn); close(receivedOut); }
            Job job=new Job(arg,input,output);JOBS.put(arg,job);
            getContext().startForegroundService(new android.content.Intent(getContext(),VideoGenerationService.class)
                    .putExtra("job",arg));
            out.putBoolean("accepted",true);return out;
        }catch(Exception e){JOBS.remove(arg);close(input);close(output);SLOT.set(false);throw new IllegalStateException("Cannot start video foreground service");}
    }
    static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    final class Job implements Runnable {
        final String id;final ParcelFileDescriptor input,output;
        volatile HttpURLConnection connection;volatile boolean cancelled;long deadline;
        final AtomicBoolean started=new AtomicBoolean();
        String diagnosticKey="",diagnosticPrompt="",stage="prepare";
        String safe(String value){
            if(value==null)return "";
            if(!diagnosticKey.isEmpty())value=value.replace(diagnosticKey,"[key redacted]");
            if(!diagnosticPrompt.isEmpty())value=value.replace(diagnosticPrompt,"[prompt redacted]");
            value=value.replaceAll("https?://[^\\s]+","[URL redacted]")
                .replaceAll("[A-Za-z0-9_+/=-]{48,}","[data redacted]").replaceAll("[\\r\\n\\t]+"," ");
            return value.substring(0,Math.min(350,value.length()));
        }
        String providerError(JSONObject reply){
            Object error=reply.opt("error");
            if(error instanceof JSONObject)return safe(((JSONObject)error).optString("message"));
            return error instanceof String?safe((String)error):"";
        }
        Job(String id,ParcelFileDescriptor input,ParcelFileDescriptor output){this.id=id;this.input=input;this.output=output;}
        void cancel(){cancelled=true;close(input);close(output);HttpURLConnection c=connection;if(c!=null)new Thread(c::disconnect,"UN1CA-Omni-cancel").start();}
        void check()throws IOException{if(cancelled||!VideoSettingsStore.enabled(getContext()))throw new IOException("Video generation cancelled");if(SystemClock.elapsedRealtime()>deadline)throw new IOException("Video generation timed out; remote work may continue");}
        byte[] read(InputStream in,int limit)throws IOException{
            try(InputStream source=in;ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buffer=new byte[16384];int n;
                while((n=source.read(buffer))!=-1){check();if(bytes.size()+n>limit)throw new IOException("Video response exceeds limit");bytes.write(buffer,0,n);}return bytes.toByteArray();
            }
        }
        HttpURLConnection open(String url,String key,boolean google)throws Exception {
            check();HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();connection=c;
            int remaining=(int)Math.max(1L,Math.min(Integer.MAX_VALUE,deadline-SystemClock.elapsedRealtime()));
            c.setConnectTimeout(Math.min(20000,remaining));c.setReadTimeout(Math.min(google?120000:30000,remaining));c.setInstanceFollowRedirects(false);
            c.setRequestProperty(google?"x-goog-api-key":"Authorization",google?key:"Bearer "+key);
            return c;
        }
        JSONObject json(String url,String key,boolean google,JSONObject body)throws Exception {
            diagnosticKey=key;
            stage=body==null?"poll":"submit";
            HttpURLConnection c=open(url,key,google);
            try {
                if(body!=null){
                    c.setRequestMethod("POST");c.setRequestProperty("Content-Type","application/json");c.setDoOutput(true);
                    byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);c.setFixedLengthStreamingMode(bytes.length);
                    try(OutputStream stream=c.getOutputStream()){stream.write(bytes);}
                }
                int status=c.getResponseCode();check();
                if(status<200||status>=300){
                    String detail="";
                    try{
                        InputStream error=c.getErrorStream();
                        if(error!=null){
                            byte[] bytes=new byte[16384];int count=error.read(bytes);error.close();
                            if(count>0)detail=providerError(new JSONObject(new String(bytes,0,count,StandardCharsets.UTF_8)));
                        }
                    }catch(Exception ignored){}
                    throw new IOException(stage+" HTTP "+status+(detail.isEmpty()?"":": "+detail));
                }
                return new JSONObject(new String(read(c.getInputStream(),google?128*1024*1024:1024*1024),StandardCharsets.UTF_8));
            }finally{c.disconnect();}
        }
        void pollDelay()throws Exception {
            for(int i=0;i<50;i++){check();Thread.sleep(100);}
            check();
        }
        JSONObject awaitGoogle(JSONObject reply,String endpoint,String key)throws Exception {
            if("completed".equals(reply.optString("status")))return reply;
            String interaction=reply.optString("id");
            if(!interaction.matches("[A-Za-z0-9_-]{1,2048}"))
                throw new IOException("Google returned an invalid interaction ID; remote work may continue");
            // Build a same-origin URL; never send credentials to a returned URL.
            String poll=endpoint.replaceAll("/+$","")+"/"+interaction;
            while(true) {
                check();
                String status=reply.optString("status");
                if("completed".equals(status))return reply;
                if("failed".equals(status)||"cancelled".equals(status))
                    throw new IOException("Google poll status="+safe(status)+": "+providerError(reply));
                if(!"in_progress".equals(status)&&!"queued".equals(status))
                    throw new IOException("Google poll status="+safe(status)+"; remote work may continue");
                pollDelay();
                // Retry only safe GET transport failures, never the generation POST.
                for(int attempt=0;;attempt++) {
                    try {
                        JSONObject next=json(poll,key,true,null);
                        if(!interaction.equals(next.optString("id")))
                            throw new IOException("Google returned a mismatched interaction ID");
                        reply=next;break;
                    }catch(java.net.SocketException|java.net.SocketTimeoutException transport) {
                        check();
                        if(attempt>=2)throw new IOException("Google polling connection failed; remote work may continue");
                        pollDelay();
                    }
                }
            }
        }
        @Override public void run(){
            deadline=SystemClock.elapsedRealtime()+600000L;
            try(DataOutputStream result=new DataOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(output))){
                try {
                    check();JSONObject request=new JSONObject(new String(read(new ParcelFileDescriptor.AutoCloseInputStream(input),24*1024*1024),StandardCharsets.UTF_8));
                    boolean google;String endpoint,model,key;
                    synchronized(VideoSettingsStore.class) {
                        google="google".equals(VideoSettingsStore.provider(getContext()));
                        endpoint=VideoSettingsStore.endpoint(getContext());model=VideoSettingsStore.model(getContext());
                        key=VideoSettingsStore.key(getContext());
                    }
                    check();
                    // UI accepts the shared Google/OpenRouter default; direct Google uses its bare ID.
                    if(google&&model.startsWith("google/"))model=model.substring("google/".length());
                    JSONObject body=google?OmniVideoRequest.build(request).put("model",model):OmniVideoRequest.routed(request,model);
                    diagnosticPrompt=google?body.getJSONArray("input").getJSONObject(body.getJSONArray("input").length()-1).getString("text"):body.getString("prompt");
                    // Exactly one generation POST; GET polling never resubmits paid work.
                    JSONObject reply=json(endpoint,key,google,body);
                    byte[] video;
                    if(google)video=Base64.decode(OmniVideoRequest.video(awaitGoogle(reply,endpoint,key)),Base64.DEFAULT);
                    else {
                        String id=reply.optString("id");
                        if(!id.matches("[A-Za-z0-9_-]{1,256}"))throw new IOException("Video backend returned an invalid job ID");
                        String job=endpoint.replaceAll("/+$","")+"/"+id;
                        while(!"completed".equals(reply.optString("status"))) {
                            String status=reply.optString("status");
                            if(!status.matches("pending|queued|in_progress|processing"))throw new IOException("Video poll status="+safe(status)+": "+providerError(reply));
                            for(int i=0;i<30;i++){check();Thread.sleep(1000);}
                            reply=json(job,key,false,null);
                        }
                        // Construct same-origin URLs locally; never forward a key to provider-returned URLs.
                        stage="download";HttpURLConnection download=open(job+"/content",key,false);
                        try {
                            int status=download.getResponseCode();check();
                            if(status<200||status>=300)throw new IOException("Video download HTTP "+status);
                            video=read(download.getInputStream(),96*1024*1024);
                        }finally{download.disconnect();}
                    }
                    check();
                    if(video.length<12||video[4]!='f'||video[5]!='t'||video[6]!='y'||video[7]!='p')throw new IOException("Video backend returned invalid MP4");
                    result.writeInt(0);result.writeInt(video.length);result.write(video);result.flush();
                }catch(Exception failure){
                    // Do not propagate provider bodies, photo data, prompt or key material.
                    String message=failure instanceof IOException?failure.getMessage():"Video backend unavailable";
                    if(message==null)message="Video backend unavailable";
                    message=safe(message);
                    android.util.Log.e("UN1CA_VIDEO",stage+" "+failure.getClass().getSimpleName()+": "+message);
                    result.writeInt(-1);result.writeUTF(message.substring(0,Math.min(500,message.length())));result.flush();
                }
            }catch(IOException ignored){}finally{
                close(input);close(output);HttpURLConnection c=connection;if(c!=null)c.disconnect();JOBS.remove(id,this);SLOT.set(false);
            }
        }
    }
    @Override public String getType(Uri u){return "application/octet-stream";}
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String o){throw new UnsupportedOperationException();}
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
}
