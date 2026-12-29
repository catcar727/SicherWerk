package de.hitzler.sicherwerk;

import android.app.Activity;
import android.content.Context;
import android.webkit.WebView;

/** Play-Fassung: Updates kommen aus Google Play. Ohne die Brücke „U“ blendet die Oberfläche alles zum Selbst-Update aus. */
class Updates {
    static void attach(Activity a, WebView w) { }

    static void installed(Context c) { }
}
