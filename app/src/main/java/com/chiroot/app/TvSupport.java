package com.chiroot.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.webkit.WebSettings;
import android.webkit.WebView;

/**
 * Penyetelan khusus perangkat TV (Android TV / set-top box) agar navigasi dengan
 * remote / D-pad terasa mulus dan konten tampil utuh di layar TV.
 */
public final class TvSupport {

    private TvSupport() {
    }

    /**
     * Mendeteksi apakah aplikasi sedang berjalan di perangkat TV
     * (punya fitur leanback, misalnya Android TV box atau smart TV).
     */
    public static boolean isTv(Context context) {
        if (context == null) return false;
        try {
            PackageManager pm = context.getPackageManager();
            return pm != null && pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Siapkan WebView agar fokus D-pad / remote masuk ke konten web:
     * UP/DOWN bisa menggulir halaman dan elemen web bisa di-fokus dengan
     * jelas, tanpa aksi "menekan acak" karena fokus tertahan di luar WebView.
     */
    public static void tuneWebView(WebView web) {
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.setScrollbarFadingEnabled(false);
        web.setHorizontalScrollBarEnabled(true);
        web.setVerticalScrollBarEnabled(true);
    }

    /**
     * Resolusi khusus TV: gunakan viewport selebar layar penuh, blok zoom
     * agar semua konten tampil utuh, dan perbesar teks sedikit di TV agar
     * lebih terbaca dari jarak duduk.
     */
    public static void tuneSettings(WebSettings s, boolean tv) {
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        if (tv) s.setTextZoom(110);
    }
}
