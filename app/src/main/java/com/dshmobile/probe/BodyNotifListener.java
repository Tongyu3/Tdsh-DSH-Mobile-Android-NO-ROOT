package com.dshmobile.probe;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * 手机感知（身体读数）的通知事件监听器。
 *
 * <p>隐私红线：仅在用户主动开启「手机感知」后工作，且只记录应用包名与时间戳，
 * 绝不读取通知标题、正文或发送人。
 */
public class BodyNotifListener extends NotificationListenerService {
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (!PhoneBodySensor.isEnabled(this)) return;
            if (sbn == null) return;
            String pkg = sbn.getPackageName();
            if (pkg == null || pkg.isEmpty() || pkg.equals(getPackageName())) return;
            PhoneBodySensor.onNotificationPosted(this, pkg);
        } catch (Throwable ignore) { }
    }
}
