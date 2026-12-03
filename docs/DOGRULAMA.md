# Derleme ve doğrulama kaydı

Sürüm: **2.0.0 (20)**. Kaynak: kullanıcı tarafından gönderilen `werkbon-main(4).zip`.

## Sonuç

- Android `assembleDebug`: başarılı.
- Testler: 24 başarılı, 0 hata, 0 atlanan.
- Uygulama kimliği: `com.admtechnics.werkbon`.
- APK: 24.417.941 bayt (23,29 MiB).
- APK SHA-256: `230cadac847c423eb299d0601a8f685484aad2038f128ac8015cc7295dbc9ec2`.
- İmza sertifikası: `4703889f46ae1e54a61e435c4cf20a53b04e72707fe9530213c4ded1cadcdd69`; gönderilen anahtarla aynı.

## Testler

### BusinessRegressionTest

- `monthReportsSplitYearBoundariesWithoutChangingBillingYear`: başarılı.
- `existingDataSurvivesLoadAndSave`: başarılı.
- `sameProjectWeekIsBlockedButAnotherProjectAndVatRemainAllowed`: başarılı.
- `estimatesResolveUniqueRenamedProjectsAndExposeMissingMatches`: başarılı.
- `hoursAndExpensesRetainTheExistingWeekKeys`: başarılı.
- `customerOrderReferencesAreReadWithoutGeneratingNewNumbers`: başarılı.

### DesignRenderTest

- `largerTextInvoices`: başarılı.
- `summary`: başarılı.
- `narrowWerkbon`: başarılı.
- `dashboard`: başarılı.
- `proforma`: başarılı.
- `projects`: başarılı.
- `weekSelectionSheet`: başarılı.
- `invoices`: başarılı.
- `workEntryEditor`: başarılı.
- `monthly`: başarılı.
- `werkbon`: başarılı.
- `settings`: başarılı.
- `customerEditor`: başarılı.

### FinanceUiRegressionTest

- `directWeeklyGozenInvoiceNeedsNoOrderPdfAndShowsReviewFirst`: başarılı.
- `aPreviouslyInvoicedProjectWeekDisablesTheSendAction`: başarılı.
- `cachedProformaReopensItsOriginalPdfAndOffersAllActions`: başarılı.

### WorkUiRegressionTest

- `receiptSheetSavesCommaDecimalAmountWithoutChangingWorkRecords`: başarılı.
- `changingPauseOnlyPersistsAfterSavingTheWorkSheet`: başarılı.

## Görsel denetim

Sekiz ana ekran, 360 dp görünüm, %130 yazı ölçeği, hafta seçimi, çalışma düzenleme, müşteri düzenleme, PDF işlemleri ve gider düzenleme panelleri uygulamanın Compose kodundan oluşturuldu. Görüntülerde örnek veriler kullanıldı. Ana ekranlar ve işlem panelleri görsel olarak incelendi.

PDF ve gider panellerinin son görüntüleri, bütün pencere katmanlarını yakalayan API ile yeniden alındı. Bu iki hedefli test de geçti.

## Veri uyumu

Aşağıdaki dosyalar başlangıç projesiyle byte düzeyinde aynıdır:

- `app/debug.keystore`
- `app/src/main/java/com/admtechnics/werkbon/Store.kt`
- `app/src/main/java/com/admtechnics/werkbon/BillitManager.kt`
- `app/src/main/java/com/admtechnics/werkbon/Bestelling.kt`
- `app/src/main/java/com/admtechnics/werkbon/PdfMaker.kt`
- `app/src/main/res/drawable-nodpi/adm_logo.png`

## Sınır

Native Android PDF üretimi bu JVM ortamında doğrulanamadı. Robolectric 4.13 üzerinde PdfDocument oluşturma denemesi, ilk sayfa açılırken "document is closed" hatası verdi. Bu ortamın desteklemediği yol için üretim kodunda geçici bir çözüm yapılmadı; test kapsamı özgün PDF dosyasının geçmişten yeniden seçilmesi ve PDF işlem paneli ile sınırlıdır. Test PDF dosyası byte düzeyinde korunur.

Fiziksel telefona kurulum, kamera, dış PDF görüntüleyici / paylaşım uygulaması ve Billit uç noktasına gerçek gönderim yapılmadı.

Android PDF API akışı kontrolü için resmi kaynak: https://developer.android.com/reference/android/graphics/pdf/PdfDocument

## Yeniden çalıştırma

Java 17 ve Android SDK 34 ile:

```bash
bash gradlew testDebugUnitTest assembleDebug --no-daemon
```

Test bağımlılıkları ve Gradle dağıtımı ilk çalıştırmada internetten indirilir. Testler Billit çağrısı yapmaz.
