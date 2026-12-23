// LAF OS Library
//
// This file is released under the terms of the MIT license.
// Read LICENSE.txt for more information.

package laf.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.database.Cursor;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Hosts the native app: gives it a surface and forwards all the input. */
public class LafActivity extends Activity {
  private static final String TAG = "aseprite";

  private native void nativeAttach(float density);
  private native void nativeStart(String[] environment);
  private native void nativeSurface(Surface surface, int width, int height);
  private native void nativePointer(int action, int pointerCount, int toolType, int buttonState,
      int metaState, float x0, float y0, float x1, float y1, float pressure);
  private native void nativeScroll(float x, float y, float h, float v, int metaState);
  private native void nativeKey(boolean down, int keyCode, int unicode, int metaState, int repeat);
  private native void nativeText(byte[] utf8);
  private native void nativeOpen(byte[] utf8Path);
  private native void nativeActive(boolean active);

  static {
    System.loadLibrary("aseprite");
  }

  private CanvasView view;
  private int caretY;
  private int imeHeight;
  private boolean keyboardVisible;
  private long lastTouch;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);

    nativeAttach(getResources().getDisplayMetrics().density);

    view = new CanvasView(this);
    FrameLayout layout = new FrameLayout(this);
    layout.addView(view);
    setContentView(layout);
    view.requestFocus();
    hideSystemBars();

    // The window isn't resized when the keyboard is shown, we just move
    // the view to keep the text caret visible.
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      layout.setOnApplyWindowInsetsListener((v, insets) -> {
        imeHeight = insets.getInsets(WindowInsets.Type.ime()).bottom;
        updateViewPosition();
        return WindowInsets.CONSUMED;
      });
    }
    else {
      layout.getViewTreeObserver().addOnGlobalLayoutListener(this::updateViewPosition);
    }

    if (state == null)
      askForFileAccess();

    final Intent intent = (state == null ? getIntent() : null);
    new Thread(() -> {
      File appDir = new File(getFilesDir(), "app");
      try {
        installData(appDir);
      } catch (IOException e) {
        Log.e(TAG, "Cannot install data files", e);
      }

      File docs = getDocumentsDir();
      nativeStart(new String[] {
        "LAF_APP_PATH", new File(appDir, "aseprite").getPath(),
        "XDG_CONFIG_HOME", new File(getFilesDir(), "config").getPath(),
        "HOME", docs.getPath(),
        "TMPDIR", getCacheDir().getPath(),
      });
      openIntent(intent);
    }).start();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    new Thread(() -> openIntent(intent)).start();
  }

  @Override
  protected void onResume() {
    super.onResume();
    nativeActive(true);
  }

  @Override
  protected void onPause() {
    nativeActive(false);
    super.onPause();
  }

  @Override
  public void onWindowFocusChanged(boolean hasFocus) {
    super.onWindowFocusChanged(hasFocus);
    if (hasFocus)
      hideSystemBars();
  }

  /** Folder that is visible for file managers and doesn't need permissions. */
  @SuppressWarnings("deprecation")
  private File getDocumentsDir() {
    File[] dirs = getExternalMediaDirs();
    File dir = (dirs.length > 0 && dirs[0] != null ? dirs[0] : getFilesDir());
    dir.mkdirs();
    return dir;
  }

  @SuppressWarnings("deprecation")
  private void hideSystemBars() {
    getWindow().getDecorView().setSystemUiVisibility(
        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
  }

  //////////////////////////////////////////////////////////////////////
  // Files

  private boolean hasFileAccess() {
    if (Build.VERSION.SDK_INT >= 30)
      return Environment.isExternalStorageManager();
    return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        == PackageManager.PERMISSION_GRANTED;
  }

  /** Offers access to shared files until the user accepts or rejects it. */
  private void askForFileAccess() {
    SharedPreferences prefs = getSharedPreferences("install", MODE_PRIVATE);
    if (hasFileAccess() || prefs.getBoolean("fileAccessRejected", false))
      return;

    new AlertDialog.Builder(this)
        .setTitle("Access to files")
        .setMessage("To open and save sprites in any folder, Aseprite needs access to all "
            + "the shared files of this device. Without it, only the folder "
            + getDocumentsDir() + " can be used.")
        .setPositiveButton("Continue", (dialog, which) -> requestFileAccess())
        .setNegativeButton("Not now", (dialog, which) ->
            prefs.edit().putBoolean("fileAccessRejected", true).apply())
        .setCancelable(false)
        .show();
  }

  private void requestFileAccess() {
    if (Build.VERSION.SDK_INT < 30) {
      requestPermissions(new String[] { Manifest.permission.READ_EXTERNAL_STORAGE,
          Manifest.permission.WRITE_EXTERNAL_STORAGE }, 0);
      return;
    }
    try {
      startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
          Uri.fromParts("package", getPackageName(), null)));
    } catch (ActivityNotFoundException e) {
      startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
    }
  }

  /** Copies assets/data to the internal storage each time the APK is updated. */
  private void installData(File appDir) throws IOException {
    long version;
    try {
      version = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
    } catch (Exception e) {
      version = 0;
    }

    SharedPreferences prefs = getSharedPreferences("install", MODE_PRIVATE);
    if (prefs.getLong("version", -1) == version)
      return;

    copyAssets(getAssets(), "data", new File(appDir, "data"));
    prefs.edit().putLong("version", version).commit();
  }

  private static void copyAssets(AssetManager assets, String path, File dst) throws IOException {
    String[] children = assets.list(path);
    if (children != null && children.length > 0) {
      dst.mkdirs();
      for (String child : children)
        copyAssets(assets, path + "/" + child, new File(dst, child));
      return;
    }
    try (InputStream in = assets.open(path)) {
      copy(in, dst);
    }
  }

  private static void copy(InputStream in, File dst) throws IOException {
    try (OutputStream out = new FileOutputStream(dst)) {
      byte[] buf = new byte[64 * 1024];
      int n;
      while ((n = in.read(buf)) > 0)
        out.write(buf, 0, n);
    }
  }

  /** Opens a copy of the image, as native code needs a real file path. */
  private void openIntent(Intent intent) {
    if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null)
      return;

    Uri uri = intent.getData();
    ContentResolver resolver = getContentResolver();
    String name = null;
    try (Cursor cursor = resolver.query(
        uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
      if (cursor != null && cursor.moveToFirst())
        name = cursor.getString(0);
    } catch (RuntimeException e) {
      Log.w(TAG, "Cannot get file name", e);
    }
    // The name comes from other app, so it cannot be used as a path
    name = (name == null ? "image.png" : new File(name).getName());
    if (name.isEmpty() || name.equals(".") || name.equals(".."))
      name = "image.png";

    File dst = new File(getDocumentsDir(), name);
    for (int i = 1; dst.exists(); ++i)
      dst = new File(getDocumentsDir(), i + "-" + name);

    try (InputStream in = resolver.openInputStream(uri)) {
      copy(in, dst);
      nativeOpen(dst.getPath().getBytes(StandardCharsets.UTF_8));
    } catch (IOException | RuntimeException e) {
      Log.e(TAG, "Cannot open " + uri, e);
    }
  }

  //////////////////////////////////////////////////////////////////////
  // Functions called from native code

  @SuppressWarnings("unused")
  private void showKeyboard(boolean show, int caretY) {
    runOnUiThread(() -> {
      this.caretY = caretY;
      InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
      if (show) {
        boolean first = !keyboardVisible;
        keyboardVisible = true;
        view.requestFocus();
        if (first)
          imm.restartInput(view);
        // The user can hide the keyboard and tap the text field again
        if (first || SystemClock.uptimeMillis() - lastTouch < 1000)
          imm.showSoftInput(view, 0);
      } else {
        keyboardVisible = false;
        imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        imm.restartInput(view);
      }
      updateViewPosition();
    });
  }

  @SuppressWarnings("unused")
  private void onNativeExit() {
    runOnUiThread(() -> {
      finishAndRemoveTask();
      // Native code has global state, so it cannot be started again in
      // this same process.
      System.exit(0);
    });
  }

  private void updateViewPosition() {
    float offset = 0;
    if (keyboardVisible) {
      int bottom;
      if (Build.VERSION.SDK_INT >= 30) {
        bottom = view.getRootView().getHeight() - imeHeight;
      }
      else {
        Rect visible = new Rect();
        view.getRootView().getWindowVisibleDisplayFrame(visible);
        bottom = visible.bottom;
      }
      float margin = 48 * getResources().getDisplayMetrics().density;
      offset = Math.min(0, bottom - margin - caretY);
    }
    if (view.getTranslationY() != offset)
      view.setTranslationY(offset);
  }

  //////////////////////////////////////////////////////////////////////
  // Input

  private void sendPointer(int action, MotionEvent ev) {
    int n = ev.getPointerCount();
    int second = (n > 1 ? 1 : 0);
    nativePointer(action, n, ev.getToolType(0), ev.getButtonState(), ev.getMetaState(),
        ev.getX(0), ev.getY(0), ev.getX(second), ev.getY(second), ev.getPressure(0));
  }

  private boolean sendKey(int keyCode, KeyEvent ev) {
    switch (keyCode) {
      case KeyEvent.KEYCODE_VOLUME_UP:
      case KeyEvent.KEYCODE_VOLUME_DOWN:
      case KeyEvent.KEYCODE_VOLUME_MUTE:
      case KeyEvent.KEYCODE_POWER:
        return false;
    }
    int unicode = ev.getUnicodeChar();
    if ((unicode & android.view.KeyCharacterMap.COMBINING_ACCENT) != 0)
      unicode = 0;
    nativeKey(ev.getAction() == KeyEvent.ACTION_DOWN, keyCode, unicode, ev.getMetaState(),
        ev.getRepeatCount());
    return true;
  }

  private class CanvasView extends SurfaceView implements SurfaceHolder.Callback {
    CanvasView(Context context) {
      super(context);
      setFocusable(true);
      setFocusableInTouchMode(true);
      if (Build.VERSION.SDK_INT >= 26)
        setDefaultFocusHighlightEnabled(false);
      getHolder().addCallback(this);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
      nativeSurface(holder.getSurface(), width, height);
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
      nativeSurface(null, 0, 0);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
      int action = ev.getActionMasked();
      if (action == MotionEvent.ACTION_DOWN) {
        lastTouch = SystemClock.uptimeMillis();
        requestUnbufferedDispatch(ev);
      }

      // Send all the points between frames to draw smooth strokes
      if (action == MotionEvent.ACTION_MOVE && ev.getPointerCount() == 1) {
        for (int i = 0; i < ev.getHistorySize(); ++i) {
          float x = ev.getHistoricalX(0, i);
          float y = ev.getHistoricalY(0, i);
          nativePointer(action, 1, ev.getToolType(0), ev.getButtonState(), ev.getMetaState(),
              x, y, x, y, ev.getHistoricalPressure(0, i));
        }
      }
      sendPointer(action, ev);
      return true;
    }

    @Override
    public boolean onHoverEvent(MotionEvent ev) {
      sendPointer(ev.getActionMasked(), ev);
      return true;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent ev) {
      if (ev.getActionMasked() == MotionEvent.ACTION_SCROLL) {
        nativeScroll(ev.getX(), ev.getY(), ev.getAxisValue(MotionEvent.AXIS_HSCROLL),
            ev.getAxisValue(MotionEvent.AXIS_VSCROLL), ev.getMetaState());
        return true;
      }
      return super.onGenericMotionEvent(ev);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent ev) {
      return sendKey(keyCode, ev) || super.onKeyDown(keyCode, ev);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent ev) {
      return sendKey(keyCode, ev) || super.onKeyUp(keyCode, ev);
    }

    @Override
    public boolean onCheckIsTextEditor() {
      // The system can show the keyboard automatically for text editors
      return keyboardVisible;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo info) {
      if (!keyboardVisible)
        return null;

      // Without composing text, as native widgets don't support it
      info.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
          | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
      info.imeOptions = EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_FULLSCREEN
          | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
      return new BaseInputConnection(this, false) {
        @Override
        public boolean commitText(CharSequence text, int newCursorPosition) {
          nativeText(text.toString().getBytes(StandardCharsets.UTF_8));
          return true;
        }

        @Override
        public boolean deleteSurroundingText(int before, int after) {
          for (int i = 0; i < before; ++i)
            tapKey(KeyEvent.KEYCODE_DEL);
          for (int i = 0; i < after; ++i)
            tapKey(KeyEvent.KEYCODE_FORWARD_DEL);
          return true;
        }

        @Override
        public boolean performEditorAction(int action) {
          tapKey(KeyEvent.KEYCODE_ENTER);
          return true;
        }

        private void tapKey(int keyCode) {
          nativeKey(true, keyCode, 0, 0, 0);
          nativeKey(false, keyCode, 0, 0, 0);
        }
      };
    }
  }
}
