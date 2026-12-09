package com.uygulama.mayple;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;

public class MainActivity extends Activity {

    private static final int REQ_FILE = 1;
    private static final int REQ_AUDIO = 2;

    private WebView webView;
    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest pendingPermission;
    private final Map<String, Item> downloads = new HashMap<String, Item>();
    private int counter = 0;

    private static class Item {
        OutputStream os;
        Uri uri;
        String path;
        String name;
    }

    private static final String DL_SCRIPT =
        "(function(){"
        + "if(window.__mayDl){return;} window.__mayDl=true;"
        + "function save(a){"
        + "var name=a.download||'dosya';"
        + "fetch(a.href).then(function(r){return r.blob();}).then(function(b){"
        + "var id=AndroidBridge.begin(name,b.type||'application/octet-stream');"
        + "var CH=3*1024*1024,pos=0;"
        + "function next(){"
        + "if(pos>=b.size){AndroidBridge.end(id);return;}"
        + "var part=b.slice(pos,pos+CH);pos+=CH;"
        + "var fr=new FileReader();"
        + "fr.onload=function(){AndroidBridge.append(id,String(fr.result).split(',')[1]);next();};"
        + "fr.readAsDataURL(part);}"
        + "next();"
        + "});}"
        + "var orig=HTMLAnchorElement.prototype.click;"
        + "HTMLAnchorElement.prototype.click=function(){"
        + "if(this.hasAttribute('download')&&/^(blob:|data:)/.test(this.href)){save(this);return;}"
        + "return orig.call(this);};"
        + "document.addEventListener('click',function(e){"
        + "var a=e.target&&e.target.closest?e.target.closest('a[download]'):null;"
        + "if(a&&/^(blob:|data:)/.test(a.href)){e.preventDefault();save(a);}},true);"
        + "})();";

    private class Bridge {
        @JavascriptInterface
        public String begin(String name, String mime) {
            try {
                String fname = name.replaceAll("[^A-Za-z0-9._-]", "_");
                Item it = new Item();
                it.name = fname;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, fname);
                    v.put(MediaStore.Downloads.MIME_TYPE, mime);
                    v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    v.put(MediaStore.Downloads.IS_PENDING, 1);
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    it.uri = u;
                    it.os = getContentResolver().openOutputStream(u);
                } else {
                    File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null) {
                        dir = getFilesDir();
                    }
                    File f = new File(dir, fname);
                    it.path = f.getAbsolutePath();
                    it.os = new FileOutputStream(f);
                }
                counter++;
                String id = String.valueOf(counter);
                downloads.put(id, it);
                return id;
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void append(String id, String b64) {
            Item it = downloads.get(id);
            if (it == null) {
                return;
            }
            try {
                it.os.write(Base64.decode(b64, Base64.DEFAULT));
            } catch (Exception e) {
                // yoksay
            }
        }

        @JavascriptInterface
        public void end(String id) {
            Item it = downloads.remove(id);
            if (it == null) {
                return;
            }
            try {
                it.os.close();
                if (it.uri != null && Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(it.uri, v, null, null);
                }
            } catch (Exception e) {
                // yoksay
            }
            final String msg = it.uri != null
                    ? "Indirilenler klasörüne kaydedildi: " + it.name
                    : "Kaydedildi: " + it.path;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);

        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                }
                fileCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        boolean wantsAudio = false;
                        for (String r : request.getResources()) {
                            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) {
                                wantsAudio = true;
                            }
                        }
                        if (!wantsAudio) {
                            request.deny();
                            return;
                        }
                        if (Build.VERSION.SDK_INT < 23
                                || checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED) {
                            request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                        } else {
                            pendingPermission = request;
                            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
                        }
                    }
                });
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)
                        || "mailto".equals(scheme) || "tel".equals(scheme)) {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(DL_SCRIPT, null);
            }
        });

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl("file:///android_asset/index.html");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE) {
            if (fileCallback != null) {
                fileCallback.onReceiveValue(
                        WebChromeClient.FileChooserParams.parseResult(resultCode, data));
                fileCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO && pendingPermission != null) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                pendingPermission.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            } else {
                pendingPermission.deny();
            }
            pendingPermission = null;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
