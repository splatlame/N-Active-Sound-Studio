package com.grandeur5w.activesound;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

/** V039/NE boot and wake hints start PortService for fast preparation and optional auto-start. */
public final class StudioWakeReceiver extends BroadcastReceiver {
    static final String ACTION_ACC_STATUS_CHANGED = "com.hkmc.intent.action.ACTION_ACC_STATUS_CHANGED";

    static boolean isAutoStartWake(String action) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "com.hkmc.intent.action.SYSTEM_POWERON".equals(action)
                || ACTION_ACC_STATUS_CHANGED.equals(action);
    }

    static boolean isWake(String action) {
        return isAutoStartWake(action)
                || "com.mobis.intent.action.SCREEN_ON".equals(action);
    }

    static boolean isStorageWake(Intent intent) {
        if (intent == null || !Intent.ACTION_MEDIA_MOUNTED.equals(intent.getAction())) return false;
        Uri data=intent.getData();
        if(data==null||!"file".equals(data.getScheme()))return false;
        String path=data.getPath();
        return "/storage/upgrade".equals(path)||"/storage/usb0".equals(path);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if(intent==null||(!isWake(intent.getAction())&&!isStorageWake(intent))||!new Profile().matches)return;
        try{
            boolean autoStart=isAutoStartWake(intent.getAction());
            context.startService(new Intent(context,PortService.class).setAction(PortService.PREPARE).putExtra(PortService.EXTRA_AUTO_START,autoStart));
            Log.i("ASD_WAKE",(autoStart?"시동 자동 준비 요청 · ":"음원 준비 요청 · ")+intent.getAction());
        }catch(RuntimeException failure){Log.w("ASD_WAKE","음원 준비 서비스 시작 실패",failure);}
    }
}
