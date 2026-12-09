package com.sbar.statusbar;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * Exposes the user's status bar settings to SystemUI.
 *
 * SystemUI runs as a different uid and cannot read the app's private files,
 * so the Xposed module reads these values through this exported provider.
 * The rows are read fresh from SharedPreferences on every query.
 */
public class ConfigProvider extends ContentProvider {

    public static final Uri URI = Uri.parse("content://" + Config.AUTHORITY + "/config");
    public static final String[] COLUMNS = {
            "left", "right", "icon", "clock", "island", "island_touch",
            "clock_seconds", "island_width", "island_height", "island_y"};

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        SharedPreferences prefs = getContext()
                .getSharedPreferences(Config.PREFS, android.content.Context.MODE_PRIVATE);

        MatrixCursor cursor = new MatrixCursor(COLUMNS, 1);
        cursor.addRow(new Object[]{
                prefs.getInt(Config.K_LEFT, Config.DEF_LEFT),
                prefs.getInt(Config.K_RIGHT, Config.DEF_RIGHT),
                prefs.getInt(Config.K_ICON, Config.DEF_ICON),
                prefs.getInt(Config.K_CLOCK, Config.DEF_CLOCK),
                prefs.getInt(Config.K_ISLAND, Config.DEF_ISLAND),
                prefs.getInt(Config.K_ISLAND_TOUCH, Config.DEF_ISLAND_TOUCH),
                prefs.getInt(Config.K_CLOCK_SECONDS, Config.DEF_CLOCK_SECONDS),
                prefs.getInt(Config.K_ISLAND_WIDTH, Config.DEF_ISLAND_WIDTH),
                prefs.getInt(Config.K_ISLAND_HEIGHT, Config.DEF_ISLAND_HEIGHT),
                prefs.getInt(Config.K_ISLAND_Y, Config.DEF_ISLAND_Y),
        });
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.item/sbar-config";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        return 0;
    }
}
