/* Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later */
package io.mesalabs.unica.pif;

import android.app.*;
import android.os.*;
import android.content.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import io.mesalabs.unica.m3e.M3;

/** Runs inside platform Settings. Profile application uses its existing property permissions. */
public final class PifActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinkedHashMap<String,String> draft;
    private boolean busy;
    private String status="Changes are drafts until Save and apply. Applying restarts Play services and Play Store.";
    private String source="Custom";
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private static String property(String key,String fallback)throws Exception {
        return (String)Class.forName("android.os.SemSystemProperties").getMethod("get",String.class,String.class).invoke(null,key,fallback);
    }
    private static void propertySet(String key,String value)throws Exception {
        Class.forName("android.os.SemSystemProperties").getMethod("set",String.class,String.class).invoke(null,key,value);
    }
    private LinkedHashMap<String,String> current()throws Exception {
        LinkedHashMap<String,String> values=new LinkedHashMap<>();
        for(String key:Profile.KEYS.keySet()) {
            String fallback="null";
            if(key.equals("FINGERPRINT"))fallback=Defaults.FINGERPRINT;
            if(key.equals("SECURITY_PATCH"))fallback=Defaults.SECURITY_PATCH;
            if(key.equals("DEVICE_INITIAL_SDK_INT"))fallback=Defaults.FIRST_API;
            if(Profile.flag(key))fallback=key.equals("spoofVendingBuild")?"false":"true";
            String value=property("persist.sys.pif."+Profile.KEYS.get(key),fallback);
            if(Profile.flag(key))value=Boolean.toString(value.equals("true")||value.equals("1"));
            values.put(key,value);
        }
        return values;
    }
    private boolean supported(){return Build.VERSION.SDK_INT==37&&new File("/system/lib64/libunica_pif.so").isFile();}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);setTitle("Play Integrity Fix");
        if(getActionBar()!=null)getActionBar().setDisplayHomeAsUpEnabled(true);
        try {
            draft=current();
            if(state!=null){draft=Profile.parse(state.getString("draft",Profile.format(draft)),false);source=state.getString("source","Custom");}
            draw();
        }catch(Exception e){new AlertDialog.Builder(this).setMessage(message(e)).setPositiveButton("Close",(d,w)->finish()).setOnCancelListener(d->finish()).show();}
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);if(draft!=null){state.putString("draft",Profile.format(draft));state.putString("source",source);}}
    @Override protected void onDestroy(){worker.shutdown();super.onDestroy();}
    @Override public boolean onOptionsItemSelected(MenuItem item){if(item.getItemId()==android.R.id.home){onBackPressed();return true;}return super.onOptionsItemSelected(item);}
    @Override public void onBackPressed(){if(busy){Toast.makeText(this,"Wait for the profile operation to finish",Toast.LENGTH_SHORT).show();return;}super.onBackPressed();}
    private String message(Exception e){Throwable cause=e;while(cause.getCause()!=null)cause=cause.getCause();return cause.getMessage()==null?cause.toString():cause.getMessage();}
    private void error(Exception e){status="Failed: "+message(e);draw();}
    private M3 m;
    private M3 kit(){if(m==null)m=new M3(this);return m;}
    @Override protected void onResume(){super.onResume();if(m!=null)m.applyWindow();}
    private boolean drafted(){try{return !Profile.format(draft).equals(Profile.format(current()));}catch(Exception e){return true;}}
    private void draw(){
        if(isFinishing()||isDestroyed())return;
        M3 k=kit();LinearLayout content=k.scaffold("Play Integrity Fix",null);
        // Current profile: the thing people open this page to check.
        LinearLayout hero=k.card(k.pc,32);content.addView(hero);
        String model="Profile unavailable",note="",version="ROM default";boolean pifOn=true;int state=M3.BAD;
        try {
            Map<String,String> live=current();
            String[] identity=live.get("FINGERPRINT").split("[/:]",-1);
            String device=live.get("DEVICE");model=live.get("MODEL");
            if((device.equals("null")||device.isEmpty())&&identity.length==8)device=identity[2]+" (automatic)";
            if(model.equals("null")||model.isEmpty())model=identity.length==8&&identity[2].equals("bluejay")?"Pixel 6a (automatic)":"Not overridden";
            note=device+" · patch "+live.get("SECURITY_PATCH");
            pifOn="true".equals(property("persist.sys.unica.pif","true"));version=property("persist.sys.pif.version","ROM default");
            if(version.isEmpty())version="ROM default";
            state=pifOn?M3.OK:M3.OFF;
        }catch(Exception e){note=message(e);}
        LinearLayout copy=new LinearLayout(this);copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(k.text("Current profile",13,k.onPc,false));
        copy.addView(k.text(model,22,k.onPc,true));
        if(!note.isEmpty())copy.addView(k.text(note,14,k.onPc,false));
        LinearLayout top=k.line(16,k.badge(state,52),copy);hero.addView(top);
        ((LinearLayout.LayoutParams)copy.getLayoutParams()).weight=1;copy.getLayoutParams().width=0;
        k.stack(hero,k.line(8,k.chip(pifOn?"PIF on":"PIF off",M3.TONE_ROW),k.chip("Source · "+version,M3.TONE_ROW)),16);
        TextView choose=k.button(busy?"Working…":"Choose Pixel device",M3.FILLED,false,this::devices);
        TextView values=k.button("Edit values",M3.ON_CARD,false,this::edit);
        if(busy){choose.setEnabled(false);values.setEnabled(false);values.setAlpha(0.45f);}
        k.stack(hero,k.buttonGroup(new float[]{1.3f,1f},choose,values),16);
        // Unapplied changes surface as a draft with the page's one primary action.
        if(drafted()){
            LinearLayout d=k.card(k.tc,28);k.stack(content,d,12);
            d.addView(k.line(12,k.iconView("doc",k.onTc,24),k.text("Draft: "+source+" · not applied",16,k.onTc,true)));
            TextView body=k.text("Applying restarts Play services and Play Store and saves a rollback.",14,k.onTc,false);body.setPadding(k.dp(36),k.dp(4),0,0);d.addView(body);
            TextView view=k.button("View draft",M3.TEXT,false,()->showText("Draft properties",Profile.format(draft)));view.setTextColor(k.onTc);
            TextView discard=k.button("Discard",M3.TEXT,false,()->{try{draft=current();source="Current configuration";status="Draft discarded.";draw();}catch(Exception e){error(e);}});discard.setTextColor(k.onTc);
            k.stack(d,k.line(4,view,discard),8);
            TextView save=k.button("Save and apply",M3.TERTIARY,true,this::confirmApply);if(busy)save.setEnabled(false);
            k.stack(d,save,8);
        }
        k.note(content,status);
        if(!supported())k.note(content,"Native configuration controls require the dm3q SDK 37 PIF backend.");
        k.header(content,"Spoof configuration");M3.Group spoof=k.group(content);
        toggle(spoof,"Spoof Build","Change the device identity Play services sees","spoofBuild");
        toggle(spoof,"Also for Play Store","Needs Spoof Build","spoofVendingBuild");
        toggle(spoof,"Spoof Props","Change native properties in Play services","spoofProps");
        k.note(content,"Play Store is excluded while its switch is off.");
        k.header(content,"History");M3.Group history=k.group(content);
        k.action(history,"Restore previous profile","The profile saved before the last apply",this::restore).enabled(!busy);
        k.action(history,"View current configuration","Fingerprint and configured values",()->{try{showText("Current configured properties",Profile.format(current()));}catch(Exception e){error(e);}});
        k.note(content,"Provider, Signature and SDK spoofing aren't available in the ROM backend. Keybox handling is unchanged.");
    }
    private void toggle(M3.Group g,String title,String summary,String key){
        boolean enabled=!busy&&supported();
        kit().toggle(g,title,summary,"true".equals(draft.get(key))||"1".equals(draft.get(key)),enabled,(b,on)->{draft.put(key,Boolean.toString(on));source="Custom";draw();});
    }
    private void confirmApply(){
        if(!supported()){status="Native PIF backend unavailable";draw();return;}
        try{Profile.validate(draft);new AlertDialog.Builder(this).setTitle("Apply PIF profile?").setMessage("This replaces the configured profile and restarts Play services and Play Store. A rollback snapshot will be saved. Integrity results are not guaranteed.").setPositiveButton("Apply",(d,w)->apply(draft)).setNegativeButton("Cancel",null).show();}catch(Exception e){error(e);}
    }
    private void showText(String title,String text){TextView v=new TextView(this);v.setText(text);v.setTextIsSelectable(true);v.setPadding(dp(20),dp(12),dp(20),dp(12));ScrollView scroll=new ScrollView(this);scroll.addView(v);new AlertDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton("Close",null).show();}
    private void edit(){
        EditText editor=new EditText(this);editor.setPadding(dp(24),dp(16),dp(24),dp(16));editor.setTextSize(15);editor.setTypeface(android.graphics.Typeface.MONOSPACE);editor.setText(Profile.format(draft));editor.setGravity(Gravity.TOP);editor.setMinLines(8);editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ScrollView scroll=new ScrollView(this);scroll.addView(editor);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Edit PIF properties").setMessage("KEY=value, one per line. Supported keys only. Missing identity fields become automatic (null). Unknown keys are rejected.").setView(scroll).setPositiveButton("Save draft",null).setNegativeButton("Cancel",null).create();
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{try{draft=Profile.replacement(Profile.parse(editor.getText().toString(),false),draft);source="Custom";status="Draft updated. Review before applying.";dialog.dismiss();draw();}catch(Exception e){editor.setError(message(e));}}));dialog.show();
    }
    private interface Job {Object run()throws Exception;}
    private interface Done {void run(Object value)throws Exception;}
    private void background(Job job,Done done){
        busy=true;draw();worker.submit(()->{try{Object result=job.run();runOnUiThread(()->{busy=false;if(isDestroyed())return;try{done.run(result);}catch(Exception e){error(e);}});}catch(Exception e){runOnUiThread(()->{busy=false;if(!isDestroyed())error(e);});}});
    }
    private void devices(){
        background(()->new JSONArray(PixelSource.get("device_list.json")),value->{
            JSONArray list=(JSONArray)value;List<String> labels=new ArrayList<>(),products=new ArrayList<>();
            labels.add("Random");products.add("");
            for(int i=0;i<list.length();i++){JSONObject item=list.getJSONObject(i);String model=item.getString("model"),product=item.getString("product");if(!model.startsWith("Pixel ")||!product.matches("[a-z0-9_]+"))continue;labels.add(model);products.add(product);}
            if(products.size()<2)throw new IllegalArgumentException("No Pixel profiles available");
            draw();final int[] selected={0};
            new AlertDialog.Builder(this).setTitle("Select Pixel device")
                .setSingleChoiceItems(labels.toArray(new String[0]),0,(d,n)->selected[0]=n)
                .setNegativeButton("Cancel",null)
                .setNeutralButton("Autopif",(d,w)->fetchSelected(labels,products,selected[0],true))
                .setPositiveButton("GitHub",(d,w)->fetchSelected(labels,products,selected[0],false)).show();
        });
    }
    private void fetchSelected(List<String> labels,List<String> products,int selected,boolean automatic){
        int index=selected==0?1+new java.security.SecureRandom().nextInt(products.size()-1):selected;
        final String model=labels.get(index),product=products.get(index);
        background(()->automatic?AutoPif.fetch(model,product):new AutoPif.Result(Profile.parse(PixelSource.get("device_prop/"+product+".prop"),true),false),value->{
            AutoPif.Result result=(AutoPif.Result)value;
            draft=Profile.replacement(result.profile,draft);
            source=model+(automatic?" · Autopif (Google)":" · KOWX712 GitHub");
            status=automatic?"Autopif fetched live Google Canary data into draft.":"GitHub profile fetched into draft.";
            if(result.inferredPatch)status+=" Security patch is inferred from the Canary month, not confirmed by the bulletin.";
            status+=" Review the profile and Save and apply.";draw();
        });
    }
    private JSONObject snapshot()throws Exception {
        JSONObject saved=new JSONObject();
        Map<String,String> configured=current();
        for(String key:Profile.KEYS.keySet())saved.put("persist.sys.pif."+Profile.KEYS.get(key),configured.get(key));
        saved.put("persist.sys.pif.version",property("persist.sys.pif.version",""));
        return saved;
    }
    private void writeSnapshot(JSONObject saved)throws Exception {Iterator<String> keys=saved.keys();while(keys.hasNext()){String key=keys.next();if(!key.equals("persist.sys.pif.version")&&!Profile.KEYS.containsValue(key.replace("persist.sys.pif.","")))throw new IllegalArgumentException("Invalid backup key");propertySet(key,saved.getString(key));}}
    private void apply(Map<String,String> requested){
        final Map<String,String> values=new LinkedHashMap<>(requested);final String label=source;
        background(()->{
            Profile.validate(values);JSONObject previous=snapshot();String master=property("persist.sys.unica.pif","true");
            if(!getPreferences(0).edit().putString("rollback",previous.toString()).commit())throw new IllegalStateException("Could not save rollback snapshot");
            try{
                propertySet("persist.sys.unica.pif","false");
                for(String key:Profile.KEYS.keySet())propertySet("persist.sys.pif."+Profile.KEYS.get(key),values.getOrDefault(key,"null"));
                propertySet("persist.sys.pif.version",label.length()>80?label.substring(0,80):label);
                propertySet("persist.sys.unica.pif",master);
            }catch(Exception e){try{writeSnapshot(previous);}finally{propertySet("persist.sys.unica.pif",master);}throw e;}
            return restart();
        },result->{draft=current();source="Current configuration";status=(String)result;draw();});
    }
    private String restart(){
        try{Class<?> utils=Class.forName("io.mesalabs.unica.settings.pif.PIFUtils");utils.getMethod("killGMS",android.content.Context.class).invoke(null,this);return "Configuration saved. Play services and Play Store stopped; they use the profile on next start.";}
        catch(Exception e){return "Configuration saved. Restart failed: "+message(e)+". Reboot to activate the new profile.";}
    }
    private void restore(){
        String raw=getPreferences(0).getString("rollback",null);if(raw==null){status="No previous configuration saved yet.";draw();return;}
        new AlertDialog.Builder(this).setTitle("Restore previous profile?").setMessage("Restores the saved properties and restarts Play services and Play Store.").setNegativeButton("Cancel",null).setPositiveButton("Restore",(d,w)->background(()->{
            JSONObject saved=new JSONObject(raw),previous=snapshot();String master=property("persist.sys.unica.pif","true");
            try{propertySet("persist.sys.unica.pif","false");writeSnapshot(saved);propertySet("persist.sys.unica.pif",master);}
            catch(Exception e){try{writeSnapshot(previous);}finally{propertySet("persist.sys.unica.pif",master);}throw e;}
            return restart();
        },result->{draft=current();source="Restored configuration";status=(String)result;draw();})).show();
    }
}
