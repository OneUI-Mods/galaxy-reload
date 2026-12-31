# Galaxy Reload

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [**Türkçe**](README.tr.md) · [Español](README.es.md)

Galaxy Reload, ekran açık ve kilit açılmış durumdayken yalnızca SystemUI'yi yeniden yükler. Uygulamaya gömülü Vector kancası, kimlik bilgilerini veya kilit ayarlarını değiştirmeden kilidi açık oturumu korur.

## Gereksinimler

- Android 16 (API 36) veya üzeri çalıştıran root yetkili bir Galaxy cihazı (`arm64-v8a`, `minSdk = 36`, `targetSdk = 37`). Android sahip hesabını kullanın.
- Gerekli sınıf, metot ve alanların yapısal denetimlerinden geçen bir SystemUI sürümü.
- libxposed API 102 destekli Vector.

OS güncellemesinden sonra Galaxy Reload, kilidi açık oturumu korumak için gereken kilit ekranı kodunu DexKit ve çalışma zamanı kontrolleriyle dinamik olarak belirler ve SystemUI uyumluluk sonucunu önbelleğe alır.

## Kurulum ve kullanım

1. İmzalı sürüm APK dosyasını [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) veya [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases) üzerinden yükleyin. Güncellerken aynı imzalı APK'yı mevcut uygulamanın üzerine kurun.
2. Vector içinde Galaxy Reload'u etkinleştirin ve kapsama SystemUI'yi ekleyin.
3. Ekranı açıp kilidi açın, Galaxy Reload'un **Yeniden yükle** sekmesinde **Root erişimini kontrol et** seçeneğine dokunun ve root yöneticinizde izin verin.
4. Uyumluluğu kontrol edip **SystemUI'yi Yeniden Yükle** seçeneğine dokunun.

Normal yeniden yükleme sırasında cihaz kilitliyse, ekran kapalıysa veya güçlü kimlik doğrulama gerekiyorsa (ya da işlem sırasında bu durumlardan biri oluşursa) oturum aktarımı reddedilir. Aktarım başarısız olursa kilidi manuel olarak açın.

## SystemUI çökme koruması

`xposed-runtime-kit` tabanlı ortak çökme koruması, SystemUI çökmeleri ve ön plan yanıt vermeme (ANR) olaylarını birlikte sayarak **120 saniye içinde 3 olay** algıladığında kancaları otomatik olarak duraklatır. Galaxy Reload tarafından başlatılan kasıtlı yeniden yüklemeler sayılmaz. Modül ayrıca ART metot satır içi iyileştirmesi (inlining) nedeniyle kanca kaçırmalarını önlemek için ortak `InlineDeoptimizer` kullanır.

**Yeniden yükle** sekmesinde **Koruma durumunu kontrol et** ile kancaların duraklatılıp duraklatılmadığını görebilirsiniz. Devam ettirmek için **Koruma durumunu sıfırla** seçeneğine dokunup SystemUI'yi yeniden yükleyin. Modül, SystemUI veya OS güncellendiğinde de sonraki SystemUI başlangıcında duraklatma otomatik kalkar.

## Komut satırından kullanım

**Komutlar** sekmesinde **Komutu hazırla** seçeneğine dokunarak `/data/local/tmp/galaxy-reload` komutunu oluşturabilirsiniz. Kurulu APK'yı kullandığı için aynı imzayla güncellendikten sonra da çalışmaya devam eder.

ADB üzerinden root yetkisiyle hazırlık kontrolü örneği (diğer işlemler için sondaki `check` yerine tablodaki komutu yazın):

```sh
adb shell "su -c '/data/local/tmp/galaxy-reload check'"
```

| Komut | İşlem |
| --- | --- |
| `check` | SystemUI'yi yeniden yüklemeden normal yeniden yüklemenin mümkün olup olmadığını denetler. |
| `reload` | Uygulamadaki kontrolleri çalıştırır ve kilidi açık oturumu koruyarak SystemUI'yi yeniden yükler. |
| `reload-locked` | Kilit açma isteği oluşturmadan kilit ekranını koruyarak SystemUI'yi yeniden yükler. |
| `guard-status` | Yalnızca mevcut SystemUI işleminde izleme ve kancaların aktif olduğu doğrulandığında `GUARD_OK` döndürür. |
| `reset-guard` | Çökme geçmişini temizler ve duraklatmayı kaldırır. Aktif izleme sürer; duraklatılmış kancalar SystemUI yeniden yüklendiğinde devam eder. |

`check` çıktısındaki `SETUP` yalnızca APK yapısının doğrulandığını gösterir. `reload` 10 saniye içinde tamamlanmazsa `RELOAD_TIMEOUT` yeni SystemUI işleminin doğrulanamadığını, `UNLOCK_NEEDED` ise yeni işlemin başladığını ancak oturum aktarımının tamamlanmadığını belirtir (kilidi manuel olarak açın).

`reload-locked` yalnızca Android sahibi açılıştan sonra en az bir kez kimlik doğrulaması yaptıysa, ekran açıksa ve cihaz kilitliyse kullanılabilir. İşlem reddedilirse gösterilen nedeni giderip yeniden deneyin.

## Görünüm ve lisans görüntüleyici

Uygulama Material 3 açık ve koyu temalarını destekler. **Hakkında** sekmesinde **Material You** ile duvar kağıdına uyumlu dinamik renkleri açıp kapatabilirsiniz; kapalıyken veya desteklenmiyorsa standart mavi tema kullanılır.

**Hakkında** sekmesindeki **Açık kaynak lisansları** ekranı liste ve ayrıntıları tek bir tam ekran arayüzde sunar; kütüphane veya lisans adına göre arama yapıp metni kopyalayabilirsiniz.

## Desteklenen diller

Uygulama aşağıdaki 10 dilin tamamını destekler:

- 日本語 / English / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Android 13 ve üzeri cihazlarda, **Ayarlar → Uygulamalar → Uygulama dilleri** üzerinden bu uygulama için ayrı bir dil belirleyebilirsiniz (`android:localeConfig` desteği).

## APK boyutu ve bellek kullanımı

Kanca yalnızca ana SystemUI işleminde etkin kalır ve ekran görüntüsü işleyenler dahil yardımcı işlemlerden anında ayrılır.

Sürüm APK'sı DEX kodunu ve kaynakları küçültmek için R8 kullanır; yalnızca `arm64-v8a` yerel kütüphanelerini ve desteklenen 10 dilin kaynaklarını içererek APK boyutunu ve SystemUI işlemindeki yerleşik DEX bellek kullanımını azaltır.

## Metin uyumluluğu

Lisans araması ve sürüm gösterimi, özel boşluk karakterleri için geriye dönük uyumlu işleme davranışını korur.

## Geliştirme ve lisanslar

- Derleme adımları, mimari ve doğrulama yöntemleri için [geliştirici kılavuzu (Japonca)](development.md) ve [derleme ortamı](build-environment.md) belgelerine bakın.
- Sorunları cihaz modeli, OS ve hedef uygulama sürümleri ile yeniden oluşturma adımlarını ekleyerek [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues) sayfasından bildirin.
- Uygulama lisansı için [LICENSE](../LICENSE), bağımlılık lisansları için uygulama içi veya pakete dahil üçüncü taraf bildirimlerine bakın.

Galaxy Reload resmi bir Samsung uygulaması değildir.

[OneUI Mods uygulama kataloğu](https://github.com/OneUI-Mods)

## Geliştirmeye destek olun

Bu projeyi yararlı bulduysanız çalışmalarıma [GitHub Sponsors](https://github.com/sponsors/ryuya0124) üzerinden destek olabilirsiniz.

[![Geliştirmeye destek olun](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
