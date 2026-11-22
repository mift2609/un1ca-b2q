/* SPDX-License-Identifier: GPL-3.0-or-later */
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import com.samsung.android.connsource.connector.RequestCancellation;
import com.samsung.android.lvmmanager.ai.type.GenVideoOptions;
import com.samsung.android.lvmmanager.ai.type.GenVideoRequestContent;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import org.json.JSONObject;
import org.json.JSONArray;

/** All HTTPS is intercepted in this process. No network or real API key is used. */
public final class SeedanceTransportSmoke {
    static final Deque<Fake> replies = new ArrayDeque<>();
    static final List<Fake> requests = new ArrayList<>();
    static class Fake extends HttpURLConnection {
        int status; byte[] body; ByteArrayOutputStream sent = new ByteArrayOutputStream();
        Fake(int status, byte[] body) throws Exception { super(new URL("https://ai.sinarcloud.com")); this.status=status; this.body=body; }
        public void connect() {} public void disconnect() {} public boolean usingProxy() { return false; }
        public int getResponseCode() { return status; }
        public OutputStream getOutputStream() { return sent; }
        public InputStream getInputStream() { return new ByteArrayInputStream(body); }
    }
    static void queue(int status, String body) throws Exception { replies.add(new Fake(status,body.getBytes(StandardCharsets.UTF_8))); }
    static Class<?> client, jobType; static Object job;
    static Object call(Class<?> type, Object target, String name, Class<?>[] types, Object... args) throws Exception {
        Method m=type.getDeclaredMethod(name,types); m.setAccessible(true);
        try { return m.invoke(target,args); }
        catch (InvocationTargetException e) { if (e.getCause() instanceof Exception) throw (Exception)e.getCause(); throw e; }
    }
    static void field(String name,Object value) throws Exception { Field f=jobType.getDeclaredField(name); f.setAccessible(true);f.set(job,value); }
    interface Check { void run() throws Exception; }
    static void rejects(Check action, Class<?> expected) throws Exception {
        try { action.run(); } catch(Exception e) { if(expected.isInstance(e))return; throw e; }
        throw new AssertionError("Expected "+expected);
    }
    static void pass(String name) { System.out.println("PASS "+name); }
    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(protocol -> "https".equals(protocol) ? new URLStreamHandler() {
            protected URLConnection openConnection(URL u) throws IOException {
                if (!"ai.sinarcloud.com".equals(u.getHost())) throw new AssertionError("Unexpected host");
                Fake f=replies.poll(); if(f==null)throw new AssertionError("Unexpected request: "+u.getPath());
                requests.add(f); return f;
            }
        } : null);
        File dir=new File(args[0]); if(!dir.mkdir())throw new AssertionError("Use new scratch directory");
        Context context=new ContextWrapper(null) {
            public Context getApplicationContext(){return this;}
            public File getFilesDir(){return dir;}
        };
        client=Class.forName("com.unica.genvideo.SeedanceVideoClient");
        jobType=Class.forName("com.unica.genvideo.SeedanceVideoClient$Job");
        Constructor<?> ctor=jobType.getDeclaredConstructors()[0];ctor.setAccessible(true);
        job=ctor.newInstance(new Object(),null,null,new RequestCancellation(),null,context);
        field("deadline",Long.MAX_VALUE);
        rejects(()->call(jobType,job,"loadToken",new Class<?>[]{}),IOException.class);
        File key=new File(dir,"unica_seedance_api_key");
        Files.write(key.toPath(),"LOCAL_FAKE_KEY_123456\n".getBytes(StandardCharsets.UTF_8));
        String value=(String)call(jobType,job,"loadToken",new Class<?>[]{});
        if(!value.equals("LOCAL_FAKE_KEY_123456"))throw new AssertionError("Key parsing");
        field("token",value);
        Files.write(key.toPath(),"BAD\nHEADER_KEY".getBytes(StandardCharsets.UTF_8));
        rejects(()->call(jobType,job,"loadToken",new Class<?>[]{}),IOException.class);
        pass("missing key rejected; fake key parsed; header injection rejected");
        Bitmap bitmap=Bitmap.createBitmap(64,48,Bitmap.Config.ARGB_8888);
        String image=(String)call(client,null,"imageFor",new Class<?>[]{Bitmap.class},bitmap);
        byte[] jpg=android.util.Base64.decode(image.substring(image.indexOf(',')+1),0);
        Bitmap decoded=BitmapFactory.decodeByteArray(jpg,0,jpg.length);
        if(decoded.getWidth()!=64||decoded.getHeight()!=48)throw new AssertionError("Reference cropped");
        JSONArray refs=new JSONArray().put(image);
        JSONObject payload=(JSONObject)call(client,null,"buildPayload",new Class<?>[]{String.class,int.class,String.class,JSONArray.class},"Test prompt",5,"9:16",refs);
        if(payload.length()!=7 || !payload.getString("aspectRatio").equals("9:16")
                || payload.getInt("seconds")!=5 || payload.has("size") || payload.has("ratio")
                || payload.getJSONArray("referenceImages").length()!=1 || !payload.getBoolean("generateAudio"))throw new AssertionError("Reference payload");
        call(client,null,"verifyReferenceJob",new Class<?>[]{JSONObject.class,int.class},new JSONObject("{\"image_mode\":\"REFERENCE\",\"image_count\":1}"),1);
        call(client,null,"verifyReferenceJob",new Class<?>[]{JSONObject.class,int.class},new JSONObject("{\"imageMode\":\"REFERENCE\",\"imageCount\":1}"),1);
        rejects(()->call(client,null,"verifyReferenceJob",new Class<?>[]{JSONObject.class,int.class},new JSONObject("{\"image_mode\":\"FIRST_FRAME\",\"image_count\":1}"),1),IOException.class);
        rejects(()->call(client,null,"verifyReferenceJob",new Class<?>[]{JSONObject.class,int.class},new JSONObject("{\"image_mode\":\"REFERENCE\",\"image_count\":0}"),1),IOException.class);
        rejects(()->call(client,null,"verifyReferenceJob",new Class<?>[]{JSONObject.class,int.class},new JSONObject(),1),IOException.class);
        pass("seven reference JSON fields; uncropped JPEG; explicit mode/count confirmation; wrong/missing photo mode rejected");
        queue(201,"{\"id\":\"video_mock\",\"status\":\"queued\"}");
        String result=(String)call(jobType,job,"post",new Class<?>[]{String.class,JSONObject.class},"/v1/videos",payload);
        Fake submission=requests.get(0);
        JSONObject sent=new JSONObject(submission.sent.toString("UTF-8"));
        if(!"POST".equals(submission.getRequestMethod()) || !"application/json".equals(submission.getRequestProperty("Content-Type"))
                || sent.length()!=7 || !sent.getString("aspectRatio").equals("9:16") || sent.getJSONArray("referenceImages").length()!=1 || sent.has("input_reference")
                || !"Bearer LOCAL_FAKE_KEY_123456".equals(submission.getRequestProperty("Authorization"))
                || submission.getInstanceFollowRedirects())throw new AssertionError("JSON transport/auth");
        pass("application/json wire body parsed with reference photo; Bearer auth; redirects disabled");
        queue(200,"{\"status\":\"completed\"}");
        replies.add(new Fake(200,new byte[]{0,0,0,12,'f','t','y','p',0,0,0,0}));
        byte[] video=(byte[])call(jobType,job,"awaitVideo",new Class<?>[]{String.class,JSONObject.class},"video_mock",new JSONObject(result));
        if(video.length!=12||requests.size()!=3||!replies.isEmpty())throw new AssertionError("Polling");
        for(Fake f:requests)if(!"Bearer LOCAL_FAKE_KEY_123456".equals(f.getRequestProperty("Authorization")))throw new AssertionError("Missing auth");
        pass("HTTP 201 submission, authenticated polling and MP4 download; exactly one POST");
        rejects(()->call(jobType,job,"awaitVideo",new Class<?>[]{String.class,JSONObject.class},"video_mock",new JSONObject("{\"status\":\"failed\"}")),IOException.class);
        rejects(()->call(jobType,job,"awaitVideo",new Class<?>[]{String.class,JSONObject.class},"video_mock",new JSONObject("{\"status\":\"unknown\"}")),IOException.class);
        queue(200,"not a video");
        rejects(()->call(jobType,job,"awaitVideo",new Class<?>[]{String.class,JSONObject.class},"video_mock",new JSONObject("{\"status\":\"completed\"}")),IOException.class);
        String reason=(String)call(jobType,job,"providerError",new Class<?>[]{JSONObject.class},
                new JSONObject("{\"error\":{\"code\":\"invalid_parameter_task\",\"message\":\"ratio invalid LOCAL_FAKE_KEY_123456\"}}"));
        if(!reason.contains("invalid_parameter_task")||!reason.contains("ratio invalid")||reason.contains("LOCAL_FAKE_KEY_123456"))throw new AssertionError("Error detail or key redaction");
        pass("provider error code/message preserved and API key redacted");
        queue(401,"secret server response never logged");
        rejects(()->call(jobType,job,"post",new Class<?>[]{String.class,JSONObject.class},"/v1/videos",payload),IOException.class);
        field("cancelled",true);
        rejects(()->call(jobType,job,"awaitVideo",new Class<?>[]{String.class,JSONObject.class},"video_mock",new JSONObject("{\"status\":\"queued\"}")),java.util.concurrent.CancellationException.class);
        pass("failed/unknown job, invalid MP4, HTTP 401 and cancellation handled without retry");
        Set<String> prompts=new HashSet<>();
        for(String style:new String[]{"retro_game","diorama","birthday","good_vibes","snap_cuts","doodle_deco","collage","photo_booth"}) {
            GenVideoRequestContent c=GenVideoRequestContent.forPreset(Collections.emptyList(),style,new GenVideoOptions("9:16",5),dir.toString());
            String prompt=(String)call(client,null,"promptFor",new Class<?>[]{GenVideoRequestContent.class},c);
            if(prompt.length()>2000||!prompts.add(prompt))throw new AssertionError("Preset mapping");
        }
        pass("eight distinct preset translations within provider prompt limit");
        Files.delete(key.toPath());Files.delete(dir.toPath());
        System.out.println("ALL CHECKS PASSED; mock HTTPS only, no provider requests or paid generations");
    }
}
