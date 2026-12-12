/* ADM TECHNICS staff calendar and weekly timesheet. Only this site's own APIs. */
const STAFF_LANGS = Object.freeze({tr:'Türkçe',nl:'Nederlands',ro:'Română',en:'English',fr:'Français',de:'Deutsch',bg:'Български'});
const STAFF_COPY = {
 tr:{calendar:'Takvim',hours:'Saatler',weekly:'Haftalık',monthly:'Aylık',today:'Bugün',prev:'Önceki ay',next:'Sonraki ay',worked:'Çalışıldı',off:'Çalışılmadı',leave:'İzinli',pending:'İzin bekliyor',holiday:'Resmî tatil',weekend:'Hafta sonu',free:'Kayıt yok',report:'Durum bildir',addHours:'Saat ekle',requestLeave:'İzin talebi',markOff:'Çalışmadım',undoOff:'İptal et',project:'Proje',start:'Başlangıç',end:'Bitiş',break:'Mola',save:'Kaydet',send:'Kontrole gönder',edit:'Düzenle',delete:'Sil',confirm:'Onayla',cancel:'Vazgeç',week:'Hafta',month:'Ay',earnings:'Tahmini kazanç',total:'Toplam çalışma',signed:'İmzalandı',sign:'Haftalık imza al',signature:'İmza',signer:'İmzalayan kişinin adı',clear:'Temizle',noHours:'Bu dönemde çalışma yok.',country:'Ülke',be:'Belçika',nl:'Hollanda',both:'İkisi',leaveType:'İzin türü',leaveStart:'İlk gün',leaveEnd:'Son gün',annual:'Yıllık izin',sick:'Hastalık',personal:'Çalışılmayan gün',other:'Diğer',notes:'Not',leaveWait:'İzin talebi yönetici onayı bekliyor.',approved:'Onaylandı',lang:'Dil',languageInfo:'Site ve WhatsApp dil tercihin',switchLanguage:'Dili kaydet',pendingSignature:'İmza için önce saatlerin onaylanması gerekiyor.',signatureHelp:'Bu imza yalnızca seçilen proje ve haftanın onaylı saatlerine bağlanır. İmza atan kişinin iznini al.',deleteConfirm:'Bu kaydı silmek istediğine emin misin?',signatureInvalid:'Saatler değişti: imza yeniden alınmalı.',view:'Görüntüle',selectDay:'Bir gün seç',leaveTitle:'İzin isteği',days:'Günler',substitute:'Telafi günleri şirket tarafından belirlenir.'},
 nl:{calendar:'Kalender',hours:'Uren',weekly:'Week',monthly:'Maand',today:'Vandaag',prev:'Vorige maand',next:'Volgende maand',worked:'Gewerkt',off:'Niet gewerkt',leave:'Verlof',pending:'Verlof aangevraagd',holiday:'Feestdag',weekend:'Weekend',free:'Geen registratie',report:'Status melden',addHours:'Uren toevoegen',requestLeave:'Verlof aanvragen',markOff:'Niet gewerkt',undoOff:'Annuleren',project:'Project',start:'Begin',end:'Einde',break:'Pauze',save:'Opslaan',send:'Ter controle',edit:'Bewerken',delete:'Verwijderen',confirm:'Bevestigen',cancel:'Annuleren',week:'Week',month:'Maand',earnings:'Geschat loon',total:'Gewerkte uren',signed:'Ondertekend',sign:'Week ondertekenen',signature:'Handtekening',signer:'Naam ondertekenaar',clear:'Wissen',noHours:'Geen uren in deze periode.',country:'Land',be:'België',nl:'Nederland',both:'Beide',leaveType:'Soort verlof',leaveStart:'Vanaf',leaveEnd:'Tot',annual:'Jaarlijks verlof',sick:'Ziek',personal:'Niet gewerkt',other:'Overig',notes:'Opmerking',leaveWait:'Wacht op goedkeuring.',approved:'Goedgekeurd',lang:'Taal',languageInfo:'Taal voor website en WhatsApp',switchLanguage:'Taal opslaan',pendingSignature:'Uren moeten eerst zijn goedgekeurd.',signatureHelp:'Deze handtekening hoort alleen bij goedgekeurde uren van deze week en dit project.',deleteConfirm:'Weet je zeker dat je dit wilt verwijderen?',signatureInvalid:'Uren gewijzigd: nieuwe handtekening nodig.',view:'Bekijken',selectDay:'Kies een dag',leaveTitle:'Verlof',days:'Dagen',substitute:'Vervangingsdagen worden door het bedrijf bepaald.'},
 ro:{calendar:'Calendar',hours:'Ore',weekly:'Săptămânal',monthly:'Lunar',today:'Astăzi',prev:'Luna precedentă',next:'Luna următoare',worked:'Lucrat',off:'Nelucat',leave:'Concediu',pending:'Concediu solicitat',holiday:'Sărbătoare legală',weekend:'Weekend',free:'Fără înregistrări',report:'Anunță statusul',addHours:'Adaugă ore',requestLeave:'Solicită concediu',markOff:'Nu am lucrat',undoOff:'Anulează',project:'Proiect',start:'Început',end:'Sfârșit',break:'Pauză',save:'Salvează',send:'Trimite spre verificare',edit:'Modifică',delete:'Șterge',confirm:'Confirmă',cancel:'Renunță',week:'Săptămâna',month:'Luna',earnings:'Câștig estimat',total:'Ore lucrate',signed:'Semnat',sign:'Semnează săptămâna',signature:'Semnătură',signer:'Numele semnatarului',clear:'Șterge desenul',noHours:'Nu există ore în această perioadă.',country:'Țară',be:'Belgia',nl:'Olanda',both:'Ambele',leaveType:'Tip concediu',leaveStart:'De la',leaveEnd:'Până la',annual:'Concediu anual',sick:'Boală',personal:'Zi nelucrată',other:'Altele',notes:'Notă',leaveWait:'Așteaptă aprobarea.',approved:'Aprobat',lang:'Limba',languageInfo:'Limba site-ului și WhatsApp',switchLanguage:'Salvează limba',pendingSignature:'Orele trebuie aprobate mai întâi.',signatureHelp:'Semnătura este asociată doar orelor aprobate pentru proiect și săptămână.',deleteConfirm:'Sigur ștergi?',signatureInvalid:'Orele s-au schimbat: semnează din nou.',view:'Vizualizează',selectDay:'Alege ziua',leaveTitle:'Concediu',days:'Zile',substitute:'Zilele compensatorii sunt stabilite de firmă.'},
 en:{calendar:'Calendar',hours:'Hours',weekly:'Weekly',monthly:'Monthly',today:'Today',prev:'Previous month',next:'Next month',worked:'Worked',off:'Not working',leave:'Leave',pending:'Leave requested',holiday:'Public holiday',weekend:'Weekend',free:'No entry',report:'Report status',addHours:'Add hours',requestLeave:'Request leave',markOff:'Not working',undoOff:'Cancel',project:'Project',start:'Start',end:'End',break:'Break',save:'Save',send:'Submit for approval',edit:'Edit',delete:'Delete',confirm:'Confirm',cancel:'Cancel',week:'Week',month:'Month',earnings:'Estimated earnings',total:'Worked hours',signed:'Signed',sign:'Sign weekly form',signature:'Signature',signer:'Signer name',clear:'Clear',noHours:'No hours in this period.',country:'Country',be:'Belgium',nl:'Netherlands',both:'Both',leaveType:'Leave type',leaveStart:'From',leaveEnd:'Until',annual:'Annual leave',sick:'Sick leave',personal:'Not working',other:'Other',notes:'Notes',leaveWait:'Leave request awaiting approval.',approved:'Approved',lang:'Language',languageInfo:'Website and WhatsApp language',switchLanguage:'Save language',pendingSignature:'Hours must be approved before signing.',signatureHelp:'Signature applies only to approved project hours for this week.',deleteConfirm:'Delete this entry?',signatureInvalid:'Hours changed: new signature needed.',view:'View',selectDay:'Select a day',leaveTitle:'Leave',days:'Days',substitute:'Company sets substitute public holidays.'},
 fr:{calendar:'Calendrier',hours:'Heures',weekly:'Semaine',monthly:'Mois',today:"Aujourd'hui",prev:'Mois précédent',next:'Mois suivant',worked:'Travaillé',off:'Absent',leave:'Congé',pending:'Congé demandé',holiday:'Jour férié',weekend:'Week-end',free:'Aucune donnée',report:'Signaler',addHours:'Ajouter heures',requestLeave:'Demander congé',markOff:'Absent',undoOff:'Annuler',project:'Projet',start:'Début',end:'Fin',break:'Pause',save:'Enregistrer',send:'Soumettre',edit:'Modifier',delete:'Supprimer',confirm:'Confirmer',cancel:'Annuler',week:'Semaine',month:'Mois',earnings:'Gain estimé',total:'Heures travaillées',signed:'Signé',sign:'Signer semaine',signature:'Signature',signer:'Nom du signataire',clear:'Effacer',noHours:'Aucune heure.',country:'Pays',be:'Belgique',nl:'Pays-Bas',both:'Les deux',leaveType:'Type de congé',leaveStart:'Du',leaveEnd:'Au',annual:'Congé annuel',sick:'Maladie',personal:'Absence',other:'Autre',notes:'Note',leaveWait:'En attente d’approbation.',approved:'Approuvé',lang:'Langue',languageInfo:'Langue site et WhatsApp',switchLanguage:'Enregistrer langue',pendingSignature:'Heures à approuver.',signatureHelp:'Signature liée aux heures approuvées.',deleteConfirm:'Supprimer?',signatureInvalid:'Heures modifiées: signer à nouveau.',view:'Voir',selectDay:'Choisir date',leaveTitle:'Congé',days:'Jours',substitute:'Les jours de remplacement dépendent de l’entreprise.'},
 de:{calendar:'Kalender',hours:'Stunden',weekly:'Wöchentlich',monthly:'Monatlich',today:'Heute',prev:'Vorheriger Monat',next:'Nächster Monat',worked:'Gearbeitet',off:'Frei',leave:'Urlaub',pending:'Urlaub beantragt',holiday:'Feiertag',weekend:'Wochenende',free:'Kein Eintrag',report:'Status melden',addHours:'Stunden hinzufügen',requestLeave:'Urlaub beantragen',markOff:'Nicht gearbeitet',undoOff:'Abbrechen',project:'Projekt',start:'Beginn',end:'Ende',break:'Pause',save:'Speichern',send:'Zur Prüfung',edit:'Bearbeiten',delete:'Löschen',confirm:'Bestätigen',cancel:'Abbrechen',week:'Woche',month:'Monat',earnings:'Geschätzter Verdienst',total:'Arbeitsstunden',signed:'Unterschrieben',sign:'Wochenformular unterschreiben',signature:'Unterschrift',signer:'Name des Unterzeichners',clear:'Löschen',noHours:'Keine Stunden.',country:'Land',be:'Belgien',nl:'Niederlande',both:'Beide',leaveType:'Urlaubstyp',leaveStart:'Von',leaveEnd:'Bis',annual:'Jahresurlaub',sick:'Krank',personal:'Frei',other:'Andere',notes:'Notiz',leaveWait:'Genehmigung ausstehend.',approved:'Genehmigt',lang:'Sprache',languageInfo:'Website- und WhatsApp-Sprache',switchLanguage:'Sprache speichern',pendingSignature:'Stunden zuerst genehmigen.',signatureHelp:'Unterschrift gilt für genehmigte Stunden.',deleteConfirm:'Eintrag löschen?',signatureInvalid:'Stunden geändert: neu unterschreiben.',view:'Anzeigen',selectDay:'Datum wählen',leaveTitle:'Urlaub',days:'Tage',substitute:'Ersatztage legt der Betrieb fest.'},
 bg:{calendar:'Календар',hours:'Часове',weekly:'Седмично',monthly:'Месечно',today:'Днес',prev:'Предишен месец',next:'Следващ месец',worked:'Работено',off:'Почивен ден',leave:'Отпуск',pending:'Заявена отпуска',holiday:'Празник',weekend:'Уикенд',free:'Няма запис',report:'Докладвай',addHours:'Добави часове',requestLeave:'Заяви отпуска',markOff:'Не работя',undoOff:'Отказ',project:'Проект',start:'Начало',end:'Край',break:'Пауза',save:'Запази',send:'Изпрати за одобрение',edit:'Редактирай',delete:'Изтрий',confirm:'Потвърди',cancel:'Отказ',week:'Седмица',month:'Месец',earnings:'Очакван доход',total:'Отработени часове',signed:'Подписано',sign:'Подпиши седмицата',signature:'Подпис',signer:'Име на подписващия',clear:'Изчисти',noHours:'Няма часове.',country:'Държава',be:'Белгия',nl:'Нидерландия',both:'И двете',leaveType:'Вид отпуск',leaveStart:'От',leaveEnd:'До',annual:'Годишен отпуск',sick:'Болничен',personal:'Почивка',other:'Друго',notes:'Бележка',leaveWait:'Очаква одобрение.',approved:'Одобрено',lang:'Език',languageInfo:'Език на сайта и WhatsApp',switchLanguage:'Запази езика',pendingSignature:'Часовете трябва да бъдат одобрени.',signatureHelp:'Подписът важи за одобрени часове.',deleteConfirm:'Изтрий записа?',signatureInvalid:'Променени часове: подпиши отново.',view:'Преглед',selectDay:'Избери ден',leaveTitle:'Отпуск',days:'Дни',substitute:'Заместващите дни се определят от фирмата.'}
};

// Shared employee forms and receipt workflow translations. Values sent to the API stay canonical.
const STAFF_EXTRA_KEYS = ["receipts","receiptIntro","cameraPhoto","choosePhoto","receiptEmpty","receiptHint","receiptReading","amountDate","receiptDetail","checkReceipt","receiptCheck","amount","date","category","chooseProject","confirmSend","later","uploaded","open","draft","submitted","rejected","imported","close","refresh","logout","profile","workspace","team","consent","consentHint","newWork","editWork","finishWork","workDay","netWork","optionalNote","saveStart","saveDraft","workSent","workSaved","noProject","badWork","missingEnd","receiptOcrHint","receiptNoOcr","receiptTotal","material","parking","food","hotel","accountInfo","photoText","noAmount","readingHint"];
const STAFF_EXTRA_ROWS = {
  "tr": [
    "Fişlerim",
    "Fotoğrafı ekle, tutar ve tarihi kontrol et.",
    "Fotoğraf çek",
    "Fotoğraf seç",
    "Henüz fiş eklemedin",
    "Fişin tamamını, tarih ve toplam tutarı gösteren net bir fotoğraf çek.",
    "Fiş okunuyor",
    "Tutar ve tarih aranıyor",
    "Fiş ayrıntısı",
    "Bilgileri kontrol et",
    "Görüntüyle karşılaştırıp doğrula.",
    "Toplam tutar (€)",
    "Fişteki tarih",
    "Gider türü",
    "Proje seç",
    "Doğrula ve gönder",
    "Sonra tamamla",
    "Fiş kontrol için gönderildi.",
    "Açık",
    "Taslak",
    "Onay bekliyor",
    "Düzeltme istendi",
    "Werkbon’a aktarıldı",
    "Kapat",
    "Yenile",
    "Çıkış yap",
    "Hesabım",
    "Çalışma alanı",
    "Ekip",
    "WhatsApp bildirimi ve kayıtları",
    "Telefonun üzerinden saat ve izin mesajları almak için izin ver.",
    "Yeni çalışma",
    "Çalışmayı düzenle",
    "Çalışmayı tamamla",
    "Çalışma günü",
    "Net çalışma",
    "Not (isteğe bağlı)",
    "Yalnız başlangıcı kaydet",
    "Taslak kaydet",
    "Çalışma kontrol için gönderildi.",
    "Başlangıç kaydedildi.",
    "APK üzerinden henüz proje eşitlenmedi.",
    "Bitiş başlangıçtan sonra, mola süreden kısa olmalı. Geceyi aşan çalışmayı ayrı günlere böl.",
    "Göndermeden önce bitiş saatini gir.",
    "Tutar ve tarih önerildi; görüntüyle karşılaştır.",
    "Bazı alanlar okunamadı; bilgileri elle tamamla.",
    "Onaylı fiş toplamı",
    "Malzeme",
    "Park / ulaşım",
    "Yemek",
    "Konaklama",
    "Hesap, proje ve ücretler Werkbon uygulamasından yönetilir.",
    "Fotoğraftan okunan metin",
    "Tutar kontrol edilmeli",
    "Fotoğrafın okunaklılığına göre birkaç saniye sürebilir."
  ],
  "en": [
    "My receipts",
    "Add a photo and check the amount and date.",
    "Take photo",
    "Choose photo",
    "No receipts yet",
    "Take a clear picture of the entire receipt, including date and total.",
    "Reading receipt",
    "Finding amount and date",
    "Receipt details",
    "Check information",
    "Compare with the image and confirm.",
    "Total amount (€)",
    "Receipt date",
    "Expense category",
    "Select project",
    "Confirm and submit",
    "Finish later",
    "Receipt submitted for approval.",
    "Open",
    "Draft",
    "Awaiting approval",
    "Correction requested",
    "Imported into Werkbon",
    "Close",
    "Refresh",
    "Sign out",
    "My account",
    "Workspace",
    "Team",
    "WhatsApp notifications and records",
    "Allow work and leave messages to your phone.",
    "New work entry",
    "Edit work entry",
    "Complete work entry",
    "Work date",
    "Net working time",
    "Optional note",
    "Save start only",
    "Save draft",
    "Hours submitted for approval.",
    "Start saved.",
    "Projects have not been synced from the APK yet.",
    "End must be after start and break shorter than work. Split overnight work across days.",
    "Enter the end time before submitting.",
    "Amount and date are suggestions; compare with the image.",
    "Some fields could not be read; enter them manually.",
    "Approved receipt total",
    "Materials",
    "Parking / transport",
    "Food",
    "Accommodation",
    "Accounts, projects and rates are managed in Werkbon.",
    "Text read from photo",
    "Check amount",
    "This can take a few seconds depending on image clarity."
  ],
  "nl": [
    "Mijn bonnetjes",
    "Voeg een foto toe en controleer bedrag en datum.",
    "Foto maken",
    "Foto kiezen",
    "Nog geen bonnetjes",
    "Maak een duidelijke foto van de hele bon, met datum en totaal.",
    "Bon wordt gelezen",
    "Bedrag en datum zoeken",
    "Bondetails",
    "Gegevens controleren",
    "Vergelijk met de afbeelding en bevestig.",
    "Totaalbedrag (€)",
    "Datum op de bon",
    "Kostensoort",
    "Kies project",
    "Bevestigen en indienen",
    "Later afmaken",
    "Bon ter goedkeuring ingediend.",
    "Open",
    "Concept",
    "Wacht op goedkeuring",
    "Correctie gevraagd",
    "Geïmporteerd in Werkbon",
    "Sluiten",
    "Vernieuwen",
    "Uitloggen",
    "Mijn account",
    "Werkruimte",
    "Team",
    "WhatsApp-meldingen en registraties",
    "Sta berichten over werktijden en verlof op je telefoon toe.",
    "Nieuwe werkregistratie",
    "Werkregistratie wijzigen",
    "Werkregistratie afronden",
    "Werkdatum",
    "Netto werktijd",
    "Opmerking (optioneel)",
    "Alleen begintijd opslaan",
    "Concept opslaan",
    "Uren ter goedkeuring ingediend.",
    "Begintijd opgeslagen.",
    "Projecten zijn nog niet gesynchroniseerd vanuit de APK.",
    "Einde moet na begin liggen en pauze korter zijn dan de werktijd. Splits nachtdiensten per dag.",
    "Vul de eindtijd in vóór het indienen.",
    "Bedrag en datum zijn voorstellen; vergelijk met de foto.",
    "Sommige velden zijn niet gelezen; vul ze handmatig in.",
    "Totaal goedgekeurde bonnen",
    "Materiaal",
    "Parkeren / vervoer",
    "Eten",
    "Verblijf",
    "Accounts, projecten en tarieven worden beheerd in Werkbon.",
    "Tekst uit foto",
    "Controleer bedrag",
    "Dit kan enkele seconden duren, afhankelijk van de foto."
  ],
  "ro": [
    "Bonurile mele",
    "Adaugă o fotografie și verifică suma și data.",
    "Fă o fotografie",
    "Alege fotografia",
    "Nu ai adăugat bonuri",
    "Fotografiază clar bonul întreg, inclusiv data și totalul.",
    "Se citește bonul",
    "Se caută suma și data",
    "Detalii bon",
    "Verifică informațiile",
    "Compară cu fotografia și confirmă.",
    "Suma totală (€)",
    "Data bonului",
    "Tipul cheltuielii",
    "Alege proiectul",
    "Confirmă și trimite",
    "Completează mai târziu",
    "Bon trimis spre aprobare.",
    "Deschis",
    "Ciornă",
    "Așteaptă aprobarea",
    "Corectare solicitată",
    "Importat în Werkbon",
    "Închide",
    "Actualizează",
    "Ieșire",
    "Contul meu",
    "Spațiu de lucru",
    "Echipă",
    "Notificări și înregistrări WhatsApp",
    "Permite mesaje despre ore și concedii pe telefon.",
    "Înregistrare nouă",
    "Modifică înregistrarea",
    "Finalizează înregistrarea",
    "Zi de lucru",
    "Timp net de lucru",
    "Notă (opțional)",
    "Salvează doar începutul",
    "Salvează ciorna",
    "Ore trimise spre aprobare.",
    "Ora de început a fost salvată.",
    "Proiectele nu au fost încă sincronizate din APK.",
    "Sfârșitul trebuie să fie după început, iar pauza mai scurtă decât munca. Împarte turele de noapte pe zile.",
    "Introdu ora de sfârșit înainte de trimitere.",
    "Suma și data sunt propuneri; compară cu fotografia.",
    "Unele câmpuri nu au putut fi citite; completează-le manual.",
    "Total bonuri aprobate",
    "Materiale",
    "Parcare / transport",
    "Mâncare",
    "Cazare",
    "Conturile, proiectele și tarifele sunt gestionate în Werkbon.",
    "Text citit din fotografie",
    "Verifică suma",
    "Poate dura câteva secunde, în funcție de claritatea fotografiei."
  ],
  "fr": [
    "Mes justificatifs",
    "Ajoutez une photo et vérifiez le montant et la date.",
    "Prendre une photo",
    "Choisir une photo",
    "Aucun justificatif",
    "Photographiez le justificatif entier, date et total compris.",
    "Lecture du justificatif",
    "Recherche du montant et de la date",
    "Détails du justificatif",
    "Vérifier les informations",
    "Comparez avec la photo et confirmez.",
    "Montant total (€)",
    "Date du justificatif",
    "Catégorie de dépense",
    "Choisir le projet",
    "Confirmer et envoyer",
    "Terminer plus tard",
    "Justificatif soumis pour approbation.",
    "Ouvert",
    "Brouillon",
    "En attente d’approbation",
    "Correction demandée",
    "Importé dans Werkbon",
    "Fermer",
    "Actualiser",
    "Déconnexion",
    "Mon compte",
    "Espace de travail",
    "Équipe",
    "Notifications et saisies WhatsApp",
    "Autorisez les messages d’horaires et de congés sur votre téléphone.",
    "Nouvelle saisie",
    "Modifier la saisie",
    "Terminer la saisie",
    "Jour de travail",
    "Temps de travail net",
    "Note facultative",
    "Enregistrer le début seul",
    "Enregistrer le brouillon",
    "Heures soumises pour approbation.",
    "Début enregistré.",
    "Les projets ne sont pas encore synchronisés.",
    "La fin doit suivre le début et la pause être plus courte que le travail. Répartissez les horaires de nuit sur deux jours.",
    "Indiquez l’heure de fin avant l’envoi.",
    "Montant et date proposés ; comparez avec la photo.",
    "Certains champs sont illisibles ; complétez-les.",
    "Total des justificatifs approuvés",
    "Matériel",
    "Stationnement / transport",
    "Repas",
    "Hébergement",
    "Comptes, projets et tarifs sont gérés dans Werkbon.",
    "Texte lu sur la photo",
    "Vérifier le montant",
    "Cela peut prendre quelques secondes selon la netteté de la photo."
  ],
  "de": [
    "Meine Belege",
    "Foto hinzufügen und Betrag und Datum prüfen.",
    "Foto aufnehmen",
    "Foto auswählen",
    "Noch keine Belege",
    "Fotografiere den gesamten Beleg mit Datum und Gesamtbetrag.",
    "Beleg wird gelesen",
    "Betrag und Datum werden gesucht",
    "Belegdetails",
    "Angaben prüfen",
    "Mit dem Foto vergleichen und bestätigen.",
    "Gesamtbetrag (€)",
    "Belegdatum",
    "Ausgabenkategorie",
    "Projekt wählen",
    "Bestätigen und senden",
    "Später fertigstellen",
    "Beleg zur Genehmigung eingereicht.",
    "Offen",
    "Entwurf",
    "Genehmigung ausstehend",
    "Korrektur angefordert",
    "In Werkbon importiert",
    "Schließen",
    "Aktualisieren",
    "Abmelden",
    "Mein Konto",
    "Arbeitsbereich",
    "Team",
    "WhatsApp-Nachrichten und Einträge",
    "Erlaube Nachrichten zu Arbeitszeiten und Urlaub auf deinem Telefon.",
    "Neue Arbeitszeit",
    "Arbeitszeit bearbeiten",
    "Arbeitszeit abschließen",
    "Arbeitstag",
    "Nettoarbeitszeit",
    "Notiz (optional)",
    "Nur Beginn speichern",
    "Entwurf speichern",
    "Stunden zur Genehmigung eingereicht.",
    "Beginn gespeichert.",
    "Projekte wurden noch nicht synchronisiert.",
    "Ende muss nach Beginn liegen und Pause kürzer als Arbeitszeit sein. Nachtschichten auf Tage aufteilen.",
    "Endzeit vor dem Senden eingeben.",
    "Betrag und Datum sind Vorschläge; mit dem Foto vergleichen.",
    "Einige Felder waren nicht lesbar; manuell ergänzen.",
    "Summe genehmigter Belege",
    "Material",
    "Parken / Transport",
    "Essen",
    "Unterkunft",
    "Konten, Projekte und Tarife werden in Werkbon verwaltet.",
    "Text aus Foto",
    "Betrag prüfen",
    "Je nach Bildqualität kann dies einige Sekunden dauern."
  ],
  "bg": [
    "Моите разписки",
    "Добавете снимка и проверете сумата и датата.",
    "Направи снимка",
    "Избери снимка",
    "Няма разписки",
    "Снимайте цялата разписка, включително датата и общата сума.",
    "Разписката се чете",
    "Търсят се сума и дата",
    "Детайли на разписката",
    "Провери данните",
    "Сравнете със снимката и потвърдете.",
    "Обща сума (€)",
    "Дата на разписката",
    "Вид разход",
    "Избери проект",
    "Потвърди и изпрати",
    "Завърши по-късно",
    "Разписката е изпратена за одобрение.",
    "Отворен",
    "Чернова",
    "Очаква одобрение",
    "Поискана корекция",
    "Импортиран в Werkbon",
    "Затвори",
    "Обнови",
    "Изход",
    "Моят профил",
    "Работно пространство",
    "Екип",
    "WhatsApp известия и записи",
    "Разрешете съобщения за работно време и отпуск на телефона.",
    "Нов работен запис",
    "Редактирай записа",
    "Завърши записа",
    "Работен ден",
    "Нетно работно време",
    "Бележка (по избор)",
    "Запази само началото",
    "Запази чернова",
    "Часовете са изпратени за одобрение.",
    "Началото е запазено.",
    "Проектите още не са синхронизирани.",
    "Краят трябва да е след началото, а почивката по-кратка от работата. Разделете нощната смяна по дни.",
    "Въведете крайния час преди изпращане.",
    "Сумата и датата са предложения; сравнете със снимката.",
    "Някои полета не са прочетени; попълнете ги ръчно.",
    "Обща сума на одобрените разписки",
    "Материали",
    "Паркинг / транспорт",
    "Храна",
    "Настаняване",
    "Профилите, проектите и ставките се управляват в Werkbon.",
    "Текст от снимката",
    "Проверете сумата",
    "Може да отнеме няколко секунди според качеството на снимката."
  ]
};
for(const [language,values] of Object.entries(STAFF_EXTRA_ROWS)){
  if(values.length!==STAFF_EXTRA_KEYS.length)throw new Error('Missing employee translations: '+language);
  Object.assign(STAFF_COPY[language],Object.fromEntries(STAFF_EXTRA_KEYS.map((key,i)=>[key,values[i]])));
}
for(const [lang,label] of Object.entries({tr:'İptal edildi',nl:'Geannuleerd',ro:'Anulat',en:'Cancelled',fr:'Annulé',de:'Storniert',bg:'Отменено'})) STAFF_COPY[lang].cancelled=label;
function staffLocale(){const lang=(state.user?.preferredLanguage || (navigator.language||'tr').slice(0,2)).toLowerCase();return Object.hasOwn(STAFF_COPY,lang)?lang:'en';}
function st(key){return (STAFF_COPY[staffLocale()]||STAFF_COPY.en)[key]||STAFF_COPY.en[key]||key;}
function staffDate(iso,opts={day:'numeric',month:'short'}) {
  const language=staffLocale()==='tr'?'tr-TR':staffLocale();
  return new Intl.DateTimeFormat(language,{timeZone:'UTC',...opts}).format(new Date(iso+'T12:00:00Z'));
}
function staffMonth(date){return date.slice(0,7);}
function staffMonthFirst(value){return value.slice(0,7)+'-01';}
function staffMonthShift(value,delta){
  const d=new Date(staffMonthFirst(value)+'T12:00:00Z');
  d.setUTCMonth(d.getUTCMonth()+delta);
  return d.toISOString().slice(0,10);
}
// Gregorian computus; Easter Sunday. BE/NL holiday listings are informative only.
function staffEaster(year) {
  const a=year%19,b=Math.floor(year/100),c=year%100,d=Math.floor(b/4),e=b%4;
  const f=Math.floor((b+8)/25),g=Math.floor((b-f+1)/3),h=(19*a+b-d-g+15)%30;
  const i=Math.floor(c/4),k=c%4,l=(32+2*e+2*i-h-k+7)%7,m=Math.floor((a+11*h+22*l)/451);
  const month=Math.floor((h+l-7*m+114)/31),day=(h+l-7*m+114)%31+1;
  return String(year)+'-'+String(month).padStart(2,'0')+'-'+String(day).padStart(2,'0');
}
function staffHolidays(year){
  const result=new Map(),add=(iso,code,label)=>{
    const current=result.get(iso)||[];
    current.push({code,label});result.set(iso,current);
  };
  const date=(m,d)=>String(year)+'-'+String(m).padStart(2,'0')+'-'+String(d).padStart(2,'0');
  const easter=staffEaster(year);
  for(const [m,d,name] of [[1,1,'New Year'],[5,1,'Labour Day'],[7,21,'National Day'],[8,15,'Assumption'],[11,1,'All Saints'],[11,11,'Armistice'],[12,25,'Christmas']])add(date(m,d),'BE',name);
  add(addDays(easter,1),'BE','Easter Monday');add(addDays(easter,39),'BE','Ascension');add(addDays(easter,50),'BE','Whit Monday');
  for(const [m,d,name] of [[1,1,'New Year'],[4,27,'King\'s Day'],[5,5,'Liberation Day'],[12,25,'Christmas'],[12,26,'Boxing Day']])add(date(m,d),'NL',name);
  for(const [offset,name] of [[-2,'Good Friday'],[0,'Easter'],[1,'Easter Monday'],[39,'Ascension'],[49,'Whit Sunday'],[50,'Whit Monday']])add(addDays(easter,offset),'NL',name);
  // King’s Day moves to the preceding Saturday when 27 April falls on Sunday.
  if(new Date(date(4,27)+'T12:00:00Z').getUTCDay()===0){
    const sunday=result.get(date(4,27))||[];
    result.set(date(4,27),sunday.filter(x=>x.code!=='NL'));
    add(date(4,26),'NL',"King's Day");
  }
  return result;
}
function staffLeavesOn(day){
  return (state.calendar?.leaves||[]).filter(leave=>leave.userId===state.user.id&&leave.startDate<=day&&leave.endDate>=day);
}
function staffCalendarStatus(day,holidays){
  const records=(state.report?.records||[]).filter(r=>r.workDate===day&&staffRecordedWork(r));
  const leaves=staffLeavesOn(day);
  const off=(state.calendar?.absences||[]).includes(day);
  const weekend=[0,6].includes(new Date(day+'T12:00:00Z').getUTCDay());
  if(records.length)return 'worked';
  if((state.report?.records||[]).some(r=>r.workDate===day&&r.kind==='site'&&r.end&&['submitted','approved','imported'].includes(r.status))||
    (state.report?.unmapped||[]).some(r=>r.workDate===day&&r.status!=='cancelled'))return 'transferWaiting';
  if(leaves.some(leave=>leave.status==='approved'))return 'leave';
  if(leaves.some(leave=>leave.status==='submitted'))return 'pending';
  if(off)return 'off';
  if(holidays.length)return 'holiday';
  if(weekend)return 'weekend';
  return 'free';
}
// All three tabs use the same heading, period slot, stat grid and spacing.
const STAFF_LAYOUT_COPY={
  tr:['Ana menü','Önceki hafta','Sonraki hafta'],
  nl:['Hoofdmenu','Vorige week','Volgende week'],
  ro:['Meniu principal','Săptămâna precedentă','Săptămâna următoare'],
  en:['Main menu','Previous week','Next week'],
  fr:['Menu principal','Semaine précédente','Semaine suivante'],
  de:['Hauptmenü','Vorherige Woche','Nächste Woche'],
  bg:['Главно меню','Предишна седмица','Следваща седмица']
};
for(const [lang,copy] of Object.entries(STAFF_LAYOUT_COPY))
  Object.assign(STAFF_COPY[lang],{mainMenu:copy[0],prevWeek:copy[1],nextWeek:copy[2]});
function staffRangeLabel(start,end){
  return [start,end].filter(Boolean).map(d=>staffDate(d)).join(' – ');
}
function staffPageHeading(title,period){
  return el('div',{class:'staff-heading'},el('span',{class:'eyebrow'},'ADM TECHNICS'),
    el('h1',{},title),el('p',{class:'staff-period-label'},period));
}
function staffPeriodNav(label,prev,next,weekly=false){
  return el('div',{class:'staff-period staff-period-nav'},
    iconButton('back',st(weekly?'prevWeek':'prev'),prev),
    el('div',{class:'staff-period-center'},icon('calendar'),el('strong',{},label)),
    iconButton('chevron',st(weekly?'nextWeek':'next'),next));
}
function staffSummary(records){
  const valid=records.filter(staffRecordedWork);
  const tile=(key,value,symbol)=>el('div',{class:'stat staff-stat'},
    el('span',{class:'staff-stat-icon'},icon(symbol)),
    el('div',{class:'staff-stat-text'},el('p',{},st(key)),
      el('strong',{class:[...String(value)].length>15?'staff-value-compact':[...String(value)].length>10?'staff-value-wide':'',title:String(value)},value)));
  return el('div',{class:'stats-strip staff-stats'},
    tile('total',duration(valid.reduce((n,r)=>n+workMinutes(r),0)),'clock'),
    tile('earnings',staffEarnings(valid),'coins'));
}
// Compact site label comes from APK city/name; never change the real project identity.
// Remove repeated city at either end only, not a substring inside another word.
const STAFF_UNLINKED_CUSTOMER='__unlinked__';
function staffCustomerKey(p){return String(p.customerName||p.projectCustomerName||'').trim()||STAFF_UNLINKED_CUSTOMER;}
const PORTAL_APPROVED_COPY={
 tr:['Müşteri','Müşteri seç','Müşterisi tanımsız','Bu haftanın projeleri','İzni iptal et','Bu gün kayıt yok'],
 nl:['Klant','Kies klant','Klant onbekend','Projecten deze week','Verlof annuleren','Geen registratie voor deze dag'],
 ro:['Client','Alege clientul','Client necunoscut','Proiectele săptămânii','Anulează concediul','Nicio înregistrare în această zi'],
 en:['Customer','Choose customer','Unassigned customer','Projects this week','Cancel leave','No records for this day'],
 fr:['Client','Choisir un client','Client non défini','Projets de la semaine','Annuler le congé','Aucune donnée ce jour'],
 de:['Kunde','Kunde wählen','Kunde nicht zugeordnet','Projekte dieser Woche','Urlaub stornieren','Keine Einträge an diesem Tag'],
 bg:['Клиент','Избери клиент','Неуточнен клиент','Проекти тази седмица','Отмени отпуска','Няма записи за този ден']
};
for(const [lang,copy] of Object.entries(PORTAL_APPROVED_COPY))Object.assign(STAFF_COPY[lang],Object.fromEntries(['customerChoice','chooseCustomer','unlinkedCustomer','weekProjects','cancelLeave','emptyDay'].map((k,i)=>[k,copy[i]])));
function staffProjectTitle(r){
  let city=String(r.projectCity??r.city??'').trim();
  let name=String(r.projectName??r.name??'').trim();
  const customer=String(r.projectCustomerName??r.customerName??'').trim();
  // Old Gözen imports sometimes used the customer name as a city or prefix.
  const normCustomer=v=>v.normalize('NFKD').replace(/\p{M}/gu,'').toLowerCase().replace(/[^a-z0-9]/g,'');
  if(customer&&normCustomer(city)===normCustomer(customer))city='';
  if(customer){
    for(let i=0;i<3;i++){
      if(name.slice(0,customer.length).toLocaleLowerCase()===customer.toLocaleLowerCase()&&/^[\s·,/:–—-]/u.test(name.slice(customer.length)))name=name.slice(customer.length).replace(/^[\s·,/:–—-]+/u,'');
      else break;
    }
  }
  if(city&&name){
    const norm=s=>s.toLocaleLowerCase();
    const sep=/^[\s·,/:–—-]+|[\s·,/:–—-]+$/gu;
    const isSep=c=>!c||/[\s·,/:–—-]/u.test(c);
    // Repeated prefix/suffix occasionally occurs in old imported project names.
    for(let i=0;i<3;i++){
      if(norm(name)===norm(city)){name='';break;}
      if(norm(name.slice(0,city.length))===norm(city)&&isSep(name[city.length]))name=name.slice(city.length).replace(sep,'');
      else if(norm(name.slice(-city.length))===norm(city)&&isSep(name[name.length-city.length-1]))name=name.slice(0,-city.length).replace(sep,'');
      else break;
    }
  }
  return [city,name||(!city?customer:'')].filter(Boolean).join(' ')||st('project');
}
function staffProjectCustomer(r){
  return r.projectCustomerName||r.customerName||findProject(r.projectId)?.customerName||'';
}
const APK_ADJUSTED_COPY={tr:'Saatler güncellendi',nl:'Uren bijgewerkt',ro:'Ore actualizate',en:'Hours updated',fr:'Heures mises à jour',de:'Stunden aktualisiert',bg:'Часовете са обновени'};
function staffWorkBadge(r){
  const updated=APK_ADJUSTED_COPY[state.user?.language]||APK_ADJUSTED_COPY[state.user?.locale]||APK_ADJUSTED_COPY.tr;
  const awaitingApk=r.kind==='site'&&['approved','imported'].includes(r.status);
  return awaitingApk?badge('submitted',st('submitted')):badge(r.status,r.apkAdjusted&&r.status==='imported'?updated:undefined);
}
function staffDayHolidays(day){
  return staffHolidays(Number(day.slice(0,4))).get(day)||[];
}
const DAY_WORK_COPY={
 tr:['Aktarım bekliyor','Eski proje','Seçilen gün','Saat ekle','Fişlerim'],
 nl:['Overdracht in afwachting','Oud project','Geselecteerde dag','Uren toevoegen','Mijn bonnen'],
 ro:['Transfer în așteptare','Proiect vechi','Ziua selectată','Adaugă ore','Bonurile mele'],
 en:['Transfer pending','Previous project','Selected day','Add hours','My receipts'],
 fr:['Transfert en attente','Ancien projet','Jour sélectionné','Ajouter des heures','Mes reçus'],
 de:['Übertragung ausstehend','Früheres Projekt','Ausgewählter Tag','Stunden hinzufügen','Meine Belege'],
 bg:['Чака прехвърляне','Стар проект','Избран ден','Добави часове','Моите разписки']
};
for(const [lang,copy] of Object.entries(DAY_WORK_COPY))
  Object.assign(STAFF_COPY[lang],Object.fromEntries(['transferWaiting','historicalProject','selectedDay','dayAddWork','dayReceipts'].map((key,i)=>[key,copy[i]])));
function staffCalendarHours(value){
  const h=Math.floor(value/60),m=value%60;
  return m?h+':'+String(m).padStart(2,'0'):h+'h';
}
function staffProjectCard(rows){
  const r=rows[0];
  return el('section',{class:'card staff-project'},el('div',{class:'staff-project-heading'},
    el('span',{class:'entry-icon'},icon('folder')),
    el('div',{},el('h2',{},staffProjectTitle(r)),staffProjectCustomer(r)?el('p',{class:'card-subtitle'},staffProjectCustomer(r)):null)),
    staffSummary(rows));
}
function staffWorkDetails(r){
  return el('div',{class:'staff-work-details'},
    el('span',{class:'staff-time'},icon('clock'),r.start+' – '+(r.end||'…')),
    el('span',{class:'staff-break'},icon('coffee'),r.breakMinutes+' min'),
    el('strong',{class:'staff-duration'},duration(workMinutes(r))));
}

// Color order resets each Monday and follows first work date/start, not database ordering.
const STAFF_PROJECT_COLORS=[
 ['#e1f3de','#267347','#a8d7a2'],['#e3efff','#1d518f','#a5c9f5'],['#eee5fb','#684096','#ceb9eb'],
 ['#fff0cc','#805500','#e5c779'],['#dcf5f2','#176b65','#9bd7d1'],['#fbe3ed','#983b66','#e9b0c9'],['#e9edf7','#404e8b','#b8c5e7']
];
function staffWeekGroups(week){
  const end=addDays(week,6),rows=(state.report?.records||[]).filter(r=>r.workDate>=week&&r.workDate<=end&&!['cancelled','rejected'].includes(r.status)).sort((a,b)=>a.workDate.localeCompare(b.workDate)||a.start.localeCompare(b.start)||a.projectId.localeCompare(b.projectId));
  const groups=new Map();
  for(const r of rows){if(!groups.has(r.projectId))groups.set(r.projectId,[]);groups.get(r.projectId).push(r);}
  return groups;
}
function staffColor(week,projectId){
  const i=[...staffWeekGroups(week).keys()].indexOf(projectId);
  if(i<0)return null;
  if(i<STAFF_PROJECT_COLORS.length)return STAFF_PROJECT_COLORS[i];
  const h=(i*137.508)%360;
  return ['hsl('+h+' 65% 91%)','hsl('+h+' 70% 27%)','hsl('+h+' 45% 65%)'];
}
function staffApplyColor(node,color){
  if(!color)return;
  node.classList.add('project-colored');
  ['--project-bg','--project-ink','--project-border'].forEach((key,i)=>node.style.setProperty(key,color[i]));
}
function staffCalendar(main){
  const today=todayISO(),todayWeek=mondayOf(today);
  const month=state.date.slice(0,7),first=month+'-01';
  const week=month===today.slice(0,7)?todayWeek:mondayOf(state.date),end=addDays(week,6);
  const period=staffDate(first,{month:'long',year:'numeric'}),groups=staffWeekGroups(week);
  const selectedRows=[...groups.values()].flat();
  main.append(staffPageHeading(st('calendar'),staffRangeLabel(week,end)),
    staffPeriodNav(period,async()=>{state.date=staffMonthShift(first,-1);await refresh();},async()=>{state.date=staffMonthShift(first,1);await refresh();}),
    staffSummary(selectedRows));
  const box=el('section',{class:'card staff-calendar-card'}),grid=el('div',{class:'month-grid'});
  const firstDay=(new Date(first+'T12:00:00Z').getUTCDay()+6)%7;
  const daysInMonth=new Date(Number(month.slice(0,4)),Number(month.slice(5,7)),0).getDate();
  const labels=[['Mon','Pzt','Ma','Lu','Mo','Lun','Пн'],['Tue','Sal','Di','Ma','Di','Mar','Вт'],['Wed','Çar','Wo','Mi','Me','Mer','Ср'],['Thu','Per','Do','Jo','Do','Jeu','Чт'],['Fri','Cum','Vr','Vi','Fr','Ven','Пт'],['Sat','Cmt','Za','Sâ','Sa','Sam','Сб'],['Sun','Paz','Zo','Du','So','Dim','Нд']];
  const ix={en:0,tr:1,nl:2,ro:3,de:4,fr:5,bg:6}[staffLocale()]||0;
  for(const columns of labels)grid.append(el('span',{class:'calendar-weekday'},columns[ix]));
  const firstMonday=mondayOf(first),allHolidays=staffHolidays(Number(month.slice(0,4)));
  for(let offset=0;offset<Math.ceil((firstDay+daysInMonth)/7)*7;offset+=7){
    const rowWeek=addDays(firstMonday,offset);
    const row=el('div',{class:'calendar-week-row'+(rowWeek===todayWeek?' current-week':''),'data-week':rowWeek});
    const projectGroups=staffWeekGroups(rowWeek);
    for(let j=0;j<7;j++){
      const iso=addDays(rowWeek,j);
      if(iso.slice(0,7)!==month){row.append(el('span',{class:'calendar-blank'}));continue;}
      const holidays=allHolidays.get(iso)||[];
      const status=staffCalendarStatus(iso,holidays);
      const dayRows=[...projectGroups.values()].flat().filter(x=>x.workDate===iso);
      const hours=staffActualMinutes(dayRows),ids=[...new Set(dayRows.map(r=>r.projectId))];
      const cell=el('button',{type:'button',class:'calendar-day '+(status==='transferWaiting'?'pending':status)+(iso===today?' today-mark':''),
        'aria-label':[iso,st(status),hours?duration(hours):'',...holidays.map(h=>h.code+' '+h.label)].filter(Boolean).join(' · '),
        'aria-current':iso===today?'date':null,'data-date':iso,onClick:()=>staffDayDialog(iso,holidays)},
        el('strong',{class:'calendar-date-number'},Number(iso.slice(-2))),
        el('small',{class:'calendar-hours','aria-hidden':'true'},hours?staffCalendarHours(hours):''),
        el('span',{class:'country-marker'},...holidays.map(h=>el('b',{},h.code))));
      if(ids.length){
        const colors=ids.map(id=>staffColor(rowWeek,id));
        staffApplyColor(cell,colors[0]);
        if(colors.length>1){
          const stops=colors.flatMap((c,i)=>[c[0]+' '+(i*100/colors.length)+'%',c[0]+' '+((i+1)*100/colors.length)+'%']);
          cell.style.background='linear-gradient(135deg,'+stops.join(',')+')';
        }
      }
      row.append(cell);
    }
    grid.append(row);
  }
  box.append(grid);main.append(box);
  main.append(el('div',{class:'section-label staff-week-project-heading'},st('weekProjects'),el('small',{},staffRangeLabel(week,end))));
  if(!groups.size)main.append(empty(st('noHours'),st('selectDay'),'calendar'));
  for(const [id,items] of groups){
    const first=items[0],project=findProject(id),card=el('section',{class:'card staff-week-project'});
    const dot=el('span',{class:'staff-project-swatch','aria-hidden':'true'});
    staffApplyColor(dot,staffColor(week,id));
    const dates=items.map(r=>r.workDate).sort();
    const header=el('button',{type:'button',class:'staff-week-project-info','data-calendar-project':id,
      onClick:()=>staffCalendarProjectDialog(id,week)},dot,el('span',{class:'staff-week-project-copy'},
      el('strong',{},staffProjectTitle(first)),el('span',{class:'card-subtitle'},staffProjectCustomer(first)),
      el('span',{class:'inline-meta'},staffRangeLabel(dates[0],dates.at(-1))+' · '+duration(staffActualMinutes(items))+' · '+staffEarnings(items))),
      el('span',{class:'staff-week-project-arrow','aria-hidden':'true'},'›'));
    card.append(header);
    if((project?.signatureRequired??first.signatureRequired)===true)staffAppendSignControls(card,id,items,week,end);
    main.append(card);
  }
  if(state.calendar?.error)main.append(notice(state.calendar.error,'amber'));
}
function staffCalendarProjectDialog(projectId,week){
  const rows=staffWeekGroups(week).get(projectId)||[];
  if(!rows.length)return;
  showModal(staffProjectTitle(rows[0]),body=>{
    const customer=staffProjectCustomer(rows[0]);
    if(customer)body.append(el('p',{class:'card-subtitle'},customer));
    body.append(staffSummary(rows),el('div',{class:'section-label'},st('listDays')));
    for(const row of rows)body.append(el('article',{class:'entry staff-report-work','data-project-work-day':row.workDate},
      el('div',{class:'staff-report-day'},el('strong',{},staffDate(row.workDate)),staffWorkBadge(row)),staffWorkDetails(row)));
  },false,staffRangeLabel(week,addDays(week,6)));
}
function staffDayDialog(day,holidays=[]){
  showModal(staffDate(day,{day:'numeric',month:'long',weekday:'long'}),body=>{
    for(const holiday of holidays)body.append(notice(holiday.code+' · '+holiday.label));
    const rows=(state.report?.records||[]).filter(r=>r.workDate===day);
    const unmapped=(state.report?.unmapped||[]).filter(r=>r.workDate===day);
    if(unmapped.length)body.append(staffIntake(unmapped));
    if(rows.length)body.append(staffSummary(rows));else if(!unmapped.length)body.append(el('p',{class:'inline-meta'},st('emptyDay')));
    const groups=new Map();
    for(const r of rows){if(!groups.has(r.projectId))groups.set(r.projectId,[]);groups.get(r.projectId).push(r);}
    for(const [projectId,items] of groups){
      const first=items[0],project=findProject(projectId);
      const box=el('section',{class:'card staff-day-project'},el('div',{class:'staff-project-heading'},
        el('span',{class:'entry-icon'},icon('folder')),el('div',{},el('h2',{},staffProjectTitle(first)),
          staffProjectCustomer(first)?el('p',{class:'card-subtitle'},staffProjectCustomer(first)):null)));
      for(const r of items){
        const row=el('article',{class:'entry staff-work'},el('div',{class:'entry-head'},el('strong',{},staffDate(day)),staffWorkBadge(r)),staffWorkDetails(r));
        if(r.rejectionReason)row.append(notice(r.rejectionReason,'amber'));
        const original=r.sourceId?.startsWith('team:')?state.entries.find(e=>e.id===r.sourceId.slice(5)):null;
        if(r.kind==='site'&&['draft','rejected','submitted'].includes(r.status)){
          if(original)row.append(el('div',{class:'entry-actions staff-day-paired'},
            button(r.end?st('edit'):st('finishWork'),()=>entryDialog(original,day,false,true),'small','edit'),
            button(st(original.status==='submitted'?'withdrawWork':'delete'),()=>staffConfirmRemoval(day,original.status==='submitted'?'withdraw':'record',
              '/api/entries/'+encodeURIComponent(original.id),original.revision),'small danger','close')));
        }else if(original&&['approved','imported'].includes(original.status)){
          const back=()=>staffDayDialog(day,staffDayHolidays(day));
          staffCorrectionControls(row,'work',original,back,back);
        }
        box.append(row);
      }
      if(items.some(row=>row.status!=='cancelled')){
        staffAppendSignControls(box,projectId,items.map(r=>({...r,signatureRequired:project?.signatureRequired??r.signatureRequired})),day,day,
          ()=>staffDayDialog(day,staffDayHolidays(day)));
      }
      body.append(box);
    }
    const leaves=staffLeavesOn(day).filter(leave=>['submitted','approved','rejected'].includes(leave.status));
    const activeLeave=leaves.some(leave=>leave.status!=='rejected');
    for(const leave of leaves){
      const card=el('section',{class:'card staff-day-leave','data-leave-id':leave.id},
        el('div',{class:'entry-head'},el('strong',{},st(({leave:'annual',off:'personal'})[leave.kind]||leave.kind)),
          badge(leave.status,leave.status==='rejected'?st('leaveDeclined'):null)),
        el('p',{},staffRangeLabel(leave.startDate,leave.endDate)),leave.note?el('p',{},leave.note):null,
        leave.status!=='submitted'&&leave.decisionNote
          ?el('div',{class:'staff-leave-decision-note'},el('strong',{},st('leaveDecisionNote')),el('p',{},leave.decisionNote)):null);
      card.append(el('div',{class:'entry-actions staff-day-paired'},button(st('edit'),()=>staffLeaveDialog(leave,day),'small','edit'),
        button(st('cancelLeave'),()=>staffConfirmRemoval(day,'leave',
          '/api/leave/'+encodeURIComponent(leave.id),leave.revision),'small danger','close')));
      body.append(card);
    }
    const receipts=ownDayReceipts(day);
    const receiptSummary=el('section',{class:'card staff-day-receipts'},
      receipts.length?el('ul',{class:'staff-day-receipt-list'},receipts.map(receipt=>{
        const project=findProject(receipt.projectId)||receipt;
        const label=[staffProjectTitle(project),st(receipt.status||(receipt.confirmed?'submitted':'draft'))].filter(Boolean).join(' · ');
        return el('li',{'data-receipt-id':receipt.id},el('div',{},
          el('strong',{},receipt.category||st('receiptDetail')),el('small',{},label)),
          el('strong',{},Number.isFinite(receipt.amount)?money(receipt.amount):'—'));
      })):el('p',{class:'inline-meta'},st('receiptEmpty')),
      button(st('receipts'),()=>staffDayReceipts(day),'full staff-day-receipt-button','receipt'));
    body.append(el('h3',{class:'section-label staff-day-receipt-heading'},st('receipts')),receiptSummary);
    const off=(state.calendar?.absences||[]).includes(day);
    const actions=el('div',{class:'stack staff-day-main-actions'});
    const add=button(st('addHours'),()=>entryDialog(null,day,false,true),'primary full staff-day-work-button','plus');
    add.disabled=activeLeave||off||day>todayISO();actions.append(add);
    if(!rows.some(r=>r.status!=='cancelled')&&!unmapped.some(r=>r.status!=='cancelled')&&!activeLeave&&day<=todayISO())actions.append(button(off?st('undoOff'):st('markOff'),async()=>{
      await api(off?'/api/absence/'+day:'/api/absence',off?'DELETE':'POST',off?{}:{workDate:day});
      closeModal();await refresh();
    },'full','calendar'));
    if(!activeLeave)actions.append(button(st('requestLeave'),()=>staffLeaveDialog(null,day),'full','calendar'));
    body.append(actions);
  });
}
const SHEET_COPY={
  tr:['Önce müşteri seç','Çalışma notu','Kaydı sil','Onaylı veya aktarılmış kayıtlar için yöneticiye düzeltme ya da iptal talebi gönderilir.','Talep gönder','Yalnız seçilen proje ve tarih aralığı imzalanır.','Çalışma özeti','İmza ekranına geç'],
  nl:['Kies eerst een klant','Werknotitie','Registratie verwijderen','De beheerder ontvangt een wijzigings- of annuleringsverzoek voor goedgekeurde of overgezette registraties.','Verzoek versturen','Alleen het gekozen project en datumbereik worden ondertekend.','Werkoverzicht','Verder naar ondertekenen'],
  ro:['Alege mai întâi clientul','Notă de lucru','Șterge înregistrarea','Administratorul primește o cerere de corectare sau anulare pentru înregistrările aprobate ori transferate.','Trimite cererea','Se semnează doar proiectul și intervalul selectat.','Rezumatul lucrării','Continuă la semnare'],
  en:['Choose a customer first','Work note','Delete entry','For approved or imported entries, a correction or cancellation request goes to the manager.','Send request','Only the selected project and date range will be signed.','Work summary','Continue to signing'],
  fr:['Choisissez d’abord un client','Note de travail','Supprimer la saisie','Pour une saisie approuvée ou transférée, une demande de correction ou d’annulation est envoyée au responsable.','Envoyer la demande','Seuls le projet et la période sélectionnés seront signés.','Récapitulatif du travail','Passer à la signature'],
  de:['Zuerst einen Kunden auswählen','Arbeitsnotiz','Eintrag löschen','Für genehmigte oder übernommene Einträge erhält die Leitung einen Korrektur- oder Stornierungsantrag.','Antrag senden','Unterschrieben werden nur das gewählte Projekt und der Zeitraum.','Arbeitsübersicht','Weiter zur Unterschrift'],
  bg:['Първо изберете клиент','Бележка за работата','Изтриване на записа','За одобрените или прехвърлените записи се изпраща искане за корекция или отмяна до ръководителя.','Изпрати искането','Подписват се само избраният проект и период.','Обобщение на работата','Продължи към подписване'],
};
for(const [lang,copy] of Object.entries(SHEET_COPY))Object.assign(STAFF_COPY[lang],Object.fromEntries(
  ['chooseCustomerFirst','workNote','deleteEntry','lockedRequestHint','sendRequest','signSelection','workSummary','signContinue'].map((key,i)=>[key,copy[i]])));
for(const [lang,[withdrawWork,withdrawConfirm]] of Object.entries({
  tr:['Kaydı geri çek','Bu çalışma kaydı onay sırasından çıkarılsın mı?'],
  nl:['Registratie intrekken','Deze urenregistratie uit de goedkeuringslijst halen?'],
  ro:['Retrage înregistrarea','Retragi această înregistrare din lista de aprobare?'],
  en:['Withdraw entry','Remove this work entry from the approval queue?'],
  fr:['Retirer la saisie','Retirer cette saisie de la liste des approbations ?'],
  de:['Eintrag zurückziehen','Diesen Eintrag aus der Genehmigungsliste entfernen?'],
  bg:['Оттегли записа','Да се премахне ли този запис от списъка за одобрение?'],
}))Object.assign(STAFF_COPY[lang],{withdrawWork,withdrawConfirm});
const staffSheetDate=day=>day?staffDate(day,{weekday:'long',day:'numeric',month:'long'}):'';
const CORRECTION_COPY={
  tr:['Düzeltme talebi','Talep açıklaması','Talep bekliyor','Talep incelendi','Talep reddedildi','İptal talebi'],
  nl:['Correctieverzoek','Reden voor het verzoek','Verzoek in behandeling','Verzoek beoordeeld','Verzoek afgewezen','Annuleringsverzoek'],
  ro:['Cerere de corectare','Motivul cererii','Cerere în așteptare','Cerere analizată','Cerere respinsă','Cerere de anulare'],
  en:['Correction request','Reason for the request','Request pending','Request reviewed','Request declined','Cancellation request'],
  fr:['Demande de correction','Motif de la demande','Demande en attente','Demande examinée','Demande refusée','Demande d’annulation'],
  de:['Korrekturantrag','Grund des Antrags','Antrag ausstehend','Antrag geprüft','Antrag abgelehnt','Stornierungsantrag'],
  bg:['Искане за корекция','Причина за искането','Искането се обработва','Искането е прегледано','Искането е отхвърлено','Искане за отмяна'],
};
function staffCorrectionControls(container,type,record,onBack,onSaved){
  const [title,reasonLabel,pending,reviewed,declined,cancelLabel]=CORRECTION_COPY[staffLocale()]||CORRECTION_COPY.en;
  const request=(state.staffCorrections||[]).find(item=>item.targetType===type&&item.targetId===record.id&&item.targetRevision===record.revision);
  if(request){
    container.append(notice([({pending,reviewed,declined})[request.state],request.decisionNote].filter(Boolean).join(' · ')));
    return;
  }
  container.append(el('div',{class:'entry-actions'},button(title,()=>showModal(title,body=>{
    const choice=field(title,'action','select','edit',{wide:true,options:[{value:'edit',label:title},{value:'cancel',label:cancelLabel}]});
    const reason=field(reasonLabel,'reason','textarea','',{required:true,wide:true,attrs:{maxlength:500}});
    const error=el('div',{class:'modal-form-error'}),send=el('button',{class:'button primary',type:'submit'},icon('check'),st('sendRequest'));
    const form=el('form',{},notice(st('lockedRequestHint'),'amber'),
      el('div',{class:'form-grid'},choice.wrap,reason.wrap),error,
      el('div',{class:'modal-actions'},button(st('cancel'),onBack),send));
    form.addEventListener('submit',async e=>{
      e.preventDefault();
      if(send.disabled||!form.reportValidity()||!reason.input.value.trim())return;
      send.disabled=true;
      try{
        await api('/api/correction-requests','POST',{targetType:type,targetId:record.id,revision:record.revision,
          action:choice.input.value,reason:reason.input.value.trim()});
        closeModal();await refresh();onSaved();
      }catch(err){formError(error,err);}finally{send.disabled=false;}
    });
    body.append(form);
  },false,staffSheetDate(type==='work'?record.workDate:record.receiptDate||record.createdAt?.slice(0,10))),'small','edit')));
}
function staffConfirmRemoval(day,kind,path,revision,returnToDay=()=>staffDayDialog(day,staffDayHolidays(day))){
  const leave=kind==='leave';
  const withdraw=kind==='withdraw';
  showModal(st(leave?'cancelLeave':withdraw?'withdrawWork':'deleteEntry'),body=>{
    body.append(notice(st(withdraw?'withdrawConfirm':'deleteConfirm'),'amber'),el('div',{class:'modal-actions'},
      button(st('cancel'),returnToDay),
      button(st('confirm'),async()=>{
        await api(path,'DELETE',{revision});
        closeModal();await refresh();returnToDay();
      },'danger','close')));
  },false,staffSheetDate(day));
}
function staffDayReceiptPreview(receipt,day){
  const back=()=>staffDayReceipts(day);
  showModal(st('receiptDetail'),body=>{
    const photo=el('img',{class:'receipt-preview',src:'/api/receipts/'+encodeURIComponent(receipt.id)+'/image?original=1',alt:st('receiptDetail')});
    photo.addEventListener('error',()=>photo.replaceWith(notice(st('receiptPhotoUnavailable'),'amber')),{once:true});
    body.append(photo);
    if(['approved','imported'].includes(receipt.status))staffCorrectionControls(body,'receipt',receipt,
      ()=>staffDayReceiptPreview(receipt,day),()=>staffDayReceiptPreview(receipt,day));
    body.append(el('div',{class:'modal-actions'},button(st('backToReceipts'),back,'','back')));
  },false,staffSheetDate(day));
}
function staffDayReceipts(day){
  const back=()=>staffDayReceipts(day);
  const receipts=ownDayReceipts(day);
  showModal(st('receipts'),body=>{
    const list=el('div',{class:'stack staff-receipt-list'});
    for(const receipt of receipts){
      const editable=!['approved','imported','cancelled'].includes(receipt.status);
      const canDelete=receipt.status==='draft'&&!receipt.confirmed&&!state.entries.some(entry=>entry.receiptIds?.includes(receipt.id));
      const actions=el('div',{class:'staff-receipt-actions'},
        button(st('view'),()=>staffDayReceiptPreview(receipt,day),'small','photo'),
        editable?button(st('edit'),()=>receiptDialog(receipt,false,day),'small','edit'):null,
        canDelete?button(st('delete'),()=>staffConfirmRemoval(day,'record',
          '/api/receipts/'+encodeURIComponent(receipt.id),receipt.revision,back),'small danger','close'):null);
      list.append(el('article',{class:'card card-pad staff-receipt-row','data-receipt-id':receipt.id},
        el('div',{class:'staff-project-heading'},el('span',{class:'entry-icon'},icon('receipt')),
          el('div',{},el('h3',{},receipt.category||st('receiptDetail')),
            el('p',{class:'card-subtitle'},staffProjectTitle(findProject(receipt.projectId)||receipt))),
          el('strong',{class:'staff-receipt-value'},Number.isFinite(receipt.amount)?money(receipt.amount):'—')),
        badge(receipt.status||(receipt.confirmed?'submitted':'draft')),actions));
    }
    if(!receipts.length)list.append(el('p',{class:'inline-meta'},st('receiptEmpty')));
    const photoOptions=el('div',{class:'upload-actions staff-receipt-actions',hidden:true},
      button(st('cameraPhoto'),()=>chooseReceipt(true,day),'primary','camera'),
      button(st('choosePhoto'),()=>chooseReceipt(false,day),'','photo'));
    const add=button(st('addReceipt'),()=>{
      photoOptions.hidden=!photoOptions.hidden;
      add.setAttribute('aria-expanded',String(!photoOptions.hidden));
    },'primary full staff-day-receipt-add','plus');
    add.setAttribute('aria-expanded','false');
    body.append(list,add,photoOptions,el('div',{class:'modal-actions'},
      button(st('backToDay'),()=>staffDayDialog(day,staffDayHolidays(day)),'','back')));
  },false,staffSheetDate(day));
}
for(const [lang,[addReceipt,editReceipt,backToDay,backToReceipts,receiptPhotoUnavailable]] of Object.entries({
  tr:['Fiş ekle','Fişi düzenle','Güne dön','Fişlere dön','Fiş fotoğrafı yüklenemedi.'],
  nl:['Bon toevoegen','Bon bewerken','Terug naar de dag','Terug naar de bonnen','Bonfoto kon niet worden geladen.'],
  ro:['Adaugă bon','Editează bonul','Înapoi la zi','Înapoi la bonuri','Fotografia bonului nu a putut fi încărcată.'],
  en:['Add receipt','Edit receipt','Back to day','Back to receipts','The receipt photo could not be loaded.'],
  fr:['Ajouter un reçu','Modifier le reçu','Revenir au jour','Revenir aux reçus','Impossible de charger la photo du reçu.'],
  de:['Beleg hinzufügen','Beleg bearbeiten','Zurück zum Tag','Zurück zu den Belegen','Das Belegfoto konnte nicht geladen werden.'],
  bg:['Добави разписка','Редактирай разписката','Към деня','Към разписките','Снимката на разписката не може да се зареди.'],
})) Object.assign(STAFF_COPY[lang],{addReceipt,editReceipt,backToDay,backToReceipts,receiptPhotoUnavailable});
for(const [lang,receiptPhoto] of Object.entries({tr:'Fiş fotoğrafı',nl:'Bonfoto',ro:'Fotografia bonului',en:'Receipt photo',
  fr:'Photo du reçu',de:'Belegfoto',bg:'Снимка на разписката'})) STAFF_COPY[lang].receiptPhoto=receiptPhoto;
for(const [lang,label] of Object.entries({tr:'Saatlik ücret',nl:'Uurloon',ro:'Tarif orar',en:'Hourly rate',
  fr:'Taux horaire',de:'Stundenlohn',bg:'Почасова ставка'}))STAFF_COPY[lang].ownHourlyRate=label;
for(const [lang,[profileDefaultShift,profileCustomers,profileAvailable,profileUnavailable]] of Object.entries({
  tr:['Varsayılan çalışma','Erişilebilir müşteriler','Açık','Kapalı'],
  nl:['Standaard werktijden','Beschikbare klanten','Beschikbaar','Niet beschikbaar'],
  ro:['Program de lucru implicit','Clienți disponibili','Disponibil','Indisponibil'],
  en:['Default working hours','Available customers','Available','Unavailable'],
  fr:['Horaires par défaut','Clients accessibles','Disponible','Indisponible'],
  de:['Standardarbeitszeit','Verfügbare Kunden','Verfügbar','Nicht verfügbar'],
  bg:['Работно време по подразбиране','Достъпни клиенти','Наличен','Недостъпен'],
})) Object.assign(STAFF_COPY[lang],{profileDefaultShift,profileCustomers,profileAvailable,profileUnavailable});
for(const [lang,[leaveDeclined,leaveDecisionNote]] of Object.entries({
  tr:['Reddedildi','Yönetici açıklaması'],nl:['Afgewezen','Toelichting van de beheerder'],
  ro:['Respinsă','Nota administratorului'],en:['Declined','Manager’s note'],
  fr:['Refusée','Note du responsable'],de:['Abgelehnt','Hinweis der Leitung'],
  bg:['Отхвърлена','Бележка от ръководителя'],
})) Object.assign(STAFF_COPY[lang],{leaveDeclined,leaveDecisionNote});
for(const [lang,editLeave] of Object.entries({tr:'İzni düzenle',nl:'Verlof bewerken',ro:'Editează concediul',
  en:'Edit leave',fr:'Modifier le congé',de:'Urlaub bearbeiten',bg:'Редактиране на отпуска'})) STAFF_COPY[lang].editLeave=editLeave;
function staffLeaveDialog(leave=null,day=state.date){
  showModal(st(leave?'editLeave':'requestLeave'),body=>{
    const f=el('form',{}),error=el('div',{class:'modal-form-error'});
    const start=field(st('leaveStart'),'start','date',leave?.startDate||day,{required:true});
    const end=field(st('leaveEnd'),'end','date',leave?.endDate||day,{required:true});
    const kind=field(st('leaveType'),'kind','select',leave?.kind||'leave',{wide:true,options:[['leave','annual'],['sick','sick'],['off','personal'],['other','other']].map(([value,label])=>({value,label:st(label)}))});
    const note=field(st('optionalNote'),'note','textarea',leave?.note||'',{wide:true});
    const save=el('button',{class:'button primary',type:'submit'},icon('check'),st('save'));
    f.append(el('div',{class:'form-grid'},kind.wrap,start.wrap,end.wrap,note.wrap),error,
      el('div',{class:'modal-actions'},button(st('cancel'),()=>staffDayDialog(day,staffDayHolidays(day)),'','back'),save,
        leave?button(st('cancelLeave'),()=>staffConfirmRemoval(day,'leave',
          '/api/leave/'+encodeURIComponent(leave.id),leave.revision),'danger','close'):null));
    f.addEventListener('submit',async e=>{
      e.preventDefault();if(!f.reportValidity())return;
      save.disabled=true;
      try{
        const payload={clientId:leave?.clientId||newClientId(),startDate:start.input.value,endDate:end.input.value,
          kind:kind.input.value,note:note.input.value,revision:leave?.revision||null};
        await api(leave?'/api/leave/'+encodeURIComponent(leave.id):'/api/leave',leave?'PUT':'POST',payload);
        closeModal();await refresh();toast(st('leaveWait'));staffDayDialog(day,staffDayHolidays(day));
      }catch(err){formError(error,err);}finally{save.disabled=false;}
    });
    body.append(f);
  },false,staffSheetDate(day));
}
function staffEarnings(rows){
  rows=rows.filter(staffRecordedWork);
  if(rows.some(r=>!Number.isSafeInteger(r.earnedCents)))return '—';
  return money(rows.reduce((n,r)=>n+r.earnedCents,0)/100);
}
const intakeCopy={
  tr:['WhatsApp kayıtları','Bitiş bekleniyor','Proje eşleştirmesi bekleniyor'],
  nl:['WhatsApp-registraties','Wacht op eindtijd','Wacht op projectkoppeling'],
  ro:['Înregistrări WhatsApp','Așteaptă ora de sfârșit','Așteaptă proiectul'],
  en:['WhatsApp records','Awaiting finish time','Awaiting project matching'],
  fr:['Heures WhatsApp','Fin en attente','Projet en attente'],
  de:['WhatsApp-Zeiten','Endzeit fehlt','Projektzuordnung offen'],
  bg:['WhatsApp записи','Чака краен час','Чака проект']
};
function staffIntake(rows){
  const copy=intakeCopy[staffLocale()]||intakeCopy.en;
  return el('section',{class:'card card-pad'},el('h2',{},copy[0]),...rows.map(r=>
    el('article',{class:'entry'},el('div',{class:'entry-head'},el('strong',{},staffDate(r.workDate)+' · '+r.city+' · '+r.company),
      el('span',{class:'badge'},r.status==='cancelled'?st('cancelled'):r.status==='open'?copy[1]:copy[2])),
      el('p',{},r.start+' – '+(r.end||'…')+' · '+r.breakMinutes+' min'),
      r.decisionNote?notice(r.decisionNote,'amber'):null)));
}
// Client signature is separate from internal manager review. Show the exact, wage-free server preview.
const CLIENT_SIGN_COPY={
  tr:['Werkbon imzalat','Önce bu projenin eksik veya iade edilen saatlerini tamamla.','Yetkili bu ekrandaki saatleri onaylar. İmzayı kaydetmek tamamlanmış taslakları da gönderir.','İmzala ve gönder'],
  nl:['Werkbon ondertekenen','Vul eerst de ontbrekende of teruggestuurde uren in.','De opdrachtgever bevestigt de getoonde uren. Opslaan verstuurt ook de voltooide concepten.','Ondertekenen en verzenden'],
  ro:['Semnează fișa de lucru','Completează întâi orele lipsă sau returnate.','Responsabilul confirmă orele afișate. Salvarea trimite și ciornele complete.','Semnează și trimite'],
  en:['Sign work sheet','Complete the missing or returned hours first.','The site supervisor confirms the hours shown. Saving also submits completed drafts.','Sign and submit'],
  fr:['Signer le bon de travail','Complétez d’abord les heures manquantes ou retournées.','Le responsable confirme les heures affichées. L’enregistrement envoie aussi les brouillons complets.','Signer et envoyer'],
  de:['Arbeitsnachweis unterschreiben','Ergänze zuerst fehlende oder zurückgesandte Stunden.','Die verantwortliche Person bestätigt die angezeigten Stunden. Speichern sendet auch fertige Entwürfe.','Unterschreiben und senden'],
  bg:['Подпиши работния отчет','Първо попълни липсващите или върнатите часове.','Отговорникът потвърждава показаните часове. Записването изпраща и завършените чернови.','Подпиши и изпрати']
};
for(const [lang,copy] of Object.entries(CLIENT_SIGN_COPY))
  Object.assign(STAFF_COPY[lang],{sign:copy[0],pendingSignature:copy[1],signatureHelp:copy[2],signAndSend:copy[3]});
const CUSTOMER_SIGNATURE_COPY={
  tr:['İmza bekliyor','İmza isteğe bağlı','İmza tercihi henüz tanımlanmadı'],
  nl:['Handtekening ontbreekt','Handtekening optioneel','Handtekeningvoorkeur nog niet ingesteld'],
  ro:['Semnătură necesară','Semnătură opțională','Preferința de semnare nu este configurată'],
  en:['Signature required','Signature optional','Signature preference not configured'],
  fr:['Signature requise','Signature facultative','Préférence de signature non configurée'],
  de:['Unterschrift erforderlich','Unterschrift optional','Unterschriftseinstellung fehlt'],
  bg:['Необходим е подпис','Подпис по избор','Настройката за подпис липсва']
};
for(const [lang,copy] of Object.entries(CUSTOMER_SIGNATURE_COPY))
  Object.assign(STAFF_COPY[lang],{signatureRequired:copy[0],signatureOptional:copy[1],signatureUnknown:copy[2]});
const PERIOD_SIGN_COPY={
 tr:['İmza dönemi','Başlangıç tarihi','Bitiş tarihi','Saatleri göster','En fazla 31 gün seç; gelecekteki günleri seçemezsin.','İmzalanan saatler','İmza geçmişi','Önceki imza','İmza kapsamı eksik','Tüm tamamlanmış saatler imzalı','İmza alanına imza çiz','İmzalayan kişinin adını gir'],
 nl:['Ondertekenperiode','Begindatum','Einddatum','Toon uren','Kies maximaal 31 dagen, geen toekomstige dagen.','Ondertekende uren','Handtekeninggeschiedenis','Eerdere handtekening','Niet alle uren ondertekend','Alle voltooide uren ondertekend','Zet de handtekening in het vak','Vul de naam van de ondertekenaar in'],
 ro:['Perioada de semnare','Data de început','Data de sfârșit','Afișează orele','Alege cel mult 31 de zile, fără zile viitoare.','Ore semnate','Istoricul semnăturilor','Semnătură anterioară','Ore nesemnate','Toate orele finalizate sunt semnate','Desenează semnătura în câmp','Introdu numele semnatarului'],
 en:['Signature period','Start date','End date','Show hours','Choose up to 31 days, not in the future.','Signed hours','Signature history','Previous signature','Some hours unsigned','All completed hours signed','Draw the signature in the pad','Enter the signer’s name'],
 fr:['Période à signer','Date de début','Date de fin','Afficher les heures','Choisissez au plus 31 jours, sans dates futures.','Heures signées','Historique des signatures','Signature précédente','Heures non signées','Toutes les heures terminées sont signées','Tracez la signature dans le cadre','Saisissez le nom du signataire'],
 de:['Unterschriftszeitraum','Startdatum','Enddatum','Stunden anzeigen','Maximal 31 Tage, keine zukünftigen Tage.','Unterschriebene Stunden','Unterschriftenverlauf','Frühere Unterschrift','Nicht alle Stunden unterschrieben','Alle abgeschlossenen Stunden unterschrieben','Unterschrift im Feld zeichnen','Name der unterzeichnenden Person eingeben'],
 bg:['Период за подпис','Начална дата','Крайна дата','Покажи часовете','Избери до 31 дни, без бъдещи дати.','Подписани часове','История на подписите','Предишен подпис','Неподписани часове','Всички завършени часове са подписани','Начертай подписа в полето','Въведи името на подписващия']
};
const periodSignKeys=['signPeriod','signStart','signEnd','signPreview','signRangeHint','signedHours','signHistory','oldSignature','partialSignature','fullSignature','drawSignature','signerRequired'];
for(const [lang,copy] of Object.entries(PERIOD_SIGN_COPY))
  Object.assign(STAFF_COPY[lang],Object.fromEntries(periodSignKeys.map((k,i)=>[k,copy[i]])));
function staffSignable(row){
  return !!row.end&&['draft','submitted','approved','imported'].includes(row.status)&&row.workDate<=todayISO()&&workMinutes(row)>0;
}
function staffSignatureRowKey(row){
  return JSON.stringify([row.workDate,row.start,row.end,Number(row.breakMinutes)]);
}
// Each valid period covers its exact multiset. Overlapping signatures do not
// double-count a shift; take the maximum multiplicity across covering records.
function staffSignatureCoverage(projectId,items){
  const valid=new Map(),add=rows=>{
    const counts=new Map();
    for(const row of rows){const key=staffSignatureRowKey(row);counts.set(key,(counts.get(key)||0)+1);}
    for(const [key,n] of counts)valid.set(key,Math.max(n,valid.get(key)||0));
  };
  const periods=(state.periodSignatures||[]).filter(s=>s.projectId===projectId&&s.valid&&!s.superseded);
  for(const s of periods)add(s.workRows||[]);
  const all=state.report?.records||[];
  // A valid legacy weekly digest still proves those exact completed rows.
  for(const s of (state.signatures||[]).filter(s=>s.projectId===projectId&&s.valid)){
    const end=addDays(s.weekStart,6);
    const rows=all.filter(r=>r.projectId===projectId&&r.workDate>=s.weekStart&&r.workDate<=end&&r.status!=='cancelled');
    if(rows.length&&rows.every(staffSignable))add(rows);
  }
  const unsigned=[],signed=[];
  for(const row of items.filter(staffSignable)){
    const key=staffSignatureRowKey(row),count=valid.get(key)||0;
    if(count){valid.set(key,count-1);signed.push(row);}else unsigned.push(row);
  }
  return {signed,unsigned};
}
function staffAppendSignControls(box,projectId,items,start,end,onBack=closeModal){
  const rows=items.filter(r=>r.status!=='cancelled');
  const {signed,unsigned}=staffSignatureCoverage(projectId,rows);
  const completed=rows.filter(staffSignable),required=findProject(projectId)?.signatureRequired??rows[0]?.signatureRequired;
  const signedMinutes=signed.reduce((n,r)=>n+workMinutes(r),0),totalMinutes=completed.reduce((n,r)=>n+workMinutes(r),0);
  const full=completed.length>0&&unsigned.length===0&&rows.length===completed.length;
  const status=full?st('fullSignature'):required===true?(signed.length?st('partialSignature'):st('signatureRequired')):st(required===false?'signatureOptional':'signatureUnknown');
  box.append(el('div',{class:'staff-sign-coverage'},notice(status,full?'green':required===true?'amber':''),
    el('div',{class:'computed-total'},el('span',{},st('signedHours')),el('strong',{},duration(signedMinutes)+' / '+duration(totalMinutes)))));
  const historical=(state.periodSignatures||[]).filter(s=>s.projectId===projectId&&s.startDate<=end&&s.endDate>=start);
  const legacy=(state.signatures||[]).filter(s=>s.projectId===projectId&&s.weekStart<=end&&addDays(s.weekStart,6)>=start);
  if(historical.length||legacy.length){
    const history=el('details',{class:'staff-sign-history'},el('summary',{},st('signHistory')+' ('+(historical.length+legacy.length)+')'));
    for(const s of historical)history.append(el('div',{class:'staff-sign-history-row'},
      el('strong',{},staffRangeLabel(s.startDate,s.endDate)),el('span',{},s.signerName),
      el('span',{class:'status '+(s.valid?'green':'neutral')},s.superseded?st('oldSignature'):s.valid?st('signed'):st('signatureInvalid'))));
    for(const s of legacy)history.append(el('div',{class:'staff-sign-history-row'},
      el('strong',{},staffRangeLabel(s.weekStart,addDays(s.weekStart,6))),el('span',{},s.signerName),
      el('span',{class:'status '+(s.valid?'green':'neutral')},s.valid?st('signed'):st('signatureInvalid'))));
    box.append(history);
  }
  const candidates=(unsigned.length?unsigned:completed).map(r=>r.workDate).sort();
  const first=candidates[0]||start,last=candidates.at(-1)||start;
  const sign=button(st('sign'),()=>staffSignRangeDialog(projectId,staffProjectTitle(items[0]),first,last,onBack),required===true&&!full?'primary full':'full','edit');
  sign.classList.add('staff-sign-trigger');sign.disabled=!completed.length;
  if(required===true){
    box.append(sign);
    if(!completed.length)box.append(el('p',{class:'inline-meta'},st('pendingSignature')));
  }
}
function staffSignRangeDialog(projectId,title,first,last,onBack){
  showModal(st('sign'),(body,modal)=>{
    const today=todayISO();
    const start=field(st('signStart'),'signatureStart','date',first,{required:true,attrs:{min:'2000-01-01',max:today}});
    const end=field(st('signEnd'),'signatureEnd','date',last,{required:true,attrs:{min:first,max:today}});
    const summary=el('section',{class:'card card-pad staff-sign-range-summary','aria-live':'polite'});
    const validSelection=()=>start.input.validity.valid&&end.input.validity.valid&&start.input.value<=end.input.value&&
      Date.parse(end.input.value)-Date.parse(start.input.value)<31*86400000;
    const updateSummary=()=>{
      const a=start.input.value,b=end.input.value;
      summary.hidden=!validSelection();
      if(summary.hidden)return;
      const rows=(state.report?.records||[]).filter(row=>row.projectId===projectId&&row.workDate>=a&&row.workDate<=b&&staffSignable(row))
        .sort((left,right)=>left.workDate.localeCompare(right.workDate)||left.start.localeCompare(right.start));
      const total=rows.reduce((sum,row)=>sum+workMinutes(row),0);
      summary.replaceChildren(el('h3',{},st('workSummary')),
        ...rows.map(row=>el('div',{class:'staff-sign-range-row'},el('span',{},staffDate(row.workDate,{day:'numeric',month:'short'})),
          el('strong',{},row.start+' – '+row.end+' · '+duration(workMinutes(row))))),
        rows.length?el('div',{class:'staff-sign-range-row'},el('span',{},st('total')),el('strong',{},duration(total))):
          el('p',{class:'inline-meta'},st('noHours')));
    };
    start.input.addEventListener('change',()=>{
      end.input.min=start.input.value;
      if(end.input.value<start.input.value)end.input.value=start.input.value;
      updateSummary();
    });
    end.input.addEventListener('change',updateSummary);
    updateSummary();
    const error=el('div',{class:'modal-form-error','aria-live':'polite'});
    const next=button(st('signContinue'),async()=>{
      error.replaceChildren();
      const a=start.input.value,b=end.input.value;
      if(!validSelection()||b>todayISO()){
        formError(error,new Error(st('signRangeHint')));return;
      }
      try{
        const query=new URLSearchParams({projectId,startDate:a,endDate:b});
        const preview=await api('/api/period-signatures/preview?'+query.toString());
        if(modal.isConnected&&a===start.input.value&&b===end.input.value)staffSignDialog(projectId,title,a,b,preview);
      }catch(e){if(modal.isConnected)formError(error,e);}
    },'primary','edit');
    next.classList.add('staff-sign-preview-button');
    body.append(notice(st('signSelection'),'amber'),el('div',{class:'staff-sign-dates'},start.wrap,end.wrap),summary,error,
      el('div',{class:'modal-actions'},button(st('cancel'),onBack),next));
  },false,title);
}
// Approved reference: weekly day rows and monthly week rows are navigation,
 // not separate ledgers. Display only actual records in the chosen period.
const periodListCopy={
  tr:['Projeler','Günler','Haftalar','Haftanın planı','Planlanan gün','Son başarılı okuma'],
  nl:['Projecten','Dagen','Weken','Weekplanning','Geplande dagen','Laatst succesvol gelezen'],
  ro:['Proiecte','Zile','Săptămâni','Planul săptămânii','Zile planificate','Ultima citire reușită'],
  en:['Projects','Days','Weeks','Weekly plan','Planned days','Last successful read'],
  fr:['Projets','Jours','Semaines','Planning de la semaine','Jours planifiés','Dernière lecture réussie'],
  de:['Projekte','Tage','Wochen','Wochenplanung','Geplante Tage','Letzter erfolgreicher Abruf'],
  bg:['Проекти','Дни','Седмици','Седмичен план','Планирани дни','Последно успешно прочитане']
};
for(const [lang,copy] of Object.entries(periodListCopy))Object.assign(STAFF_COPY[lang],Object.fromEntries(
  ['listProjects','listDays','listWeeks','twWeekPlan','twPlannedDays','twLastRead'].map((key,i)=>[key,copy[i]])));
function staffPeriodRow({title,subtitle,value,onClick,attrs={}}){
  return el('button',{type:'button',class:'staff-period-row',onClick,...attrs},
    el('span',{class:'staff-period-row-icon'},icon('calendar')),
    el('span',{class:'staff-period-row-copy'},el('strong',{},title),el('small',{},subtitle)),
    el('strong',{class:'staff-period-row-value'},value||''),icon('chevron'));
}
function staffRecordedWork(row){
  return row.kind==='werkbon'&&row.status==='imported'&&!!row.end;
}
function staffActualMinutes(rows){
  return rows.filter(staffRecordedWork).reduce((n,r)=>n+workMinutes(r),0);
}
function staffWeekly(main){
  const week=mondayOf(state.date),end=addDays(week,6),records=(state.report?.records||[]).filter(r=>r.workDate>=week&&r.workDate<=end&&r.status!=='cancelled');
  const period=staffRangeLabel(week,end);
  main.append(staffPageHeading(st('weekly'),period),
    staffPeriodNav(period,async()=>{state.date=addDays(state.date,-7);await refresh();},
      async()=>{state.date=addDays(state.date,7);await refresh();},true),
    staffSummary(records));
  main.append(el('div',{class:'section-label'},st('listDays')),
    el('section',{class:'card staff-period-list'},...Array.from({length:7},(_,i)=>{
      const date=addDays(week,i),rows=records.filter(r=>r.workDate===date&&r.status!=='rejected');
      const labels=[...new Set(rows.map(r=>[r.projectCity,r.projectName].filter(Boolean).join(' ')))].filter(Boolean);
      return staffPeriodRow({title:staffDate(date,{weekday:'long',day:'numeric',month:'short'}),subtitle:labels.join(' · ')||st('emptyDay'),
        value:rows.length?duration(staffActualMinutes(rows)):'',attrs:{'data-week-day':date},
        onClick:()=>{state.date=date;render();staffDayDialog(date,staffDayHolidays(date));}});
    })));
  main.append(el('div',{class:'section-label'},st('listProjects')));
  const groups=new Map();
  for(const r of records){const key=r.projectId;if(!groups.has(key))groups.set(key,[]);groups.get(key).push(r);}
  if(!groups.size)main.append(empty(st('noHours'),st('addHours'),'calendar'));
  for(const [key,items] of groups){
    const box=staffProjectCard(items);
    for(const r of items)box.append(el('article',{class:'entry staff-report-work'},
      el('div',{class:'staff-report-day'},el('strong',{},staffDate(r.workDate)),staffWorkBadge(r)),staffWorkDetails(r)));
    staffAppendSignControls(box,key,items,week,end);
    main.append(box);
  }

}
function staffSignDialog(projectId,title,startDate,endDate,preview){
  const previous=preview.previous,snapshot=preview.snapshot;
  if(!snapshot||snapshot.projectId!==projectId||snapshot.startDate!==startDate||snapshot.endDate!==endDate||!snapshot.workRows?.length)
    throw new Error(st('signatureInvalid'));
  showModal(st('signature')+' · '+title,(body,modal)=>{
    modal.parentElement.classList.add('client-sign-backdrop');
    const project=[snapshot.projectCity,snapshot.projectCode,snapshot.projectName].filter(Boolean).join(' · ');
    const rows=snapshot.workRows;
    body.append(el('div',{class:'client-sign-preview'},el('span',{class:'eyebrow'},'ADM TECHNICS · WERKBON'),
      el('h3',{},project),el('p',{},snapshot.workerName),
      el('p',{class:'client-sign-range'},staffDate(startDate,{day:'numeric',month:'long',year:'numeric'})+' – '+staffDate(endDate,{day:'numeric',month:'long',year:'numeric'})),
      ...rows.map(r=>el('article',{class:'entry'},el('strong',{},staffDate(r.workDate)),staffWorkDetails(r))),
      el('div',{class:'computed-total'},el('span',{},st('total')),el('strong',{},duration(rows.reduce((n,r)=>n+workMinutes(r),0))))),
      notice(st('signatureHelp')));
    const signer=field(st('signer'),'signer','text','',{required:true,attrs:{maxlength:100}});
    const canvas=el('canvas',{class:'signature-pad',width:800,height:300,'aria-label':st('signature')});
    const ctx=canvas.getContext('2d',{willReadFrequently:true});
    ctx.fillStyle='#fff';ctx.fillRect(0,0,800,300);
    ctx.strokeStyle='#132b3b';ctx.lineWidth=4;ctx.lineCap='round';ctx.lineJoin='round';
    let pointer=null,last=null,didDraw=false;
    const pos=e=>{const rect=canvas.getBoundingClientRect();return {x:(e.clientX-rect.left)*800/rect.width,y:(e.clientY-rect.top)*300/rect.height};};
    canvas.addEventListener('pointerdown',e=>{
      if(pointer!==null)return;e.preventDefault();canvas.setPointerCapture(e.pointerId);pointer=e.pointerId;last=pos(e);ctx.beginPath();ctx.moveTo(last.x,last.y);
    });
    canvas.addEventListener('pointermove',e=>{
      if(pointer!==e.pointerId)return;e.preventDefault();const p=pos(e);
      if(Math.hypot(p.x-last.x,p.y-last.y)<1)return;
      ctx.lineTo(p.x,p.y);ctx.stroke();last=p;didDraw=true;
    });
    for(const evt of ['pointerup','pointercancel','lostpointercapture'])canvas.addEventListener(evt,e=>{if(pointer===e.pointerId){pointer=null;last=null;}});
    const error=el('div',{class:'modal-form-error','aria-live':'polite'});
    const save=button(st('signAndSend'),async()=>{
      error.replaceChildren();
      if(!didDraw){formError(error,new Error(st('drawSignature')));return;}
      if(!signer.input.value.trim()){formError(error,new Error(st('signerRequired')));return;}
      try{
        await api('/api/period-signatures','POST',{projectId,startDate,endDate,signerName:signer.input.value.trim(),
          imageBase64:canvas.toDataURL('image/png'),previewHash:preview.previewHash,revision:previous?.revision??null});
      }catch(e){if(modal.isConnected)formError(error,e);return;}
      if(modal.isConnected)closeModal();
      await refresh();toast(st('signed'));
    },'primary','check');
    save.classList.add('staff-sign-submit');
    body.append(signer.wrap,canvas,error,
      el('div',{class:'staff-sign-actions modal-actions'},button(st('clear'),()=>{ctx.fillStyle='#fff';ctx.fillRect(0,0,800,300);didDraw=false;pointer=null;last=null;},'','refresh'),save));
  },true);
}
function staffMonthly(main){
  const month=state.date.slice(0,7),rows=(state.report?.records||[]).filter(r=>r.workDate.slice(0,7)===month);
  const period=staffDate(month+'-01',{month:'long',year:'numeric'});
  main.append(staffPageHeading(st('monthly'),period),
    staffPeriodNav(period,async()=>{state.date=staffMonthShift(state.date,-1);await refresh();},
      async()=>{state.date=staffMonthShift(state.date,1);await refresh();}),
    staffSummary(rows));
  const monthEnd=addDays(staffMonthShift(state.date,1),-1);
  const weeks=[];
  for(let week=mondayOf(month+'-01');week<=monthEnd;week=addDays(week,7)){
    const start=week,end=addDays(week,6),items=rows.filter(r=>r.workDate>=start&&r.workDate<=end);
    weeks.push(staffPeriodRow({title:staffRangeLabel(start,end),subtitle:staffEarnings(items),value:duration(staffActualMinutes(items)),
      attrs:{'data-report-week':start},onClick:async()=>{state.date=start;state.page='weekly';await refresh();}}));
  }
  main.append(el('div',{class:'section-label'},st('listWeeks')),el('section',{class:'card staff-period-list'},...weeks),
    el('div',{class:'section-label'},st('listProjects')));
  const groups=new Map();
  for(const r of rows){const key=r.projectId;if(!groups.has(key))groups.set(key,[]);groups.get(key).push(r);}
  if(!groups.size)main.append(empty(st('noHours'),st('addHours'),'calendar'));
  for(const [project,items] of groups){
    const box=staffProjectCard(items);
    staffAppendSignControls(box,project,items,month+'-01',monthEnd);
    main.append(box);
  }
}


// Timewax is informational and isolated from state.date, report and work entry editing.
const TIMEWAX_COPY={
 tr:['Salt okunur planlama','FVDL planı değişebilir. Gerçek çalışma saatlerini ADM Takvimi’nde kaydet.','Plan yükleniyor…','Plan alınamadı. Bağlantıyı kontrol edip yenile.','Plan kaydı yok','Tüm gün','Plan kaydı'],
 nl:['Alleen-lezen planning','De FVDL-planning kan wijzigen. Registreer gewerkte uren in de ADM-agenda.','Planning laden…','Planning niet beschikbaar. Vernieuw de verbinding.','Geen planning','Hele dag','Planning'],
 ro:['Planificare doar pentru citire','Planul FVDL se poate modifica. Înregistrează orele reale în calendarul ADM.','Se încarcă planul…','Planul nu este disponibil. Reîncarcă pagina.','Nicio planificare','Toată ziua','Planificare'],
 en:['Read-only planning','FVDL plans can change. Record actual hours in the ADM calendar.','Loading planning…','Planning unavailable. Refresh to try again.','No bookings','All day','Booking'],
 fr:['Planning en lecture seule','Le planning FVDL peut changer. Enregistrez les heures réelles dans le calendrier ADM.','Chargement du planning…','Planning indisponible. Actualisez la page.','Aucune réservation','Toute la journée','Réservation'],
 de:['Planung – nur lesen','FVDL-Planungen können sich ändern. Erfasse Ist-Stunden im ADM-Kalender.','Planung wird geladen…','Planung nicht verfügbar. Bitte aktualisieren.','Keine Buchungen','Ganztägig','Buchung'],
 bg:['График само за четене','Графикът на FVDL може да се промени. Записвайте реалните часове в календара ADM.','Графикът се зарежда…','Графикът не е наличен. Обновете страницата.','Няма планирани задачи','Цял ден','Планирана задача']
};
for(const [lang,copy] of Object.entries(TIMEWAX_COPY))Object.assign(STAFF_COPY[lang],Object.fromEntries(['twReadonly','twNotice','twLoading','twError','twEmpty','twAllDay','twBooking'].map((k,i)=>[k,copy[i]])));
for(const [lang,[twWorker,twDate,twTime]] of Object.entries({
  tr:['Çalışan','Planlama tarihi','Planlanan saat'],
  nl:['Medewerker','Planningsdatum','Geplande tijd'],
  ro:['Angajat','Data planificată','Ora planificată'],
  en:['Employee','Planning date','Scheduled time'],
  fr:['Employé','Date de planification','Horaire prévu'],
  de:['Mitarbeitende Person','Planungsdatum','Geplante Zeit'],
  bg:['Служител','Планирана дата','Планиран час'],
}))Object.assign(STAFF_COPY[lang],{twWorker,twDate,twTime});
for(const [lang,pair] of Object.entries({
  tr:['Yönetici tarafından incelenmiş tarayıcı planı · canlı eşitleme değil; saat bilgisi yok.','En eski plan kaydı'],
  nl:['Door de beheerder gecontroleerde browserplanning · geen live synchronisatie; tijden onbekend.','Oudste planregistratie'],
  ro:['Plan din browser verificat de administrator · fără sincronizare live; ore necunoscute.','Cea mai veche înregistrare'],
  en:['Manager-reviewed browser snapshot · not live; times unknown.','Oldest recorded snapshot'],
  fr:['Planning du navigateur vérifié par le responsable · non synchronisé en direct ; heures inconnues.','Enregistrement le plus ancien'],
  de:['Vom Administrator geprüfter Browserplan · keine Live-Synchronisierung; Zeiten unbekannt.','Ältester Planeintrag'],
  bg:['Проверен от управителя график от браузъра · не е в реално време; часовете са неизвестни.','Най-стар запис на графика']
}))Object.assign(STAFF_COPY[lang],{twPilotNotice:pair[0],twPilotRecorded:pair[1]});
// Partial observations must never be shown as an authoritative empty schedule.
for(const [lang,copy] of Object.entries({
  tr:['Kısmi Timewax okuması · canlı eşitleme değil. Eksik satırlar iptal veya boş gün anlamına gelmez; saat bilgisi yok.','Henüz doğrulanmadı','Kısmi okuma','Eski okuma','Bu okumada plan görülmedi','Son okumada görülmedi · önceki kayıt','Eski plan kaydı','Son görülme','Kodsuz plan','Plan görülen günler'],
  nl:['Gedeeltelijke Timewax-waarneming · geen live synchronisatie. Ontbrekende regels betekenen geen annulering of vrije dag; tijden onbekend.','Nog niet gecontroleerd','Gedeeltelijke waarneming','Verouderde waarneming','Geen plan gezien bij deze waarneming','Niet gezien bij de laatste waarneming · vorige registratie','Verouderde planregistratie','Laatst gezien','Plan zonder code','Dagen met waargenomen plannen'],
  ro:['Observație Timewax parțială · fără sincronizare live. Rândurile lipsă nu înseamnă anulare sau zi liberă; ore necunoscute.','Încă neverificat','Observație parțială','Observație veche','Niciun plan observat','Nevăzut la ultima citire · înregistrare anterioară','Plan vechi','Ultima observare','Plan fără cod','Zile cu planuri observate'],
  en:['Partial Timewax observation · not live. Missing rows do not mean cancellation or a free day; times are unknown.','Not yet checked','Partial observation','Old observation','No plan seen in this observation','Not seen in latest observation · previous record','Old plan record','Last seen','Uncoded plan','Days with observed plans'],
  fr:['Observation Timewax partielle · non synchronisée en direct. Les lignes manquantes ne signifient ni annulation ni jour libre ; heures inconnues.','Pas encore vérifié','Observation partielle','Observation ancienne','Aucun plan observé','Absent de la dernière observation · ancien enregistrement','Ancien plan','Dernière observation','Plan sans code','Jours avec plans observés'],
  de:['Teilweise Timewax-Beobachtung · keine Live-Synchronisierung. Fehlende Zeilen bedeuten weder Storno noch einen freien Tag; Zeiten unbekannt.','Noch nicht geprüft','Teilweise Beobachtung','Veraltete Beobachtung','Kein Plan beobachtet','Zuletzt nicht gesehen · früherer Eintrag','Veralteter Planeintrag','Zuletzt gesehen','Plan ohne Code','Tage mit beobachteten Plänen'],
  bg:['Частично наблюдение на Timewax · не е в реално време. Липсващите редове не означават отмяна или почивен ден; часовете са неизвестни.','Още не е проверено','Частично наблюдение','Старо наблюдение','Няма наблюдаван план','Не е видян при последното наблюдение · предишен запис','Стар запис на план','Последно видян','План без код','Дни с наблюдавани планове']
}))Object.assign(STAFF_COPY[lang],Object.fromEntries(['twObservedNotice','twUnknown','twPartial','twStale','twNotObserved','twMissingLatest','twOldPlan','twSeenAt','twUncoded','twObservedDays'].map((k,i)=>[k,copy[i]])));
function twIsoStamp(v){
  return typeof v==='string'&&/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z$/.test(v)&&Number.isFinite(Date.parse(v))&&new Date(v).toISOString()===v;
}
function twStampLabel(v){
  return new Intl.DateTimeFormat(staffLocale(),{dateStyle:'short',timeStyle:'short',timeZone:'Europe/Amsterdam'}).format(new Date(v));
}
function twObservationPlan(data,first,last,dates){
  const invalid=()=>{throw Error('Invalid partial planning response');};
  if(data.mode!=='browser-observation'||data.complete!==false||data.start!==first||data.end!==last||
    !Array.isArray(data.days)||data.days.length!==dates.length||!Array.isArray(data.events)||data.events.length>500)invalid();
  const coverage=new Map();
  for(let i=0;i<dates.length;i++){
    const d=data.days[i];
    if(!d||d.date!==dates[i]||!['unknown','partial','stale'].includes(d.status)||
      (d.status==='unknown'?d.lastObservedAt!==null:!twIsoStamp(d.lastObservedAt)))invalid();
    coverage.set(d.date,d);
  }
  const stamps=data.days.map(d=>d.lastObservedAt).filter(Boolean).sort();
  if(data.fetchedAt!==(stamps.at(-1)||null))invalid();
  const seen=new Set(),rows=[];
  for(const row of data.events){
    const d=row&&coverage.get(row.date);
    if(!d||d.status==='unknown'||typeof row.title!=='string'||!row.title.trim()||row.title!==row.title.trim()||
      row.title.length>160||/[\x00-\x1f\x7f]/.test(row.title)||
      !(row.code===null||typeof row.code==='string'&&/^[A-Z][0-9]{6}$/.test(row.code))||
      !twIsoStamp(row.lastSeenAt)||row.lastSeenAt>d.lastObservedAt||
      typeof row.stale!=='boolean'||typeof row.notSeenInLatest!=='boolean'||
      row.notSeenInLatest!==(row.lastSeenAt<d.lastObservedAt)||
      (d.status==='stale'&&!row.stale)||Object.keys(row).sort().join(',')!=='code,date,lastSeenAt,notSeenInLatest,stale,title')invalid();
    const key=JSON.stringify([row.date,row.code,row.code===null?row.title:null]);
    if(seen.has(key))invalid();seen.add(key);
    rows.push({title:(row.code||st('twUncoded'))+' · '+row.title,startDate:row.date,endDate:row.date,endAtDate:row.date,
      startTime:null,endTime:null,dateOnly:true,allDay:true,lastSeenAt:row.lastSeenAt,stale:row.stale,notSeenInLatest:row.notSeenInLatest});
  }
  return {coverage,rows};
}
function twCoverageLabel(day,empty){
  if(day.status==='unknown')return st('twUnknown');
  const label=st(day.status==='stale'?'twStale':'twPartial');
  return empty?label+' · '+st('twNotObserved'):label;
}
function twObservedEventStatus(row){
  return [row.notSeenInLatest?st('twMissingLatest'):null,row.stale?st('twOldPlan'):null].filter(Boolean).join(' · ');
}
function timewaxEventCard(event,day){
  const date=staffDate(day,{day:'numeric',month:'long',year:'numeric'});
  const period=event.allDay||event.dateOnly===true?null:event.startDate===event.endAtDate
    ?event.startTime+' – '+event.endTime
    :staffDate(event.startDate)+' '+event.startTime+' – '+staffDate(event.endAtDate)+' '+event.endTime;
  const field=(label,value)=>el('div',{class:'staff-profile-detail'},el('span',{},st(label)),el('strong',{},value));
  return el('article',{class:'card card-pad timewax-event'},
    el('h3',{},el('strong',{},event.title)),
    field('twWorker',state.user.name),field('twDate',date),period?field('twTime',period):null,
    event.lastSeenAt?field('twSeenAt',twStampLabel(event.lastSeenAt)):null,
    event.lastSeenAt&&twObservedEventStatus(event)?el('p',{class:'inline-meta','data-tw-event-warning':'true'},twObservedEventStatus(event)):null);
}
function staffTimewax(main){
  const first=mondayOf(state.timewaxDate||todayISO()),last=addDays(first,6),next=addDays(first,7),period=staffRangeLabel(first,last);
  main.append(staffPageHeading('Timewax',period),
    staffPeriodNav(period,()=>{state.timewaxDate=addDays(first,-7);render();},()=>{state.timewaxDate=next;render();},true));
  const summary=el('section',{class:'card card-pad timewax-notice'},el('strong',{},st('twReadonly')),
    el('p',{class:'inline-meta'},st('twNotice')),el('p',{class:'inline-meta'},st('twLoading')));
  const content=el('div',{class:'timewax-content'});
  main.append(summary,content);
  const userId=state.user.id,observed=state.settings.timewaxObservationAvailable===true;
  (async()=>{
    try{
      const data=await api((observed?'/api/timewax-observation':'/api/timewax')+'?start='+first+'&end='+last);
      if(!main.isConnected||state.user?.id!==userId||state.page!=='timewax')return;
      if(data.source!=='Timewax'||!Array.isArray(data.events)||data.start!==first||data.end!==last)throw new Error('Invalid planning response');
      const pilot=data.mode==='browser-pilot',days=Array.from({length:7},(_,i)=>addDays(first,i));
      if(!observed&&data.mode==='browser-observation')throw Error('Unexpected observation mode');
      const projection=observed?twObservationPlan(data,first,last,days):null,rows=projection?.rows||data.events;
      if(pilot&&rows.some(r=>r.dateOnly!==true||r.startTime!==null||r.endTime!==null))throw new Error('Invalid date-only pilot');
      const onDay=day=>rows.filter(r=>r.startDate<=day&&r.endDate>=day);
      summary.replaceChildren(el('strong',{},'FVDL · '+st('twReadonly')),
        el('p',{class:'inline-meta'},st(observed?'twObservedNotice':pilot?'twPilotNotice':'twNotice')),
        el('div',{class:'timewax-stat-row'},el('span',{},st(observed?'twObservedDays':'twPlannedDays')),el('strong',{},String(days.filter(d=>onDay(d).length>0).length))));
      const fetched=typeof data.fetchedAt==='string'?new Date(data.fetchedAt):null;
      if(fetched&&Number.isFinite(fetched.getTime())){
        const formatted=new Intl.DateTimeFormat(staffLocale(),{dateStyle:'short',timeStyle:'short',timeZone:'Europe/Amsterdam'}).format(fetched);
        summary.append(el('div',{class:'timewax-stat-row'},el('span',{},st(pilot?'twPilotRecorded':'twLastRead')),el('strong',{},formatted)));
      }
      content.replaceChildren(el('div',{class:'section-label'},st('twWeekPlan')),
        el('section',{class:'card staff-period-list'},...days.map(day=>{
          const items=onDay(day),coverage=projection?.coverage.get(day);
          const detail=coverage?twCoverageLabel(coverage,!items.length):st('twEmpty');
          const labels=items.map(r=>r.title+(observed&&twObservedEventStatus(r)?' · '+twObservedEventStatus(r):''));
          return staffPeriodRow({title:staffDate(day,{weekday:'long',day:'numeric',month:'short'}),
            subtitle:coverage?[detail,...labels].join(' · '):labels.join(' · ')||detail,value:items.length?String(items.length):'',
            attrs:{'data-tw-date':day,...(coverage?{'data-tw-coverage':coverage.status}:{})},onClick:()=>showModal(staffSheetDate(day),body=>{
              body.append(el('div',{class:'stack'},coverage?el('p',{class:'inline-meta','data-tw-day-status':coverage.status},detail):null,
                items.length?items.map(event=>timewaxEventCard(event,day)):coverage?null:el('p',{class:'inline-meta'},detail)),el('div',{class:'modal-actions'},button(st('close'),closeModal)));
            },false,'Timewax · '+st('twReadonly'))});
        })));
    }catch(e){
      if(!main.isConnected||state.user?.id!==userId||state.page!=='timewax')return;
      if(e.status===403){closeModal();state.settings.timewaxAvailable=false;state.settings.timewaxObservationAvailable=false;state.page='calendar';render();return;}
      summary.replaceChildren(el('strong',{},st('twReadonly')),el('p',{class:'inline-meta'},st(observed?'twObservedNotice':'twNotice')));
      content.replaceChildren(notice(st('twError'),'amber'),button(st('refresh'),()=>render(),'full','refresh'));
    }
  })();
}
