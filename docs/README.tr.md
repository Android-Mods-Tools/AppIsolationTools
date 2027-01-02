# App Isolation Tools

[![GitHub stars](https://img.shields.io/github/stars/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=e0a500&label=stars)](https://github.com/Android-Mods-Tools/AppIsolationTools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/Android-Mods-Tools/AppIsolationTools/total?style=flat-square&color=007ec6)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)
[![GitHub release](https://img.shields.io/github/v/release/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=2da44e)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases/latest)
![Android 15–17](https://img.shields.io/badge/Android-15%E2%80%9317-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · Türkçe · [Español](README.es.md)

App Isolation Tools, **yalnızca kilitli önyükleyiciyle geçici root (Locked Bootloader / TempRoot) için** geliştirilmiş bir Android yönetim uygulamasıdır. Uygulama bazında yalıtım yapılandırmanıza, motorun çalışıp çalışmadığını denetlemenize ve hedef uygulamanın süreçlerindeki bağlamaları incelemenize olanak tanır.

## Uygulamayı edinme

Sürüm APK dosyasını [GitHub Releases](https://github.com/Android-Mods-Tools/AppIsolationTools/releases) üzerinden indirin veya [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) içinden **App Isolation Tools** seçeneğini seçin.

Sürüm APK dosyası, [`6f0d4e9` motor commit’inden](https://github.com/Android-Mods-Tools/app-isolation-engine/commit/6f0d4e94adccab19d9f06a28528bc2d31b8c02cd) derlenen şu iki bileşeni içerir. Her ikisini de kendiniz derlemeden yönetim uygulamasından kurup güncelleyebilirsiniz:

- Değiştirilmiş OnyxZygisk v1.09 motoru (`v1.09-isolation.1`)
- Zygisk Next için `app_isolation_zn` yardımcı modülü (v1.1.0, yerleşik sürüm `1.1.0-6f0d4e9` olarak görünür)

## Gereksinimler ve kısıtlamalar

- Android 15 / 16 / 17 (API 35 ve üzeri), ARM64. Android 16 çalıştıran arrows M08 da dahildir.
- Zygisk Next veya OnyxZygisk v1.09 gereklidir. İkisi de etkinse OnyxZygisk öncelik kazanır.
- Yönetici yalnızca cihazın birincil kullanıcısına (kullanıcı 0) ait uygulamaları yönetir.

**Önyükleyicisi açık (BLU) cihazlar desteklenmez.** Donanım destekli [Android Key Attestation](https://source.android.com/docs/security/features/keystore/attestation) ile doğrulayıcı taraf, `RootOfTrust` içindeki `deviceLocked` ve `verifiedBootState` alanlarından önyükleyicinin açık olduğunu tespit edebilir. Bağlama ve modül yalıtımı bu doğrulamayı değiştirmez.

Önyükleyici kilitli olsa bile yalıtımın tüm root izlerini ortadan kaldıracağı veya belirli bir uygulamanın tüm denetimlerinden geçeceği garanti edilmez.

## Yalıtım nasıl çalışır?

- **Bağlama yalıtımı.** Her iki arka uçta da `StrictClean`, Hybrid Mount tarafından `/system/lib64` ve `/vendor/lib64` konumlarında oluşturulan OverlayFS bağlamalarının yanı sıra `/adb/*` altında root ile ilişkili olarak tanımlanan bağlamaları da kapsar. `parent_id` bağlantılarını izleyerek alt bağlamaları üst bağlamalardan önce ayırır; en fazla üç geçiş yapar ve kalan hedef olup olmadığını görmek için yeniden tarar.
- **Modül yükleme denetimi.** Değiştirilmiş OnyxZygisk motoru, seçilen uygulamaların hem normal hem de yalıtılmış süreçlerinde Classic ve FN modüllerini atlar. Zygisk Next’te ise yardımcı modül bağlamaları yalıtır.
- **İsteğe bağlı yol koruması.** Uyumlu TempRoot sistemlerinde aracın kendi yollarını gizlemek için LKM tabanlı SUSFS kullanılabilir.

Hedef APK ve kendi denetimleri değiştirilmez. Araç, hedef uygulamanın Java, JNI veya yerel (native) işlevlerine kanca (hook) atmaz ya da denetim sonuçlarını değiştirmez. Yönetim uygulamasında `INTERNET` izni veya kalıcı arka plan hizmeti bulunmaz.

## Arka uç karşılaştırması

| Arka uç | Çalışma biçimi | Kapsam ve uyarılar |
| --- | --- | --- |
| Değiştirilmiş OnyxZygisk v1.09 | Motor, modül yüklemesini ve `StrictClean` işlemini kontrol eder. | Seçilen uygulamaların normal ve yalıtılmış süreçlerini kapsar. Diğer uygulamaların ayarları korunur. |
| Orijinal Zygisk Next + yardımcı modül | `app_isolation_zn`, `policy.v1` ilkesine göre `StrictClean` uygular. | Seçilen uygulamaları kapsar. Diğer Zygisk modülleri kendi ayarlarına bağlı olarak yine de yüklenebilir. |
| Orijinal Zygisk Next + KernelSU entegrasyonu | DenyList zorunluluğu ile KernelSU bağlama yalıtımının kapsamı farklıdır. | KernelSU bağlama yalıtımı, KernelSU’da **Modülleri ayır** seçeneği etkin olan tüm root dışı uygulamaları etkiler. Seçilmemiş uygulamalar bile GPU sürücülerine veya ses modüllerine erişimi kaybedebilir. |

**Yönetim uygulamasındaki KernelSU bağlama entegrasyonu salt okunurdur.** Yönetici bağlama kaydı eklemez veya kaldırmaz. **Tanılama** sekmesi; Zygisk Next’in `memory_type`, `linker` ve DenyList ayarlarının yanında mevcut açılışta KernelSU’ya yapılan eşitleme sayılarını gösterir. Bu sayılar yalnızca bağlama kayıtlarını tutar; belirli bir uygulamanın yalıtılıp yalıtılmadığını veya hangi modüllerin yüklendiğini kanıtlamaz.

Aynı cihaz, uygulama ve modül yapılandırmasıyla başlangıç süresi veya bellek kullanımını karşılaştıran kıyaslama testleri yoktur. Tablo yalnızca kapsam farklarını açıklar; görece performans veya kesin engelleme oranı iddia etmez.

## İlk kurulum

Yönetim uygulamasını açın, root erişimine izin verin ve **Tanılama** sekmesinde algılanan arka ucu ve sürümü kontrol edin.

Yönetici root erişimini doğrulayamadığında ham `su` hataları yerine **Root erişimi kullanılamıyor** mesajını gösterir. KernelSU gibi root yöneticinizde App Isolation Tools’a süper kullanıcı izni verin ve **Tekrar denetle** düğmesine dokunun.

### Zygisk Next

Zygisk Next ayrıca kurulmalıdır. **Uygulamalar** sekmesinde **Sistem motoru** altında **Yerleşik modülü yükle** seçeneğini seçin. Kurulumdan sonra çalışmanızı kaydedin, ekranın üst kısmındaki **Şimdi yeniden başlat** seçeneğine dokunun ve cihazın yeniden başlatılmasını onaylayın.

DenyList zorunluluğu, listedeki uygulamalarda yardımcı modülün yüklenmesini engeller. Çakışma uyarısı görünürse uyarı kartından **Yalnızca bağlantıyı kes moduna geç (just_umount)** seçeneğini seçebilirsiniz. **Bu değişiklik tüm DenyList’i etkiler.**

### OnyxZygisk v1.09

Mevcut dosyaları yedeklemek ve uyumlu motoru hazırlamak için **Motor güncellemesini hazırla** seçeneğini seçin. Çalışmanızı kaydedin, **Motoru etkinleştir · Yumuşak yeniden başlat** seçeneğine dokunun ve onaylayın. Bu işlem arka plan hizmetini ve Android çerçevesini birlikte yeniden yükler, dolayısıyla çalışan uygulamalar kapanır.

Hem modül hem de çalışma zamanı dosyalarının SHA-256 özetleri yerleşik kopyalarla eşleştiğinde, doğrudan flaşlanmış bir motor da yönetici tarafından hazırlanmış olarak tanınır. Motoru doğrudan kurmak yöneticide geri yükleme yedeği oluşturmaz.

## Hedef uygulama seçme

1. Tam ekran seçiciyi açmak için **Hedef uygulama seç** düğmesine dokunun. Uygulama veya paket adına göre arama yapın ve **Kullanıcı uygulamaları**, **Yalıtılmış** ya da **Tümü** ile filtreleyin. **Tümü**, Android’in yöneticinin görmesine izin verdiği uygun uygulamaları listeler.
2. Yöneticiye dönmek için bir uygulamaya dokunun. Yalnızca seçmek ayarları değiştirmez.
3. **Sonraki başlatmada yalıt** anahtarını açın veya kapatın ve **Bu uygulamaya uygula** ile onaylayın. Yalnızca hedef uygulama kapanır; değişiklik bir sonraki açılışta geçerli olur. Yumuşak yeniden başlatma veya cihazı yeniden başlatma gerekmez.
4. Ayarları değiştirmeden görüntülenen uygulamayı değiştirmek için **Yalıtılmış uygulamalar** altındaki bir satıra dokunun.

**Yalıtılmış**, bir yalıtım kuralının kayıtlı olduğu anlamına gelir. **Tanılama** sekmesi motorun yüklenme durumunu, hedef süreçleri ve sistem OverlayFS bağlama sayısını gösterir. Gerçek davranışı doğrulamak için hedef uygulamayı açın.

## TempRoot üzerinde LKM tabanlı SUSFS

### Otomatik algılama

SUSFS kartı, **Uygulamalar** ve **Tanılama** sekmelerinde yalnızca `susfs_guard_lkm` çalışıyorken (`live`) ve KernelSU hem SUSFS için `Supported` durumunu hem de `SUSFS_LKM_MODULES` özelliğini bildiriyorken görünür. Yönetici, sembolik bağlantılı bir `ksud` dosyasını yalnızca `/data/adb` altında çalıştırılabilir normal bir dosyaya çözümleniyorsa kabul eder.

Kartta sürüm, etkin temel özellikler ve mevcut araç yollarının kayıtlı/toplam sayıları gösterilir. Sayı alınamazsa **Bilinmiyor** görünür. Sayı tek başına bir yolu kimin kaydettiğini veya tek tek uygulamaların ne gördüğünü belirleyemez.

**Tanılama** kartı salt okunurdur. Resmi KernelSU çekirdek kaynak yaması desteklenmez. SUSFS bulunmayan cihazlarda kart gösterilmez ve standart arayüz kullanılır.

### Aracın kendi yollarını koruma (isteğe bağlı)

`CONFIG_KSU_SUSFS_SUS_PATH` etkinse ve yönetici `/proc/susfs_path` yolunu okuyup yazabiliyorsa **Uygulamalar** sekmesinde **Araç yollarını koru** görünür.

- **Açıp** onayladığınızda, aşağıdaki tabloda yer alan ve henüz kayıtlı olmayan mevcut yollar (en fazla dört yol) `/proc/susfs_path` içine ayrı ayrı kaydedilir.
- **Kapattığınızda** yalnızca bu uygulamanın mevcut açılış sırasında eklediği yollar kaldırılır. Önyükleme kimliği (boot ID) ve ekleme kaydı kullanılarak önceden elle yapılmış kayıtlar ve diğer modüllerin kuralları korunur.
- **Yeniden eşitleme**, örneğin koruma açıkken cihaz yeniden başlatıldıktan sonra yönetici açıldığında eksik kayıtlar tespit edilirse oturum başına en fazla bir kez otomatik olarak çalışır. Eksik kayıtlar varsa **Şimdi eşitle** seçeneğine de dokunabilirsiniz.

### Otomatik dizin izni kurtarma

Yönetici her yol işleminden önce izinleri kontrol eder ve işlem başarısız olsa bile sonrasında özgün güvenli izinleri geri yükler. Ayrıca her etkinleştirme, devre dışı bırakma veya eşitleme işleminin sonunda dizinleri yeniden denetler. İzinler `0777` örneğinde olduğu gibi grup veya diğer kullanıcılar için yazmaya izin veriyorsa aşağıdaki varsayılan değerler geri yüklenir:

| Dizin | Kurtarma varsayılanı |
| --- | --- |
| `/data/adb/app-isolation-tools` | `0700` |
| `/data/adb/onyxzygisk` | `0555` |
| `/data/adb/modules/onyxzygisk` | `0755` |
| `/data/adb/modules/app_isolation_zn` | `0755` |

## Güncellemeler ve kurtarma

Yönetici, açıldığında veya durum denetimi istendiğinde güncellemeleri kontrol eder. Yüklü sürüm yerleşik sürümden farklıysa uygun güncellemeleri otomatik olarak hazırlar. OnyxZygisk için daha önce yönetici üzerinden kurulum yapılmış olması gerekir. Zygisk Next içinse yardımcı modülün zaten kurulu olması ve bekleyen güncelleme dosyası bulunmaması gerekir.

Yönetici, oturum başına arka uç için en fazla bir kez otomatik güncelleme dener. Tamamlandığında Snackbar ile bilgi verilir ve güncellemeyi uygulamak için gereken işlem **Uygulamalar** sekmesinin üst kısmındaki kartta görünmeye devam eder. **Güncellemeler asla otomatik yeniden başlatma tetiklemez.** Yumuşak yeniden başlatma veya cihazı yeniden başlatma yalnızca açık onayınızla gerçekleştirilir.

- **Tek bir uygulama için yalıtımı kapatmak** üzere o uygulamanın yalıtım anahtarını kapatıp onaylayın. Kaldırılmış bir uygulama için **Yalıtılmış uygulamalar** listesinden ilgili kaydı seçip **Bu kaydı kaldır** seçeneğini kullanın.
- **Yalıtım ilkesini geri yükle**, bozuk ilke dosyasını yedekler ve geçerli, belirsiz olmayan kuralları korur. Kurtarılabilecek kural yoksa ilke boş bırakılır.
- **Zygisk Next**, **Modülü kaldır** seçildiğinde yalıtım ayarlarınızı korur; yalnızca yardımcı modülü ve bekleyen güncelleme dosyalarını kaldırır. Çalışan yardımcı modül cihaz yeniden başlatıldıktan sonra durur.
- **OnyxZygisk**, tüm uygulama yalıtım kurallarını koruyarak kaydedilen motor dosyalarını geri yüklemek için **Önceki motoru geri yükle** seçeneğini sunar. Bir güncelleme yarıda kesildiyse önce bu kurtarma adımını uygulayın, ardından güncellemeyi tekrar hazırlayabilirsiniz. Geri yüklenen sürüm sistem motoru yeniden yüklendiğinde etkinleşir.

## Desteklenen diller

Uygulama 10 dili destekler:

- English / 日本語 / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Android 13 ve üzeri sürümlerde uygulama bazlı dil ayarlarını (`locales_config.xml`) destekler; böylece Android Ayarları üzerinden bu uygulama için ayrı görüntüleme dili seçebilirsiniz.

## Açık kaynak ve lisans

[Yönetici](https://github.com/Android-Mods-Tools/AppIsolationTools) ve [motor](https://github.com/Android-Mods-Tools/app-isolation-engine), [AGPL-3.0](../LICENSE) lisansı altında yayınlanmaktadır. Geliştirici: ryuya0124. Üst akış OnyxZygisk ve bağımlı kitaplıkların lisans ile bildirimlerini görüntülemek için **Hakkında** → **Açık kaynak lisansları** yolunu izleyin.

[Geliştirici belgeleri](DEVELOPMENT.md) · [Derleme ortamı](build-environment.md) · [Yayınlama yönergeleri](releasing.md)

## Geliştirmeye destek olun

Bu projeyi yararlı bulduysanız çalışmalarıma [GitHub Sponsors](https://github.com/sponsors/ryuya0124) üzerinden destek olabilirsiniz.

[![Geliştirmeye destek olun](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
