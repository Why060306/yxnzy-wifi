package com.yxnzy.wifiauth;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {

    private WebView web;
    private SharedPreferences sp;
    private BroadcastReceiver statusRx;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        sp = getSharedPreferences("cfg", Context.MODE_PRIVATE);

        // 程序内不带任何预置账号密码：升级时把旧版存下的账号密码一次性抹掉，
        // 强制用户自己重新输入。用 commit() 确保标记立刻落盘，只执行一次。
        if (!sp.getBoolean("wiped_13", false)) {
            sp.edit().remove("acc").remove("pwd").putBoolean("wiped_13", true).commit();
        }

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);

        web.setWebViewClient(new WebViewClient());
        // 必须设置 WebChromeClient，否则页面里的 alert / confirm 弹窗不会出现
        web.setWebChromeClient(new WebChromeClient());
        web.setBackgroundColor(0xFF0B1220);
        web.addJavascriptInterface(new Bridge(), "AndroidApp");

        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");

        statusRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                String t = i.getStringExtra("text");
                boolean ok = i.getBooleanExtra("ok", false);
                pushStatus(t, ok);
            }
        };
        IntentFilter f = new IntentFilter("com.yxnzy.wifiauth.STATUS");
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusRx, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(statusRx, f);
        }
    }

    private void pushStatus(String text, boolean ok) {
        if (web == null || text == null) return;
        String js = "window.onNativeStatus && window.onNativeStatus(" + quote(text) + "," + ok + ")";
        web.post(new Runnable() {
            String code = js;
            @Override
            public void run() {
                try { web.evaluateJavascript(code, null); } catch (Throwable ignored) { }
            }
        });
    }

    private static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    /** 供网页调用的桥：读写账号密码、开关后台守护 */
    private class Bridge {

        /** 返回 "账号\n密码"，没保存过就是空串 */
        @JavascriptInterface
        public String getCfg() {
            return sp.getString("acc", "") + "\n" + sp.getString("pwd", "");
        }

        /** 用 commit() 同步落盘，返回是否真的写成功了（写完立刻回读校验） */
        @JavascriptInterface
        public boolean saveCfg(String acc, String pwd) {
            boolean ok = false;
            try {
                ok = sp.edit().putString("acc", acc).putString("pwd", pwd).commit();
            } catch (Throwable t) {
                ok = false;
            }
            // 再回读确认一次，防止个别机型 commit 了也读不回来
            String a = sp.getString("acc", "");
            String p = sp.getString("pwd", "");
            return ok && a.equals(acc) && p.equals(pwd);
        }

        @JavascriptInterface
        public boolean clearCfg() {
            boolean ok = false;
            try {
                ok = sp.edit().remove("acc").remove("pwd").putBoolean("guard", false).commit();
            } catch (Throwable t) {
                ok = false;
            }
            return ok && sp.getString("acc", "").length() == 0;
        }

        @JavascriptInterface
        public boolean guardOn() {
            return sp.getBoolean("guard", false);
        }

        @JavascriptInterface
        public void setGuard(final boolean on) {
            sp.edit().putBoolean("guard", on).apply();
            if (!on) {
                try { stopService(new Intent(MainActivity.this, AuthService.class)); } catch (Throwable ignored) { }
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent svc = new Intent(MainActivity.this, AuthService.class);
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
                        else startService(svc);
                    } catch (Throwable ignored) { }
                }
            });
        }

        @JavascriptInterface
        public String version() {
            return "1.4";
        }

        /** 跳到系统「应用详情」页，方便设置自启动/省电白名单 */
        @JavascriptInterface
        public void openAppSettings() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName()));
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    } catch (Throwable ignored) { }
                }
            });
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && web != null && web.canGoBack()) {
            web.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(statusRx); } catch (Throwable ignored) { }
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
