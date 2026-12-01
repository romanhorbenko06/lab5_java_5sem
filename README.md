# Лабораторна робота №5 - інтероп Java 25 LTS і Kotlin

## Про що проєкт

Мультивалютний банківський агрегатор з оцінкою ризиків. Проєкт складається з
двох шарів різними мовами:

| Шар    | Пакет                          | Що робить                                                          |
|--------|--------------------------------|--------------------------------------------------------------------|
| Java   | `ua.kpi.comsys.polyglot.java`  | records `ConversionRequest`, `RateFeePolicy` і `JavaRateRepository` з блокуючим пошуком курсу |
| Kotlin | `ua.kpi.comsys.polyglot.kotlin`| `CurrencyRiskProcessor`: паралельна конвертація пакета запитів на корутинах поверх віртуальних потоків, extension-функція `formattedHeader()` |
| Java   | `ua.kpi.comsys.java`           | клієнт `HybridApp`, який викликає Kotlin-код як звичайний Java API |

Тобто виклики йдуть в обидва боки: Kotlin використовує Java-репозиторій і
records, а Java-клієнт викликає Kotlin-сервіс і Kotlin extension-функцію.

## Розрахунок варіанта

Залікової книжки немає, тому беремо порядковий номер у списку групи: **N = 6**.

```
V = N mod 3 = 6 mod 3 = 0
```

**Варіант 0 - мультивалютний банківський агрегатор та оцінка ризиків.**

## Java-шар

### Null-safety через JSpecify

`package-info.java` позначає весь пакет анотацією `@NullMarked`:

```java
@NullMarked
package ua.kpi.comsys.polyglot.java;
```

Після цього кожен тип у пакеті за замовчуванням non-null, а місця, де значення
може бути відсутнім, позначаються явно:

```java
public @Nullable BigDecimal findExchangeRate(String from, String to)   // Kotlin бачить: BigDecimal?
public RateFeePolicy getFeePolicy(String clientTier)                   // Kotlin бачить: RateFeePolicy
```

Без анотацій Kotlin бачив би ці методи з платформними типами (`BigDecimal!`) і
не вимагав би жодної перевірки на `null`. У `build.gradle.kts` додатково
ввімкнено `-Xjspecify-annotations=strict`, щоб порушення контракту JSpecify були
саме помилками компіляції, а не попередженнями.

### Records

`ConversionRequest(sourceCurrency, targetCurrency, amount)` перевіряє аргументи
в компактному конструкторі: валюти не `null`, сума не `null` і більша за нуль.
`RateFeePolicy(feePercent, isVip)` - просто незмінний носій даних.

### JavaRateRepository

- У конструкторі заповнюється таблиця курсів: 7 прямих пар (USD/UAH, EUR/UAH,
  GBP/UAH, PLN/UAH, EUR/USD, GBP/USD, USD/PLN) і обернені до них
  (`1 / курс`, `MathContext.DECIMAL64`). Коди валют нечутливі до регістру.
- `findExchangeRate` імітує блокуючий запит до БД: `Thread.sleep` на випадкові
  150-250 мс. Для невідомої пари повертає `null`. Якщо потік перервали,
  прапорець переривання відновлюється і кидається `IllegalStateException`.
- `getFeePolicy` залишено таким, як у завданні.

## Kotlin-шар

### Диспатчер на віртуальних потоках

```kotlin
private val LoomDispatcher = Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher()
```

Кожна корутина, відправлена на цей диспатчер, отримує власний віртуальний потік.
Коли `findExchangeRate` засинає в `Thread.sleep`, віртуальний потік знімається
з carrier-потоку, тому блокуючий Java-код не займає потік ОС на час "запиту до БД".

### Паралельна обробка

```kotlin
suspend fun processBatchConversions(...): List<BigDecimal> = coroutineScope {
    val feePolicy = repository.getFeePolicy(clientTier)
    val feeMultiplier = BigDecimal.ONE.add(feePolicy.feePercent())

    requests.map { req ->
        async(LoomDispatcher) {
            val rate: BigDecimal = repository.findExchangeRate(req.sourceCurrency(), req.targetCurrency())
                ?: fallbackRate
            val baseAmount = req.amount().multiply(rate)
            baseAmount.multiply(feeMultiplier)
        }
    }.awaitAll()
}
```

На кожен запит створюється `async`-блок, усі вони виконуються одночасно, а
`awaitAll()` збирає результати в тому ж порядку, що й запити. `coroutineScope`
гарантує структурну конкурентність: якщо один пошук курсу впаде, решта
дочірніх корутин скасовується, а виняток іде нагору. Пакет із 5 запитів
обробляється за ~250 мс, тобто за час одного найповільнішого пошуку, а не за суму.

### Обробка null на кордоні мов

Курс невідомої пари приходить як `null`, і замість нього береться
`fallbackRate` через оператор Елвіса. Тип `rate` оголошено явно як
non-null `BigDecimal`. Це важливо: `BigDecimal.multiply` з JDK має платформний
тип параметра і сам по собі прийняв би `BigDecimal?`, тоді помилка вилізла б
лише як NPE під час виконання. З явним типом прибирання `?: fallbackRate` ламає
компіляцію (перевірено):

```
e: .../CurrencyRiskProcessor.kt:35:38 Initializer type mismatch: expected 'BigDecimal', actual 'BigDecimal?'.
BUILD FAILED
```

### Java-friendly ABI

```kotlin
@JvmOverloads
@Throws(IllegalArgumentException::class)
fun convertBatchAsync(
    requests: List<ConversionRequest>,
    fallbackRate: BigDecimal = BigDecimal.ONE,
    clientTier: String = DEFAULT_CLIENT_TIER
): CompletableFuture<List<BigDecimal>>

companion object {
    @JvmStatic
    @JvmOverloads
    fun create(repository: JavaRateRepository = JavaRateRepository()): CurrencyRiskProcessor
}
```

- `@JvmOverloads` генерує три Java-перевантаження `convertBatchAsync` (з 1, 2 і 3
  аргументами), тож Java-клієнт користується значеннями за замовчуванням.
- `@Throws` додає `throws IllegalArgumentException` у сигнатуру байткоду.
  `fallbackRate <= 0` або порожній `clientTier` відхиляються одразу, у потоці
  викликача, ще до запуску корутин. `IllegalArgumentException` у Java
  unchecked, тому компілятор Java не змушує його ловити, але виняток видно в
  сигнатурі методу і в IDE.
- `@JvmStatic` на фабриці `create` дає статичний метод прямо в класі
  `CurrencyRiskProcessor`: з Java це `CurrencyRiskProcessor.create(repo)`, а не
  `CurrencyRiskProcessor.Companion.create(repo)`. `const val DEFAULT_CLIENT_TIER`
  так само стає звичайним `public static final` полем.
- Асинхронний фасад запускає `processBatchConversions` через
  `facadeScope.future { ... }` з `kotlinx-coroutines-jdk8` на тому ж
  `LoomDispatcher`. `facadeScope` має `SupervisorJob`, тому впалий батч не
  скасовує інші.
- Сервіс реалізує `AutoCloseable`: `close()` скасовує scope і закриває
  виконавець віртуальних потоків.

Що реально згенерувалось (`javap` з JDK 25):

```
public final CompletableFuture<List<BigDecimal>> convertBatchAsync(List<ConversionRequest>, BigDecimal, String) throws IllegalArgumentException;
public final CompletableFuture<List<BigDecimal>> convertBatchAsync(List<ConversionRequest>, BigDecimal) throws IllegalArgumentException;
public final CompletableFuture<List<BigDecimal>> convertBatchAsync(List<ConversionRequest>) throws IllegalArgumentException;
public static final CurrencyRiskProcessor create(JavaRateRepository);
public static final CurrencyRiskProcessor create();

public final class ua.kpi.comsys.polyglot.kotlin.JavaRateRepositoryExtensionsKt {
  public static final String formattedHeader(JavaRateRepository);
}
```

### Extension-функція

```kotlin
fun JavaRateRepository.formattedHeader(): String = "[PROVIDER: ${JavaRateRepository.MODULE_CODE}]"
```

Лежить у файлі `JavaRateRepositoryExtensions.kt`, тому компілятор кладе її в
клас `JavaRateRepositoryExtensionsKt` як статичний метод, де receiver став
першим параметром. З Java:

```java
String badge = JavaRateRepositoryExtensionsKt.formattedHeader(repo);
```

## Java-клієнт HybridApp

```java
var repo = new JavaRateRepository();
String badge = JavaRateRepositoryExtensionsKt.formattedHeader(repo);

try (var service = CurrencyRiskProcessor.create(repo)) {
    CompletableFuture<List<BigDecimal>> future = service.convertBatchAsync(requests); // значення за замовчуванням
    var result = future.join();
    System.out.println("Processed result; " + result);
}
```

Окрім обов'язкових кроків, клієнт ще викликає перевантаження з явними
`fallbackRate` і `clientTier` і показує, що некоректний аргумент відхиляється
фасадом. Пара JPY/UAH у репозиторії відсутня, тому для неї спрацьовує fallback.

Вивід `./gradlew run`:

```
=== Java 25 - Kotlin Polyglot Interop Application ===
Extension Result: [PROVIDER: FX-RISK-25]
Processed result; [4191.5000, 274.972500, 2133.1200, 96.6507177033492822000, 5050.00]
  100 USD -> UAH: 4191.50
  250 EUR -> USD: 274.97
  40 GBP -> UAH: 2133.12
  1000 UAH -> PLN: 96.65
  5000 JPY -> UAH: 5050.00
5 requests processed in 276 ms (one lookup takes 150-250 ms)
VIP result with fallback 0.28: [4191.5000, 274.972500, 2133.1200, 96.6507177033492822000, 1414.0000]
Rejected by Kotlin facade: Fallback rate must be positive
```

Сервіс повертає точні значення `BigDecimal` без округлення (як у формулі
завдання), а клієнт для зручності друкує їх ще й з двома знаками після коми.

## Gradle та Version Catalog

Проєкт збирається через Gradle Wrapper 9.3.1, скрипт на Kotlin DSL. Версії
винесені в `gradle/libs.versions.toml`:

```toml
[versions]
java = "25"
kotlin = "2.4.21"
coroutines = "1.11.0"
jspecify = "1.0.0"
junit = "5.13.4"

[plugins]
kotlin-jvm = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }
```

`build.gradle.kts`:

```kotlin
plugins {
    java
    application
    alias(libs.plugins.kotlin.jvm)   // те саме, що kotlin("jvm"), але з версією з каталогу
}

dependencies {
    implementation(libs.jspecify)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.jdk8)
    ...
}

java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }

kotlin {
    jvmToolchain(25)
    compilerOptions {
        jvmTarget = JvmTarget.JVM_25
        freeCompilerArgs.add("-Xjspecify-annotations=strict")
    }
}

application { mainClass = "ua.kpi.comsys.java.HybridApp" }
```

Java-код лежить у `src/main/java`, Kotlin-код у `src/main/kotlin`. Kotlin
компілюється першим і бачить Java-вихідники, потім `javac` компілює Java з
уже готовими Kotlin-класами в classpath. Тому залежності в обидва боки
працюють в одному модулі. У `settings.gradle.kts` підключено
`foojay-resolver-convention`: якщо JDK 25 на машині немає, Gradle завантажить
його сам.

### Перевірка версії байткоду

```bash
./gradlew build
javap -v build/classes/kotlin/main/ua/kpi/comsys/polyglot/kotlin/*.class | grep "major version"
```

```
  major version: 69
  major version: 69
  major version: 69
  major version: 69
  major version: 69
  major version: 69
```

69 - це Java 25. `javap` має бути саме з JDK 25 або новішої: старіший `javap`
(наприклад, з JDK 23) на таких файлах пише
`Unsupported class file version: 69`. Якщо в системі за замовчуванням старша
JDK, можна взяти ту, яку завантажив Gradle:

```bash
~/.gradle/jdks/eclipse_adoptium-25-*/jdk-25*/Contents/Home/bin/javap -v \
  build/classes/kotlin/main/ua/kpi/comsys/polyglot/kotlin/*.class | grep "major version"
```

## Структура

```
build.gradle.kts              скрипт збірки (java + application + kotlin jvm)
settings.gradle.kts           назва проєкту, автозавантаження JDK
gradle/libs.versions.toml     каталог версій
gradle/wrapper/               Gradle Wrapper 9.3.1
src/main/java/ua/kpi/comsys/polyglot/java/
    package-info.java                 @NullMarked для всього пакета
    ConversionRequest.java            запит конвертації (record з валідацією)
    RateFeePolicy.java                політика комісії (record)
    JavaRateRepository.java           курси валют, блокуючий пошук, @Nullable результат
src/main/kotlin/ua/kpi/comsys/polyglot/kotlin/
    JavaRateRepositoryExtensions.kt   extension formattedHeader() -> JavaRateRepositoryExtensionsKt
    CurrencyRiskProcessor.kt          корутини на віртуальних потоках, CompletableFuture-фасад
src/main/java/ua/kpi/comsys/java/
    HybridApp.java                    Java-клієнт, точка входу
src/test/java/ua/kpi/comsys/polyglot/java/
    ConversionRequestTest.java        валідація record
    JavaRateRepositoryTest.java       курси, null для невідомої пари, затримка
src/test/java/ua/kpi/comsys/java/
    HybridInteropTest.java            Kotlin ABI з боку Java
src/test/kotlin/ua/kpi/comsys/polyglot/kotlin/
    CurrencyRiskProcessorTest.kt      розрахунок, fallback, паралельність, віртуальні потоки
```

## Як запустити

Потрібна будь-яка JDK від 17, щоб запустився сам Gradle. JDK 25 для
компіляції wrapper знайде або завантажить сам. Gradle і Kotlin ставити не треба.

Збірка разом із тестами:

```bash
./gradlew build
```

Тільки тести:

```bash
./gradlew test
```

Звіт про тести після цього лежить у `build/reports/tests/test/index.html`.

Запуск Java-клієнта:

```bash
./gradlew run
```

На Windows замість `./gradlew` пишемо `gradlew.bat`.

З IntelliJ IDEA: File -> Open -> `build.gradle.kts` -> Open as Project, далі
Run на `HybridApp` або правий клік на `src/test` -> Run All Tests.

## Тести

38 тестів на JUnit 5, тести Java-коду написані на Java, тести Kotlin-сервісу на
Kotlin, а тест ABI - знову на Java, бо перевіряти, як Kotlin виглядає з Java,
має сенс саме з Java.

`ConversionRequestTest` (9 тестів):

- коректний запит зберігає компоненти, однакові records рівні;
- `null` у валютах дає `NullPointerException` з повідомленням із завдання;
- `null`, `0`, `0.00`, від'ємна сума дають `IllegalArgumentException`.

`JavaRateRepositoryTest` (9 тестів):

- відома пара повертає курс, обернена пара рахується як `1 / курс`;
- регістр кодів валют не важливий;
- невідома пара повертає `null`;
- `null`-аргументи відхиляються;
- кожен виклик блокує потік на 150-250 мс;
- переривання відновлює прапорець і дає `IllegalStateException`;
- `getFeePolicy` ніколи не повертає `null` і розпізнає `VIP`.

`HybridInteropTest` (9 тестів, Java):

- `formattedHeader` - статичний метод класу `JavaRateRepositoryExtensionsKt`;
- `create()` і `create(repo)` статичні, викликаються без `.Companion`;
- `@JvmOverloads` дав рівно три перевантаження `convertBatchAsync`;
- у сигнатурі є `throws IllegalArgumentException`;
- значення за замовчуванням (`fallbackRate = 1`, `STANDARD`) і явні аргументи;
- некоректні аргументи кидають виняток синхронно;
- `null` з Java відхиляється на вході в Kotlin;
- `HybridApp.main` проходить від початку до кінця.

`CurrencyRiskProcessorTest` (11 тестів, Kotlin). Замість справжнього
репозиторію тут працює його підклас із фіксованими курсами, який запам'ятовує
потоки і рахує одночасні виклики:

- формула `amount * rate * (1 + fee)` для відомого курсу;
- невідомий курс замінюється на `fallbackRate`;
- порядок результатів збігається з порядком запитів (50 запитів);
- порожній пакет;
- кожен пошук курсу йде у своєму віртуальному потоці (`Thread.isVirtual()`);
- 100 пошуків по 200 мс виконуються одночасно (пік 100 паралельних викликів,
  менше 2 с замість 20);
- 30 запитів зі справжнім репозиторієм обробляються менше ніж за 1.5 с;
- виняток у репозиторії завершує `CompletableFuture` з `CompletionException`;
- фасад з аргументами за замовчуванням;
- некоректні аргументи відхиляються ще до звернення до репозиторію;
- extension-функція з боку Kotlin.
