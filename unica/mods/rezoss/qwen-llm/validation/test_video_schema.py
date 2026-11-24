#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Validate real video payload builders with host JSON, without API requests."""
import os
from pathlib import Path
import subprocess
import tempfile
root=Path(__file__).resolve().parents[1]
work=Path(tempfile.mkdtemp(prefix='video-schema-test-',dir='/tmp'))
json_jar=os.environ['JSON_JAR']
(work/'VideoSettingsStore.java').write_text('package io.mesalabs.rezoss.qwen; class VideoSettingsStore {static final String MODEL="gemini-omni-1.2-flash";}')
(work/'VideoSchemaTest.java').write_text('''package io.mesalabs.rezoss.qwen;
import org.json.*;import java.io.IOException;
class VideoSchemaTest {
 static void check(boolean c){if(!c)throw new AssertionError();}
 public static void main(String[]args)throws Exception {
  JSONObject request=new JSONObject().put("mode","PROMPT").put("prompt","Exact prompt").put("aspect","9:16")
    .put("seconds",5).put("resolution","4k").put("images",new JSONArray().put("/9j/AAAA").put("/9j/BBBB"));
  JSONObject google=OmniVideoRequest.build(request),routed=OmniVideoRequest.routed(request,"vendor/video-model");
  check(google.getString("model").equals(VideoSettingsStore.MODEL));check(google.getJSONObject("response_format").getString("resolution").equals("4k"));
  check(routed.getString("model").equals("vendor/video-model"));check(routed.getString("prompt").equals("Exact prompt"));
  check(routed.getInt("duration")==5);check(routed.getString("resolution").equals("4K"));check(routed.getString("aspect_ratio").equals("9:16"));
  check(routed.getJSONArray("input_references").length()==2);
  check(routed.getJSONArray("input_references").getJSONObject(0).getJSONObject("image_url").getString("url").equals("data:image/jpeg;base64,/9j/AAAA"));
  request.put("mode","PRESET").put("preset","diorama");check(OmniVideoRequest.routed(request,"model").getString("prompt").contains("identifier: diorama."));
  request.put("seconds",16);try{OmniVideoRequest.routed(request,"model");throw new AssertionError("invalid duration accepted");}catch(IOException expected){}
  System.out.println("Video schema passed: Google compatibility, custom model, exact prompt, references, Gallery options and validation");
 }
}''')
subprocess.run(['javac','-cp',json_jar,'-d',str(work),str(work/'VideoSettingsStore.java'),str(work/'VideoSchemaTest.java'),str(root/'app/java/io/mesalabs/rezoss/qwen/OmniVideoRequest.java')],check=True)
subprocess.run(['java','-cp',str(work)+os.pathsep+json_jar,'io.mesalabs.rezoss.qwen.VideoSchemaTest'],check=True)
