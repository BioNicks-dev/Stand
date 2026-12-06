package com.bionicks.stand;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

// 6 Ara: "P" ölçümü. Soru: Pixel, gerçek kumandanın (HR4) iç numara düzenini kopyalayabilir mi?
// Gerçek kumandada FFE0 servisi 0x4A'da başlar (FFE1 0x4C, FFE2 0x4E, FFE3 0x51, FFE4 0x53),
// AE00 servisi 0x80'de (AE01 0x82, AE02 0x84).
// Ne yapar: Pixel'de geçici bir Bluetooth sunucusu açar, kumanda servislerini kurar, Android'in verdiği
// numaraları okur ve kayda yazar. Tutmazsa önüne boş "dolgu" servisleri koyup en fazla 3 kez dener.
// Sonra sunucuyu kapatır. YAYIN YAPMAZ, kimse bağlanamaz, gimbala hiçbir şey gönderilmez.
// Her uygulama sürümünde bir kez, açılıştan 20 sn sonra çalışır.
@SuppressLint("MissingPermission")
final class KumandaOlcum {
    private static final int HEDEF_FFE0 = 0x4A, HEDEF_AE00 = 0x80, FFE0_BOY = 11;
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context c;
    private final Handler h;
    private BluetoothGattServer sunucu;
    private final ArrayList<BluetoothGattService> sira = new ArrayList<>();
    private final ArrayList<BluetoothGattService> eklenen = new ArrayList<>();
    private Runnable bitince;
    private int deneme = 0, taban = -1;

    private KumandaOlcum(Context c) {
        this.c = c.getApplicationContext();
        HandlerThread t = new HandlerThread("kumandaOlcum");
        t.start();
        h = new Handler(t.getLooper());
    }

    static void birKez(Context c) {
        SharedPreferences p = c.getSharedPreferences("stand", Context.MODE_PRIVATE);
        int s = Guncelle.benimSurum(c);
        if (p.getInt("olcumSurum", 0) == s) return;
        p.edit().putInt("olcumSurum", s).apply();
        final KumandaOlcum o = new KumandaOlcum(c);
        o.h.postDelayed(o::basla, 20000);
    }

    // 6 Ara C1: Bluetooth AÇILDIĞI AN (Google servislerinden önce) kumanda servislerini kaydetmeyi dener.
    // Önce 1 numaralık yer tutucu servis (ilk boş numarayı öğrenir, KAPATILMAZ), hemen ardından dolgu + FFE0 + dolgu + AE00.
    // Sonucu kayda yazar ve kapatır. Yayın yok, gimbala dokunmaz. Her uygulama sürümünde en fazla 3 kez.
    private static boolean dinliyor = false;
    static synchronized void btDinle(Context c) {
        if (dinliyor) return;
        dinliyor = true;
        final Context ac = c.getApplicationContext();
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent e) {
                if (e.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) != BluetoothAdapter.STATE_ON) return;
                SharedPreferences p = ac.getSharedPreferences("stand", Context.MODE_PRIVATE);
                int s = Guncelle.benimSurum(ac);
                int n = p.getInt("c1Surum", 0) == s ? p.getInt("c1Sayi", 0) : 0;
                if (n >= 3) return;
                p.edit().putInt("c1Surum", s).putInt("c1Sayi", n + 1).apply();
                KumandaOlcum o = new KumandaOlcum(ac);
                o.h.post(o::hizliOlcum);
            }
        };
        ac.registerReceiver(r, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
    }

    private void hizliOlcum() {
        BluetoothGattService yer = new BluetoothGattService(u16(0xF0FE), BluetoothGattService.SERVICE_TYPE_PRIMARY);
        List<BluetoothGattService> l = new ArrayList<>();
        l.add(yer);
        kur(l, () -> {
            if (eklenen.isEmpty()) { kapat(); Kayit.yaz("Kumanda ölçümü C1: Bluetooth açılınca sunucu kurulamadı"); return; }
            final int t = yer.getInstanceId();
            if (t + 1 > HEDEF_FFE0) {
                kapat();
                Kayit.yaz("Kumanda ölçümü C1: SONUÇ: Bluetooth açılınca bile ilk boş numara " + hx(t) + " (hedef " + hx(HEDEF_FFE0) + "'dan büyük). Yarış tutmadı.");
                return;
            }
            List<BluetoothGattService> l2 = new ArrayList<>();
            dolgu(l2, HEDEF_FFE0 - t - 1, 0xF100);
            final BluetoothGattService f = ffe0();
            l2.add(f);
            dolgu(l2, HEDEF_AE00 - (HEDEF_FFE0 + FFE0_BOY), 0xF200);
            final BluetoothGattService a = ae00();
            l2.add(a);
            kur(l2, () -> {
                int fBas = f.getInstanceId(), aBas = a.getInstanceId();
                String fk = kanallar(f), ak = kanallar(a);
                kapat();
                Kayit.yaz("Kumanda ölçümü C1: Bluetooth açılınca ilk boş numara " + hx(t) + "; FFE0 " + hx(fBas) + " " + fk + ", AE00 " + hx(aBas) + " " + ak);
                Kayit.yaz("Kumanda ölçümü C1: SONUÇ: " + (fBas == HEDEF_FFE0 && aBas == HEDEF_AE00
                        ? "AYNI. Pixel, Bluetooth açılır açılmaz kaydolursa kumandanın numaralarını tutturabiliyor."
                        : "FARKLI (araya başka servis girdi ya da numaralar beklenenden farklı)."));
            });
        });
    }

    private static String hx(int n) { return String.format("0x%02X", n); }

    private void basla() {
        Kayit.yaz("Kumanda ölçümü: başladı (yayın yok, gimbala dokunulmaz)");
        // 1. tur: dolgusuz, sadece FFE0. Pixel'in kendi servislerinden sonraki ilk boş numara (taban) çıkar.
        List<BluetoothGattService> l = new ArrayList<>();
        l.add(ffe0());
        kur(l, () -> {
            BluetoothGattService s = eklenen.isEmpty() ? null : eklenen.get(0);
            kapat();
            if (s == null) { Kayit.yaz("Kumanda ölçümü: sunucu kurulamadı, ölçüm yok"); return; }
            taban = s.getInstanceId();
            Kayit.yaz("Kumanda ölçümü: Pixel'in ilk boş numarası " + hx(taban) + " (hedef FFE0 " + hx(HEDEF_FFE0) + ")");
            Kayit.yaz("Kumanda ölçümü: dolgusuz kanallar " + kanallar(s));
            if (taban > HEDEF_FFE0) {
                Kayit.yaz("Kumanda ölçümü: SONUÇ: Pixel'in kendi servisleri " + hx(HEDEF_FFE0) + "'yı geçiyor, dolguyla tutmaz (root'suz yol kapalı, numaralar önemliyse)");
                return;
            }
            h.postDelayed(() -> dolguluDene(HEDEF_FFE0 - taban, -1), 1500);
        });
    }

    // dolgu1: FFE0'dan önceki boş numara sayısı; dolgu2: FFE0 ile AE00 arası (-1: hesapla)
    private void dolguluDene(final int dolgu1, final int dolgu2Verilen) {
        deneme++;
        final int dolgu2 = dolgu2Verilen >= 0 ? dolgu2Verilen : HEDEF_AE00 - (HEDEF_FFE0 + FFE0_BOY);
        List<BluetoothGattService> l = new ArrayList<>();
        dolgu(l, dolgu1, 0xF100);
        final BluetoothGattService f = ffe0();
        l.add(f);
        dolgu(l, dolgu2, 0xF200);
        final BluetoothGattService a = ae00();
        l.add(a);
        kur(l, () -> {
            int fBas = f.getInstanceId(), aBas = a.getInstanceId();
            String fk = kanallar(f), ak = kanallar(a);
            kapat();
            Kayit.yaz("Kumanda ölçümü: deneme " + deneme + " (dolgu " + dolgu1 + "+" + dolgu2 + "): FFE0 " + hx(fBas) + " " + fk + ", AE00 " + hx(aBas) + " " + ak);
            if (fBas == HEDEF_FFE0 && aBas == HEDEF_AE00) {
                Kayit.yaz("Kumanda ölçümü: SONUÇ: AYNI. Pixel kumandanın numaralarını tutturabiliyor (hedef FFE1 0x4C, FFE2 0x4E, FFE3 0x51, FFE4 0x53, AE01 0x82, AE02 0x84)");
                return;
            }
            if (fBas <= 0 || deneme >= 3) {
                Kayit.yaz("Kumanda ölçümü: SONUÇ: FARKLI, 3 denemede tutmadı");
                return;
            }
            int y1 = dolgu1 + (HEDEF_FFE0 - fBas);
            int y2 = dolgu2 + (HEDEF_AE00 - aBas) - (HEDEF_FFE0 - fBas);
            if (y1 < 0 || y2 < 0) { Kayit.yaz("Kumanda ölçümü: SONUÇ: FARKLI, dolgu eksiye düştü"); return; }
            h.postDelayed(() -> dolguluDene(y1, y2), 1500);
        });
    }

    private static String kanallar(BluetoothGattService s) {
        StringBuilder b = new StringBuilder("[");
        for (BluetoothGattCharacteristic k : s.getCharacteristics()) {
            String u = k.getUuid().toString().substring(4, 8).toUpperCase();
            b.append(u).append(' ').append(hx(k.getInstanceId()));
            for (BluetoothGattDescriptor d : k.getDescriptors()) b.append('+');
            b.append(", ");
        }
        if (b.length() > 1) b.setLength(b.length() - 2);
        return b.append(']').toString();
    }

    // Gerçek kumandanın FFE0 düzeni: 11 numara (servis 1, FFE1 2, FFE2 2+CCCD, FFE3 2, FFE4 2+CCCD)
    private static BluetoothGattService ffe0() {
        BluetoothGattService s = new BluetoothGattService(u16(0xFFE0), BluetoothGattService.SERVICE_TYPE_PRIMARY);
        s.addCharacteristic(kanal(0xFFE1, BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, false));
        s.addCharacteristic(kanal(0xFFE2, BluetoothGattCharacteristic.PROPERTY_NOTIFY, true));
        s.addCharacteristic(kanal(0xFFE3, BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, false));
        s.addCharacteristic(kanal(0xFFE4, BluetoothGattCharacteristic.PROPERTY_NOTIFY, true));
        return s;
    }

    private static BluetoothGattService ae00() {
        BluetoothGattService s = new BluetoothGattService(u16(0xAE00), BluetoothGattService.SERVICE_TYPE_PRIMARY);
        s.addCharacteristic(kanal(0xAE01, BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, false));
        s.addCharacteristic(kanal(0xAE02, BluetoothGattCharacteristic.PROPERTY_NOTIFY, true));
        return s;
    }

    private static BluetoothGattCharacteristic kanal(int u, int ozellik, boolean cccd) {
        int izin = (ozellik & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ? 0 : BluetoothGattCharacteristic.PERMISSION_WRITE;
        if ((ozellik & BluetoothGattCharacteristic.PROPERTY_READ) != 0) izin |= BluetoothGattCharacteristic.PERMISSION_READ;
        BluetoothGattCharacteristic k = new BluetoothGattCharacteristic(u16(u), ozellik, izin);
        if (cccd) k.addDescriptor(new BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE));
        return k;
    }

    // n numara kaplayan boş servis(ler): servis 1, okunur kanal 2, bildirimli kanal (CCCD'li) 3 numara
    private static void dolgu(List<BluetoothGattService> l, int n, int u) {
        while (n > 0) {
            BluetoothGattService s = new BluetoothGattService(u16(u++), BluetoothGattService.SERVICE_TYPE_PRIMARY);
            n -= 1;
            int k = 0;
            while (n >= 2 && k < 20) {
                if (n == 3) { s.addCharacteristic(kanal(u++, BluetoothGattCharacteristic.PROPERTY_NOTIFY, true)); n -= 3; }
                else { s.addCharacteristic(kanal(u++, BluetoothGattCharacteristic.PROPERTY_READ, false)); n -= 2; }
                k++;
            }
            l.add(s);
        }
    }

    private static UUID u16(int u) { return UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", u & 0xFFFF)); }

    // Servisleri sırayla ekler (Android aynı anda tek ekleme kabul eder), bitince "son" çalışır
    private void kur(List<BluetoothGattService> l, Runnable son) {
        sira.clear(); sira.addAll(l); eklenen.clear(); bitince = son;
        if (sunucu != null) { sonraki(); return; }   // 6 Ara C1: açık sunucuya eklemeye devam
        try {
            BluetoothManager bm = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
            sunucu = bm.openGattServer(c, new BluetoothGattServerCallback() {
                @Override public void onServiceAdded(int durum, BluetoothGattService s) {
                    h.post(() -> {
                        h.removeCallbacks(zamanAsimi);
                        if (durum != 0) { Kayit.yaz("Kumanda ölçümü: servis eklenemedi (kod " + durum + ")"); bitir(); return; }
                        eklenen.add(s);
                        sonraki();
                    });
                }
                @Override public void onConnectionStateChange(BluetoothDevice d, int durum, int yeni) { }
            });
        } catch (Exception e) { sunucu = null; }
        if (sunucu == null) { Kayit.yaz("Kumanda ölçümü: Bluetooth sunucusu açılamadı"); bitir(); return; }
        sonraki();
    }

    private void sonraki() {
        if (sira.isEmpty()) { bitir(); return; }
        BluetoothGattService s = sira.remove(0);
        boolean ok = false;
        try { ok = sunucu.addService(s); } catch (Exception ignored) { }
        if (!ok) { Kayit.yaz("Kumanda ölçümü: servis eklenemedi"); bitir(); }
        else h.postDelayed(zamanAsimi, 5000);
    }

    private final Runnable zamanAsimi = () -> { Kayit.yaz("Kumanda ölçümü: cevap gelmedi"); bitir(); };

    private void bitir() {
        h.removeCallbacks(zamanAsimi);
        Runnable r = bitince; bitince = null;
        if (r != null) r.run(); else kapat();
    }

    private void kapat() {
        if (sunucu == null) return;
        try { sunucu.clearServices(); sunucu.close(); } catch (Exception ignored) { }
        sunucu = null;
    }
}
