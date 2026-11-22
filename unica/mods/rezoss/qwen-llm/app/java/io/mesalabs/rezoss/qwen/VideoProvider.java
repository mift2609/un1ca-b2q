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
            out.putString("model",VideoSettingsStore.MODEL);return out;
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
            new Thread(job,"UN1CA-Omni-video").start();out.putBoolean("accepted",true);return out;
        }catch(Exception e){close(input);close(output);SLOT.set(false);throw new IllegalStateException("Cannot start video request");}
    }
    static void close(Closeable c){if(c!=null)try{c.close();}catch(IOException ignored){}}
    final class Job implements Runnable {
        final String id;final ParcelFileDescriptor input,output;
        volatile HttpURLConnection connection;volatile boolean cancelled;long deadline;
        Job(String id,ParcelFileDescriptor input,ParcelFileDescriptor output){this.id=id;this.input=input;this.output=output;}
        void cancel(){cancelled=true;close(input);close(output);HttpURLConnection c=connection;if(c!=null)new Thread(c::disconnect,"UN1CA-Omni-cancel").start();}
        void check()throws IOException{if(cancelled||!VideoSettingsStore.enabled(getContext()))throw new IOException("Video generation cancelled");if(SystemClock.elapsedRealtime()>deadline)throw new IOException("Video generation timed out; remote work may continue");}
        byte[] read(InputStream in,int limit)throws IOException{
            try(InputStream source=in;ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buffer=new byte[16384];int n;
                while((n=source.read(buffer))!=-1){check();if(bytes.size()+n>limit)throw new IOException("Video response exceeds limit");bytes.write(buffer,0,n);}return bytes.toByteArray();
            }
        }
        @Override public void run(){
            deadline=SystemClock.elapsedRealtime()+600000L;
            try(DataOutputStream result=new DataOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(output))){
                try {
                    check();JSONObject request=new JSONObject(new String(read(new ParcelFileDescriptor.AutoCloseInputStream(input),24*1024*1024),StandardCharsets.UTF_8));
                    JSONObject body=OmniVideoRequest.build(request);String key=VideoSettingsStore.key(getContext());check();
                    HttpURLConnection c=(HttpURLConnection)new URL(VideoSettingsStore.ENDPOINT).openConnection();connection=c;
                    c.setConnectTimeout(20000);c.setReadTimeout(600000);c.setInstanceFollowRedirects(false);c.setRequestMethod("POST");
                    c.setRequestProperty("Content-Type","application/json");c.setRequestProperty("x-goog-api-key",key);c.setDoOutput(true);
                    byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);c.setFixedLengthStreamingMode(bytes.length);
                    // Exactly one generation POST; no retry on timeout or ambiguous outcome.
                    try(OutputStream stream=c.getOutputStream()){stream.write(bytes);}int status=c.getResponseCode();check();
                    if(status<200||status>=300)throw new IOException("Google Omni HTTP "+status+"; check API billing, access, quota or input policy");
                    JSONObject reply=new JSONObject(new String(read(c.getInputStream(),128*1024*1024),StandardCharsets.UTF_8));
                    byte[] video=Base64.decode(OmniVideoRequest.video(reply),Base64.DEFAULT);check();
                    if(video.length<12||video[4]!='f'||video[5]!='t'||video[6]!='y'||video[7]!='p')throw new IOException("Google returned invalid MP4");
                    result.writeInt(0);result.writeInt(video.length);result.write(video);result.flush();
                }catch(Exception failure){
                    // Do not propagate provider bodies, photo data, prompt or key material.
                    String message=failure instanceof IOException?failure.getMessage():"Google video backend unavailable";
                    if(message==null)message="Google video backend unavailable";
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
