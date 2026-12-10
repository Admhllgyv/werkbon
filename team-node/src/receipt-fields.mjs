/** Local, conservative receipt interpretation. Every value is an unconfirmed proposal. */
const TOTAL = /\b(totaalbedrag|totaal|total|toplam|te\s*betalen|amount\s*due|grand\s*total|net\s*[aà]\s*payer|[aà]\s*payer)\b/i;
const EXCLUDE = /\b(subtotaal|sub\s*totaal|subtotal|sub\s*total|excl(?:usief|uding)?(?:\.?\s*(?:btw|vat|tax|tva))?|hors\s*taxes?|zonder\s*btw|wisselgeld|change|cash|contant|paid|betaald|discount|korting)\b/i;
const TAX = /\b(btw|vat|tax|tva|kdv)\b/i;
const GROSS = /\b(incl(?:usief|uded|uding)?\.?\s*(?:btw|vat|tax|tva)|(?:btw|vat|tax|tva)\s*(?:incl(?:usief|uded|uding)?|inbegrepen)|ttc|kdv\s*dahil)\b/i;
const AMOUNT_SOURCE = String.raw`(?<![\d.,])(\d{1,3}(?:[ .\u00a0]\d{3})*[,.][ \t\u00a0]*\d{2}|\d+[,.][ \t\u00a0]*\d{2})(?![\d.,])`;
const CREDIT = /\b(creditnota|credit\s*(?:note|memo)|refund(?:ed)?|terugbetaling|storno|avoir|iade)\b/i;
const FOREIGN_CURRENCY = /(?<![A-Z])(?:USD|GBP|CHF|TRY|TL|PLN|RON|CAD|AUD|NZD|JPY|CNY|RMB|HKD|SEK|NOK|DKK|HUF|CZK|BGN|ISK|RSD|BRL|INR|RUB|AED|SAR|ZAR)(?![A-Z])|[$£₺¥₹₽₣₴₫₪₩]/i;
const CURRENCY_LINE = /^\s*(?:EUR|€)\s*:?\s*$/i;
const DATE_SOURCE = String.raw`\b(\d{1,2})[./-](\d{1,2})[./-](\d{2}|\d{4})\b|\b(20\d{2})-(\d{2})-(\d{2})\b`;
const BANK_UI = ['bedragsplitsen', 'ikherkendezeverrichtingniet', 'detailsvandeverrichting'];
const BANK_PURCHASE = ['betalingdebitmastercard', 'debitmastercardbetaling', 'bancontactaankoop'];
const BANK_BLOCKED = ['rekeningafschrift', 'bankafschrift', 'rekeningoverzicht', 'transactieoverzicht',
  'verrichtingenoverzicht', 'statement', 'saldo', 'balance', 'overschrijving', 'overboeking', 'transfer', 'sepa', 'geldopname'];
const BANK_INCOMING = ['bijschrijving', 'ontvangen', 'inkomend', 'terugbetaling', 'restitutie',
  'terugstorting', 'refund', 'creditnota', 'creditnote', 'storno'];
const NL_MONTHS = ['januari', 'februari', 'maart', 'april', 'mei', 'juni', 'juli',
  'augustus', 'september', 'oktober', 'november', 'december'];
const MONTH_DATE_SOURCE = String.raw`\b(\d{1,2})\s*(${NL_MONTHS.join('|')})\s*(\d{4})\b`;
const amountsIn = (text) => [...text.matchAll(new RegExp(AMOUNT_SOURCE, 'g'))];
// Match the Python reader's Unicode IGNORECASE behavior for Turkish I without changing evidence.
const matchText = (text) => text.replace(/İ/g, 'I').replace(/ı/g, 'i');

function amountValue(raw) {
  let cleaned = raw.replace(/\s/g, '');
  if (cleaned.includes(',')) cleaned = cleaned.replace(/\./g, '').replace(',', '.');
  const value = Number(cleaned);
  return Number.isFinite(value) && value > 0 && value <= 1_000_000 ? value : null;
}

function moneyOnly(line) {
  if (amountsIn(line).length !== 1) return false;
  return !line.replace(new RegExp(AMOUNT_SOURCE, 'g'), '').replace(/EUR|[€:()\s−-]/gi, '');
}

function negativeMoney(line) {
  return /[-−]\s*(?:EUR|€)?\s*\d|\d\s*(?:EUR|€)?\s*[-−]|\(\s*(?:EUR|€)?\s*\d[\d\s.,]*(?:EUR|€)?\s*\)/i.test(line);
}

function calendarDate(year, month, day) {
  if (year < 2000 || year > 2100 || month < 1 || month > 12 || day < 1 || day > 31) return null;
  const d = new Date(Date.UTC(year, month - 1, day));
  return d.getUTCFullYear() === year && d.getUTCMonth() === month - 1 && d.getUTCDate() === day
    ? d.toISOString().slice(0, 10) : null;
}

function numericDates(text) {
  const dates = new Set();
  for (const m of text.matchAll(new RegExp(DATE_SOURCE, 'g'))) {
    let year = Number(m[4] || m[3]);
    if (year < 100) year += 2000;
    const d = calendarDate(year, Number(m[4] ? m[5] : m[2]), Number(m[4] ? m[6] : m[1]));
    if (d) dates.add(d);
  }
  return dates;
}

function bankDate(text) {
  const dates = numericDates(text);
  for (const m of text.matchAll(new RegExp(MONTH_DATE_SOURCE, 'gi'))) {
    const d = calendarDate(Number(m[3]), NL_MONTHS.indexOf(m[2].toLowerCase()) + 1, Number(m[1]));
    if (d) dates.add(d);
  }
  return dates.size === 1 ? [...dates][0] : null;
}

// Only an explicit short purchase date in the booked debit-card description
// can override the full booking date. VAL./reference dates are not purchases.
function bookedPurchaseDate(text, booking) {
  const flat = text.replace(/\s+/g, ' ');
  const heading = /\bdetails van de verrichting\b/i.exec(flat);
  if (!heading) return {receiptDate:booking,bookingDate:null};
  const dates = new Set([...flat.slice(heading.index+heading[0].length).matchAll(/\bDEBIT[\s-]*MASTERCARD[\s-]*BETALING(?:\s+VIA\s+(?:GOOGLE|APPLE)\s+PAY)?\s+(\d{1,2})\s*\/\s*(\d{1,2})(?!\d)(?!\s*[/.-]\s*\d)/gi)]
    .map(m => Number(m[1])+'/'+Number(m[2])));
  if (!dates.size) return {receiptDate:booking,bookingDate:null};
  const headerEnd=flat.search(/\b(?:bedrag splitsen|ik herken deze verrichting niet|details van de verrichting)\b/i);
  const named = new Set([...flat.slice(0,headerEnd).matchAll(new RegExp(MONTH_DATE_SOURCE,'gi'))]
    .map(m=>calendarDate(Number(m[3]),NL_MONTHS.indexOf(m[2].toLowerCase())+1,Number(m[1]))).filter(Boolean));
  if(!booking||dates.size!==1||named.size!==1||!named.has(booking))return {receiptDate:null,bookingDate:null};
  const [day,month]=[...dates][0].split('/').map(Number);
  const year=Number(booking.slice(0,4)), bookedAt=Date.parse(booking);
  const candidates=[year,year-1].map(y=>calendarDate(y,month,day)).filter(d=>d&&
    Date.parse(d)<=bookedAt&&bookedAt-Date.parse(d)<=31*86400000);
  const receiptDate=candidates.length===1?candidates[0]:null;
  return {receiptDate,bookingDate:receiptDate&&receiptDate!==booking?booking:null};
}

function bankMoney(text) {
  const lines = text.split(/\r\n|\n|\r/);
  const euro = /(?<![A-Z])EUR(?![A-Z])|€/gi;
  const detailStart = lines.findIndex(line => line.toLowerCase().replace(/[^a-z]/g,'').includes('detailsvandeverrichting'));
  const booked = /\bdebit[\s-]*mastercard[\s-]*betaling\b/i.test(text);
  const headers = [];
  const evidence = [];
  for (const [index, line] of lines.entries()) {
    const values = amountsIn(line);
    const currencies = [...line.matchAll(euro)];
    if (!values.length && !currencies.length) continue;
    if (values.length !== 1 || currencies.length !== 1) return [null, null];
    const m = values[0], currency = currencies[0];
    const clean = s => s.replace(/\s/g,'').toUpperCase().replace(/−/g,'-');
    const before = clean(line.slice(0,m.index)), after = clean(line.slice(m.index+m[0].length));
    const value = amountValue(m[0]);
    if (value === null) return [null,null];
    const sign = ['-','+',''].find(sign =>
      ([ 'EUR'+sign, '€'+sign, sign+'EUR', sign+'€' ].includes(before) && !after) ||
      (before === sign && ['EUR','€'].includes(after)));
    if (sign !== undefined) { headers.push({value,sign,index}); continue; }
    // A booked debit-card description may repeat the exact header price as
    // "18,37 EUR KAART". It is evidence only, not a second amount.
    const between = line.slice(m.index+m[0].length,currency.index);
    const tail = line.slice(currency.index+currency[0].length).trimStart();
    const prefix = line.slice(0,m.index).trimEnd();
    if (!booked || detailStart < 0 || index <= detailStart || currency[0].toUpperCase() !== 'EUR' ||
        currency.index < m.index+m[0].length || between.trim() || /[-−+(]$/.test(prefix) ||
        !(/^KAART\b/i.test(tail) || (!tail && /^KAART\b/i.test(lines[index+1]?.trimStart() || ''))))
      return [null,null];
    evidence.push(value);
  }
  if (headers.length !== 1 || evidence.some(value => value !== headers[0].value) ||
      (evidence.length && headers[0].index >= detailStart)) return [null,null];
  return [headers[0].value, headers[0].sign];
}

function parseBankTransaction(text) {
  const compact = text.toLowerCase().replace(/[^a-z0-9]/g, '');
  if (BANK_UI.filter((marker) => compact.includes(marker)).length < 2) return null;
  const bankPending = /\b(in\s*behandeling|pending|gereserveerd)\b/i.test(text);
  const [value, sign] = bankMoney(text);
  const bankIncoming = sign === '+' || CREDIT.test(matchText(text)) || BANK_INCOMING.some((m) => compact.includes(m));
  const purchase = BANK_PURCHASE.some((m) => compact.includes(m));
  const blocked = FOREIGN_CURRENCY.test(text) || BANK_BLOCKED.some((m) => compact.includes(m));
  const amount = sign === '-' && purchase && !bankIncoming && !blocked ? value : null;
  const baseDate = bankDate(text);
  const {receiptDate,bookingDate} = purchase&&!bankIncoming&&!BANK_BLOCKED.some(m=>compact.includes(m))
    ? bookedPurchaseDate(text,baseDate) : {receiptDate:baseDate,bookingDate:null};
  const warnings = ['Bu görüntü bir banka işlem ekranı. Kaydetmeden önce tutarı ve tarihi doğrulayın.'];
  if (bankPending) warnings.push('Görüntüde işlem beklemede görünüyor; nihai tutarı bankanızdan kontrol edin.');
  if (bankIncoming) warnings.push('Gelen ödeme veya iade, masraf tutarı olarak otomatik alınmadı.');
  warnings.push(amount !== null ? 'Kart ödemesindeki eksi tutar, pozitif masraf tutarı önerisine çevrildi.'
    : 'Banka işleminin masraf tutarı güvenle belirlenemedi; tutarı elle kontrol edin.');
  if (bookingDate) warnings.push('Alışveriş tarihi esas alındı. Bankaya işlenme tarihi: '+bookingDate.split('-').reverse().join('.')+'.');
  if (receiptDate === null) warnings.push('İşlem tarihini kontrol edin.');
  return { amount, receiptDate, needsReview: true, bankTransaction: true, bankPending, bankIncoming,
    ocrText: text.slice(0, 30_000), warnings };
}

export function parseReceipt(text) {
  if (typeof text !== 'string') throw new TypeError('OCR metni bir yazı olmalı.');
  const bank = parseBankTransaction(text);
  if (bank) return bank; // Recognized bank screens never fall back to ordinary TOTAL labels.
  const candidates = new Set();
  let negativeTotal = CREDIT.test(matchText(text));
  const lines = text.split(/\r\n|[\n\r\v\f\x1c-\x1e\x85\u2028\u2029]/);
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    const check = matchText(line);
    if (!TOTAL.test(check) || EXCLUDE.test(check) || (TAX.test(check) && !GROSS.test(check))) continue;
    let valueLine = line;
    if (!amountsIn(line).length && !/\d/.test(line) && i + 1 < lines.length) {
      let next = i + 1;
      if (CURRENCY_LINE.test(lines[next])) next++;
      if (next < lines.length && moneyOnly(lines[next])) valueLine = lines[next];
    }
    if (negativeMoney(valueLine)) { negativeTotal = true; continue; }
    for (const m of amountsIn(valueLine)) {
      if (/^\s*%/.test(valueLine.slice(m.index + m[0].length))) continue;
      const value = amountValue(m[0]);
      if (value !== null) candidates.add(value);
    }
  }
  const amount = candidates.size === 1 && !negativeTotal && !FOREIGN_CURRENCY.test(text) ? [...candidates][0] : null;
  const dates = numericDates(text);
  const receiptDate = dates.size === 1 ? [...dates][0] : null;
  return { amount, receiptDate, needsReview: true, ocrText: text.slice(0, 30_000),
    bankTransaction: false, bankPending: false, bankIncoming: false,
    warnings: [...(amount === null ? ['Tutarı kontrol edin.'] : []), ...(receiptDate === null ? ['Fiş tarihini kontrol edin.'] : [])] };
}
