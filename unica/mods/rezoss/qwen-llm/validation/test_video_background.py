#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Run the real background polling code on host with fake transport and clock."""
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
work = Path(tempfile.mkdtemp(prefix="omni-background-test-", dir="/tmp"))
sdk = Path(os.environ.get("ANDROID_HOME", str(Path.home() / "Android/Sdk")))
android = sdk / "platforms/android-37.0/android.jar"
json = os.environ["JSON_JAR"]
sources = {
    "android/content/ContentProvider.java": """
package android.content;
public class ContentProvider {
 public ContentProvider() {}
 public Context getContext(){return null;}
 public boolean onCreate(){return true;}
 public android.os.Bundle call(String m,String a,android.os.Bundle e){return null;}
 public String getType(android.net.Uri u){return null;}
 public android.database.Cursor query(android.net.Uri u,String[] p,String s,String[] a,String o){return null;}
 public android.net.Uri insert(android.net.Uri u,ContentValues v){return null;}
 public int update(android.net.Uri u,ContentValues v,String s,String[] a){return 0;}
 public int delete(android.net.Uri u,String s,String[] a){return 0;}
}""",
    "android/os/SystemClock.java": """
package android.os;
public class SystemClock {public static long elapsedRealtime(){return 1000L;}}
""",
    "io/mesalabs/rezoss/qwen/BackgroundTest.java": """
package io.mesalabs.rezoss.qwen;
import java.io.*;import java.net.*;import java.util.*;import org.json.*;
public class BackgroundTest {
 static final String ENDPOINT=VideoSettingsStore.ENDPOINT;
 static JSONObject state(String status)throws Exception {
  return new JSONObject().put("id","v1_test").put("status",status);
 }
 static class Provider extends VideoProvider {
  class FakeJob extends Job {
   Deque<Object> responses=new ArrayDeque<>(); int calls,delays;
   FakeJob(){super("test",null,null);deadline=10000L;}
   @Override void pollDelay()throws Exception {check();delays++;}
   @Override JSONObject json(String url,String key,boolean google,JSONObject body)throws Exception {
    calls++;
    if(!url.equals(ENDPOINT+"/v1_test")||!google||body!=null)
     throw new AssertionError("Unsafe polling destination or generation resubmission");
    Object next=responses.remove();
    if(next instanceof Exception)throw (Exception)next;
    return (JSONObject)next;
   }
  }
 }
 interface Action{void run()throws Exception;}
 static void reject(Action action)throws Exception {
  try{action.run();throw new AssertionError("Expected failure");}catch(IOException expected){}
 }
 public static void main(String[]args)throws Exception {
  Provider p=new Provider();
  Provider.FakeJob j=p.new FakeJob();
  j.responses.add(state("in_progress"));j.responses.add(state("completed"));
  if(!"completed".equals(j.awaitGoogle(state("queued"),ENDPOINT,"fake").getString("status"))||j.calls!=2)
   throw new AssertionError("Polling lifecycle");
  Provider.FakeJob retry=p.new FakeJob();
  retry.responses.add(new SocketException("aborted"));retry.responses.add(state("completed"));
  retry.awaitGoogle(state("in_progress"),ENDPOINT,"fake");
  if(retry.calls!=2)throw new AssertionError("GET retry");
  Provider.FakeJob broken=p.new FakeJob();
  for(int i=0;i<3;i++)broken.responses.add(new SocketTimeoutException());
  reject(()->broken.awaitGoogle(state("in_progress"),ENDPOINT,"fake"));
  if(broken.calls!=3)throw new AssertionError("Unbounded retry");
  for(String s:new String[]{"failed","cancelled","requires_action","unknown"}) {
   Provider.FakeJob terminal=p.new FakeJob();
   reject(()->terminal.awaitGoogle(state(s),ENDPOINT,"fake"));
   if(terminal.calls!=0)throw new AssertionError("Polled terminal state");
  }
  Provider.FakeJob invalid=p.new FakeJob();
  reject(()->invalid.awaitGoogle(state("in_progress").put("id","../unsafe"),ENDPOINT,"fake"));
  Provider.FakeJob mismatch=p.new FakeJob();
  mismatch.responses.add(state("completed").put("id","another"));
  reject(()->mismatch.awaitGoogle(state("in_progress"),ENDPOINT,"fake"));
  Provider.FakeJob cancelled=p.new FakeJob();cancelled.cancelled=true;
  reject(()->cancelled.awaitGoogle(state("in_progress"),ENDPOINT,"fake"));
  Provider.FakeJob expired=p.new FakeJob();expired.deadline=999;
  reject(()->expired.awaitGoogle(state("in_progress"),ENDPOINT,"fake"));
  Provider.FakeJob immediate=p.new FakeJob();
  immediate.awaitGoogle(state("completed"),ENDPOINT,"fake");
  if(immediate.calls!=0)throw new AssertionError("Unneeded poll");
  JSONObject request=new JSONObject().put("mode","PRESET").put("preset","diorama")
   .put("aspect","9:16").put("resolution","720p").put("seconds",5)
   .put("images",new JSONArray().put("/9j/AAAA"));
  JSONObject body=OmniVideoRequest.build(request);
  if(!body.getBoolean("background")||!body.getBoolean("store"))throw new AssertionError("Background flags");
  if(OmniVideoRequest.routed(request,"custom").has("background"))throw new AssertionError("Non-Google changed");
  System.out.println("PASS background flags, lifecycle, GET-only bounded retries, terminal states, ID validation, cancellation and deadline");
 }
}""",
}
fake = root.parent / "genvideo/backend/tests/FakeVideoSettingsStore.java.txt"
sources["io/mesalabs/rezoss/qwen/VideoSettingsStore.java"] = fake.read_text()
paths = []
for name, content in sources.items():
    path = work / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content)
    paths.append(str(path))
app = root / "app/java/io/mesalabs/rezoss/qwen"
# Permit transport/delay overrides in a temporary test copy only.
# The production polling method and all its statements remain unchanged.
provider = work / "io/mesalabs/rezoss/qwen/VideoProvider.java"
provider.write_text((app / "VideoProvider.java").read_text()
                    .replace("public final class VideoProvider", "public class VideoProvider")
                    .replace("final class Job", "class Job"))
subprocess.run(["javac", "--release", "8", "-Xlint:-options",
                "-cp", str(android) + os.pathsep + json, "-d", str(work),
                *paths, str(provider), str(app / "OmniVideoRequest.java"),
                str(app / "VideoGenerationService.java")], check=True)
subprocess.run(["java", "-cp", str(work) + os.pathsep + json + os.pathsep + str(android),
                "io.mesalabs.rezoss.qwen.BackgroundTest"], check=True)
