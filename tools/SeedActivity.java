package test.atrium.tile00;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.media.tv.TvContract.WatchNextPrograms;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

/** Runs only inside the disposable emulator fixture, never inside Atrium. */
public final class SeedActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        seed(this, 1, 6);
        finish();
    }

    static void seed(Context context, int from, int to) {
        long now = System.currentTimeMillis();
        for (int i = from; i <= to; i++) {
            ContentValues row = new ContentValues();
            row.put(WatchNextPrograms.COLUMN_TYPE, WatchNextPrograms.TYPE_MOVIE);
            row.put(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE);
            row.put(WatchNextPrograms.COLUMN_SEARCHABLE, 1);
            row.put(WatchNextPrograms.COLUMN_TITLE, "Atrium sample " + i);
            row.put(WatchNextPrograms.COLUMN_INTENT_URI,
                    new Intent(context, Activity.class).toUri(Intent.URI_INTENT_SCHEME));
            row.put(WatchNextPrograms.COLUMN_POSTER_ART_URI,
                    "content://" + context.getPackageName() + ".posters/" + i);
            row.put(WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, WatchNextPrograms.ASPECT_RATIO_16_9);
            row.put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, now - 1000L * i);
            row.put(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, i * 300000);
            row.put(WatchNextPrograms.COLUMN_DURATION_MILLIS, 3600000);
            Uri inserted = context.getContentResolver().insert(WatchNextPrograms.CONTENT_URI, row);
            context.getSharedPreferences("programs", 0).edit().putString("row" + i, inserted.toString()).apply();
            Log.i("AtriumFixture", "Inserted " + inserted);
        }
    }

    /** A single held D-pad button, including repeat counts, instead of a
     * succession of taps. Run via am instrument on the fixture APK only. */
    public static final class HeldRight extends Instrumentation {
        @Override public void onCreate(Bundle args) {
            super.onCreate(args);
            start();
        }

        @Override public void onStart() {
            UiAutomation ui = getUiAutomation();
            long start = SystemClock.uptimeMillis();
            boolean ok = send(ui, start, 0, KeyEvent.ACTION_DOWN, 0);
            try {
                for (int repeat = 1; repeat <= 8; repeat++) {
                    ok &= send(ui, start, 350 + 50 * (repeat - 1), KeyEvent.ACTION_DOWN, repeat);
                }
            } finally {
                ok &= send(ui, start, 750, KeyEvent.ACTION_UP, 0);
            }
            Bundle result = new Bundle();
            result.putString("hold", ok ? "complete" : "failed");
            finish(ok ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        }

        private boolean send(UiAutomation ui, long start, int offset, int action, int repeat) {
            long when = start + offset;
            SystemClock.sleep(Math.max(0, when - SystemClock.uptimeMillis()));
            return ui.injectInputEvent(new KeyEvent(start, when, action, KeyEvent.KEYCODE_DPAD_RIGHT,
                    repeat, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                    repeat == 1 ? KeyEvent.FLAG_LONG_PRESS : 0, InputDevice.SOURCE_DPAD), false);
        }
    }

    /** Serve the same bundled JPEG at six distinct, stable episode URLs.
     * Count real opens by the launcher, including cache misses on a progress update. */
    public static final class Posters extends ContentProvider {
        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) { return "image/jpeg"; }
        @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
        @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
        @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
        @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }

        @Override public AssetFileDescriptor openAssetFile(Uri uri, String mode) {
            if ("app.lumen.launcher".equals(getCallingPackage())) {
                Log.i("AtriumFixture", "Poster read " + uri.getLastPathSegment());
                SystemClock.sleep(getContext().getSharedPreferences("programs", 0).getLong("latency", 0));
            }
            return getContext().getResources().openRawResourceFd(
                getContext().getResources().getIdentifier("poster", "raw", getContext().getPackageName()));
        }

        @Override public Bundle call(String method, String arg, Bundle extras) {
            int caller = Binder.getCallingUid();
            if (caller != 2000 && caller != 0) throw new SecurityException();
            long token = Binder.clearCallingIdentity();
            try {
                if ("latency".equals(method)) {
                    // Every poster takes this long to arrive, as from a server.
                    getContext().getSharedPreferences("programs", 0).edit().putLong("latency", Long.parseLong(arg)).commit();
                    return Bundle.EMPTY;
                }
                if ("fill".equals(method)) {
                    seed(getContext(), 7, 12);
                    return Bundle.EMPTY;
                }
                if ("trim".equals(method)) {
                    for (int i = 7; i <= 12; i++) {
                        String row = getContext().getSharedPreferences("programs", 0).getString("row" + i, null);
                        if (row != null) getContext().getContentResolver().delete(Uri.parse(row), null, null);
                    }
                    return Bundle.EMPTY;
                }
                if (!"progress".equals(method)) throw new SecurityException();
                int changed = 0;
                for (int i = 1; i <= 6; i++) {
                    Uri uri = Uri.parse(getContext().getSharedPreferences("programs", 0).getString("row" + i, ""));
                    ContentValues position = new ContentValues();
                    position.put(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
                        i * 300000 + ("advance".equals(arg) ? 60000 : 0));
                    changed += getContext().getContentResolver().update(uri, position, null, null);
                }
                Log.i("AtriumFixture", "Updated " + arg + " rows=" + changed);
                Bundle result = new Bundle();
                result.putInt("changed", changed);
                return result;
            } finally {
                Binder.restoreCallingIdentity(token);
            }
        }
    }
}
