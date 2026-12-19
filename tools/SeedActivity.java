package test.atrium.tile00;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.media.tv.TvContract.WatchNextPrograms;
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
                    "android.resource://" + getPackageName() + "/raw/poster");
            row.put(WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, WatchNextPrograms.ASPECT_RATIO_16_9);
            row.put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, now - 1000L * i);
            row.put(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, i * 300000);
            row.put(WatchNextPrograms.COLUMN_DURATION_MILLIS, 3600000);
            Log.i("AtriumFixture", "Inserted " + getContentResolver().insert(WatchNextPrograms.CONTENT_URI, row));
        }
        finish();
    }
}
