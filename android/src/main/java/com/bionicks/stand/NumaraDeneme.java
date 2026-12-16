package com.bionicks.stand;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.Manifest;
import java.util.UUID;

// 15 Ara: TEK SEFERLİK numara denemesi (Android'de kartsız yol için).
// Soru: Pixel, uygulamamızın FFE0 servisine hangi numaraları (handle) veriyor? Gimbal kumandadan şunları bekliyor:
// servis 0x4A, FFE1 0x4C, FFE2 0x4E. 6 Ara'da ilk numara 0x93 çıkmıştı.
// Uygulama (bekçi) her başladığında 25 sn sonra bir kez çalışır: kısa süre bir GATT sunucusu açar, FFE0 servisini
// ekler, numaraları Kayıt'a yazar, 8 sn sonra servisi kaldırıp sunucuyu kapatır. Yayın YAPMAZ, kimse bağlanamaz;
// Gimbal ve kumanda kartı bağlantılarına dokunmaz. Sonuç: sayfada Ayarlar > Kayıt > Pixel ("Numara denemesi").
@SuppressLint("MissingPermission")
final class NumaraDeneme {
    private static final UUID FFE0 = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID FFE1 = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    private static final UUID FFE2 = UUID.fromString("0000ffe2-0000-1000-8000-00805f9b34fb");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static boolean basladi = false;
    private static volatile BluetoothGattServer sunucu;

    static synchronized void baslat(final Context c0) {
        if (basladi) return;
        basladi = true;
        final Context c = c0.getApplicationContext();
        Thread t = new Thread(() -> {
            try { Thread.sleep(25000); } catch (InterruptedException e) { return; }
            try { dene(c); } catch (Throwable e) { Kayit.yaz("Numara denemesi: hata " + e); kapat(); }
        }, "numaraDeneme");
        t.setDaemon(true);
        t.start();
    }

    private static String hex(int n) { return "0x" + Integer.toHexString(n).toUpperCase(); }

    private static void dene(Context c) throws Exception {
        if (Build.VERSION.SDK_INT >= 31 && c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            Kayit.yaz("Numara denemesi: Bluetooth izni yok, atlandı.");
            return;
        }
        BluetoothManager bm = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
        if (bm == null || bm.getAdapter() == null || !bm.getAdapter().isEnabled()) {
            Kayit.yaz("Numara denemesi: Bluetooth kapalı, atlandı.");
            return;
        }
        Kayit.yaz("Numara denemesi başlıyor (" + Build.MODEL + ", Android " + Build.VERSION.RELEASE + ", API " + Build.VERSION.SDK_INT + ").");

        final BluetoothGattServer s = bm.openGattServer(c, new BluetoothGattServerCallback() {
            @Override public void onServiceAdded(int durum, BluetoothGattService sv) {
                try {
                    if (durum != 0) { Kayit.yaz("Numara denemesi: servis eklenemedi (hata " + durum + ")."); return; }
                    BluetoothGattCharacteristic k1 = sv.getCharacteristic(FFE1);
                    BluetoothGattCharacteristic k2 = sv.getCharacteristic(FFE2);
                    int a = sv.getInstanceId(), b = k1 == null ? -1 : k1.getInstanceId(), d = k2 == null ? -1 : k2.getInstanceId();
                    Kayit.yaz("Numara denemesi: FFE0 servis " + hex(a) + ", FFE1 " + hex(b) + ", FFE2 " + hex(d)
                            + "  (gimbalın beklediği: 0x4A, 0x4C, 0x4E).");
                    if (a > 0x4A) Kayit.yaz("Numara denemesi: servis hedefin " + (a - 0x4A) + " numara ÜSTÜNDE; telefon kendi servisleriyle yer tutuyor.");
                    else if (a == 0x4A) Kayit.yaz("Numara denemesi: TAM HEDEFTE (0x4A). Kart gerekmeyebilir.");
                    else Kayit.yaz("Numara denemesi: hedefin " + (0x4A - a) + " numara ALTINDA; boş servislerle (dolgu) hedefe çıkarılabilir.");
                } catch (Throwable e) { Kayit.yaz("Numara denemesi: okuma hatası " + e); }
            }
        });
        if (s == null) { Kayit.yaz("Numara denemesi: GATT sunucusu açılamadı."); return; }
        sunucu = s;

        BluetoothGattService sv = new BluetoothGattService(FFE0, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        sv.addCharacteristic(new BluetoothGattCharacteristic(FFE1,
                BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE));
        BluetoothGattCharacteristic k2 = new BluetoothGattCharacteristic(FFE2,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY, BluetoothGattCharacteristic.PERMISSION_READ);
        k2.addDescriptor(new BluetoothGattDescriptor(CCCD,
                BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE));
        sv.addCharacteristic(k2);
        if (!s.addService(sv)) Kayit.yaz("Numara denemesi: addService reddedildi.");

        Thread.sleep(8000);
        try { s.removeService(sv); } catch (Throwable e) { }
        kapat();
        Kayit.yaz("Numara denemesi bitti, sunucu kapatıldı.");
    }

    private static void kapat() {
        BluetoothGattServer s = sunucu;
        sunucu = null;
        if (s != null) { try { s.close(); } catch (Throwable e) { } }
    }
}
