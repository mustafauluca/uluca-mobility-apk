# Uluca Mobility — `/apk/` Paketi ve Çok Kullanıcılı Telefon Bağlantı Rehberi

Bu klasör (`apk/`), `https://uluca.net/mobility/` sunucusuna şifreli ve güvenli şekilde bağlanan **Uluca Mobility Android Köprü Uygulaması**nın eksiksiz kaynak paketi, derleme betikleri ve adım adım bağlantı kılavuzudur.

> **Önemli Bilgi:** Bu geliştirme ortamı (Web/Node sunucu konteyneri) içinde Android SDK / Java JDK (`javac`, `gradle`, `aapt2`) kurulu olmadığı için `.apk` ikili dosyası doğrudan burada derlenemez. Ancak bu klasördeki **hazır APK derleme kiti** ile kendi bilgisayarınızda tek komutla veya ücretsiz GitHub Actions ile tarayıcı üzerinden 2 dakikada imzalı `.apk` üretebilirsiniz.

---

## 1. APK Paketini Oluşturma (2 Yöntem)

### Yöntem A — Android Studio veya Komut Satırı ile (Bilgisayarınızda)
1. **JDK 17** ve **Android Studio** (Android SDK API 35) kurun.
2. Terminalde `apk/` klasörüne girin ve şu komutu çalıştırın:
   - Linux / macOS: `chmod +x build-apk.sh && ./build-apk.sh`
   - Windows: `build-apk.bat`
   *(Alternatif: Android Studio ile `apk/` klasörünü açıp **Build > Build Bundle(s) / APK(s) > Build APK(s)** veya **Generate Signed Bundle / APK** seçin.)*
3. Derlenen `.apk` dosyası otomatik olarak `apk/output/uluca-mobility-bridge.apk` konumuna kopyalanır.

### Yöntem B — Android Studio Kurmadan Bulutta Derleme (GitHub Actions)
1. `apk/github-workflows-build-apk.yml` dosyasını bir GitHub deponuzun `.github/workflows/build-apk.yml` yoluna koyun ve `apk/` klasörünü pushlayın.
2. GitHub **Actions** sekmesinden `Build Uluca Mobility APK` iş akışını çalıştırın ve **Artifacts** bölümünden hazır `uluca-mobility-bridge.apk` dosyasını indirin.

---

## 2. Çok Kullanıcılı Sistemde Telefonu Hesaba Bağlama Adımları

1. **Web Sitesinde Kurulum & Kullanıcı Hesabı:**
   - Sunucuda `install.php` çalıştırılarak **Süper Admin** ve veritabanı (**SQLite Local** veya **MySQL**) kurulur. Kurulum bitince `install.php` otomatik **403 Kilitli** olur.
   - Kullanıcılar ana sitedeki **Hesap Oluştur** sekmesinden kendi hesaplarını açabilir (veya Süper Admin yönetim panelinden kullanıcı oluşturabilir). Her kullanıcı için `storage/users/{user_id}/` altında tamamen izole klasör açılır.
2. **APK'yı Telefona Kurun ve Kendi Hesabınızla Giriş Yapın:**
   - Ürettiğiniz `uluca-mobility-bridge.apk` dosyasını telefona yükleyin.
   - Uygulamada:
     - **Sunucu Adresi:** `https://uluca.net/mobility` *(güvenlik gereği yalnızca HTTPS kabul edilir)*
     - **Kullanıcı Adı / E-posta** ve **Hesap Parolanızı** girip **Giriş Yap ve Cihazı Bağla** butonuna dokunun.
     - Sunucu (`POST /index.php?route=/api/android/login`) hesabınızı doğrular, yalnızca sizin hesabınıza bağlı SHA-256 özetli cihaz Bearer anahtarı üretir ve APK bunu telefonda **Android Hardware Keystore (`AES256-GCM`)** içinde saklar.
   - *(İsteğe bağlı olarak web panelindeki **Senkronize Et / Cihazlar** bölümünden tek kullanımlık cihaz anahtarı da üretip yapıştırabilirsiniz.)*
3. **İzinleri ve Otomatik Senkronizasyonu Aktif Edin:**
   - **Rehber, SMS, Takvim, Konum ve Medya İzinlerini Ver** butonuna basın (`ACCESS_FINE_LOCATION` -> *"Her zaman izin ver"*).
   - **Tüm Dosyalar Erişimi:** `Downloads` ve `Docs` klasörleri için açılan ekrandan izin verin.
   - **Otomatik Yedeklemeyi Başlat:** Rehber, SMS, DCIM, Downloads, Docs, Media ve Takvim verileri yalnızca sizin hesabınıza (`storage/users/{user_id}/`) AES-256-GCM şifreli olarak yedeklenir. Web panelindeki her menünün üst çubuğundan dilediğiniz modülün senkronizasyonunu açıp kapatabilirsiniz.
   - **Canlı Konum Periyodunu Seçin:** `1 dk, 5 dk, 10 dk, 30 dk, 1 saat, 2 saat, 6 saat, 12 saat, 24 saat` seçeneklerinden birini seçip başlatın.
4. **İsteğe Bağlı: Android Kişiler Uygulaması ile Çift Yönlü CardDAV (DAVx5):**
   - Telefona **DAVx5** kurun -> *URL ve kullanıcı adı ile oturum aç*:
     - **Temel URL:** `https://uluca.net/mobility/index.php?route=/dav/contacts.vcf`
     - **Kullanıcı adı / Parola:** Kendi site kullanıcı adınız ve parolanız (sunucu **HTTP Basic Auth** ile yalnızca sizin rehberinizi döndürür).
