package com.moduli.runtime;
import android.app.*;
import android.content.*;
import android.os.Build;
import android.Manifest;
import android.content.pm.PackageManager;
public class ReminderReceiver extends BroadcastReceiver {
 @Override public void onReceive(Context context, Intent intent) {
  if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
  String title=intent.getStringExtra("title"); String body=intent.getStringExtra("body"); int id=intent.getIntExtra("id",(int)System.currentTimeMillis());
  Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(context,"moduli_reminders"):new Notification.Builder(context);
  b.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title==null?"Reminder":title).setContentText(body==null?"Your reminder is due.":body).setAutoCancel(true);
  NotificationManager nm=(NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE); if(nm!=null)nm.notify(id,b.build());
 }
}