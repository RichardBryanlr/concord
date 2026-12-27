package br.concord;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** Bolha por cima dos outros apps durante a chamada: tocar muta e desmuta, arrastar muda de lugar. */
final class MicBubble {
    private final Context app;
    private final WindowManager wm;
    private final SharedPreferences prefs;
    private final Runnable onTap;

    private FrameLayout view;
    private ImageView icon;
    private GradientDrawable bg;
    private WindowManager.LayoutParams lp;

    MicBubble(Context c, Runnable onTap) {
        app = c.getApplicationContext();
        wm = app.getSystemService(WindowManager.class);
        prefs = app.getSharedPreferences("bubble", Context.MODE_PRIVATE);
        this.onTap = onTap;
    }

    /** O Android só deixa aparecer sobre outros apps com a permissão "Sobrepor a outros apps". */
    static boolean allowed(Context c) {
        return Settings.canDrawOverlays(c);
    }

    void show(boolean micOn) {
        if (view == null) {
            if (!allowed(app)) return;
            build();
            try {
                wm.addView(view, lp);
            } catch (RuntimeException e) { // permissão retirada no meio do caminho
                view = null;
                return;
            }
        }
        update(micOn);
    }

    void update(boolean micOn) {
        if (view == null) return;
        bg.setColor(micOn ? 0xF22D2338 : 0xFFFF4D6D);
        icon.setImageResource(micOn ? R.drawable.ic_mic : R.drawable.ic_mic_off);
        view.setContentDescription(micOn ? "Mutar microfone" : "Desmutar microfone");
    }

    void hide() {
        if (view == null) return;
        try {
            wm.removeView(view);
        } catch (RuntimeException ignored) {
        }
        view = null;
    }

    private int dp(float v) {
        return Math.round(v * app.getResources().getDisplayMetrics().density);
    }

    private void build() {
        int size = dp(56), margin = dp(10);
        DisplayMetrics screen = app.getResources().getDisplayMetrics();

        bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(dp(1.5f), 0x40FFFFFF);
        icon = new ImageView(app);
        view = new FrameLayout(app);
        view.setBackground(bg);
        view.addView(icon, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));

        lp = new WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = clamp(prefs.getInt("x", screen.widthPixels - size - margin), 0, screen.widthPixels - size);
        lp.y = clamp(prefs.getInt("y", screen.heightPixels / 3), 0, screen.heightPixels - size);

        int slop = ViewConfiguration.get(app).getScaledTouchSlop();
        view.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            onTap.run();
        });
        view.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                DisplayMetrics s = app.getResources().getDisplayMetrics();
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        dragging = false;
                        v.setAlpha(.8f);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!dragging && Math.hypot(dx, dy) > slop) dragging = true;
                        if (dragging) {
                            lp.x = clamp(startX + Math.round(dx), 0, s.widthPixels - size);
                            lp.y = clamp(startY + Math.round(dy), 0, s.heightPixels - size);
                            wm.updateViewLayout(v, lp);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        v.setAlpha(1);
                        if (!dragging) {
                            v.performClick();
                            return true;
                        }
                        // Gruda na borda mais próxima, como as bolhas de conversa
                        lp.x = lp.x + size / 2 < s.widthPixels / 2 ? margin : s.widthPixels - size - margin;
                        wm.updateViewLayout(v, lp);
                        prefs.edit().putInt("x", lp.x).putInt("y", lp.y).apply();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.setAlpha(1);
                        return true;
                }
                return false;
            }
        });
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(v, Math.max(min, max)));
    }
}
