// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import android.os.ParcelFileDescriptor;
import java.util.*;

/** Real request/parser/provider code, fake key storage and fake HTTPS only. */
public final class OmniSchemaSmoke {
    static final Deque<Fake> replies=new ArrayDeque<>();
    static int requests;
    static final byte[] MP4={0,0,0,12,'f','t','y','p',0,0,0,0};
    static final String B64=android.util.Base64.encodeToString(MP4,2);
    static class Fake extends HttpURLConnection {
        final int status;final byte[] body;final ByteArrayOutputStream sent=new ByteArrayOutputStream();
        Fake(int s,String b)throws Exception{super(new URL(VideoSettingsStore.ENDPOINT));status=s;body=b.getBytes(StandardCharsets.UTF_8);}
        public void connect(){}public void disconnect(){}public boolean usingProxy(){return false;}
        public int getResponseCode(){return status;}public InputStream getInputStream(){return new ByteArrayInputStream(body);}
        public OutputStream getOutputStream(){return sent;}
    }
    interface Action{void run()throws Exception;}
    static void reject(Action r)throws Exception{try{r.run();}catch(IOException e){return;}throw new AssertionError("Expected rejection");}
    static JSONObject request(String preset)throws Exception{return new JSONObject().put("mode","PRESET").put("preset",preset).put("prompt","").put("aspect","9:16").put("resolution","720p").put("seconds",5).put("images",new JSONArray().put("/9j/AAAA"));}
    static JSONObject reply()throws Exception{return new JSONObject().put("status","completed").put("steps",new JSONArray()
        .put(new JSONObject().put("type","user_input").put("content",new JSONArray().put(new JSONObject().put("type","video").put("mime_type","video/mp4").put("data","not-output"))))
        .put(new JSONObject().put("type","model_output").put("content",new JSONArray().put(new JSONObject().put("type","video").put("mime_type","video/mp4").put("data",B64)))));}
    static void pipeJob(Fake response,boolean success)throws Exception {
        ParcelFileDescriptor[] input=ParcelFileDescriptor.createPipe(),output=ParcelFileDescriptor.createPipe();
        replies.add(response);VideoProvider provider=new VideoProvider();VideoProvider.Job job=provider.new Job(UUID.randomUUID().toString(),input[0],output[1]);
        Thread worker=new Thread(job);worker.start();
        try(OutputStream w=new ParcelFileDescriptor.AutoCloseOutputStream(input[1])){w.write(request("diorama").toString().getBytes(StandardCharsets.UTF_8));}
        try(DataInputStream r=new DataInputStream(new ParcelFileDescriptor.AutoCloseInputStream(output[0]))){
            int status=r.readInt();if(success){if(status!=0||r.readInt()!=12)throw new AssertionError("Pipe result");byte[] bytes=new byte[12];r.readFully(bytes);if(!Arrays.equals(bytes,MP4))throw new AssertionError("MP4 changed");}
            else {if(status!=-1)throw new AssertionError("Expected pipe error");String message=r.readUTF();if(message.contains("FAKE_KEY"))throw new AssertionError("Credential exposed");}
        }
        worker.join(5000);if(worker.isAlive())throw new AssertionError("Provider worker leaked");
    }
    public static void main(String[] args)throws Exception {
        URL.setURLStreamHandlerFactory(p->"https".equals(p)?new URLStreamHandler(){protected URLConnection openConnection(URL u){requests++;if(!u.toString().equals(VideoSettingsStore.ENDPOINT))throw new AssertionError("Unexpected destination");Fake f=replies.poll();if(f==null)throw new AssertionError("Unexpected network request");return f;}}:null);
        for(String preset:new String[]{"retro_game","diorama","birthday","good_vibes","snap_cuts","doodle_deco","collage","photo_booth"}){
            JSONObject payload=OmniVideoRequest.build(request(preset));
            String prompt=payload.getJSONArray("input").getJSONObject(1).getString("text");
            if(!prompt.equals(OmniVideoRequest.presetPrompt(preset)))throw new AssertionError("Preset prompt mismatch");
            if(payload.has("generation_config")||payload.has("negative_prompt"))throw new AssertionError("Unrequested task or negative prompt");
        }
        JSONObject custom=request("ignored").put("mode","PROMPT").put("prompt","My exact custom prompt").put("seconds",3).put("aspect","16:9").put("resolution","4k");
        JSONObject payload=OmniVideoRequest.build(custom),format=payload.getJSONObject("response_format");
        if(!format.getString("duration").equals("3s")||!format.getString("resolution").equals("4k")||!format.getString("aspect_ratio").equals("16:9")||!payload.getJSONArray("input").getJSONObject(1).getString("text").equals("My exact custom prompt"))throw new AssertionError("Gallery options lost");
        reject(()->OmniVideoRequest.build(request("diorama").put("seconds",16)));
        reject(()->OmniVideoRequest.build(request("diorama").put("resolution","480p")));
        reject(()->OmniVideoRequest.build(request("unknown")));
        reject(()->OmniVideoRequest.build(request("diorama").put("images",new JSONArray())));
        if(!OmniVideoRequest.video(reply()).equals(B64))throw new AssertionError("Wrong REST output");
        reject(()->OmniVideoRequest.video(new JSONObject().put("status","failed")));
        reject(()->OmniVideoRequest.video(new JSONObject().put("status","completed").put("output_video",new JSONObject().put("data",B64))));
        System.out.println("PASS eight original identifiers, custom text, Gallery options, input validation and raw REST steps parser");
        Fake ok=new Fake(200,reply().toString());pipeJob(ok,true);
        if(!"POST".equals(ok.getRequestMethod())||!"LOCAL_FAKE_KEY_ONLY".equals(ok.getRequestProperty("x-goog-api-key"))||ok.getInstanceFollowRedirects())throw new AssertionError("HTTP auth/redirect policy");
        JSONObject sent=new JSONObject(ok.sent.toString("UTF-8"));if(!VideoSettingsStore.MODEL.equals(sent.getString("model")))throw new AssertionError("Model");
        pipeJob(new Fake(429,""),false);pipeJob(new Fake(200,"{\"status\":\"completed\"}"),false);
        if(requests!=3||!replies.isEmpty())throw new AssertionError("Unexpected retry");
        System.out.println("PASS provider pipe protocol, authenticated Google request, MP4 return, HTTP failure and blocked/no-output result; exactly one POST per attempt");
        System.out.println("ALL OMNI CHECKS PASSED; fake storage/key/HTTPS, no Google generation");
    }
}
