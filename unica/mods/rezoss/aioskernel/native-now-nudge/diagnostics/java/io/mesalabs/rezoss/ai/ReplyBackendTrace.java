package io.mesalabs.rezoss.ai;

import android.util.Log;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

/** Temporary API-boundary metadata; never logs message or model text. */
public final class ReplyBackendTrace {
    private static final String TAG="RezossReplyBackend", SALT=UUID.randomUUID().toString();
    private static final Map<String,State> states=new LinkedHashMap<String,State>();
    private static final ThreadLocal<State> current=new ThreadLocal<State>();
    private static final Pattern ROLE=Pattern.compile("(?m)^[ \\t]*(?:Others|Friend|User|Me|<상대>|<self>)[ \\t]*:[ \\t]*");
    private static final class State {
        final String key,latest,dialogue;
        State(String key,String latest,String dialogue){this.key=key;this.latest=latest;this.dialogue=dialogue;}
    }
    private ReplyBackendTrace(){}
    private static String canonical(String s){return s.trim().replaceAll("\\s+"," ");}
    private static String hash(String s)throws Exception{
        byte[] h=MessageDigest.getInstance("SHA-256").digest((SALT+canonical(s)).getBytes(StandardCharsets.UTF_8));
        StringBuilder out=new StringBuilder();for(int i=0;i<12;i++)out.append(String.format("%02x",h[i]&255));return out.toString();
    }
    private static String field(Object o,String name)throws Exception{
        Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return (String)f.get(o);
    }
    static String dialogue(String raw){
        int a=raw.indexOf("<dialogue>"),b=raw.lastIndexOf("</dialogue>");
        return a>=0&&b>a?raw.substring(a+10,b).replace("<COL>",":"):"";
    }
    static String last(String dialogue){
        Matcher m=ROLE.matcher(dialogue);int pos=-1;while(m.find())pos=m.end();
        return pos<0?"":dialogue.substring(pos).trim();
    }
    public static void contract(Object contract){
        try{
            String prompt=field(contract,"prompt"),latest=field(contract,"latest");
            String source=dialogue(field(contract,"source")),key=hash(prompt);
            State state=new State(key,latest,source);
            synchronized(states){states.put(key,state);while(states.size()>16)states.remove(states.keySet().iterator().next());}
            Log.i(TAG,"stage=contract key="+key+" modelChars="+prompt.length()+" latestChars="+latest.length()
                    +" latest="+hash(latest)+" sourceLast="+hash(last(source))
                    +" lastMatches="+canonical(latest).equals(canonical(last(source))));
        }catch(Exception e){Log.i(TAG,"stage=contract unavailable");}
    }
    public static void begin(String prompt){
        current.remove();
        try{
            String key=hash(prompt);State state;
            synchronized(states){state=states.get(key);}
            if(state!=null){current.set(state);Log.i(TAG,"stage=api_input key="+key+" chars="+prompt.length()+" matchesContract=true");}
        }catch(Exception e){Log.i(TAG,"stage=api_input unavailable");}
    }
    public static void request(String id){
        State s=current.get();if(s!=null)Log.i(TAG,"stage=api_request key="+s.key+" request="+(id!=null&&id.matches("[a-fA-F0-9-]{36}")?id:"unavailable"));
    }
    static Set<String> tokens(String text){
        Set<String> out=new HashSet<String>();Matcher m=Pattern.compile("[\\p{L}\\p{N}]{4,}").matcher(text.toLowerCase(Locale.ROOT));
        Set<String> stop=new HashSet<String>(Arrays.asList("others","friend","user","positive","neutral","negative","that","this","with","have","will","them","they","your","what","which","would","could","please","right","send","need","cannot","sorry"));
        while(m.find())if(!stop.contains(m.group()))out.add(m.group());return out;
    }
    public static void result(String output){
        State s=current.get();current.remove();if(s==null)return;
        try{
            Set<String> latest=tokens(s.latest),prior=tokens(s.dialogue),reply=tokens(output);
            prior.removeAll(latest);latest.retainAll(reply);prior.retainAll(reply);
            Log.i(TAG,"stage=api_output key="+s.key+" chars="+output.length()+" output="+hash(output)
                    +" latestTokenOverlap="+latest.size()+" priorOnlyTokenOverlap="+prior.size());
        }catch(Exception e){Log.i(TAG,"stage=api_output unavailable");}
    }
}
