# Werkbon 2.1.0 · Doğrulama kaydı

Sürüm: **2.1.0 (21)**. Temel: kullanıcı tarafından kurulan 2.0.0 tam kaynak paketi.

## Sonuç

- `testDebugUnitTest`: **73 başarılı, 0 hata, 0 atlanan**.
- `assembleDebug`: başarılı; Android APK üretildi.
- Uygulama kimliği: `com.admtechnics.werkbon`.
- APK: 25,568,061 bayt.
- APK SHA-256: `81e1b3db6ec5fd20e029d1e265922c9f6f8f481c7057a191b2d25bd8a867da63`.
- İmza sertifikası SHA-256: `4703889f46ae1e54a61e435c4cf20a53b04e72707fe9530213c4ded1cadcdd69`. Önceki 2.0.0 paketinin anahtarıyla aynı.

## Test sınıfları

| Sınıf | Başarılı kontrol |
| --- | ---: |
| BackupRegressionTest | 17 |
| BackupUiRegressionTest | 1 |
| BusinessRegressionTest | 6 |
| CustomerWorkflowPersistenceTest | 2 |
| DesignRenderTest | 18 |
| DocumentStoreTest | 6 |
| FinanceUiRegressionTest | 4 |
| ProformaWorkflowTest | 7 |
| ThemePersistenceTest | 3 |
| WorkUiRegressionTest | 9 |

## Denetlenen davranışlar

- Eski veri yapıları ve yeni müşteri/tema alanlarının yükleme-kaydetme uyumu.
- FVDL ücretleri, yıl sınırları, müşteri/proje eşleşmesi ve mükerrer fatura kontrolü.
- Proforma istemeyen müşteri akışı; yeni belgenin onay yöntemi ve BTW anlık bilgisinin korunması.
- Gerçek PDF dosyalarının değişmeyen arşivi, SHA-256 kontrolü ve bozulmuş önbellek yerine doğrulanan aslın açılması.
- Aynı haftalık toplam kartının normal ve %130 yazı ölçeğinde aynı yükseklik ve konumda olması.
- Halka saat ve isteğe bağlı klavye; mola hazır süreleri; uygulama, vazgeçme, sistem geri tuşu ve açık Kaydet davranışı.
- Haftalık varsayılan özet, gün/hafta gruplaması ve çalışan ücretleri.
- Şehir sırası, eski etiketlerin korunması ve proje belgelerinin açılması.
- Tema bölümü, başlık rengi değişimi ve seçili firma logosunun küçük görseli.
- Tam ZIP'ten kayıt, fiş, logo, PDF ve belge geçmişinin kurtarılması.
- Bozuk içerik, eksik veri kümesi, yanlış yol, büyük dosya ve yarım geri yükleme durumlarında canlı verinin korunması.
- Eski JSON yedek uyumu; eksik görsellerin açıkça bildirilmesi; erişilemeyen dış sağlayıcıda yerel kopyanın korunması.
- Dosyaya aktarımın geri okunarak doğrulanması ve geri yükleme onayından önce canlı kayıtların değişmemesi.

## Görsel denetim

393 dp ana ekranlar, 360 dp dar görünüm ve %130 yazı ölçeği gerçek Compose arayüzünden Android SDK 34 / Robolectric ortamında oluşturuldu. Halka saat, mola, gruplu çalışma, proje geçmişi, tema, logo, müşteri seçeneği ve yedekleme panelleri incelendi. Saat ve mola akışında tek pencere kullanılır; testlerde ana düzenleme taslağının korunduğu da denetlendi. Ekranlardaki kayıtlar örnektir.

## Korunan iş akışı

Önceki 2.0.0 paketine göre `BillitManager.kt`, `Bestelling.kt`, imza anahtarı ve ADM logo kaynağı byte düzeyinde aynıdır. `Store.kt` yeni alanlar ve güvenli yazma için genişletildi; `PdfMaker.kt` çizim düzeni korunarak yeni belgeyi geçici dizinde oluşturup arşivlemeye izin verecek biçimde güncellendi.

Fatura geçmişi silinmedi. Bu testler Billit'e ağ isteği göndermez.

## Sınırlar

Fiziksel telefona kurulum yapılmadı. Kamera, gerçek Android dosya sağlayıcıları, kalıcı klasör izni, sağlayıcının bulut eşitlemesi, Android'in gerçek pil/arka plan zamanlaması ve canlı Billit gönderimi cihaz üzerinde ayrıca gözlenmelidir. Android native `PdfDocument` çizim motoru Robolectric 4.13'te uçtan uca desteklenmediğinden yeni PDF çizimi doğrulanmış sayılmaz; çalışan çizim kodu test ortamı için değiştirilmedi. PDF arşivleme, özgün dosya bütünlüğü ve yeniden açma akışı geçerli örnek PDF'lerle test edildi.

## Yeniden çalıştırma

Java 17 ve Android SDK 34 ile:

```bash
bash gradlew testDebugUnitTest assembleDebug --no-daemon
```

Test kaynakları tam proje paketinde, GitHub iş akışı `.github/workflows/build.yml` dosyasındadır.

## Test listesi

### BackupRegressionTest

- `missingDatasetAndSyntacticallyValidButInvalidRecordsCannotResetTheApp` — geçti.
- `committedRestoreJournalKeepsNewDataAndPreservesOldBytesForRecovery` — geçti.
- `backgroundPeriodicAndChangeJobsArePersistedWithUniqueWorkNames` — geçti.
- `invalidInputAndPartialLegacyCannotDiscardAnUnreadableExistingJournal` — geçti.
- `OversizedEntryIsRejectedWithoutAllocatingItsDeclaredSize` — geçti.
- `changedPayloadChecksumIsRejectedBeforeTouchingLiveData` — geçti.
- `legacyJsonRestoresItsRecordsAndPreservesCurrentFiles` — geçti.
- `exportedArchiveIsReadBackAndVerifiedThroughContentResolver` — geçti.
- `commitBeforeRevisionMarkerIsStillDetectedOnNextAutomaticBackup` — geçti.
- `failedAtomicWritePreservesOldRecordAndInterruptedReadRecoversBackup` — geçti.
- `missingOldAssetIsVisibleAsAWarningAndDoesNotInventAReplacement` — geçti.
- `interruptedRestoreJournalRollsBackBeforeDataIsReadAndIsRepeatable` — geçti.
- `unchangedAutomaticBackupReusesVerifiedArchiveButNewDataCreatesAnother` — geçti.
- `unavailableExternalProviderKeepsLocalBackupAndReportsNoExternalSuccess` — geçti.
- `pathTraversalIsRejectedBeforeAnyFileEscapesStaging` — geçti.
- `explicitGoodBackupCanRecoverFromCorruptOldJournalWithoutDeletingItsEvidence` — geçti.
- `fullArchiveRestoresRecordsReceiptsLogoPdfAndHistoryAfterLoss` — geçti.

### BackupUiRegressionTest

- `verifiedLocalBackupNeedsExplicitConfirmationBeforeReplacingLiveRecords` — geçti.

### BusinessRegressionTest

- `monthReportsSplitYearBoundariesWithoutChangingBillingYear` — geçti.
- `existingDataSurvivesLoadAndSave` — geçti.
- `sameProjectWeekIsBlockedButAnotherProjectAndVatRemainAllowed` — geçti.
- `estimatesResolveUniqueRenamedProjectsAndExposeMissingMatches` — geçti.
- `hoursAndExpensesRetainTheExistingWeekKeys` — geçti.
- `customerOrderReferencesAreReadWithoutGeneratingNewNumbers` — geçti.

### CustomerWorkflowPersistenceTest

- `customerPreferenceAndNewDocumentCreationModeSurviveSaveAndReload` — geçti.
- `olderCustomerWithoutPreferenceDefaultsToApprovalAndOlderRecordHasNoInventedSnapshot` — geçti.

### DesignRenderTest

- `largerTextInvoices` — geçti.
- `summary` — geçti.
- `companyLogoHasAnActualThumbnail` — geçti.
- `summaryAlignmentAlsoHoldsWithLargeText` — geçti.
- `narrowWerkbon` — geçti.
- `dashboard` — geçti.
- `proforma` — geçti.
- `projects` — geçti.
- `existingCustomerCanOptOutOfApproval` — geçti.
- `weekSelectionSheet` — geçti.
- `invoices` — geçti.
- `workEntryEditor` — geçti.
- `dashboardAndWerkbonSummaryHaveEqualBounds` — geçti.
- `monthly` — geçti.
- `werkbon` — geçti.
- `themeControlsAreInsideTheirSectionAndChromeCanBeChanged` — geçti.
- `settings` — geçti.
- `customerEditor` — geçti.

### DocumentStoreTest

- `missingOriginalDoesNotBecomeARecreatedOrDeliveredDocument` — geçti.
- `originalLookupPrefersVerifiedSnapshotAndChecksLegacyFallbackBytes` — geçti.
- `generatedOriginalRemainsIntactWhenSourceIsRegenerated` — geçti.
- `documentPathsCannotEscapeThePrivateDocumentDirectory` — geçti.
- `optedOutCustomerStatementPreservesItsDocumentTypeAndOriginalLink` — geçti.
- `aCorruptIndexIsNotOverwrittenByANewGeneration` — geçti.

### FinanceUiRegressionTest

- `directWeeklyGozenInvoiceNeedsNoOrderPdfAndShowsReviewFirst` — geçti.
- `aPreviouslyInvoicedProjectWeekDisablesTheSendAction` — geçti.
- `anOptedOutCustomerShowsWorkStatementAndNoPendingApproval` — geçti.
- `cachedProformaReopensItsOriginalPdfAndOffersAllActions` — geçti.

### ProformaWorkflowTest

- `directInvoiceLinksOneMatchingRecordWithoutInventingAnApprovalReference` — geçti.
- `changingProjectCustomerVatCannotReuseOrInvoiceAnotherVatSnapshot` — geçti.
- `existingInvoiceLinksAndReferenceConflictsAreNotOverwritten` — geçti.
- `linkingRequiresConfirmedInvoiceUniqueMatchAndSameVat` — geçti.
- `duplicateProjectCodesAndMissingCustomerLinksDoNotAutoAssociateInvoices` — geçti.
- `directInvoiceCustomersHaveNoPendingApprovalAndExistingInvoiceStatusWins` — geçti.
- `newStatementKeepsItsCreationModeWhenCustomerPreferenceChanges` — geçti.

### ThemePersistenceTest

- `oldPaletteAndInvalidCustomColorFallbackRemainReadable` — geçti.
- `corruptStoredDataNeverSilentlyBecomesDefaults` — geçti.
- `allCustomPalettePartsSurviveAppReload` — geçti.

### WorkUiRegressionTest

- `projectFiguresDoNotSubtractReimbursedExpensesTwiceAndInvoiceLinkIsLocalHistory` — geçti.
- `addingAProjectStoresItsCityAndDisplaysIt` — geçti.
- `receiptSheetSavesCommaDecimalAmountWithoutChangingWorkRecords` — geçti.
- `cityOrderingPreservesHistoricalLabelsAndDoesNotUseCustomerAddress` — geçti.
- `startTimeOpensAnAnalogClockAndKeyboardIsOptional` — geçti.
- `summaryStartsWeeklyAndSeparatesEmployeeEarningsFromCompanyRevenue` — geçti.
- `oldWerkbonPdfLookupReadsRealFilesWithoutInventingGenerationRecords` — geçti.
- `changingPauseOnlyPersistsAfterSavingTheWorkSheet` — geçti.
- `missingEmployeeRateStaysUnknownInsteadOfProducingFalseProfit` — geçti.
