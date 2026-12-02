// SPDX-License-Identifier: GPL-3.0-or-later
package com.unica.genvideo;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** API-only options: never changes Samsung's option enums or protobuf input. */
public final class ApiVideoOptions {
    private static final String PREFS="unica_api_video_options";
    private static final java.util.WeakHashMap<View,Boolean> attached=new java.util.WeakHashMap<>();
    public static int popupHeight(View root,int original){
        return attached.containsKey(root)?ViewGroup.LayoutParams.WRAP_CONTENT:original;
    }
    private static final java.util.concurrent.ConcurrentHashMap<String,Integer> presetSeconds=new java.util.concurrent.ConcurrentHashMap<>();
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(PREFS,0);}
    private static int id(Context c,String type,String name){return c.getResources().getIdentifier(name,type,c.getPackageName());}
    private static View find(View root,String name){return root.findViewById(id(root.getContext(),"id",name));}
    private static Object field(Object obj,String name)throws Exception {
        for(Class<?> cls=obj.getClass();cls!=null;cls=cls.getSuperclass()){
            try{Field f=cls.getDeclaredField(name);f.setAccessible(true);return f.get(obj);}
            catch(NoSuchFieldException ignored){}
        }
        throw new NoSuchFieldException(name);
    }
    public static String resolution(Context c,String original){
        String value=prefs(c).getString("resolution","720p");
        return value.matches("360p|720p|1080p|4k")?value:original;
    }
    public static int seconds(Context c,String preset,int original){
        int value=prefs(c).getInt("seconds",0);
        if(value==5||value==10||value==15)return value;
        Integer duration=preset==null?null:presetSeconds.get(preset);
        return duration==null?original:duration;
    }
    public static void capturePreset(Object request){
        try{
            Object controller=field(request,"c");
            Object selected=field(controller,"n0");
            String preset=(String)field(selected,"a");
            int duration=(Integer)field(selected,"e");
            if(preset!=null&&duration>=3&&duration<=15)presetSeconds.put(preset,duration);
        }catch(Exception ignored){}
    }
    private static TextView chip(Context c){
        View template=LayoutInflater.from(c).inflate(id(c,"layout","gen_video_format_popup"),null,false);
        TextView result=(TextView)find(template,"gen_video_format_res_720");
        ((ViewGroup)result.getParent()).removeView(result);
        result.setId(View.NO_ID);
        return result;
    }
    private static void choices(LinearLayout parent,String[] labels,String[] values,String key,String selected){
        Context c=parent.getContext();List<TextView> chips=new ArrayList<>();
        for(int i=0;i<labels.length;i++){
            if(i%2==0){
                LinearLayout row=new LinearLayout(c);row.setOrientation(LinearLayout.HORIZONTAL);
                parent.addView(row,new LinearLayout.LayoutParams(-1,-2));
            }
            LinearLayout row=(LinearLayout)parent.getChildAt(parent.getChildCount()-1);
            TextView item=chip(c);String value=values[i];item.setText(labels[i]);
            item.setContentDescription(labels[i]);item.setSelected(value.equals(selected));
            item.setMinimumWidth(0);item.setMinWidth(0);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
            int gap=(int)(8*c.getResources().getDisplayMetrics().density);
            lp.setMargins(0,0,i%2==0?gap:0,gap);
            row.addView(item,lp);chips.add(item);
            item.setOnClickListener(v->{
                SharedPreferences.Editor edit=prefs(c).edit();
                if("seconds".equals(key))edit.putInt(key,Integer.parseInt(value));
                else edit.putString(key,value);
                if(edit.commit())for(TextView other:chips)other.setSelected(other==item);
            });
        }
    }
    public static void attach(View root,Object owner){
        if(!RomVideoClient.backendEnabled(root.getContext()))return;
        try{
            TextView res=(TextView)find(root,"gen_video_format_res_720");
            LinearLayout resolution=(LinearLayout)res.getParent();
            // Keep original views alive for Samsung's refresh handler, but hidden.
            res.setVisibility(View.GONE);resolution.setOrientation(LinearLayout.VERTICAL);
            LinearLayout resolutions=new LinearLayout(root.getContext());resolutions.setOrientation(LinearLayout.VERTICAL);
            resolution.addView(resolutions);
            choices(resolutions,new String[]{"360p","720p","1080p","4K"},
                    new String[]{"360p","720p","1080p","4k"},"resolution",resolution(root.getContext(),"720p"));
            TextView resolutionLabel=(TextView)find(root,"gen_video_resolution_text");
            resolutionLabel.setText(resolutionLabel.getText()+" (API)");
            TextView durationLabel=(TextView)find(root,"gen_video_duration_text");
            durationLabel.setText(durationLabel.getText()+" (API)");
            find(root,"gen_video_format_duration_row").setVisibility(View.GONE);
            find(root,"gen_video_format_dur_set_by_preset").setVisibility(View.GONE);
            LinearLayout duration=new LinearLayout(root.getContext());duration.setOrientation(LinearLayout.VERTICAL);
            ((LinearLayout)root).addView(duration);
            String preset=root.getContext().getString(id(root.getContext(),"string","gen_video_format_set_by_preset"));
            choices(duration,new String[]{preset,"5s","10s","15s"},
                    new String[]{"0","5","10","15"},"seconds",
                    Integer.toString(prefs(root.getContext()).getInt("seconds",0)));
            attached.put(root,Boolean.TRUE);
        }catch(RuntimeException failure){
            android.util.Log.e("UN1CA_VIDEO","Cannot attach API video options",failure);
        }
    }
}
