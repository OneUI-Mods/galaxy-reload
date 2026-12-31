# Galaxy Reload

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [**Bahasa Indonesia**](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Reload memuat ulang SystemUI saja saat layar menyala dan perangkat tidak terkunci. Hook Vector bawaan aplikasi mempertahankan sesi terbuka tanpa mengubah kredensial maupun pengaturan kunci layar.

## Persyaratan

- Perangkat Galaxy yang sudah di-root dengan Android 16 (API 36) atau lebih baru (`arm64-v8a`, `minSdk = 36`, `targetSdk = 37`). Gunakan akun pemilik Android.
- Build SystemUI yang lolos pemeriksaan struktural untuk kelas, metode, dan field yang dibutuhkan.
- Vector yang mendukung libxposed API 102.

Setelah pembaruan OS, Galaxy Reload menggunakan DexKit dan pemeriksaan runtime untuk mengidentifikasi kode layar kunci secara dinamis demi mempertahankan sesi terbuka, lalu menyimpan hasil pemeriksaan kompatibilitas SystemUI dalam cache.

## Pemasangan dan penggunaan

1. Pasang APK rilis bertanda tangan dari [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) atau [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases). Untuk memperbarui, pasang APK dengan tanda tangan yang sama di atas aplikasi yang ada.
2. Aktifkan Galaxy Reload di Vector dan tambahkan SystemUI ke cakupannya.
3. Nyalakan layar, buka kunci perangkat, lalu ketuk **Periksa akses root** di tab **Muat ulang** pada Galaxy Reload dan izinkan akses di pengelola root Anda.
4. Periksa kompatibilitas lalu ketuk **Muat ulang SystemUI**.

Saat muat ulang normal, Galaxy Reload menolak meneruskan sesi terbuka jika perangkat terkunci, layar mati, atau autentikasi kuat diperlukan (termasuk jika kondisi tersebut terjadi di tengah proses). Jika serah terima gagal, buka kunci perangkat secara manual.

## Perlindungan crash SystemUI

Perlindungan crash bersama berbasis `xposed-runtime-kit` otomatis menjeda hook setelah **3 insiden dalam 120 detik**, mencakup crash SystemUI dan ANR latar depan. Muat ulang yang disengaja oleh Galaxy Reload tidak dihitung. Modul juga memakai `InlineDeoptimizer` bersama untuk mencegah hook terlewat akibat inlining metode ART.

Di tab **Muat ulang**, ketuk **Periksa status perlindungan** untuk melihat apakah hook sedang dijeda. Untuk melanjutkan, ketuk **Reset status perlindungan** lalu muat ulang SystemUI. Pembaruan modul, SystemUI, atau OS juga otomatis menghapus jeda saat SystemUI dimulai berikutnya.

## Penggunaan baris perintah

Di tab **Perintah**, ketuk **Siapkan perintah** untuk membuat `/data/local/tmp/galaxy-reload`. Perintah ini merujuk ke APK terpasang sehingga tetap berfungsi setelah pembaruan dengan tanda tangan yang sama.

Contoh memeriksa kesiapan sebagai root lewat ADB (untuk operasi lain, ganti `check` di akhir dengan perintah pada tabel):

```sh
adb shell "su -c '/data/local/tmp/galaxy-reload check'"
```

| Perintah | Tindakan |
| --- | --- |
| `check` | Memeriksa apakah muat ulang normal dimungkinkan tanpa memuat ulang SystemUI. |
| `reload` | Menjalankan pemeriksaan yang sama seperti aplikasi dan memuat ulang SystemUI sambil mempertahankan sesi terbuka. |
| `reload-locked` | Memuat ulang SystemUI sambil mempertahankan layar kunci tanpa membuat permintaan buka kunci. |
| `guard-status` | Mengembalikan `GUARD_OK` hanya jika pemantauan dan hook terkonfirmasi aktif pada proses SystemUI saat ini. |
| `reset-guard` | Menghapus riwayat crash dan mencabut jeda. Pemantauan aktif tetap berjalan; hook yang dijeda aktif lagi setelah memuat ulang SystemUI. |

`SETUP` dari `check` hanya memastikan struktur APK. Jika `reload` melebihi batas 10 detik, `RELOAD_TIMEOUT` berarti proses SystemUI baru tidak dapat dipastikan, sedangkan `UNLOCK_NEEDED` berarti proses baru berjalan tetapi serah terima sesi terbuka belum selesai—buka kunci secara manual.

`reload-locked` mensyaratkan pemilik Android sudah melakukan autentikasi minimal sekali sejak boot, dengan layar menyala dan perangkat terkunci. Jika operasi ditolak, periksa alasan yang ditampilkan sebelum mencoba lagi.

## Tampilan dan penampil lisensi

Aplikasi mendukung tema terang dan gelap Material 3. Di tab **Tentang**, aktifkan atau matikan **Material You** untuk warna dinamis mengikuti wallpaper; jika nonaktif atau tidak didukung, tema biru standar digunakan.

Buka **Lisensi sumber terbuka** di tab **Tentang** untuk mencari berdasarkan nama pustaka atau lisensi dan menyalin teks lisensi dalam tampilan layar penuh terpadu.

## Bahasa yang didukung

Aplikasi ini mendukung semua 10 bahasa berikut:

- 日本語 / English / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Di Android 13 atau lebih baru, Anda dapat mengatur bahasa khusus aplikasi melalui **Pengaturan → Aplikasi → Bahasa aplikasi** (`android:localeConfig`).

## Ukuran APK dan penggunaan memori

Hook hanya aktif di proses utama SystemUI dan langsung terlepas dari proses pembantu seperti pemroses tangkapan layar.

APK rilis menggunakan R8 untuk menyusutkan kode DEX dan sumber daya, serta hanya menyertakan pustaka asli `arm64-v8a` dan sumber daya 10 bahasa yang didukung, sehingga memperkecil ukuran APK dan penggunaan memori DEX residen di SystemUI.

## Kompatibilitas string

Pencarian lisensi dan tampilan versi mempertahankan penanganan kompatibel untuk karakter spasi khusus.

## Pengembangan dan lisensi

- Lihat [panduan pengembang (Jepang)](development.md) dan [lingkungan build](build-environment.md) untuk instruksi build, arsitektur, dan metode verifikasi.
- Laporkan masalah melalui [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues) dengan menyertakan model perangkat, versi OS dan aplikasi target, serta langkah reproduksi.
- Lihat [LICENSE](../LICENSE) untuk lisensi aplikasi serta pemberitahuan pihak ketiga di dalam aplikasi atau paket untuk dependensi.

Galaxy Reload bukan aplikasi resmi Samsung.

[Katalog aplikasi OneUI Mods](https://github.com/OneUI-Mods)

## Dukung pengembangan

Jika proyek ini bermanfaat bagi Anda, Anda bisa mendukung pengembangannya melalui [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Dukung pengembangan](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
