package br.concord;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipDescription;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.view.inputmethod.InputContentInfo;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Abre o site publicado: toda atualização do site já é a atualização do app. */
public class MainActivity extends Activity {
    private static final String HOST = "richardbryanlr.github.io";
    private static final String URL = "https://" + HOST + "/concord/";
    private static final int ASK_MIC = 1, PICK_FILE = 2;
    private static final int MAX_IMAGE = 10 * 1024 * 1024;

    private static MainActivity current;

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private WebView web;
    private View fullscreen;
    private WebChromeClient.CustomViewCallback fullscreenDone;
    private PermissionRequest micRequest;
    private ValueCallback<Uri[]> fileCallback;
    private MicBubble bubble;
    private boolean inCall, failed, micOn = true;

    /** Executa uma função de window.concord na página. Devolve false se o app não está aberto. */
    static boolean run(String fn) {
        if (current == null) return false;
        current.js("concord." + fn + "()", null);
        return true;
    }

    private void js(String code, ValueCallback<String> result) {
        web.evaluateJavascript(code, result);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        current = this;
        bubble = new MicBubble(this, () -> run("toggleMic"));

        web = new KeyboardImageWebView(this);
        web.setBackgroundColor(getColor(R.color.bg));
        root = new FrameLayout(this);
        root.addView(web);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                if (fullscreen != null) i = Insets.NONE;
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            }
            return v.onApplyWindowInsets(insets);
        });

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        web.addJavascriptInterface(new Bridge(), "ConcordNative");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.loadUrl(URL);
    }

    // Fora do app durante a chamada, a bolha de mutar aparece por cima dos outros apps
    @Override
    protected void onStart() {
        super.onStart();
        bubble.hide();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (inCall) bubble.show(micOn);
    }

    @Override
    protected void onDestroy() {
        CallService.hide(this);
        bubble.hide();
        if (current == this) current = null;
        if (web != null) web.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (fullscreen != null) {
            fullscreenDone.onCustomViewHidden();
            return;
        }
        js("!!(window.concord && concord.back())", closed -> {
            if (!"true".equals(closed)) moveTaskToBack(true);
        });
    }

    // ---------------- Microfone ----------------

    private boolean has(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private void askMic(PermissionRequest request) {
        List<String> missing = new ArrayList<>();
        if (!has(Manifest.permission.RECORD_AUDIO)) missing.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 31 && !has(Manifest.permission.BLUETOOTH_CONNECT)) missing.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) missing.add(Manifest.permission.POST_NOTIFICATIONS);
        micRequest = request;
        if (missing.isEmpty()) answerMic();
        else requestPermissions(missing.toArray(new String[0]), ASK_MIC);
    }

    private void answerMic() {
        PermissionRequest r = micRequest;
        micRequest = null;
        if (r == null) return;
        if (has(Manifest.permission.RECORD_AUDIO)) r.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
        else r.deny();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code == ASK_MIC) answerMic();
    }

    // ---------------- Imagens ----------------

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code != PICK_FILE || fileCallback == null) return;
        Uri[] files = null;
        if (result == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                files = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < files.length; i++) files[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) files = new Uri[]{data.getData()};
        }
        fileCallback.onReceiveValue(files);
        fileCallback = null;
    }

    /** Recebe GIFs e figurinhas escolhidos no próprio teclado. */
    private class KeyboardImageWebView extends WebView {
        KeyboardImageWebView(Context c) {
            super(c);
        }

        @Override
        public InputConnection onCreateInputConnection(EditorInfo info) {
            InputConnection base = super.onCreateInputConnection(info);
            if (base == null) return null;
            info.contentMimeTypes = new String[]{"image/gif", "image/webp", "image/png", "image/jpeg"};
            return new InputConnectionWrapper(base, false) {
                @Override
                public boolean commitContent(InputContentInfo content, int flags, Bundle opts) {
                    new Thread(() -> sendKeyboardImage(content, flags)).start();
                    return true;
                }
            };
        }
    }

    private void sendKeyboardImage(InputContentInfo content, int flags) {
        try {
            if ((flags & InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION) != 0) content.requestPermission();
            String mime = mimeOf(content.getDescription());
            if (mime == null) return;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = getContentResolver().openInputStream(content.getContentUri())) {
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_IMAGE) return;
                }
            }
            String b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            main.post(() -> {
                if (current == this) js("concord.keyboardImage('" + mime + "','" + b64 + "')", null);
            });
        } catch (Exception ignored) {
        } finally {
            content.releasePermission();
        }
    }

    private static String mimeOf(ClipDescription d) {
        for (String m : new String[]{"image/gif", "image/webp", "image/png", "image/jpeg"}) if (d.hasMimeType(m)) return m;
        return null;
    }

    // ---------------- Página ----------------

    private class Bridge {
        @JavascriptInterface
        public void callStarted(boolean on) {
            main.post(() -> {
                inCall = true;
                micOn = on;
                try {
                    CallService.show(MainActivity.this, micOn);
                } catch (RuntimeException ignored) { // Android recusou iniciar com o app em segundo plano
                }
                offerBubble();
            });
        }

        @JavascriptInterface
        public void micChanged(boolean on) {
            main.post(() -> {
                micOn = on;
                if (!inCall) return;
                CallService.update(MainActivity.this, micOn);
                bubble.update(micOn);
            });
        }

        @JavascriptInterface
        public void callEnded() {
            main.post(MainActivity.this::endCall);
        }
    }

    private void endCall() {
        inCall = false;
        CallService.hide(this);
        bubble.hide();
    }

    /** Na primeira chamada, explica a bolha e leva à permissão de sobrepor a outros apps. Pergunta uma vez só. */
    private void offerBubble() {
        if (MicBubble.allowed(this) || isFinishing()) return;
        SharedPreferences prefs = getSharedPreferences("bubble", MODE_PRIVATE);
        if (prefs.getBoolean("asked", false)) return;
        prefs.edit().putBoolean("asked", true).apply();
        new AlertDialog.Builder(this)
                .setTitle("Mutar de qualquer tela")
                .setMessage("Durante a chamada, o Concord pode mostrar um botão flutuante de microfone por cima dos outros apps. "
                        + "Para isso, permita que ele apareça sobre outros apps.")
                .setPositiveButton("Permitir", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                    } catch (ActivityNotFoundException ignored) {
                    }
                })
                .setNegativeButton("Agora não", null)
                .show();
    }

    private class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if (HOST.equals(r.getUrl().getHost())) return false;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl()));
            } catch (ActivityNotFoundException ignored) {
            }
            return true;
        }

        @Override
        public void onPageStarted(WebView v, String url, Bitmap icon) {
            endCall(); // página nova, chamada antiga acabou
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (!r.isForMainFrame() || failed) return;
            failed = true;
            v.loadDataWithBaseURL(null, "<meta name=viewport content='width=device-width'><body style='margin:0;height:100vh;"
                    + "display:grid;place-items:center;background:#120e17;color:#f5f0f9;font:18px sans-serif'>Sem internet", "text/html", "utf-8", null);
            main.postDelayed(() -> {
                failed = false;
                if (current == MainActivity.this) v.loadUrl(URL);
            }, 4000);
        }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            endCall();
            recreate();
            return true;
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public void onPermissionRequest(PermissionRequest r) {
            boolean mic = r.getResources().length == 1 && PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r.getResources()[0]);
            if (mic && HOST.equals(r.getOrigin().getHost())) askMic(r);
            else r.deny();
        }

        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (fileCallback != null) fileCallback.onReceiveValue(null);
            fileCallback = callback;
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, params.getAcceptTypes())
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
            try {
                startActivityForResult(pick, PICK_FILE);
                return true;
            } catch (ActivityNotFoundException e) {
                fileCallback = null;
                return false;
            }
        }

        @Override
        public void onShowCustomView(View v, CustomViewCallback done) {
            fullscreen = v;
            fullscreenDone = done;
            root.addView(v);
            web.setVisibility(View.INVISIBLE);
            setBars(false);
        }

        @Override
        public void onHideCustomView() {
            if (fullscreen == null) return;
            root.removeView(fullscreen);
            fullscreen = null;
            web.setVisibility(View.VISIBLE);
            setBars(true);
        }

        private void setBars(boolean show) {
            getWindow().getDecorView().setSystemUiVisibility(show ? 0
                    : View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            root.requestApplyInsets();
        }
    }
}
