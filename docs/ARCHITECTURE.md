# LastPair mimari kararları

**Durum** · 24 Aralık 2026. [Yol haritası](../ROADMAP.md) kapsamı ve kabul testlerini tanımlar. Bu belgede hedef olarak geçen bileşenler henüz geliştirilmedi.

## Çalışan sürüm

| Parça | Bugünkü davranış |
| --- | --- |
| [V2 şeması](../src/main/resources/db/migration/V2__multiple_pairs_per_drop.sql) | Bir satışta 1–100 çift bulunabilir. Aynı satış ve alıcı için en fazla bir rezervasyon saklanır. |
| [V3 şeması](../src/main/resources/db/migration/V3__reservation_expiry.sql) | Rezervasyon durumunu ve bitiş zamanını saklar. Eski kayıtlarda bitiş, ilk rezervasyon zamanından beş dakika sonradır. |
| [V4 şeması](../src/main/resources/db/migration/V4__reservation_cancellation.sql) | `CANCELLED` durumunu ve iptal anını ekler. Aktif ve süresi dolmuş kayıtlarda `cancelled_at` boş kalır. |
| [InventoryService](../src/main/java/dev/lastpair/inventory/InventoryService.java) | `reserve` ve `find` önce süreleri kontrol eder. Aktif alıcılar ve kullanılabilir stok aynı işlemde okunur. |
| [ReservationExpiryJob](../src/main/java/dev/lastpair/inventory/ReservationExpiryJob.java) | Her beş saniyede bir süresi dolan rezervasyonları arar. Her satış için ayrı işlem açılır. |
| [SimulationService](../src/main/java/dev/lastpair/simulation/SimulationService.java) | Başarı sayısını, kalan stoğu ve kazananların kimliklerini veritabanıyla karşılaştırır. |
| [Controller](../src/main/java/dev/lastpair/LastPairController.java) | Satış ve simülasyon istekleri isteğe bağlı `stock` parametresini kabul eder. Varsayılan değer 1. |
| [React paneli](../web/src/App.tsx) | Kullanıcı stok ve alıcı sayılarını seçer. Panel sonuçları ve kazananları sunucudan alır. Derlenen dosyalar Spring Boot ile aynı adresten sunulur. |
| [Docker Compose](../compose.yaml) | `app` panel ve API'yi sunar. `db` PostgreSQL 17'yi çalıştırır. Veriler `lastpair_data` biriminde tutulur. |

## 1. Uygulama sınırı

Java 21 ve Spring Boot uygulaması tek bir JAR olarak çalışır. Modüller işlevlerine göre paketlenir. Doğrudan başlatılan uygulama varsayılan olarak bellek içi H2 kullanır. Compose ile çalıştırıldığında stok ve rezervasyonlar PostgreSQL'de kalır.

### Compose ağı ve başlatma sırası

[Dockerfile](../Dockerfile) önce paneli derler. Maven `web/dist` içeriğini JAR'ın statik kaynaklarına ekler. Son imajda Java 21 çalışma ortamı ve JAR vardır. Uygulama yönetici yetkisi olmadan çalışır.

1. `db` başlar. `pg_isready` TCP üzerinden bağlantı kabul edildiğini bildirince Compose `app` servisini başlatır.
2. Spring Boot, `jdbc:postgresql://db:5432/lastpair` ile bağlanır. Konteynerin içinde `127.0.0.1` o konteynerin kendisidir. `db` adı Compose ağındaki PostgreSQL'e gider. Bilgisayardan bağlanan istemciler ise varsayılan olarak `127.0.0.1:55432` kullanır.
3. Flyway bekleyen geçişleri uygular. Uygulamanın sağlık kontrolü panelin ana sayfasını ister. Tarayıcı panel ve API'ye varsayılan olarak `http://127.0.0.1:8091` üzerinden erişir. `SERVER_ADDRESS=0.0.0.0` sadece konteyner içinde geçerlidir. Compose iki portu da bilgisayarın yerel adresine bağlar.

Stok düşümü ve rezervasyon kaydı aynı işlemde tamamlanmalı. İkisini tek veritabanında tutarak hata anında birlikte geri alabiliriz. Aynı satıştaki alıcılar bir stok satırını paylaşır. Yoğun talepte bu satırdaki bekleme süresi artabilir. Bu maliyeti yük testinde ölçeriz.

### Portföy sürümünde hedeflenen yapı

```mermaid
flowchart LR
    UI["React operasyon paneli"] --> API["HTTP API"]
    K6["Yerel k6 istemcileri"] --> API
    subgraph APP["Spring Boot"]
        API --> SIM["Simülasyon"]
        API --> INV["Stok ve rezervasyon"]
        SIM --> INV
        API --> PAY["Ödeme simülatörü"]
        PAY --> ORD["Sipariş"]
        ORD --> INV
        EXP["Süre kontrolü"] --> INV
    end
    INV --> DB[("PostgreSQL")]
    ORD --> DB
    PROM["Prometheus"] -->|Metrikler| APP
    GRAF["Grafana"] --> PROM
```

| Modül | Sorumluluğu |
| --- | --- |
| `inventory` | Satışı açar. Stok sayısını ve rezervasyon durumunu değiştirir. Diğer modüller stok tablosunu doğrudan güncellemez. |
| `simulation` | Kurgusal alıcıları aynı anda başlatır. Gerçek rezervasyon metodunu çağırır, sonuçları veritabanıyla karşılaştırır. |
| `orders` | Geçerli bir rezervasyonu onaylar, siparişi oluşturur ve işlenmiş ödeme bildirimlerini kaydeder. |
| `payments` | Başarı, ret, gecikme ve tekrar bildirimleri üretir. Gerçek ödeme bilgisi kullanmaz. |
| `web` | Operatörün deney ayarlarını alır. Sonuçları API'den okur. Kazananları kendisi hesaplamaz. |

## 2. Üç çift için veri modeli ve işlem sırası

**Uygulandı** · [V1](../src/main/resources/db/migration/V1__drops_and_reservations.sql) değişmeden kalır. V2, eski satışların başlangıç stoğunu 1 olarak doldurur, kalan stoğu ve alıcı kayıtlarını korur. [MigrationTest](../src/test/java/dev/lastpair/MigrationTest.java) hem boş şemayı hem de V1'den geçişi sınar.

| Tablo | Alanlar ve kısıtlar |
| --- | --- |
| `drops` | `id` birincil anahtar. `sku`, `initial_stock`, `available`, `created_at`. Başlangıç stoğu 1-100 arasında, kalan stok 0 ile başlangıç stoğu arasında. |
| `reservations` | `id` birincil anahtar. `drop_id` dış anahtar, `buyer_id`, `reserved_at`, `expires_at`, `cancelled_at` ve `status`. Aynı satış ve alıcı için `UNIQUE(drop_id, buyer_id)`. Bitiş zamanı başlangıçtan sonra olmalı. |

`find` içindeki `LEFT JOIN` yalnızca `HELD` kayıtlarını eşleştirir. Bu koşul `ON` içinde olduğu için aktif rezervasyonu kalmayan bir satış da boş `winningBuyerIds` listesiyle gelir.

### İki isteğin aynı alıcıdan geldiği örnek

Başlangıç stoğu 3 olsun. Ayşe'nin telefonu aynı isteği iki kez gönderiyor. Her iki istek de ilk rezervasyonun kimliğini dönmeli. Son stok 2 olmalı.

1. İşlemi başlat. Satış kaydını `SELECT ... FOR UPDATE` ile kilitle. Kayıt yoksa 404 dön.
2. Kilidi aldıktan sonra süresi dolan çiftleri iade et. Alıcının kaydı varsa mevcut kimliği ve bitiş zamanını dön. Tekrar yeni hak vermez.
3. Kayıt yoksa `UPDATE ... WHERE id = ? AND available > 0` uygula. Etkilenen satır sayısı sıfırsa 409 dön.
4. Yeni rezervasyonu ekle. Stok düşümü ve ekleme birlikte kaydedilsin. Hata ikisini de geri alsın.
5. Bekleyen ikinci istek kilidi alınca ilk kaydı görür. Farklı satışlar birbirinin satır kilidini beklemez.

Bu sıra anlaşılır ve tekrarlanabilir. Aynı satışın taleplerini sıraya koyduğu için bir maliyeti var. Kilitleme yöntemini değiştirmeden önce PostgreSQL üzerinde karşılaştırmalı ölçüm yap. Uygulamanın simülasyon kilidi, stok tutarlılığının bir parçası değildir.

### Çalışan API

| İstek | Davranış |
| --- | --- |
| `POST /api/drops?stock=3` | Stok verilmezse 1. Yanıt 201, yeni `initialStock` alanı ve `available`. |
| `PUT /api/drops/{id}/reservations/{buyerId}` | Aktif kayıt 200, süresi dolan veya iptal edilen kayıt 410 döner. İlk `reservationId` ve `expiresAt` korunur. Yeni alıcı için stok yoksa 409. |
| `DELETE /api/drops/{id}/reservations/{buyerId}` | İlk iptal ve tekrarları 200 ile `CANCELLED`, süresi dolan kayıt 410 ile `EXPIRED` döner. Bilinmeyen satış veya rezervasyon için 404. |
| `GET /api/drops/{id}` | `winningBuyerIds` listesi eklenir. Tek çiftlik satışta eski `winningBuyerId` alanı korunur. Çok çiftli satışta bu alan null olur. |
| `POST /api/simulations?buyers=500&stock=3` | 2-500 farklı alıcı, 1-100 çift. `winnerNumbers` listesi eklenir. Tek çiftte eski `winnerNumber` korunur. Çok çiftte tekil alan null olur. |

### Panelde tekrar doğrulaması

Simülasyonun `winners` listesi alıcı, rezervasyon ve bitiş zamanını yarış anında kaydeder. [Panelin API kodu](../web/src/api.ts) tekrar için PUT, iptal için DELETE gönderir. Ardından GET ile satışı yeniden okur. Aktif tekrarda kimliğin, bitişin, stoğun ve kazananların son kontrole göre aynı kaldığını kontrol eder. İptalde ve süre dolumunda alıcının aktif listeden çıktığını ve stok toplamını doğrular.

[Results](../web/src/Results.tsx) son doğrulanan satışı saklar. Stok kartı, aktif rezervasyon sayısı ve iptal düğmeleri aynı satış verisini kullanır. Kareler, ilk kazananlar listesi, stok bulamayanların sayısı ve işlem süresi ilk simülasyon raporundan gelir.

Alıcı sayısı `B`, stok `S` olsun. Her alıcının bir kez denediği yeni satışta beklenen başarı sayısı `min(B, S)`. Başarılı alıcı kimlikleri kümesi, kayıtlı alıcılar kümesiyle aynı olmalı. Kalan stok `S - min(B, S)`. Tekrar denemesi içeren testlerde başarılı HTTP yanıtlarını saymak yanıltır. Benzersiz rezervasyonları say.

## 3. Süre ve sanal ödeme

### Çalışan süre kontrolü

Varsayılan süre yerel Java uygulamasında 15 saniye, Docker Compose ile 5 dakikadır. Yeni rezervasyonlar için `RESERVATION_TTL` ile değiştirilebilir. Uygulama başlangıç ve bitişi UTC olarak kaydeder. Yeniden başlatma süreyi uzatmaz. [Süre testlerinde](../src/test/java/dev/lastpair/ReservationExpiryTest.java) uygulamaya verilen `Clock` ile zamanı ileri alırız.

`lockAndExpire` satış satırını kilitler ve o andaki saati okur. `status = 'HELD' AND expires_at <= ?` koşulunu sağlayan satırları `EXPIRED` yapar. Örneğin iki satır değişirse stok iki artar. İkinci kontrol aynı satırlarda sıfır değişiklik görür. Durum ve stok aynı işlemde kaydedilir.

Arka plan görevi çalışmasa bile GET, PUT veya DELETE isteği bu kontrolü yapar. Böylece yeni alıcı tam bitiş anında çifti alabilir. Bunun maliyeti satış sorgularının da aynı satır kilidini beklemesidir. Güncel stok denklemi **başlangıç stoğu = satılabilir çiftler + aktif rezervasyonlar**.

### Çalışan iptal akışı

`cancel` aynı satış kilidini alır ve önce süreleri kontrol eder. Ardından yalnızca ilgili alıcının `HELD` kaydını `CANCELLED` yapar. `restoreStock` değişen satır sayısı kadar çifti aynı işlemde stoğa ekler. Tekrar isteğinde değişen satır sayısı sıfırdır. Böylece ilk iptal zamanı ve iade edilen stok korunur.

İptal ve süre dolumu aynı anda gelirse karar kilit alındıktan sonraki saate bağlıdır. Tam bitiş anında kayıt `EXPIRED` olur ve iptal işlemi onu değiştiremez. İptal edilen alıcı aynı satışta yeniden hak kazanamaz. Başka bir alıcı boşalan çifti ayırabilir.

### Hedeflenen ödeme akışı

Bugün `HELD`, `EXPIRED` ve `CANCELLED` durumları çalışıyor. Ödeme bildirimleri ve `PAID` henüz geliştirilmedi.

| Başlangıç | Olay | Son durum | Stok değişimi |
| --- | --- | --- | --- |
| Kayıt yok | Başarılı ayırma | `HELD` | -1 |
| `HELD` | Süre dolmadan ödeme başarılı | `PAID` | 0 |
| `HELD` | İptal veya kesin ödeme reddi | `CANCELLED` | +1 |
| `HELD` | Süre doldu | `EXPIRED` | +1 |
| Herhangi bir son durum | Aynı bildirim tekrar geldi | Değişmez | 0 |

Her zaman **başlangıç stoğu = satılabilir çiftler + aktif rezervasyonlar + ödenmiş çiftler**. İptal ve zaman aşımı kayıtları geçmişte kalır. İlk sürümde aynı satışta aynı alıcıya ikinci rezervasyon açılmaz. Başka bir alıcı boşalan stoğu alabilir.

Ödeme, iptal ve süre kontrolü aynı sırayla önce satışı, sonra rezervasyonu kilitler. Karar anı kilit alındıktan sonraki zamandır. Zaman bitişe eşit veya daha geç ise süre dolumu önceliklidir. Geç bir ödeme başarısı kaydedilir ve inceleme için işaretlenir. Stok geri alınmaz, yeni sipariş açılmaz.

Ödeme olayının kimliği ve siparişin rezervasyon kimliği ayrı ayrı benzersiz olmalı. Böylece aynı bildirimin tekrarı ve aynı ödeme için farklı kimlikle gelen bildirimler tek siparişle sonuçlanır. Sipariş kaydı ve durum değişikliği tek işlemde tamamlanır.

## 4. Deney ve ölçüm

- **Mevcut simülasyon** tek satış için uygulama içinde 500 görevi aynı anda başlatır. Tek çiftlik test servisi doğrudan çağırır. Üç çiftlik test bir HTTP isteğiyle simülasyonu başlatır. Bağlantı havuzunun üst sınırı 12.
- **Planlanan HTTP yük testi** için yerel k6 senaryosu bir satış açar. Her sanal alıcı kendi kimliğiyle doğrudan rezervasyon adresine bir kez PUT gönderir. Simülasyon adresine 500 kez istek göndermek 500 farklı satış oluşturur.
- **Koşu raporu** kullanılan sürümü, başlangıç stoğunu, istemci sayısını, makineyi, bağlantı havuzunu, koşu sayısını ve p95 gecikmeyi içersin. 409 yanıtlarını stok tükenmesi olarak ayrıca say. Zaman aşımı, diğer beklenmeyen yanıtlar ve 5xx hatalarını gizleme. Son sayımı veritabanından yap.

## 5. Sonraki mimari kararları ne tetikler?

| Seçenek | Ne zaman değerlendireceğiz? |
| --- | --- |
| Redis | Katalog okuması ölçülmüş bir darboğaz olursa. Stok kararı PostgreSQL'de kalır. |
| Kafka ve outbox | Sipariş sonrası bildirim veya analiz ayrı çalışmalı ve bir kesintiden sonra kaçırdığı olayları işlemeli ise. İlk aday bildirim modülü. |
| Kubernetes ve Terraform | İki uygulama örneğini tekrarlanabilir şekilde dağıtma, birini durdurma ve geri dönüş gösterisi kapsamdayken. Önce yerel Compose kurulumu çalışmalı. |
| Python ve yapay zekâ | Doğru yanıtı bilinen koşu raporları hazır olduğunda. Asistan salt okunur verilerden “Kaç alıcı stok yüzünden reddedildi?” sorusuna koşu kimliği ve sayılarla yanıt versin. Kanıt yoksa neden uydurmasın. |
