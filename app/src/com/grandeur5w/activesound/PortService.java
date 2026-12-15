package com.grandeur5w.activesound;
import android.app.*;import android.content.*;import android.os.*;
/** Owns preparation and output. Boot/power-on wakes can auto-start sound when enabled. */
public final class PortService extends Service{
 static final String PREPARE="com.grandeur5w.activesound.PREPARE_ON_WAKE";
 static final String EXTRA_AUTO_START="autoStart";
 private StudioTransport transport;
 private final Handler handler=new Handler();private int latestStart;private PortSession ownedSession;
 private boolean watchWake;
 private final BroadcastReceiver displayWake=new BroadcastReceiver(){public void onReceive(Context c,Intent i){
  if(!watchWake||i==null)return;
  String action=i.getAction();
  if(StudioWakeReceiver.ACTION_ACC_STATUS_CHANGED.equals(action)){
   android.util.Log.i("ASD_WAKE","시동 ACC 복귀 · 자동 시작 확인");
   PortController.get(PortService.this).requestStartupPreparation(false,true);
  }else if(Intent.ACTION_SCREEN_ON.equals(action)){
   android.util.Log.i("ASD_WAKE","음원 준비 요청 · 화면 복귀");
   PortController.get(PortService.this).requestStartupPreparation(false,false);
  }
 }};
 private final Runnable monitor=new Runnable(){public void run(){
  PortController c=PortController.get(PortService.this);
  if(!watchWake&&c.session==null&&!c.on&&!c.loading&&!c.inputRequested){stopForeground(true);stopSelfResult(latestStart);return;}
  if(!watchWake)handler.postDelayed(this,500);
 }};
 @Override public void onCreate(){super.onCreate();IntentFilter f=new IntentFilter(Intent.ACTION_SCREEN_ON);f.addAction(StudioWakeReceiver.ACTION_ACC_STATUS_CHANGED);registerReceiver(displayWake,f);}
 @Override public IBinder onBind(Intent i){if(transport==null)transport=new StudioTransport(this);return transport.binder();}
 @Override public int onStartCommand(Intent i,int flags,int id){
  latestStart=id;PortController c=PortController.get(this);ownedSession=c.session;watchWake=c.vehicleHardware;
  Intent open=new Intent(this,StudioActivity.class);
  Notification n=new Notification.Builder(this).setSmallIcon(android.R.drawable.ic_media_play)
   .setContentTitle(EnglishUi.text("N 액티브 사운드 스튜디오")).setContentText(EnglishUi.text(c.autoStartEnabled?"시동 시 자동 재생 · 앱에서 ON/OFF":"시동 음원 준비 · 사운드는 앱에서 ON/OFF"))
   .setContentIntent(PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT)).setOngoing(true).build();
  startForeground(104,n);
  if(watchWake&&(i==null||PREPARE.equals(i.getAction())))c.requestStartupPreparation(false,i==null||i.getBooleanExtra(EXTRA_AUTO_START,true));
  else if(i!=null&&PowerControlContract.TOGGLE.equals(i.getAction())){
   String request=PowerControlContract.requestId(i);
   if(request!=null)c.protectedToggle(request,PowerControlContract.issuedAt(i));
  }
  handler.removeCallbacks(monitor);
  if(!watchWake)handler.postDelayed(monitor,1000);
  return watchWake?START_STICKY:START_NOT_STICKY;
 }
 @Override public void onDestroy(){handler.removeCallbacks(monitor);unregisterReceiver(displayWake);if(transport!=null)transport.close();PortController c=PortController.get(this);if(ownedSession!=null&&c.session==ownedSession&&!ownedSession.finished)c.dispatch("power",off());super.onDestroy();}
 @Override public void onTaskRemoved(Intent i){PortController c=PortController.get(this);c.dispatch("power",off());c.stopVehicleInput();if(!watchWake)stopSelf();}
 private org.json.JSONObject off(){org.json.JSONObject j=new org.json.JSONObject();try{j.put("on",false);}catch(Exception ignored){}return j;}
}
