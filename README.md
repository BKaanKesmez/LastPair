# LastPair

Bir mağazada 42 numara üç çift ayakkabı kaldı. Aynı anda 500 farklı kişi almak istediğinde tam üç kişi rezervasyon yapabilmeli. Bir kazanan isteğini tekrarlarsa aynı rezervasyonu almalı ve stok tekrar azalmamalı.

Her simülasyon yeni bir satış açar. Başlangıç stoğu 1–100 çift arasında seçilebilir. API'ye stok gönderilmezse satış bir çiftle başlar. Panelde üç çift ve 500 alıcı hazır gelir. Rezervasyon iptal edildiğinde veya süresi dolduğunda çift yeniden satışa açılır. Varsayılan süre yerelde **15 saniye**, Docker Compose ile **5 dakika**. Sepet ve ödeme henüz yok.

[Ürün kapsamı ve sprint planı](ROADMAP.md) · [Mimari kararlar ve veri modeli](docs/ARCHITECTURE.md)

## Docker ile başlat

Docker Desktop açıkken PowerShell'de proje klasörüne gir. Bu yolda bilgisayarına ayrıca Java, Maven veya Node.js kurman gerekmez. İlk çalıştırma imajları ve bağımlılıkları indirir.

```powershell
$password = Read-Host 'Yerel PostgreSQL parolası' -AsSecureString
$env:DB_PASSWORD = [System.Net.NetworkCredential]::new('', $password).Password
docker compose up --build -d --wait
```

Parolayı yeni bir terminal açtığında tekrar gir. Mevcut `lastpair_data` birimini kullanıyorsan ilk kurulumdaki parolayı kullan. Parolayı proje dosyalarına yazma.

`--build` güncel kodu paketler, `-d` servisleri arka planda çalıştırır, `--wait` iki servis de hazır olana kadar bekler. [Paneli aç](http://127.0.0.1:8091/) ve **Simülasyonu başlat** düğmesine bas. Üç çift için 500 alıcıdan üçünün kazanmasını bekliyoruz.

- `docker compose ps` ile `app` ve `db` durumlarını gör. Başlatma hatasında `docker compose logs --tail 80 app db` ile son mesajları oku.
- `docker compose down` servisleri kaldırır. Satışlar PostgreSQL biriminde kalır. Aynı terminalde `docker compose up -d --wait` ile yeniden açabilirsin.
- 8091 zaten kullanılıyorsa başlatmadan önce `$env:APP_PORT = '8092'` ayarla ve [8092'yi aç](http://127.0.0.1:8092/). Veritabanının yerel portu için `DB_PORT` varsayılan olarak 55432'dir.

[Dockerfile](Dockerfile) uygulamayı paketleme tarifidir. Node.js paneli derler, Maven paneli ve API'yi aynı JAR'a koyar. Son aşamada Java 21 ile bu JAR'ı içeren çalıştırılabilir paket (imaj) üretilir. [Compose](compose.yaml) uygulama ve PostgreSQL imajlarından birer çalışan örnek (konteyner) başlatır.

## Paneli çalıştır

Paneli H2 ile açmak için proje klasöründe yeni bir PowerShell terminali aç. Bu yol JDK 21, Maven 3.9 ve Node.js 22.18 ile denendi. 8091 portu boş olmalı.

```powershell
.\lastpair.cmd panel
```

Bu komut `web` klasöründeki bağımlılıkları kilit dosyasından kurar, React ve TypeScript panelini derler ve Spring Boot'u başlatır. İlk kurulumda internet bağlantısı gerekir. `Started LastPairApplication` satırını görünce [yerel paneli aç](http://127.0.0.1:8091/).

1. **Simülasyonu başlat** düğmesine bas. Üç çift ve 500 farklı alıcıyla üç turuncu kare, 497 stok yetersizliği ve sıfır kalan çift görmelisin.
2. **Yarışı kazananlar** listesinden bir alıcı için bitiş saatinden önce **İsteği tekrarla** seçeneğini kullan. Panel aynı rezervasyonun döndüğünü, bitiş saatinin, stok ve kazanan listesinin değişmediğini kontrol eder.
3. Bitişten önce bir kazanan için **İptal et** düğmesine bas. **Güncel stok** 0 / 3 değerinden 1 / 3'e çıkar. **Aktif rezervasyon** sayısı 3'ten 2'ye iner. Aynı alıcının isteğini tekrarla. İptal durumu korunur ve stok ikinci kez artmaz. Kareler ve kazananlar listesi yarışın ilk sonucunu gösterir.

### Panel geliştirme ve test

Java testleri Node.js olmadan da çalışır. Maven, `web/dist` varsa paneli `target/lastpair.jar` paketine ekler. Tüm projeyi sıfırdan derlemek için proje kökünden şu adımları izle.

```powershell
Set-Location web
npm ci --ignore-scripts
npm test
npm run build
Set-Location ..
.\lastpair.cmd test
```

Arayüzdeki değişiklikleri anında görmek için API açıkken ikinci terminalde `web` klasöründe `npm run dev` çalıştır. Vite, `/api` isteklerini 127.0.0.1 üzerindeki 8091 portuna iletir.

## VS Code ile ilk deneme

1. VS Code'da `pom.xml` dosyasını içeren **LastPair** klasörünü aç.
2. **Ctrl+Shift+B** ile testleri çalıştır. İlk çalıştırmada Maven bağımlılıkları indirir. Testler geçince terminalde `BUILD SUCCESS` görürsün.
3. **Terminal > Run Task** menüsünden **LastPair: API başlat** görevini seç. `Started LastPairApplication` satırını bekle.
4. Aynı menüde **LastPair: 500 alıcıyı dene** görevini çalıştır. Beklenen değerler `reserved=1`, `soldOut=499`, `available=0` ve `verified=true`. Kazanan numarası ve süre değişebilir.
5. Sunucuyu durdurmak için API terminalinde **Ctrl+C** kullan.

Windows PowerShell'den de çalıştırabilirsin. JDK 21 ve Maven 3.9 gerekiyor. Windows komut dosyası bu bilgisayardaki yerel JDK 21'i bulursa yalnızca kendi oturumu için seçer.

```powershell
.\lastpair.cmd test
.\lastpair.cmd run
```

API açıkken ikinci bir terminalde önce varsayılan tek çifti, sonra üç çifti dene.

```powershell
.\lastpair.cmd demo
$api = 'http://127.0.0.1:8091/api'
$result = Invoke-RestMethod -Method Post -Uri "$api/simulations?buyers=500&stock=3"
$result | ConvertTo-Json -Depth 4
Invoke-RestMethod -Uri "$api/drops/$($result.drop.id)"
```

H2 ve PostgreSQL 15.6 üzerinde doğrulanan sonuçlar aşağıda. Kazanan numaraları ve süre her koşuda değişebilir.

| Başlangıç | Alıcı | `reserved` | `soldOut` | `drop.available` | `verified` |
| --- | --- | --- | --- | --- | --- |
| 1 çift | 500 | 1 | 499 | 0 | true |
| 3 çift | 500 | 3 | 497 | 0 | true |
| 3 çift | 2 | 2 | 0 | 1 | true |

Standart Maven komutları `mvn verify` ve `mvn spring-boot:run`. Varsayılan H2 veritabanı uygulama kapanınca sıfırlanır. Servis yalnızca bu bilgisayarda 127.0.0.1 adresinde 8091 portunu dinler. `run` komutu panel derlemesini yenilemez.

## İlk kod okuması

1. [V1](src/main/resources/db/migration/V1__drops_and_reservations.sql) tek çiftlik ilk şemayı kurar. [V2](src/main/resources/db/migration/V2__multiple_pairs_per_drop.sql) eski satışları korur ve aynı satışta her alıcıya en fazla bir rezervasyon hakkı verir.
2. [InventoryService](src/main/java/dev/lastpair/inventory/InventoryService.java) içindeki `reserve` metodunda stok düşümünü incele.
3. [ReservationTest](src/test/java/dev/lastpair/ReservationTest.java) içinde `oneWinnerWithFiveHundredBuyers` ve `threeWinnersWithFiveHundredBuyers` testlerini karşılaştır. İkisi de veritabanını ayrıca kontrol eder.
4. [SimulationService](src/main/java/dev/lastpair/simulation/SimulationService.java) Java sanal iş parçacıklarını aynı anda serbest bırakır. Her biri rezervasyon servisini çağırır. Bu, tek bir HTTP isteği içindeki 500 işlemi sınar. Ağ üzerinde 500 ayrı istemcinin yükünü ölçmez.

```sql
UPDATE drops
SET available = available - 1
WHERE id = ? AND available > 0;
```

`reserve` önce satış satırını `SELECT ... FOR UPDATE` ile kilitler ve süresi dolan çiftleri stoğa geri ekler. Aynı satışta bu alıcıya ait bir kayıt varsa mevcut `reservationId` döner. Yeni alıcı için yukarıdaki sorgu bir satırı değiştirirse rezervasyon eklenir. Sıfır satır değişirse stok tükenmiştir. Bu adımlar tek transaction içinde yapılır. Kayıt başarısız olursa tüm değişiklikler geri alınır.

## API

| Yöntem | Adres | Sonuç |
| --- | --- | --- |
| POST | `/api/drops?stock=3` | Satış oluşturur ve 201 döner. |
| GET | `/api/drops/{id}` | Güncel `available` değerini ve yalnızca aktif alıcıların `winningBuyerIds` listesini döner. |
| PUT | `/api/drops/{id}/reservations/{buyerId}` | İlk başarı ve aktif tekrar için 200 ve `RESERVED` döner. Stok yoksa yeni alıcı 409 ve `SOLD_OUT` alır. Sona eren kayıt için 410 ile `EXPIRED` veya `CANCELLED` döner. |
| DELETE | `/api/drops/{id}/reservations/{buyerId}` | İptal ve tekrarı aynı kimlikle 200 ve `CANCELLED` döner. Süre dolmuşsa 410 ve `EXPIRED`, satış veya rezervasyon yoksa 404 döner. |
| POST | `/api/simulations?buyers=500&stock=3` | 2–500 farklı alıcıyı yarıştırır. `winners` listesinde her kazananın `buyerNumber`, `buyerId`, `reservationId` ve `expiresAt` değerlerini verir. Başka bir simülasyon çalışıyorsa 429 döner. |

Her iki POST adresinde de `stock` isteğe bağlıdır. 1–100 aralığı dışında kalan veya kesirli değerler 400 döner. Tek çiftlik satışlarda `winningBuyerId` ve `winnerNumber` alanları korunur. Çok çiftli satışlarda bu alanlar `null` olur.

Kimlikler UUID biçimindedir. API kimlik doğrulaması yapmaz. Bu sürümü yerelde ve kurgusal verilerle kullan.

### Süre dolumunu dene

[Yerel panelde](#paneli-çalıştır) bir çift ve iki alıcı seç. Kazananın isteğini 15 saniye içinde tekrarla. Aynı `reservationId` ve `expiresAt` değerlerini alırsın. Bitiş saatinden sonra tekrar denediğinde `EXPIRED` yanıtı gelir. Bu satışta o alıcı için ikinci bir rezervasyon açılmaz. Başka bir alıcı çifti ayırabilir.

Süreyi değiştirmek için başlatmadan önce PowerShell'de örneğin `$env:RESERVATION_TTL = '30s'` ayarla. Bu değer [yerel ayarın](src/main/resources/application.properties) ve [Compose ayarının](compose.yaml) önüne geçer. Birimi mutlaka yaz. `15s` 15 saniye, `15` ise 15 milisaniye anlamına gelir. Süre yarıştan kısa olursa aynı çift simülasyon sırasında yeniden satışa açılabilir.

Değişiklik yalnızca yeni rezervasyonları etkiler. [V3 geçişi](src/main/resources/db/migration/V3__reservation_expiry.sql) daha eski kayıtların bitişini ilk rezervasyon saatinden beş dakika sonrasına ayarlar. Süresi dolmuş çiftler ilk kontrolde geri gelir.

### Rezervasyon ve iptal tekrarı

API açıkken bu bloğu PowerShell'e yapıştır. Aynı alıcı iki kez `RESERVED`, sonra iki kez `CANCELLED` alır. Dört yanıtta da aynı `reservationId` vardır. Stok önce ikiye düşer, sonra yalnızca bir kez artıp üçe döner.

```powershell
$api = 'http://127.0.0.1:8091/api'
$drop = Invoke-RestMethod -Method Post -Uri "$api/drops?stock=3"
$buyer = [guid]::NewGuid()
$uri = "$api/drops/$($drop.id)/reservations/$buyer"
Invoke-RestMethod -Method Put -Uri $uri
Invoke-RestMethod -Method Put -Uri $uri
Invoke-RestMethod -Uri "$api/drops/$($drop.id)"
Invoke-RestMethod -Method Delete -Uri $uri
Invoke-RestMethod -Method Delete -Uri $uri
Invoke-RestMethod -Uri "$api/drops/$($drop.id)"
```

## Yerel Java uygulamasını PostgreSQL ile çalıştır

Java kodunu bilgisayarında çalıştırırken yalnızca veritabanını Docker'dan açabilirsin. Tam kurulum çalışıyorsa önce o terminalde `docker compose down` kullan. Aşağıdaki `db` seçimi sadece veritabanını başlatır. Testler için ayrı bir proje adı kullanıyoruz.

```powershell
$env:COMPOSE_PROJECT_NAME = 'lastpair-dev'
$password = Read-Host 'Yerel deneme veritabanı parolası' -AsSecureString
$env:DB_PASSWORD = [System.Net.NetworkCredential]::new('', $password).Password
docker compose up -d --wait db
$env:JDBC_URL = 'jdbc:postgresql://127.0.0.1:55432/lastpair'
$env:DB_USER = 'lastpair'
.\lastpair.cmd test
.\lastpair.cmd run
```

Durdurmak için önce API terminalinde Ctrl+C, ardından aynı terminalde `docker compose down` kullan. H2'ye dönmek için yeni bir terminal aç. Testler satış kayıtları oluşturduğu için ayrı bir geliştirme veritabanı kullan. [MigrationTest](src/test/java/dev/lastpair/MigrationTest.java) geçici test şemaları oluşturup kaldırır. PostgreSQL kullanıcısının bu veritabanında şema oluşturma yetkisi olmalı.

## GitHub Actions ile otomatik testler

[LastPair CI](.github/workflows/ci.yml), değişikliklerin derlenebildiğini ve testlerin geçtiğini kontrol eder. Buna sürekli entegrasyon (CI) denir. İş akışı GitHub'a gönderildiğinde `main` dalına yapılan her push ve `main` hedefli pull request için çalışır. Ayrıca **Actions → LastPair CI → Run workflow** ile elle başlatılabilir.

Panel için `React / TypeScript` işi Node.js 22 ile `npm ci`, `npm test` ve `npm run build` çalıştırır. Java tarafında `matrix` aynı komutu Java 21 ile iki ayrı ortamda çalıştırır. Birinde hata olsa bile diğeri tamamlanır.

| İş | Bağlantı | Test raporu |
| --- | --- | --- |
| `Java 21 / h2` | Uygulamanın varsayılan bellek içi H2 veritabanı | `surefire-h2` |
| `Java 21 / postgresql` | [Compose](compose.yaml) ile o çalıştırmaya özel PostgreSQL 17 | `surefire-postgresql` |

```sh
mvn --batch-mode --no-transfer-progress -DfailIfNoTests=true verify
```

`verify` uygulamayı derler, testleri çalıştırır ve paketi oluşturur. `-DfailIfNoTests=true` hiç test bulunamazsa çalıştırmayı başarısız sayar. [connectsToExpectedDatabase](src/test/java/dev/lastpair/MigrationTest.java) bağlantının hangi veritabanına açıldığını kontrol eder. Böylece PostgreSQL ayarı eksik olduğu için iki işin de H2 kullanması fark edilir.

PostgreSQL işi her çalıştırmada geçici parola üretir, günlükte gizler ve testler bittiğinde kendine ait konteyneri ve veri birimini kaldırır. GitHub'a veritabanı parolası eklemek gerekmez.

Maven Central, Spring Boot üst POM dosyası indirilirken HTTP 429 döndürürse iş 60 saniye sonra bir kez daha dener. Bu aşamada testler henüz başlamamıştır. Test hataları otomatik olarak tekrar denenmez.

Panel ve iki Java işi geçince `Docker Compose` işi [kurulum testini](scripts/test-compose.mjs) çalıştırır. Docker Desktop ve Node.js 22 ile aynı kontrolü proje kökünde yapabilirsin.

```powershell
node --test scripts/test-compose.mjs
```

Test geçici bir parola, ayrı bir veri birimi ve boş portlar kullanır. Panelin JavaScript dosyasını HTTP üzerinden ister ve üç çift için 500 sanal alıcıyı yarıştırır. İki konteyneri yeniden oluşturduktan sonra bir kazananın isteğini tekrarlar. Aynı kimliği ve bitişi doğrular. İki iptalin ardından bir çiftin satışa açıldığını ve PostgreSQL'de üç kaydın korunduğunu kontrol eder. Sonunda kendi konteynerlerini, yerel uygulama imajını ve test birimini kaldırır.

Bir test başarısızsa **Actions → LastPair CI** altında ilgili çalıştırmayı aç. Hata veren işte **Build and test** adımını incele. Üretilen Surefire raporlarını **Artifacts** bölümünden yedi gün boyunca indirebilirsin. Yerelde aynı raporlar `target/surefire-reports/` klasöründedir.

## VS Code'daki Codex ile başla

> InventoryService.reserve metodunu üç çiftlik bir satışta aynı alıcının iki kez istek gönderdiği örnekle açıkla. concurrentRetriesShareOneReservationWhileStockRemains testinde on başarılı yanıtın nasıl tek rezervasyona karşılık geldiğini göster.
