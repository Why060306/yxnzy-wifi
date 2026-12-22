package com.yxnzy.wifiauth;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * 后台守护：每 30 秒探测一次是否还能真正上网。
 * 探测失败（被认证页劫持 / 已掉线）就立刻重新提交 Dr.COM 认证，最多连试 2 轮。
 */
public class AuthService extends Service {

    private static final String TAG = "YXNZY";
    private static final int NID = 1001;
    private static final String CHANNEL = "guard";
    private static final String PORTAL = "10.210.1.26";
    private static final int PORT = 801;
    private static final long PERIOD = 30000L;

    private Handler handler;
    private Runnable loop;
    private volatile boolean running = false;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(NID, buildNotification("守护中：正在检测网络…", false));
        handler = new Handler(Looper.getMainLooper());
        loop = new Runnable() {
            @Override
            public void run() {
                tick();
                if (running) handler.postDelayed(this, PERIOD);
            }
        };
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        running = true;
        if (handler != null) {
            handler.removeCallbacks(loop);
            handler.post(loop);
        }
        return START_STICKY;
    }

    private void tick() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                work();
            }
        }).start();
    }

    private void work() {
        SharedPreferences sp = getSharedPreferences("cfg", Context.MODE_PRIVATE);
        String acc = sp.getString("acc", "");
        String pwd = sp.getString("pwd", "");
        String suffix = sp.getString("suffix", "");

        if (acc.length() == 0 || pwd.length() == 0) {
            setStatus("还没填账号密码，请打开 App 填写", false);
            return;
        }

        if (!hasNetwork()) {
            setStatus("未连接 WiFi / 无网络", false);
            return;
        }

        if (probe()) {
            setStatus("在线正常 · " + hm(), true);
            return;
        }

        setStatus("检测到掉线，正在自动恢复…", false);
        boolean ok = false;
        for (int i = 0; i < 2 && !ok; i++) {
            login(acc, pwd, suffix);
            sleep(2600);
            ok = probe();
        }
        if (ok) {
            setStatus("掉线已自动恢复 · " + hm(), true);
        } else {
            setStatus("恢复失败，30 秒后重试", false);
        }
    }

    /** 探测是否真的能上网：拿到真正的图片才算通，被门户劫持会返回网页 */
    private boolean probe() {
        HttpURLConnection c = null;
        try {
            URL u = new URL("http://www.baidu.com/favicon.ico?_=" + System.currentTimeMillis());
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            int code = c.getResponseCode();
            if (code != 200 && code != 304) return false;
            String ct = c.getContentType();
            if (ct != null && ct.toLowerCase().contains("image")) return true;
            // 有的环境 contentType 不准，退一步看长度
            int len = c.getContentLength();
            return ct == null && len > 0 && len < 100000;
        } catch (Throwable t) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void login(String acc, String pwd, String suffix) {
        HttpURLConnection c = null;
        try {
            String q = "c=Portal&a=login&callback=dr1003&login_method=1"
                    + "&user_account=" + URLEncoder.encode(",0," + acc + suffix, "UTF-8")
                    + "&user_password=" + URLEncoder.encode(pwd, "UTF-8")
                    + "&wlan_user_ip=&wlan_user_ipv6=&wlan_user_mac=&wlan_ac_ip=&wlan_ac_name="
                    + "&jsVersion=4.X&v=" + (1000 + (int) (Math.random() * 8000)) + "&lang=zh";
            URL u = new URL("http://" + PORTAL + ":" + PORT + "/eportal/?" + q);
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(7000);
            c.setReadTimeout(7000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android)");
            c.setRequestProperty("Referer", "http://" + PORTAL + "/");
            InputStream in = c.getInputStream();
            byte[] buf = new byte[1024];
            int n;
            StringBuilder sb = new StringBuilder();
            while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
            in.close();
            Log.i(TAG, "login -> " + sb);
        } catch (Throwable t) {
            Log.w(TAG, "login failed: " + t);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private boolean hasNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return true;
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    private static String hm() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return String.format("%02d:%02d", c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE));
    }

    private void setStatus(final String text, final boolean ok) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                nm.notify(NID, buildNotification(text, ok));
                // 只广播给已在前台的界面用，避免拉起新界面
                sendBroadcast(new Intent("com.yxnzy.wifiauth.STATUS").putExtra("text", text).putExtra("ok", ok));
            }
        });
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHANNEL, "校园网守护", NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text, boolean ok) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        b.setContentTitle(ok ? "校园网已连接" : "校园网守护中")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                        : PendingIntent.FLAG_UPDATE_CURRENT);
        b.setContentIntent(pi);
        return b.build();
    }

    @Override
    public void onDestroy() {
        running = false;
        if (handler != null) handler.removeCallbacks(loop);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
