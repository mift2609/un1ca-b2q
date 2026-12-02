// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;

/** Owns active video workers so pipe-based provider calls cannot leave an empty process. */
public final class VideoGenerationService extends Service {
    private static final String CHANNEL="video_generation";
    private static final String CANCEL="io.mesalabs.rezoss.qwen.CANCEL_VIDEO";
    private static final int NOTIFICATION=7302;
    private final Handler main=new Handler(Looper.getMainLooper());
    private VideoProvider.Job current;
    private int latestStartId;

    @Override public void onCreate(){
        super.onCreate();
        NotificationChannel channel=new NotificationChannel(CHANNEL,"Video generation",NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Shown while a video is being generated or downloaded.");
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        latestStartId=startId;
        String id=intent==null?null:intent.getStringExtra("job");
        VideoProvider.Job job=VideoProvider.findJob(id);
        if(intent!=null&&CANCEL.equals(intent.getAction())){
            if(job!=null)job.cancel();
            if(current==null)stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        // A recreated process has no live pipes/job: never replay a paid request.
        if(job==null){if(current==null)stopSelfResult(startId);return START_NOT_STICKY;}
        try{
            Intent cancel=new Intent(this,VideoGenerationService.class).setAction(CANCEL).putExtra("job",id);
            PendingIntent cancelAction=PendingIntent.getService(this,0,cancel,
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            Notification notification=new Notification.Builder(this,CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_upload)
                    .setContentTitle("Generating video")
                    .setContentText("Waiting for the video provider. You can cancel this request.")
                    .setOngoing(true).setOnlyAlertOnce(true)
                    .addAction(new Notification.Action.Builder(null,"Cancel",cancelAction).build())
                    .build();
            startForeground(NOTIFICATION,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            if(!job.started.compareAndSet(false,true))return START_NOT_STICKY;
            current=job;
            new Thread(()->{
                try{job.run();}
                finally{main.post(()->{
                    if(current==job){
                        current=null;
                        stopForeground(STOP_FOREGROUND_REMOVE);stopSelfResult(latestStartId);
                    }
                });}
            },"UN1CA-Video-foreground").start();
        }catch(RuntimeException failure){
            job.cancel();
            if(!job.started.get()){
                // Close provider resources and release its slot without submitting a request.
                new Thread(job,"UN1CA-Video-cancelled").start();
            }
            current=null;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
        }
        return START_NOT_STICKY;
    }
    @Override public void onTimeout(int startId,int foregroundServiceType){
        if(current!=null)current.cancel();
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){
        if(current!=null)current.cancel();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
