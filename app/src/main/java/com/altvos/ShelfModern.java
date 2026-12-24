package com.altvos;

import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.media.tv.TvContract;
import android.net.Uri;
import android.os.CancellationSignal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;

// Loaded only on API 26+, where WatchNextPrograms and PreviewPrograms exist.
final class ShelfModern {
    private ShelfModern() { }

    static Shelf.Card[] query(Shelf host, ContentResolver resolver, String pkg, CancellationSignal signal) {
        boolean failed = false;
        ArrayList<Shelf.Card> cards = new ArrayList<>();
        HashSet<String> links = new HashSet<>();
        for (Uri table : new Uri[]{TvContract.WatchNextPrograms.CONTENT_URI,
                                   TvContract.PreviewPrograms.CONTENT_URI}) {
            if (signal.isCanceled()) return null;
            boolean next = table.equals(TvContract.WatchNextPrograms.CONTENT_URI);
            String[] columns = Arrays.copyOf(Shelf.COLUMNS, Shelf.COLUMNS.length + 1);
            columns[Shelf.COLUMNS.length] = next ? "watch_next_type" : "channel_id";
            HashMap<Long, String> labels = new HashMap<>();
            int end = cards.size() + Shelf.LIMIT;
            Uri source = table.buildUpon().appendQueryParameter("package", pkg).build();
            try (Cursor rows = resolver.query(source, columns, null, null,
                    next ? "last_engagement_time_utc_millis DESC" : null, signal)) {
                while (rows != null && cards.size() < end && rows.moveToNext()) {
                    if (signal.isCanceled()) return null;
                    if (!pkg.equals(rows.getString(0)) || rows.isNull(1) || rows.isNull(2)) continue;
                    if (next && (rows.isNull(Shelf.COLUMNS.length) || rows.getInt(Shelf.COLUMNS.length) !=
                            TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)) continue;
                    try {
                        String encoded = rows.getString(2);
                        Intent view = Shelf.cardIntent(encoded, pkg);
                        if (view == null || !links.add(encoded)) continue;
                        Shelf.Card card = new Shelf.Card(rows, encoded, next);
                        if (!next && !rows.isNull(Shelf.COLUMNS.length)) {
                            long id = rows.getLong(Shelf.COLUMNS.length);
                            card.section = labels.computeIfAbsent(id, key -> host.channel(resolver, key, pkg, signal));
                        }
                        cards.add(card);
                    } catch (java.net.URISyntaxException ignored) { }
                }
            } catch (RuntimeException unavailable) {
                failed = true;
                if (!signal.isCanceled()) android.util.Log.w("altvOS", "TV provider " +
                        table.getLastPathSegment() + ": " + unavailable.getClass().getSimpleName());
            }
        }
        return failed && cards.isEmpty() ? null : cards.toArray(new Shelf.Card[0]);
    }
}
