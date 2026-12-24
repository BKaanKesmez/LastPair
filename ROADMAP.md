# LastPair ürün kapsamı ve yol haritası

**24 Aralık 2026 · Sprint 3**

Çalışan sürümün komutları [README](README.md) dosyasında, önerilen teknik kararlar [mimari notlarında](docs/ARCHITECTURE.md). Buradaki sprintler planlanan işleri gösterir.

## Ürün hangi soruyu yanıtlıyor?

Bir mağaza sınırlı sayıda ayakkabıyı satışa açıyor. Yüzlerce alıcı aynı anda son birkaç çifti istediğinde mağaza sorumlusu stoktan fazla söz verilmediğini, alıcı da kendi rezervasyonunun durumunu görebilmeli.

Bu projede **satış** (drop), belirli bir ürün ve beden için ayrılan sabit bir stokla başlar. Her alıcı o satıştan en fazla bir çift ayırabilir. İlk örneğimiz 42 numara `LP-01-42`. Bir satışın bitmesi başka satışın stoklarını etkilemez.

## Mülakatta göstereceğin üç dakika

| Süre | Eylem | Ekranda doğrulanacak sonuç |
| --- | --- | --- |
| 0:00-0:45 | Operatör üç çift açar ve 500 farklı sanal alıcıyı yarıştırır. | 3 benzersiz rezervasyon, 497 stok yetersizliği, 0 kalan çift. |
| 0:45-1:15 | Kazananlardan biri bağlantı kaybı sonrası aynı isteği tekrarlar. | Aynı rezervasyon döner. Yeni kayıt ve ikinci stok düşümü yok. |
| 1:15-2:15 | İlk kazananın ödemesi iki kez bildirilir. İkincinin süresi dolar. Üçüncü hâlâ bekler. | 1 ödenmiş, 1 aktif, 1 satılabilir çift. Tek sipariş oluşur. |
| 2:15-3:00 | Yeni bir alıcı boşa çıkan çifti alır. Operatör olay sırasını ve metrikleri açar. | 1 ödenmiş, 2 aktif, 0 satılabilir çift. İlk stok hâlâ 3. |

İlk iki satır yerel panelde çalışıyor. Rezervasyonların süresi doluyor ve boşa çıkan çifti başka bir alıcı API üzerinden ayırabiliyor. Ödeme simülasyonu ve olayların panelde takibi henüz hazır değil. Simülatörün işlem süresini HTTP yük testinin gecikmesi olarak sunma.

## Sürüm sınırları

| Aşama | Kullanıcı ne yapabilir? |
| --- | --- |
| **0.1 · API** | Terminalde 1–100 çiftlik satış açabilir, aynı rezervasyonu tekrar sorgulayabilir ve aynı uygulama içinde 2–500 alıcıyı yarıştırabilir. Stok belirtilmezse bir çiftle başlar. |
| **0.2 hedefi · Panel ve Compose yerelde hazır** | Paneli ve API'yi PostgreSQL ile birlikte açabilir. Tarayıcıda stok ve alıcı sayısını seçebilir, sonucu görebilir ve bir kazananın isteğini tekrarlayabilir. |
| **Portföy sürümü, 1.0** | Rezervasyonun ödenmesini, iptalini ve süresinin dolmasını canlandırabilir. Gerçek HTTP istekleriyle yerelde yük testi yapabilir ve sonuçları ölçebilir. |
| **Sonraki deneyler** | Kanıta dayalı yapay zekâ analizini, çoklu mağaza stoklarını ve bağımsız çalışan servisleri ayrı ayrı değerlendirebilir. |

İlk sürümde tek mağaza, tek ürün varyantı ve kurgusal kimlikler kullanılır. Gerçek kart işlemleri, müşteri verileri, herkese açık dağıtım, tam alışveriş sitesi, sepet ve kargo entegrasyonu kapsam dışındadır. Panel yerel bir eğitim demosudur.

## Altı sprintlik plan

Tahmin, haftada beş gün ve günde üç saat proje çalışmasıyla toplam **180 saat**. Kalan iki saatin birini iş başvurularına, yarımşar saati problem çözmeye ve İngilizce anlatıma ayır. İki haftada bir çalışan bir demo çıkar. Zaman daralırsa ek özellikleri ertele ve stok testlerini koru.

| Sprint | Hedef | Gösterilecek kanıt |
| --- | --- | --- |
| 1 · Hafta 1-2 | Başlangıç stoğunu değişken yap. Aynı alıcının birden fazla çifti ayırmasını engelle. PostgreSQL testini tekrarlanabilir hâle getir. | Aşağıdaki senaryoların sonuçları, veritabanı kayıtları ve test raporu. |
| 2 · Hafta 3-4 | React ve TypeScript ile tek sayfalık operasyon paneli geliştir. Uygulamayı PostgreSQL ile Compose üzerinden çalıştır. GitHub Actions için derleme ve test iş akışı yaz. | Yeni ortamda başlatma tarifi. Form, tekrar deneme, sonuçlar ve hatalar gerçek API'ye bağlı. Yerel testler geçiyor. Depo yayımlanırsa CI sonucunu ayrıca doğrula. |
| 3 · Hafta 5-6 | Rezervasyon için süre, iptal ve otomatik stok iadesi ekle. Geçmiş işlemleri panelde göster. | Bir iptal iki kere gelirse stok bir kez artıyor. Zaman aşımı testi gerçek süre beklemeden geçiyor. |
| 4 · Hafta 7-8 | Sahte ödeme sağlayıcısı ve sipariş oluşturma ekle. Yinelenen, geç gelen ve eşzamanlı bildirimleri dene. | Tek ödeme için tek sipariş var. Süre dolumu ve ödeme yarışında yalnızca bir son durum oluşuyor. |
| 5 · Hafta 9-10 | Prometheus ve Grafana ile uygulamayı gözlemle. Yerel k6 testiyle gerçek HTTP istekleri gönder. | Test ortamı, istek sayısı, p95 gecikme, beklenen 409 ve beklenmeyen hata sayısı ayrı raporlanıyor. Stok denklemi koşu sonunda sağlanıyor. |
| 6 · Hafta 11-12 | Tekrarlanabilir demo, hata provası, İngilizce README ve kısa demo videosu hazırla. Zaman kalırsa salt okunur yapay zekâ özetini dene. | Temiz kurulumdan üç dakikalık akış tamamlanıyor. Bir hata seçip log, metrik ve kayıtlar üzerinden açıklayabiliyorsun. |

## Sprint 1 çalışma listesi

### Çalışan sürümle öğrenme alıştırmaları

1. VS Code'da `Ctrl+Shift+B` ile testleri çalıştır. [İlk deneme adımlarını](README.md#vs-code-ile-ilk-deneme) izle.
2. İki farklı alıcı ve bir çift için [rezervasyon metodunu](src/main/java/dev/lastpair/inventory/InventoryService.java) kâğıt üzerinde yürüt. İki istekte `changed` kaç olur? Birinci işlemin kaydı başarısız olursa ne değişir?
3. [V1](src/main/resources/db/migration/V1__drops_and_reservations.sql) ile [V2](src/main/resources/db/migration/V2__multiple_pairs_per_drop.sql) kısıtlarını karşılaştır. Tek alıcı üç çiftlik satışta neden ikinci bir çift ayıramaz?
4. [Simülasyon raporunda](src/main/java/dev/lastpair/simulation/SimulationService.java) iki alıcı ve üç çift için `verified` değerinin nasıl hesaplandığını açıkla.

### Uygulama sırası

- [x] **LP-01** Tek çiftlik testler korundu. Üç çift ve 500 farklı alıcı için sonuç veritabanından ayrıca doğrulandı.
- [x] **LP-02** Yeni Flyway geçişi başlangıç stoğunu ve rezervasyon anahtarını ekledi. Boş şema ve örnek V1 kayıtlarıyla geçiş testleri geçti.
- [x] **LP-03** Stok varken aynı alıcının on eşzamanlı isteği aynı rezervasyonu döndürüyor. Stok bittiğinde tüm kazananlar tekrar deneyebiliyor.
- [x] **LP-04** Satış ve simülasyon API'lerine isteğe bağlı stok eklendi. Tek kazanan alanlarının uyumluluğu test edildi.
- [ ] **LP-05** H2 ve PostgreSQL 15.6 üzerinde testler geçti. Tek çift ve üç çift için örnek sonuçlar README'de. Kalan alıştırma sonucu bir dakika içinde İngilizce anlatmak.

### Kabul testleri

| Başlangıç | İstekler | Beklenen sonuç |
| --- | --- | --- |
| 3 çift | 500 farklı alıcı | 3 ayrı kazanan, 497 stok yetersizliği, 3 kayıt, 0 kalan stok |
| 3 çift | Aynı alıcıdan eşzamanlı 10 tekrar | Hepsinde aynı rezervasyon, 1 kayıt, 2 kalan stok |
| 3 çift | İki farklı alıcı | 2 kayıt, 1 kalan stok |
| 1 çift | 500 farklı alıcı | Mevcut davranış korunur. 1 kayıt, 499 stok yetersizliği |
| 3 çift | Stok düşümünden sonra kayıt hatası | İşlem geri alınır. 0 kayıt, 3 kalan stok |
| Satış açılışı | Stok verilmez veya geçersizdir | Verilmezse 1 kullanılır. 0, negatif değer, 101 ve kesirli değer için 400 döner. |

### Kabul testlerini incelemek için

> ReservationTest içindeki threeWinnersWithFiveHundredBuyers testini bana Türkçe açıkla. Başarılı yanıt sayısı ile veritabanındaki benzersiz rezervasyon sayısını neden ayrı kontrol ediyoruz?

## Sprint 2 çalışma listesi

- [x] [GitHub Actions iş akışını](.github/workflows/ci.yml) hazırla. Java 21 ile H2 ve PostgreSQL testlerini ayrı çalıştır. Testlerin hedeflenen veritabanına bağlandığını doğrula.
- [x] GitHub Actions'ta **LastPair CI #1** çalıştırmasının iki Java işi de başarılı oldu. H2 ve PostgreSQL için iki ayrı Surefire raporu yüklendi.
- [x] [React ve TypeScript panelinde](README.md#paneli-çalıştır) alıcı ve stok sayılarını seç, sonucu göster ve kazananın isteğini tekrarla.
- [x] **LastPair CI #2** çalıştırmasında `React / TypeScript` ve H2 geçti. PostgreSQL işinde Maven Central üst POM indirmesine HTTP 429 döndürdü. Java testleri başlayamadı.
- [x] [Panel, Spring Boot ve PostgreSQL'i Compose ile başlat](README.md#docker-ile-başlat). Yerel kurulum testinde konteynerler yeniden oluşturulduktan sonra aynı rezervasyon döndü. PostgreSQL'de üç kayıt kaldı.
- [x] **LastPair CI #3** çalıştırmasında iki Java işi, panel ve yeni `Docker Compose` işi geçti.

## Sprint 3 çalışma listesi

- [x] Süreli rezervasyon ekle. Varsayılan süre yerel Java uygulamasında 15 saniye, Docker Compose ile 5 dakika. Tekrar isteği bitiş saatini değiştirmiyor.
- [x] Süresi dolan rezervasyonları sakla ve stoğu bir kez iade et. [Süre testleri](src/test/java/dev/lastpair/ReservationExpiryTest.java) kontrollü saatle tam bitiş anını ve eşzamanlı istekleri sınar.
- [x] Panelde bitiş saatini göster. Süre dolduktan sonra tekrar isteğinde güncel stoğu bildir.
- [x] Panelden ve API'den rezervasyonu iptal et. On eşzamanlı iptal stoğu bir kez artırıyor. Tam bitiş anında süre dolumu öncelikli.
- [ ] Sonraki GitHub Actions çalıştırmasında iki Java işi, panel ve Docker Compose sonuçlarını doğrula. **LastPair CI #4** çalıştırmasında iki Java işi başarısız olmuştu. Yerel testte birimsiz `15` değeriyle yarış sırasında rezervasyonlar sona eriyordu. `15s` ile testler geçti.
- [ ] Satışın işlem geçmişini ve rezervasyonların güncel durumunu panelde göster.
