/*
 * Copyright (C) 2026 hirero-exists <hirerokazuoa@gmail.com>
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 * Compatible with GNU General Public License, Version 2.0 (GPLv2) or later
 * pursuant to Section 3.3 of the Mozilla Public License, v. 2.0.
 */
package com.lenovo.parts;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.view.Display;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowManagerGlobal;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PenToolService extends Service implements PenActionRouter.Tool {
    static final String MODE = "mode";
    static final int POINTER = 1, MAGNIFIER = 2, CROP = 3;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mIo = Executors.newSingleThreadExecutor();
    private WindowManager mWindows;
    private ToolView mView;
    private LinearLayout mBar;
    private SurfaceView mMirrorView;
    private WindowManager.LayoutParams mMirrorParams;
    private SurfaceControl mMirrorSurface;
    private final Rect mMirrorSource = new Rect();
    private final Rect mMirrorDest = new Rect();
    private final Rect mMirrorApplied = new Rect();
    private boolean mMirrorVisible;
    private int mMirrorSize;
    private int mDisplayWidth, mDisplayHeight;
    private Bitmap mBackground;
    private int mMode;
    private int mSession;
    private boolean mClosed;
    private boolean mExporting;
    private float mX = -1000, mY = -1000;
    private final RectF mSelection = new RectF();
    private float mStartX, mStartY;
    private final BroadcastReceiver mScreen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { close(); }
    };

    static void launch(Context context, int mode) {
        context.startForegroundService(new Intent(context, PenToolService.class).putExtra(MODE, mode));
    }

    @Override public void onCreate() {
        super.onCreate();
        mWindows = getSystemService(WindowManager.class);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("pen_tools", getString(R.string.pen_tools_title),
                NotificationManager.IMPORTANCE_LOW));
        startForeground(1010, new Notification.Builder(this, "pen_tools")
                .setSmallIcon(R.drawable.ic_lenovo_parts).setContentTitle(getString(R.string.pen_tools_title))
                .setOngoing(true).build());
        registerReceiver(mScreen, new IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED);
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null) return START_NOT_STICKY;
        mSession++;
        clearWindows();
        mClosed = false;
        mExporting = false;
        mSelection.setEmpty();
        mX = mY = -1000;
        mMode = intent.getIntExtra(MODE, 0);
        if (mMode != POINTER && mMode != MAGNIFIER && mMode != CROP) { close(); return START_NOT_STICKY; }
        PenActionRouter.get(this).setTool(this);
        final int session = mSession;
        Choreographer frames = Choreographer.getInstance();
        frames.postFrameCallback(first -> frames.postFrameCallback(second -> {
            if (!mClosed && session == mSession) showTool();
        }));
        return START_NOT_STICKY;
    }

    private void showTool() {
        if (mMode == CROP) {
            mBackground = PenCapture.screen(Display.DEFAULT_DISPLAY);
            if (mBackground == null) { fail(); return; }
        }
        if (mMode == MAGNIFIER) {
            showMagnifier();
        } else {
            mView = new ToolView();
            WindowManager.LayoutParams scene = new WindowManager.LayoutParams(-1, -1,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | (mMode == CROP ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE), PixelFormat.TRANSLUCENT);
            scene.gravity = Gravity.TOP | Gravity.LEFT;
            scene.setFitInsetsTypes(0);
            mWindows.addView(mView, PartsOverlayWindows.prepare(scene));
        }
        mBar = new LinearLayout(this);
        mBar.setBackgroundColor(0xee202024);
        if (mMode == CROP) {
            button(R.string.pen_save_image, () -> export(false));
            button(R.string.pen_share_image, () -> export(true));
        }
        button(R.string.pen_close_tool, this::close);
        WindowManager.LayoutParams bar = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        bar.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        bar.y = dp(40);
        mWindows.addView(mBar, PartsOverlayWindows.prepare(bar));
    }

    private void showMagnifier() {
        Rect bounds = mWindows.getCurrentWindowMetrics().getBounds();
        mDisplayWidth = bounds.width();
        mDisplayHeight = bounds.height();
        mMirrorSize = dp(140);
        mMirrorView = new SurfaceView(this);
        mMirrorView.getHolder().addCallback(mMirrorCallback);
        mMirrorView.getHolder().setFormat(PixelFormat.RGBA_8888);
        mMirrorParams = new WindowManager.LayoutParams(mMirrorSize, mMirrorSize,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_MAGNIFICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        mMirrorParams.gravity = Gravity.TOP | Gravity.LEFT;
        mMirrorParams.setFitInsetsTypes(0);
        mMirrorParams.alpha = 0f;
        mMirrorParams.x = -mMirrorSize;
        mMirrorParams.y = -mMirrorSize;
        mMirrorParams.setTitle("Pen magnifier");
        mWindows.addView(mMirrorView, PartsOverlayWindows.prepare(mMirrorParams));
    }

    private final SurfaceHolder.Callback mMirrorCallback = new SurfaceHolder.Callback() {
        @Override public void surfaceCreated(SurfaceHolder holder) { createMirror(); }
        @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { }
        @Override public void surfaceDestroyed(SurfaceHolder holder) { destroyMirror(); }
    };

    private void createMirror() {
        if (mMirrorSurface != null || mMirrorView == null) return;
        SurfaceControl mirror = new SurfaceControl();
        try {
            if (!WindowManagerGlobal.getWindowManagerService().mirrorDisplay(
                    Display.DEFAULT_DISPLAY, mirror) || !mirror.isValid()) {
                mirror.release();
                fail();
                return;
            }
        } catch (RemoteException | RuntimeException e) {
            try { mirror.release(); } catch (RuntimeException ignored) { }
            fail();
            return;
        }
        SurfaceControl surfaceView = mMirrorView.getSurfaceControl();
        if (surfaceView == null || !surfaceView.isValid()) {
            mirror.release();
            return;
        }
        SurfaceControl.Transaction tx = new SurfaceControl.Transaction();
        tx.reparent(mirror, surfaceView);
        mMirrorSurface = mirror;
        mMirrorApplied.setEmpty();
        mMirrorVisible = false;
        applyMirrorGeometry(tx);
        tx.apply();
        updateMagnifierWindow();
    }

    private void destroyMirror() {
        SurfaceControl mirror = mMirrorSurface;
        mMirrorSurface = null;
        mMirrorVisible = false;
        mMirrorApplied.setEmpty();
        if (mirror == null) return;
        try {
            new SurfaceControl.Transaction().remove(mirror).apply();
        } catch (RuntimeException ignored) { }
    }

    @SuppressWarnings("deprecation")
    private void applyMirrorGeometry(SurfaceControl.Transaction tx) {
        if (mMirrorSurface == null) return;
        boolean visible = mX >= 0 && mY >= 0 && mDisplayWidth > 0 && mDisplayHeight > 0;
        if (!visible) {
            tx.setVisibility(mMirrorSurface, false);
            mMirrorVisible = false;
            return;
        }
        int radius = dp(38);
        int cx = Math.max(radius, Math.min((int) mX, mDisplayWidth - radius));
        int cy = Math.max(radius, Math.min((int) mY, mDisplayHeight - radius));
        mMirrorSource.set(cx - radius, cy - radius, cx + radius, cy + radius);
        mMirrorDest.set(0, 0, mMirrorSize, mMirrorSize);
        tx.setGeometry(mMirrorSurface, mMirrorSource, mMirrorDest, Surface.ROTATION_0);
        tx.setVisibility(mMirrorSurface, true);
        mMirrorVisible = true;
        mMirrorApplied.set(mMirrorSource);
    }

    private void updateMirrorGeometry() {
        if (mMirrorSurface == null) return;
        boolean visible = mX >= 0 && mY >= 0 && mDisplayWidth > 0 && mDisplayHeight > 0;
        if (visible) {
            int radius = dp(38);
            int cx = Math.max(radius, Math.min((int) mX, mDisplayWidth - radius));
            int cy = Math.max(radius, Math.min((int) mY, mDisplayHeight - radius));
            mMirrorSource.set(cx - radius, cy - radius, cx + radius, cy + radius);
            if (mMirrorVisible && mMirrorApplied.equals(mMirrorSource)) return;
        } else if (!mMirrorVisible) {
            return;
        }
        SurfaceControl.Transaction tx = new SurfaceControl.Transaction();
        applyMirrorGeometry(tx);
        tx.apply();
    }

    private void updateMagnifierWindow() {
        if (mMirrorView == null || mMirrorParams == null) return;
        boolean visible = mX >= 0 && mY >= 0 && mDisplayWidth > 0 && mDisplayHeight > 0;
        float alpha = visible ? 1f : 0f;
        int x = mMirrorParams.x, y = mMirrorParams.y;
        if (visible) {
            int size = mMirrorSize;
            x = Math.max(0, Math.min((int) mX + dp(28), mDisplayWidth - size));
            y = Math.max(0, Math.min((int) mY - size - dp(24), mDisplayHeight - size));
        }
        if (mMirrorParams.alpha == alpha && (!visible
                || (mMirrorParams.x == x && mMirrorParams.y == y))) return;
        mMirrorParams.alpha = alpha;
        if (visible) {
            mMirrorParams.x = x;
            mMirrorParams.y = y;
        }
        try {
            mWindows.updateViewLayout(mMirrorView, mMirrorParams);
        } catch (RuntimeException ignored) { }
    }

    private void button(int title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setOnClickListener(v -> action.run());
        mBar.addView(button);
    }

    @Override public boolean onStylus(PenStylusState state) {
        if (mClosed || state.displayId != Display.DEFAULT_DISPLAY || mMode == CROP) return false;
        if (mMode == MAGNIFIER ? mMirrorView == null : mView == null) return false;
        if (mBar == null) return false;
        int[] location = new int[2];
        mBar.getLocationOnScreen(location);
        if (state.x >= location[0] && state.x <= location[0] + mBar.getWidth()
                && state.y >= location[1] && state.y <= location[1] + mBar.getHeight()) return false;
        mX = state.x;
        mY = state.y;
        if (state.action == MotionEvent.ACTION_HOVER_EXIT || state.action == MotionEvent.ACTION_CANCEL) {
            mX = mY = -1000;
        }
        if (mMode == MAGNIFIER) {
            updateMagnifierWindow();
            updateMirrorGeometry();
        } else {
            mView.invalidate();
        }
        return true;
    }

    private void export(boolean share) {
        if (mExporting || mClosed) return;
        if (mBackground == null || mSelection.width() < 2 || mSelection.height() < 2) {
            Toast.makeText(this, R.string.pen_select_area, Toast.LENGTH_SHORT).show();
            return;
        }
        int left = Math.max(0, Math.min((int) mSelection.left, mBackground.getWidth() - 1));
        int top = Math.max(0, Math.min((int) mSelection.top, mBackground.getHeight() - 1));
        int width = Math.max(1, Math.min((int) mSelection.width(), mBackground.getWidth() - left));
        int height = Math.max(1, Math.min((int) mSelection.height(), mBackground.getHeight() - top));
        Bitmap selection = Bitmap.createBitmap(mBackground, left, top, width, height);
        Bitmap cropped = selection.copy(Bitmap.Config.ARGB_8888, false);
        if (selection != mBackground) selection.recycle();
        if (cropped == null) { fail(); return; }
        mExporting = true;
        final int session = mSession;
        mIo.execute(() -> {
            try {
                Uri uri = PenCapture.save(this, cropped, false);
                mHandler.post(() -> {
                    if (mClosed || session != mSession) return;
                    if (share) PenCapture.share(this, uri, false);
                    else Toast.makeText(this, R.string.quick_note_saved, Toast.LENGTH_SHORT).show();
                    close();
                });
            } catch (Exception e) { mHandler.post(() -> { if (!mClosed && session == mSession) fail(); }); }
            finally { cropped.recycle(); }
        });
    }

    private void fail() {
        Toast.makeText(this, R.string.pen_capture_failed, Toast.LENGTH_LONG).show();
        close();
    }

    @Override public void close() {
        mClosed = true;
        mSession++;
        clearWindows();
        PenActionRouter.get(this).releaseTool(this);
        stopSelf();
    }
    private void clearWindows() {
        if (mView != null && mView.isAttachedToWindow()) mWindows.removeViewImmediate(mView);
        if (mBar != null && mBar.isAttachedToWindow()) mWindows.removeViewImmediate(mBar);
        if (mMirrorView != null) {
            mMirrorView.getHolder().removeCallback(mMirrorCallback);
            destroyMirror();
            if (mMirrorView.isAttachedToWindow()) mWindows.removeViewImmediate(mMirrorView);
            mMirrorView = null;
        }
        mMirrorParams = null;
        mView = null;
        mBar = null;
        if (mBackground != null) mBackground.recycle();
        mBackground = null;
    }
    @Override public void onConfigurationChanged(Configuration config) { super.onConfigurationChanged(config); close(); }
    @Override public void onDestroy() {
        mClosed = true;
        PenActionRouter.get(this).releaseTool(this);
        unregisterReceiver(mScreen);
        mHandler.removeCallbacksAndMessages(null);
        clearWindows();
        mIo.shutdown();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private final class ToolView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ToolView() { super(PenToolService.this); }
        @Override protected void onDraw(Canvas canvas) {
            if (mMode == CROP && mBackground != null) {
                canvas.drawBitmap(mBackground, 0, 0, null);
                mPaint.setColor(0x66000000);
                canvas.drawRect(0, 0, getWidth(), getHeight(), mPaint);
                mPaint.setColor(0xff00bfff);
                mPaint.setStyle(Paint.Style.STROKE);
                mPaint.setStrokeWidth(dp(2));
                canvas.drawRect(mSelection, mPaint);
                mPaint.setStyle(Paint.Style.FILL);
            } else if (mMode == POINTER) {
                mPaint.setColor(0xcfff3040);
                canvas.drawCircle(mX, mY, dp(9), mPaint);
            }
        }
        @Override public boolean onTouchEvent(MotionEvent event) {
            if (mMode != CROP) return false;
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                mStartX = event.getX(); mStartY = event.getY();
                mSelection.set(mStartX, mStartY, mStartX, mStartY);
            } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE
                    || event.getActionMasked() == MotionEvent.ACTION_UP) {
                mSelection.set(Math.min(mStartX, event.getX()), Math.min(mStartY, event.getY()),
                        Math.max(mStartX, event.getX()), Math.max(mStartY, event.getY()));
            }
            invalidate();
            return true;
        }
    }
}
