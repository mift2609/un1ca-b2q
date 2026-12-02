#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Exercise native pass-through, ownership, and bounded metadata diagnostics."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
stubs = {
    "android/content/Context.java": "package android.content; public class Context {}",
    "android/content/Intent.java": """package android.content; import java.util.*;
public class Intent {
 public String action; public boolean qwen; public String pkg;
 public ArrayList<String> items;
 public Intent() {} public Intent(String a) { action=a; }
 public String getAction(){return action;}
 public boolean getBooleanExtra(String k,boolean d){return k.equals("REZOSS_QWEN")?qwen:d;}
 public String getStringExtra(String k){return pkg;}
 public ArrayList<String> getStringArrayListExtra(String k){return items;}
} """,
    "android/os/SystemClock.java": """package android.os; public class SystemClock {
 public static long clock=100; public static long elapsedRealtime(){return clock;}}""",
    "android/util/Log.java": """package android.util; import java.util.*;
public class Log {public static List<String> lines=new ArrayList<>();
 public static int i(String t,String m){lines.add(t+":"+m);return 0;}
 public static int w(String t,String m){lines.add(t+":"+m);return 0;}}""",
    "android/view/inputmethod/EditorInfo.java": """package android.view.inputmethod;
public class EditorInfo {public String packageName; public int fieldId;}""",
    "android/view/inputmethod/InputConnection.java": """package android.view.inputmethod;
public interface InputConnection {CharSequence getTextBeforeCursor(int n,int f);
 CharSequence getTextAfterCursor(int n,int f); CharSequence getSelectedText(int f);}""",
    "android/inputmethodservice/InputMethodService.java": """package android.inputmethodservice;
import android.view.inputmethod.*; public class InputMethodService {
 public InputConnection connection; public InputConnection getCurrentInputConnection(){return connection;}}""",
    "io/mesalabs/rezoss/ai/ShadeReplyKeyboard.java": """package io.mesalabs.rezoss.ai;
import android.content.*; import android.inputmethodservice.*; import android.view.inputmethod.*;
public class ShadeReplyKeyboard {
 public static boolean active(){return false;} public static boolean keep(){return false;}
 public static void start(InputMethodService s,EditorInfo i){} public static void finish(){}
 public static void selection(){} public static boolean consume(Object t,Intent i,Context c){return false;}}
""",
    "io/mesalabs/rezoss/ai/NativeLifecycleTest.java": """package io.mesalabs.rezoss.ai;
import android.content.*; import android.inputmethodservice.*;
import android.view.inputmethod.*; import android.util.Log; import java.util.*;
public class NativeLifecycleTest {
 static final String PREFIX="com.samsung.android.intent.action.";
 static void check(boolean value){if(!value)throw new AssertionError(Log.lines.toString());}
 static long traces(){return Log.lines.stream().filter(s->s.startsWith("RezossNudgeLife:")).count();}
 public static void main(String[] args){
  InputMethodService ime=new InputMethodService();
  final String[] text={""};
  ime.connection=new InputConnection(){
   public CharSequence getTextBeforeCursor(int n,int f){return text[0];}
   public CharSequence getTextAfterCursor(int n,int f){return "";}
   public CharSequence getSelectedText(int f){return null;}};
  EditorInfo info=new EditorInfo();info.packageName="com.whatsapp"; info.fieldId=1;
  KeyboardReplyRetention.start(ime,info,false);
  Context context=new Context(); Object receiver=new Object();
  for(String action: new String[]{"PREPARE_SUGGESTED_REPLIES","FAILED_SUGGESTED_REPLIES",
      "EXIT","USER_SENT","NOW_NUDGE","SUGGESTED_REPLIES"}) {
   // A custom pin must never own a subsequent native lifecycle transition.
   Intent custom=new Intent(PREFIX+"NOW_NUDGE");custom.qwen=true; custom.pkg="com.whatsapp";
   custom.items=new ArrayList<>(Arrays.asList("private-reply-marker"));
   KeyboardReplyRetention.consume(receiver,custom,context);
   check(KeyboardReplyRetention.keep());
   check(!KeyboardReplyRetention.consume(receiver,new Intent(PREFIX+action),context));
   check(!KeyboardReplyRetention.keep());
   Object data=new Object();KeyboardReplyRetention.acceptedCompleted(data);
   NativeReplyDismissalTrace.shown(data);
   check(!KeyboardReplyRetention.consume(receiver,new Intent(PREFIX+action),context));
   long count=traces();NativeReplyDismissalTrace.hide();check(traces()==count);
  }
  Object data=new Object();KeyboardReplyRetention.acceptedCompleted(data);
  long count=traces();NativeReplyDismissalTrace.shown(new Object());check(traces()==count);
  NativeReplyDismissalTrace.shown(data);check(traces()==count+1);
  check(!KeyboardReplyRetention.keep()); // completed native data does not force a hide veto
  text[0]="private-draft-marker";KeyboardReplyRetention.selection(ime);
  count=traces();NativeReplyDismissalTrace.hide();check(traces()==count);
  text[0]="";KeyboardReplyRetention.acceptedCompleted(data);
  count=traces();for(int n=0;n<100;n++)NativeReplyDismissalTrace.hide();check(traces()-count<=15);
  KeyboardReplyRetention.acceptedCompleted(data);android.os.SystemClock.clock+=60001;
  count=traces();NativeReplyDismissalTrace.hide();check(traces()==count);
  KeyboardReplyRetention.acceptedCompleted(data);KeyboardReplyRetention.finish();
  count=traces();NativeReplyDismissalTrace.hide();check(traces()==count);
  for(String line:Log.lines)check(!line.contains("private-")&&!line.contains("at io."));
  System.out.println("Native lifecycle pass-through, ownership, typing, identity, expiry and log-budget checks passed");
 }
} """,
}
with tempfile.TemporaryDirectory(prefix="native-lifecycle-test-") as tmp:
    workspace = Path(tmp)
    sources = []
    for relative, content in stubs.items():
        path = workspace / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content)
        sources.append(str(path))
    for name in ("KeyboardReplyRetention", "NativeReplyDismissalTrace"):
        sources.append(str(root / "keyboard-java/io/mesalabs/rezoss/ai" / (name + ".java")))
    subprocess.run(["javac", "-Xlint:all", "-Werror", "-d", str(workspace / "classes"), *sources], check=True)
    subprocess.run(["java", "-cp", str(workspace / "classes"), "io.mesalabs.rezoss.ai.NativeLifecycleTest"], check=True)
