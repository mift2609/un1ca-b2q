#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Host checks for video provider migration, validation and key destination binding."""
import os
from pathlib import Path
import subprocess
import tempfile
root = Path(__file__).resolve().parents[1]
android = Path(os.environ.get('ANDROID_HOME', str(Path.home()/'Android/Sdk')))/'platforms/android-37.0/android.jar'
work = Path(tempfile.mkdtemp(prefix='video-settings-test-', dir='/tmp'))
sources = {
'android/content/Context.java': 'package android.content; public abstract class Context {public static final int MODE_PRIVATE=0;public abstract SharedPreferences getSharedPreferences(String n,int m);}',
'android/content/SharedPreferences.java': '''package android.content; public interface SharedPreferences {String getString(String k,String d);boolean getBoolean(String k,boolean d);Editor edit();interface Editor {Editor putString(String k,String v);Editor putBoolean(String k,boolean v);Editor remove(String k);boolean commit();}}''',
'io/mesalabs/rezoss/qwen/VideoProvider.java': 'package io.mesalabs.rezoss.qwen; class VideoProvider {static int cancels;static void cancelAll(){cancels++;}}',
'io/mesalabs/rezoss/qwen/VideoSettingsTest.java': '''package io.mesalabs.rezoss.qwen;
import android.content.*;import java.util.*;
public class VideoSettingsTest {
 static class Prefs implements SharedPreferences,SharedPreferences.Editor {
  Map<String,Object> values=new HashMap<>();public String getString(String k,String d){return (String)values.getOrDefault(k,d);}
  public boolean getBoolean(String k,boolean d){return (Boolean)values.getOrDefault(k,d);}
  public Editor edit(){return this;}public Editor putString(String k,String v){values.put(k,v);return this;}
  public Editor putBoolean(String k,boolean v){values.put(k,v);return this;}public Editor remove(String k){values.remove(k);return this;}public boolean commit(){return true;}
 }
 static class C extends Context {Prefs prefs=new Prefs();public SharedPreferences getSharedPreferences(String n,int m){return prefs;}}
 static void check(boolean c){if(!c)throw new AssertionError();}
 interface Action{void run()throws Exception;}
 static void reject(Action a)throws Exception{try{a.run();throw new AssertionError("accepted");}catch(IllegalArgumentException expected){}}
 public static void main(String[]args)throws Exception{
  C c=new C();check(!VideoSettingsStore.enabled(c));check("google".equals(VideoSettingsStore.provider(c)));
  check(VideoSettingsStore.ENDPOINT.equals(VideoSettingsStore.endpoint(c)));check(VideoSettingsStore.MODEL.equals(VideoSettingsStore.model(c)));
  reject(()->VideoSettingsStore.save(c,""));
  c.prefs.putString("key","legacy-ciphertext").putBoolean("enabled",true);
  VideoSettingsStore.save(c,"google",VideoSettingsStore.ENDPOINT,"next-model","");
  check("legacy-ciphertext".equals(c.prefs.getString("key","")));check(!VideoSettingsStore.enabled(c));check(VideoProvider.cancels==1);
  reject(()->VideoSettingsStore.save(c,"openrouter","https://openrouter.ai/api/v1/videos","video-model",""));
  reject(()->VideoSettingsStore.save(c,"google","https://evil.invalid/videos","model","fake-key-value"));
  for(String url:new String[]{"http://example.com/videos","https://user:secret@example.com/videos","https://example.com/videos?key=secret","https://example.com/videos#fragment"})
   reject(()->VideoSettingsStore.save(c,"custom",url,"model","fake-key-value"));
  reject(()->VideoSettingsStore.save(c,"custom","https://example.com/videos","bad model","fake-key-value"));
  reject(()->VideoSettingsStore.save(c,"custom","https://example.com/videos","model","key with spaces"));
  check("google".equals(VideoSettingsStore.provider(c)));check("next-model".equals(VideoSettingsStore.model(c)));
  c.prefs.putString("provider","custom").putString("endpoint","https://example.com/videos");
  VideoSettingsStore.save(c,"custom","https://example.com/videos","custom-video","");check("custom-video".equals(VideoSettingsStore.model(c)));
  reject(()->VideoSettingsStore.save(c,"custom","https://other.example/videos","model",""));
  c.prefs.putString("provider","openrouter").putString("endpoint","https://openrouter.ai/api/v1/videos");
  VideoSettingsStore.save(c,"openrouter","https://openrouter.ai/api/v1/videos","provider/video-model","");
  check("OpenRouter API".equals(VideoSettingsStore.label(c)));
  C fresh=new C();
  check(VideoSettingsStore.model(fresh,"google").equals("google/gemini-omni-1.2-flash"));
  check(VideoSettingsStore.model(fresh,"openrouter").equals("google/gemini-omni-1.2-flash"));
  // Opaque encrypted fixtures; no real key or Android Keystore use on host.
  fresh.prefs.putString("key","encrypted-google").putString("model","google-custom");
  fresh.prefs.putString("profile_openrouter_endpoint","https://openrouter.ai/api/v1/videos")
    .putString("profile_openrouter_model","router-custom").putString("profile_openrouter_key","encrypted-router");
  VideoSettingsStore.save(fresh,"openrouter",VideoSettingsStore.endpoint(fresh,"openrouter"),VideoSettingsStore.model(fresh,"openrouter"),"");
  check(fresh.prefs.getString("key","").equals("encrypted-router"));
  check(VideoSettingsStore.model(fresh,"google").equals("google-custom"));
  VideoSettingsStore.save(fresh,"google",VideoSettingsStore.endpoint(fresh,"google"),VideoSettingsStore.model(fresh,"google"),"");
  check(fresh.prefs.getString("key","").equals("encrypted-google"));
  check(VideoSettingsStore.model(fresh,"openrouter").equals("router-custom"));
  reject(()->VideoSettingsStore.save(fresh,"custom","https://new.example/videos","custom",""));
  VideoSettingsStore.clear(fresh);
  check(fresh.prefs.getString("profile_openrouter_key","").equals("encrypted-router"));
  VideoSettingsStore.save(fresh,"openrouter",VideoSettingsStore.endpoint(fresh,"openrouter"),VideoSettingsStore.model(fresh,"openrouter"),"");
  check(fresh.prefs.getString("key","").equals("encrypted-router"));
  VideoSettingsStore.select(c,false);check(!VideoSettingsStore.enabled(c));
  VideoSettingsStore.clear(c);check(!VideoSettingsStore.hasKey(c));check(!VideoSettingsStore.enabled(c));
  System.out.println("Video settings passed: legacy Google defaults, provider/model persistence, save disables fallback, destination-bound key reuse, HTTPS/model/key validation and removal");
 }
}'''
}
for name, content in sources.items():
    p=work/name
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content)
subprocess.run(['javac','-cp',str(android),'-d',str(work),*[str(work/p) for p in sources],str(root/'app/java/io/mesalabs/rezoss/qwen/VideoSettingsStore.java')],check=True)
subprocess.run(['java','-cp',str(work)+os.pathsep+str(android),'io.mesalabs.rezoss.qwen.VideoSettingsTest'],check=True)
