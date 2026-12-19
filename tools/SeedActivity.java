package test.atrium.tile00;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.media.tv.TvContract.WatchNextPrograms;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.util.Log;

/** Runs only inside the disposable emulator fixture, never inside Atrium. */
public final class SeedActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        long now = System.currentTimeMillis();
        for (int i = 1; i <= 6; i++) {
            ContentValues row = new ContentValues();
            row.put(WatchNextPrograms.COLUMN_TYPE, WatchNextPrograms.TYPE_MOVIE);
            row.put(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE);
            row.put(WatchNextPrograms.COLUMN_SEARCHABLE, 1);
            row.put(WatchNextPrograms.COLUMN_TITLE, "Atrium sample " + i);
            row.put(WatchNextPrograms.COLUMN_INTENT_URI,
                    new Intent(this, Activity.class).toUri(Intent.URI_INTENT_SCHEME));
            row.put(WatchNextPrograms.COLUMN_POSTER_ART_URI,
                    "content://" + getPackageName() + ".posters/" + i);
            row.put(WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, WatchNextPrograms.ASPECT_RATIO_16_9);
            row.put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, now - 1000L * i);
            row.put(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, i * 300000);
            row.put(WatchNextPrograms.COLUMN_DURATION_MILLIS, 3600000);
            Uri inserted = getContentResolver().insert(WatchNextPrograms.CONTENT_URI, row);
            getSharedPreferences("programs", 0).edit().putString("row" + i, inserted.toString()).apply();
            Log.i("AtriumFixture", "Inserted " + inserted);
        }
        finish();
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
            }
            return getContext().getResources().openRawResourceFd(
                getContext().getResources().getIdentifier("poster", "raw", getContext().getPackageName()));
        }

        @Override public Bundle call(String method, String arg, Bundle extras) {
            int caller = Binder.getCallingUid();
            if ((caller != 2000 && caller != 0) || !"progress".equals(method)) throw new SecurityException();
            long token = Binder.clearCallingIdentity();
            try {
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
