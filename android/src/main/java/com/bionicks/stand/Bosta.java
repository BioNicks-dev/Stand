package com.bionicks.stand;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;

// 6 Ara: kimse izlemezken gimbal varsayılana döner (Pixel kuralı: izleyen kalmazsa her şey kapanır).
// Son izleyen çıkınca (20 sn kimse gelmezse): gimbal ışığı kapanır, mod PTF'ye döner.
// N dk içinde kimse gelmezse: gimbal başlangıca döner (kumanda kartı 16+ ile Fonksiyon tuşu 2 kez). AI kamera açıksa dönmez.
// Kamera sayfası uyurken de çalışsın diye uygulamada (bekçinin yanında) duruyor; sayfa sadece izleyen sayısını söyler.
final class Bosta {
    private Bosta() { }

    private static Handler h;
    private static Context c;
    private static int izleyen = -1;
    private static volatile long donusZaman = 0;   // duvar saati (ms); 0 = yok. Bekçinin 30 sn'lik kontrolü bakar (uykuda da işler)

    private static synchronized Handler h() {
        if (h == null) { HandlerThread t = new HandlerThread("bosta"); t.start(); h = new Handler(t.getLooper()); }
        return h;
    }

    private static SharedPreferences ayar(Context x) { return x.getApplicationContext().getSharedPreferences("stand", Context.MODE_PRIVATE); }

    // dakika: 0 = kapalı (varsayılan 5)
    static int dk(Context x) { return x == null ? 5 : Math.max(0, Math.min(60, ayar(x).getInt("gbDonusDk", 5))); }

    static void dkAyarla(Context x, int d) {
        if (x == null) return;
        d = Math.max(0, Math.min(60, d));
        ayar(x).edit().putInt("gbDonusDk", d).apply();
        Kayit.yaz("Ayar: kimse izlemeyince başlangıca dönüş " + (d > 0 ? d + " dk" : "kapalı") + ".");
    }

    // kamera sayfası izleyen sayısı değişince çağırır
    static void izleyenDegisti(Context x, final int n) {
        if (x != null) c = x.getApplicationContext();
        h().post(() -> {
            int once = izleyen;
            izleyen = n;
            if (n > 0) { donusZaman = 0; h.removeCallbacks(bos); return; }
            if (once == 0) return;   // zaten boştaydı
            // 6 Ara: 20 sn bekle (bağlanırken yeniden deneme ya da kısa kopma "kimse yok" sayılmasın)
            h.removeCallbacks(bos); h.postDelayed(bos, 20000);
        });
    }

    // Bekci.kontrol her 30 sn'de çağırır
    static void kontrol() {
        long z = donusZaman;
        if (z == 0 || System.currentTimeMillis() < z) return;
        donusZaman = 0;
        h().post(donus);
    }

    private static final Runnable donus = () -> {
        if (izleyen != 0) return;
        if (Gimbal.aiAcikMi()) { Kayit.yaz("Kimse izlemiyor: AI kamera açık, gimbal başlangıca döndürülmedi."); return; }
        if (!KumandaKarti.baslangicHazir()) { Kayit.yaz("Kimse izlemiyor: kumanda kartı hazır değil, gimbal başlangıca döndürülemedi."); return; }
        KumandaKarti.komut("baslangic");
        Kayit.yaz("Kimse izlemiyor: gimbal başlangıca döndü.");
    };

    private static final Runnable bos = () -> {
        if (izleyen != 0) return;
        {
            StringBuilder b = new StringBuilder();
            if (KumandaKarti.isikAcik()) { KumandaKarti.komut("isik"); b.append(" ışık kapatıldı,"); }
            if (Gimbal.modVarsayilana()) b.append(" mod PTF'ye döndü,");
            int d = dk(c);
            if (d > 0) { donusZaman = System.currentTimeMillis() + d * 60000L; b.append(" ").append(d).append(" dk sonra başlangıca dönülecek."); }
            if (b.length() > 0) Kayit.yaz("Kimse izlemiyor:" + b);
        }
    };

}
