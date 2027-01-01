package io.github.titaniumlock;

import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;

/** Holds no data. Android creates providers before any screen, which makes this the lock's way in. */
public final class LockProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        // If this throws, Titanium doesn't start, which is better than starting without the lock.
        Application app = (Application) getContext().getApplicationContext();
        LockController.install(app);
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String s, String[] a) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String s, String[] a) {
        return 0;
    }
}
