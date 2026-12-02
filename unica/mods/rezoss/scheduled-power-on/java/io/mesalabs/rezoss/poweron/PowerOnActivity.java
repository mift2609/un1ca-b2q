// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.poweron;

import android.app.*;
import android.content.*;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.text.DateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import io.mesalabs.unica.m3e.M3;

public final class PowerOnActivity extends Activity {
    // Match the UN1CA Settings toolbar, typography and inset cards.
    private TextView styleText(String value,int size,boolean detail) { return m.text(value,size,detail?m.onVar:m.on,false); }
    private LinearLayout settingsRoot(String title) {
        if(getActionBar()!=null)getActionBar().hide();
        getWindow().setDecorFitsSystemWindows(false);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;
        });
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPaddingRelative(dp(8),dp(4),dp(24),dp(4));bar.setMinimumHeight(dp(64));
        TextView back=styleText(getResources().getConfiguration().getLayoutDirection()==View.LAYOUT_DIRECTION_RTL?"›":"‹",36,false);
        back.setGravity(Gravity.CENTER);back.setContentDescription("Navigate up");back.setFocusable(true);
        android.util.TypedValue ripple=new android.util.TypedValue();
        if(getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,ripple,true)&&ripple.resourceId!=0)back.setBackgroundResource(ripple.resourceId);
        back.setOnClickListener(v->onBackPressed());bar.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView toolbarTitle=m.text(title,24,m.on,true);toolbarTitle.setPaddingRelative(dp(4),0,0,0);
        toolbarTitle.setAccessibilityHeading(true);
        bar.addView(toolbarTitle,new LinearLayout.LayoutParams(0,-2,1));root.addView(bar,new LinearLayout.LayoutParams(-1,-2));
        return root;
    }

    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinearLayout content;
    private AlertDialog timeDialog;
    private long draftOn,draftOff;
    private boolean separate,busy;
    private String message="";
    private interface Work { void run() throws Exception; }
    private int dp(int value) { return Math.round(value*getResources().getDisplayMetrics().density); }
    private long rounded(long seconds) { return (seconds+59)/60*60; }
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        try { PowerScheduler.migrate(this); }
        catch (Exception error) { message=error.getMessage(); }
        ScheduleEngine.State state=PowerScheduler.state(this);
        long now=System.currentTimeMillis()/1000;
        draftOff=state.off>=now+ScheduleRules.MIN_LEAD?state.off:rounded(now+ScheduleRules.MIN_LEAD);
        draftOn=state.on>=now+ScheduleRules.MIN_LEAD?state.on:rounded(now+ScheduleRules.MIN_LEAD);
        separate=state.off>0;
        if(separate) draftOn=Math.max(draftOn,draftOff+ScheduleRules.MIN_GAP);
        if (saved!=null) {
            draftOn=saved.getLong("on",draftOn); draftOff=saved.getLong("off",draftOff);
            separate=saved.getBoolean("separate",separate);
        }
    }
    @Override protected void onResume() { super.onResume(); draw(); }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putLong("on",draftOn); state.putLong("off",draftOff); state.putBoolean("separate",separate);
        super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy() {
        if(timeDialog!=null)timeDialog.dismiss();
        worker.shutdown();super.onDestroy();
    }
    @Override public void onBackPressed() {
        if (busy) { Toast.makeText(this,"Saving your schedule…",Toast.LENGTH_SHORT).show(); return; }
        super.onBackPressed();
    }
    private String date(long seconds) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(new Date(seconds*1000));
    }
    private M3 m;
    private String clock(long seconds) { return android.text.format.DateFormat.getTimeFormat(this).format(new Date(seconds*1000)); }
    private String day(long seconds) {
        Calendar at=Calendar.getInstance();at.setTimeInMillis(seconds*1000);Calendar today=Calendar.getInstance();
        int diff=(at.get(Calendar.YEAR)-today.get(Calendar.YEAR))*366+at.get(Calendar.DAY_OF_YEAR)-today.get(Calendar.DAY_OF_YEAR);
        return diff==0?"Today":diff==1?"Tomorrow":DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(seconds*1000));
    }
    /** Large tappable time card: the time is the most important thing on this page. */
    private View timeCard(String label,String icon,long seconds,Runnable action) {
        LinearLayout card=m.card(m.row,28);card.setPadding(dp(18),dp(18),dp(18),dp(18));
        TextView head=m.text(label,14,m.onVar,true);android.graphics.drawable.Drawable d=m.icon(icon,m.onVar,20);
        if(d!=null){head.setCompoundDrawablesRelativeWithIntrinsicBounds(d,null,null,null);head.setCompoundDrawablePadding(dp(8));}
        card.addView(head);
        TextView time=m.text(clock(seconds),44,m.primary,true);time.setIncludeFontPadding(false);m.stack(card,time,8);
        m.stack(card,m.text(day(seconds),14,m.onVar,false),4);
        card.setBackground(m.pressable(m.row,28,false));
        card.setContentDescription(label+", "+day(seconds)+" "+clock(seconds)+". Double tap to change.");
        m.clickable(card,()->{if(!busy)action.run();},!busy);
        return card;
    }
    private void setSeparate(boolean checked) {
        separate=checked;
        if(checked) {
            long minimum=ScheduleRules.pickerMinimum(false,true,draftOff,System.currentTimeMillis()/1000);
            draftOff=Math.max(draftOff,minimum);
            draftOn=Math.max(draftOn,draftOff+ScheduleRules.MIN_GAP);
        }
        message="";draw();
    }
    private void draw() {
        if(isDestroyed()) return;
        m=new M3(this);m.applyWindow();boolean dark=(getResources().getConfiguration().uiMode&0x30)==0x20;
        getWindow().getDecorView().setSystemUiVisibility(dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout root=settingsRoot("Power schedule");ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12),dp(4),dp(12),dp(28));scroll.addView(content);
        TextView intro=m.text("Choose when your phone turns off and starts again.",16,m.onVar,false);
        intro.setPadding(dp(12),0,dp(12),dp(20));content.addView(intro);
        if (!Build.DEVICE.matches("^(dm1q|dm2q|dm3q|b5q|q5q).*")) {
            M3.Group g=m.group(content);g.add(m.row("Not available","Power scheduling is supported on SM8550 Galaxy devices (S23 series, Z Flip5, Z Fold5)."));setContentView(root);return;
        }
        ScheduleEngine.State state=PowerScheduler.state(this);
        // Saved state first, so people see what will happen before they change it.
        if(state.on!=0 || !state.error.isEmpty() || !message.isEmpty()) {
            String detail=message.isEmpty()?state.error:message;boolean problem=!state.error.isEmpty()&&message.isEmpty()||state.uncertain;
            if(detail.isEmpty()) {
                if(state.uncertain) detail="The last change did not complete. Save a new schedule before shutting down.";
                else if(state.on<=System.currentTimeMillis()/1000) detail="The previous one-time schedule has ended.";
                else detail=(state.off>0?"Power off: "+date(state.off)+"\n":"")+"Power on: "+date(state.on);
            }
            LinearLayout status=m.card(problem?m.ec:m.okc,24);status.setPadding(dp(16),dp(14),dp(16),dp(14));int fg=problem?m.onEc:m.onOkc;
            TextView title=m.text(busy?"Saving…":"Saved schedule",15,fg,true);android.graphics.drawable.Drawable d=m.icon(problem?"alert":"check",fg,20);
            if(d!=null){title.setCompoundDrawablesRelativeWithIntrinsicBounds(d,null,null,null);title.setCompoundDrawablePadding(dp(10));}
            status.addView(title);TextView body=m.text(detail,14,fg,false);body.setPaddingRelative(dp(30),dp(4),0,0);status.addView(body);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);content.addView(status);
        }
        LinearLayout seg=m.segmented(new String[]{"Off and on","Power on only"},separate?0:1,i->{if(!busy&&(i==0)!=separate)setSeparate(i==0);});
        m.stack(content,seg,16);
        LinearLayout times=new LinearLayout(this);times.setOrientation(LinearLayout.HORIZONTAL);
        if(separate){times.addView(timeCard("Power off","moon",draftOff,()->pick(false)),new LinearLayout.LayoutParams(0,-2,1));}
        LinearLayout.LayoutParams onParams=new LinearLayout.LayoutParams(0,-2,1);if(separate)onParams.setMarginStart(dp(8));
        times.addView(timeCard("Power on","sun",draftOn,()->pick(true)),onParams);
        m.stack(content,times,12);
        m.note(content,separate?"Power off must be at least 5 minutes ahead. Power on must be at least 3 minutes after power off, within 7 days.":
                "Power on must be at least 5 minutes ahead. Choose to shut down now or later.");
        TextView save=separate?m.button("Save schedule",M3.FILLED,true,"check",()->{if(!busy)confirmPair();}):m.button("Save power-on time",M3.FILLED,true,"check",()->{if(!busy)saveChoices();});
        if(busy){save.setEnabled(false);save.setAlpha(0.45f);}
        m.stack(content,save,16);
        if(state.off>0) m.stack(content,m.button("Cancel automatic power off",M3.TEXT,false,()->{if(!busy)confirmCancel(false);}),8);
        if(state.on>0 || state.uncertain) m.stack(content,m.button("Cancel entire schedule",M3.DANGER,false,()->{if(!busy)confirmCancel(true);}),8);
        m.note(content,"Your PIN is required after startup. Keep enough battery charge for the scheduled power on.");
        setContentView(root);
    }
    private void pick(boolean powerOn) {
        long now=System.currentTimeMillis()/1000;
        long minimum=ScheduleRules.pickerMinimum(powerOn,separate,draftOff,now);
        long maximum=now+ScheduleRules.WEEK-(powerOn?0:ScheduleRules.MIN_GAP);
        if(minimum>maximum) {
            new AlertDialog.Builder(this).setTitle("Choose an earlier power-off time")
                    .setMessage("Keep both times within the next 7 days.").setPositiveButton("OK",null).show();return;
        }
        Calendar value=Calendar.getInstance();value.setTimeInMillis(minimum*1000);
        DatePickerDialog dateDialog=new DatePickerDialog(this,(view,y,m,d)->{
            value.set(y,m,d);
            pickTime(powerOn,value);
        },value.get(Calendar.YEAR),value.get(Calendar.MONTH),value.get(Calendar.DAY_OF_MONTH));
        dateDialog.getDatePicker().setMinDate(minimum*1000);
        dateDialog.getDatePicker().setMaxDate(maximum*1000);
        dateDialog.show();
    }
    private long selectedTime(Calendar day,TimePicker picker) {
        Calendar selected=(Calendar)day.clone();selected.setLenient(false);
        selected.set(Calendar.HOUR_OF_DAY,picker.getHour());selected.set(Calendar.MINUTE,picker.getMinute());
        selected.set(Calendar.SECOND,0);selected.set(Calendar.MILLISECOND,0);
        return selected.getTimeInMillis()/1000;
    }
    private void pickTime(boolean powerOn,Calendar day) {
        TimePicker picker=new TimePicker(this);
        picker.setIs24HourView(android.text.format.DateFormat.is24HourFormat(this));
        picker.setHour(day.get(Calendar.HOUR_OF_DAY));picker.setMinute(day.get(Calendar.MINUTE));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(powerOn?"Power-on time":"Power-off time")
                .setMessage("Choose a time at least 5 minutes ahead.").setView(picker)
                .setPositiveButton("OK",null).setNegativeButton("Cancel",null).create();
        timeDialog=dialog;
        Handler handler=new Handler(Looper.getMainLooper());
        Runnable update=new Runnable() {
            public void run() {
                if(!dialog.isShowing())return;
                long now=System.currentTimeMillis()/1000;
                long minimum=ScheduleRules.pickerMinimum(powerOn,separate,draftOff,now);
                String hint="Current time: "+date(now)+"\nEarliest time: "+date(minimum);
                boolean valid=true;
                try {ScheduleRules.validateSelection(selectedTime(day,picker),powerOn,separate,draftOff,now);}
                catch(IllegalArgumentException error) {valid=false;hint+="\nChoose a time within the allowed range.";}
                dialog.setMessage(hint);
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(valid);
            }
        };
        Runnable tick=new Runnable() {
            public void run() {update.run();if(dialog.isShowing())handler.postDelayed(this,1000);}
        };
        dialog.setOnShowListener(shown->{
            picker.setOnTimeChangedListener((view,h,m)->update.run());
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
                try {
                    picker.clearFocus();
                    long selected=selectedTime(day,picker);
                    ScheduleRules.validateSelection(selected,powerOn,separate,draftOff,System.currentTimeMillis()/1000);
                    if(powerOn)draftOn=selected;
                    else {draftOff=selected;if(separate)draftOn=Math.max(draftOn,draftOff+ScheduleRules.MIN_GAP);}
                    dialog.dismiss();message="";draw();if(powerOn&&!separate)saveChoices();
                }catch(IllegalArgumentException invalid){update.run();}
            });
            tick.run();
        });
        dialog.setOnDismissListener(closed->{
            handler.removeCallbacks(tick);if(timeDialog==dialog)timeDialog=null;
        });
        dialog.show();
    }
    private boolean validDraft() {
        try {ScheduleRules.validate(draftOn,separate?draftOff:0,System.currentTimeMillis()/1000);return true;}
        catch(IllegalArgumentException invalid) {
            new AlertDialog.Builder(this).setTitle("Choose a later time").setMessage(invalid.getMessage())
                    .setPositiveButton("OK",null).show();return false;
        }
    }
    private void saveChoices() {
        if(!validDraft())return;
        new AlertDialog.Builder(this).setTitle("Power on: "+date(draftOn))
                .setItems(new String[]{"Save and Shutdown Now","Save and I'll shutdown manually"},(dialog,which)->{
                    if(which==0) new AlertDialog.Builder(this).setTitle("Shut down now?")
                            .setMessage("Save power on for "+date(draftOn)+" and shut down this phone now. Save any open work first.")
                            .setNegativeButton("Cancel",null).setPositiveButton("Save and Shutdown Now",(d,w)->save(true)).show();
                    else save(false);
                }).setNegativeButton("Cancel",null).show();
    }
    private void confirmPair() {
        if(!validDraft())return;
        new AlertDialog.Builder(this).setTitle("Save power schedule?")
                .setMessage("Power off: "+date(draftOff)+"\nPower on: "+date(draftOn)+
                        "\n\nYour phone will shut down automatically at the selected power-off time.")
                .setNegativeButton("Cancel",null).setPositiveButton("Save schedule",(dialog,which)->save(false)).show();
    }
    private void save(boolean now) {
        final long on=draftOn,off=separate?draftOff:0;
        perform(()->PowerScheduler.save(this,on,off,now),now?"Power-on time saved. Shutting down…":
                off>0?"Power-off and power-on times saved.":"Power-on time saved. Shut down your phone when you're ready.");
    }
    private void confirmCancel(boolean all) {
        new AlertDialog.Builder(this).setTitle(all?"Cancel entire schedule?":"Cancel automatic power off?")
                .setMessage(all?"Clear both the power-off and power-on schedule?":"Keep the saved power-on time and cancel automatic shutdown?")
                .setNegativeButton("Keep",null).setPositiveButton("Cancel schedule",(dialog,which)->
                        perform(()->PowerScheduler.cancel(this,all),all?"Power schedule cancelled.":"Automatic power off cancelled. Power on is still saved.")).show();
    }
    private void perform(Work work,String success) {
        if(busy) return;busy=true;message="";draw();
        worker.execute(()->{
            String result;
            try {work.run();result=success;}
            catch(Exception error) { result=error.getMessage()==null?"The schedule could not be saved.":error.getMessage(); }
            final String text=result;
            runOnUiThread(()->{busy=false;if(isDestroyed())return;message=text;draw();});
        });
    }
}
