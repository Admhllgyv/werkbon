"""Local OCR; all extracted monetary values remain unconfirmed proposals."""
from __future__ import annotations
from datetime import date, datetime, timedelta
from decimal import Decimal, InvalidOperation
from pathlib import Path
import re, subprocess, shutil
from PIL import Image, ImageOps

MAX_PIXELS = 16_000_000
TOTAL = re.compile(r'\b(totaalbedrag|totaal|total|toplam|te\s*betalen|amount\s*due|grand\s*total|net\s*[aà]\s*payer|[aà]\s*payer)\b', re.I)
EXCLUDE = re.compile(r'\b(subtotaal|sub\s*totaal|subtotal|sub\s*total|excl(?:usief|uding)?(?:\.?\s*(?:btw|vat|tax|tva))?|hors\s*taxes?|zonder\s*btw|wisselgeld|change|cash|contant|paid|betaald|discount|korting)\b', re.I)
TAX = re.compile(r'\b(btw|vat|tax|tva|kdv)\b', re.I)
GROSS = re.compile(r'\b(incl(?:usief|uded|uding)?\.?\s*(?:btw|vat|tax|tva)|(?:btw|vat|tax|tva)\s*(?:incl(?:usief|uded|uding)?|inbegrepen)|ttc|kdv\s*dahil)\b', re.I)
AMOUNT = re.compile(r'(?<![\d.,])(\d{1,3}(?:[ .\u00a0]\d{3})*[,.][ \t\u00a0]*\d{2}|\d+[,.][ \t\u00a0]*\d{2})(?![\d.,])')
CREDIT = re.compile(r'\b(creditnota|credit\s*(?:note|memo)|refund(?:ed)?|terugbetaling|storno|avoir|iade)\b', re.I)
FOREIGN_CURRENCY = re.compile(r'(?<![A-Z])(?:USD|GBP|CHF|TRY|TL|PLN|RON|CAD|AUD|NZD|JPY|CNY|RMB|HKD|SEK|NOK|DKK|HUF|CZK|BGN|ISK|RSD|BRL|INR|RUB|AED|SAR|ZAR)(?![A-Z])|[$£₺¥₹₽₣₴₫₪₩]', re.I)
CURRENCY_LINE = re.compile(r'\s*(?:EUR|€)\s*:?\s*', re.I)
DATE_RE = re.compile(r'\b(\d{1,2})[./-](\d{1,2})[./-](\d{2}|\d{4})\b|\b(20\d{2})-(\d{2})-(\d{2})\b')
BANK_UI_MARKERS = ('bedragsplitsen', 'ikherkendezeverrichtingniet', 'detailsvandeverrichting')
BANK_PURCHASE_MARKERS = ('betalingdebitmastercard', 'debitmastercardbetaling', 'bancontactaankoop')
BANK_BLOCKED_MARKERS = ('rekeningafschrift', 'bankafschrift', 'rekeningoverzicht', 'transactieoverzicht',
                        'verrichtingenoverzicht', 'statement', 'saldo', 'balance',
                        'overschrijving', 'overboeking', 'transfer', 'sepa', 'geldopname')
BANK_INCOMING_MARKERS = ('bijschrijving', 'ontvangen', 'inkomend', 'terugbetaling', 'restitutie',
                         'terugstorting', 'refund', 'creditnota', 'creditnote', 'storno')
NL_MONTHS = {name: index for index, name in enumerate((
    'januari', 'februari', 'maart', 'april', 'mei', 'juni', 'juli',
    'augustus', 'september', 'oktober', 'november', 'december'), 1)}
BANK_MONTH_DATE = re.compile(r'\b(\d{1,2})\s*(' + '|'.join(NL_MONTHS) + r')\s*(\d{4})\b', re.I)
BANK_EUR = re.compile(r'(?<![A-Z])EUR(?![A-Z])|€', re.I)

def amount_value(raw):
    cleaned = re.sub(r'\s', '', raw)
    if ',' in cleaned:
        cleaned = cleaned.replace('.','').replace(',','.')
    try:
        value = Decimal(cleaned)
        return float(value) if Decimal('0') < value <= Decimal('1000000') else None
    except InvalidOperation:
        return None

def money_only(line):
    """A following line must contain one price, not a product/tax/payment row."""
    matches = list(AMOUNT.finditer(line))
    if len(matches) != 1:
        return False
    remainder = AMOUNT.sub('', line)
    return not re.sub(r'EUR|[€:()\s−-]', '', remainder, flags=re.I)

def negative_money(line):
    # Currency can occur between a sign/parenthesis and the number.
    return bool(re.search(r'[-−]\s*(?:EUR|€)?\s*\d|\d\s*(?:EUR|€)?\s*[-−]|\(\s*(?:EUR|€)?\s*\d[\d\s.,]*(?:EUR|€)?\s*\)', line, re.I))

def bank_date(text):
    """Bank-only Dutch month dates; matching numeric detail dates are allowed."""
    dates = set()
    for m in BANK_MONTH_DATE.finditer(text):
        try:
            d = date(int(m.group(3)), NL_MONTHS[m.group(2).lower()], int(m.group(1)))
            if 2000 <= d.year <= 2100:
                dates.add(d.isoformat())
        except ValueError:
            pass
    for m in DATE_RE.finditer(text):
        try:
            if m.group(4):
                d = date(int(m.group(4)), int(m.group(5)), int(m.group(6)))
            else:
                year = int(m.group(3)); year = 2000+year if year < 100 else year
                d = date(year, int(m.group(2)), int(m.group(1)))
            if 2000 <= d.year <= 2100:
                dates.add(d.isoformat())
        except ValueError:
            pass
    return next(iter(dates)) if len(dates) == 1 else None

def booked_purchase_date(text, booking):
    """Use only the explicit debit-card purchase day/month, anchored to a full named booking date."""
    flat = re.sub(r'\s+', ' ', text)
    heading = re.search(r'\bdetails van de verrichting\b', flat, re.I)
    if heading is None:
        return booking, None
    dates = {(int(m.group(1)), int(m.group(2))) for m in
             re.finditer(r'\bDEBIT[\s-]*MASTERCARD[\s-]*BETALING(?:\s+VIA\s+(?:GOOGLE|APPLE)\s+PAY)?\s+(\d{1,2})\s*/\s*(\d{1,2})(?!\d)(?!\s*[/.-]\s*\d)', flat[heading.end():], re.I)}
    if not dates:
        return booking, None
    header_end = re.search(r'\b(?:bedrag splitsen|ik herken deze verrichting niet|details van de verrichting)\b', flat, re.I)
    named = set()
    for m in BANK_MONTH_DATE.finditer(flat[:header_end.start()]):
        try:
            d = date(int(m.group(3)), NL_MONTHS[m.group(2).lower()], int(m.group(1)))
            if 2000 <= d.year <= 2100:
                named.add(d.isoformat())
        except ValueError:
            pass
    if booking is None or len(dates) != 1 or named != {booking}:
        return None, None
    booked_at = date.fromisoformat(booking)
    day, month = next(iter(dates))
    candidates = []
    for year in (booked_at.year, booked_at.year - 1):
        try:
            purchase = date(year, month, day)
            if 2000 <= year <= 2100 and booked_at - timedelta(days=31) <= purchase <= booked_at:
                candidates.append(purchase.isoformat())
        except ValueError:
            pass
    receipt = candidates[0] if len(candidates) == 1 else None
    return receipt, booking if receipt is not None and receipt != booking else None

def bank_money(text):
    """Allow an unsigned matching EUR KAART detail only on a booked debit-card screen."""
    lines = text.splitlines()
    detail_start = next((i for i, line in enumerate(lines)
                         if 'detailsvandeverrichting' in re.sub(r'[^a-z]', '', line.lower())), -1)
    booked = bool(re.search(r'\bdebit[\s-]*mastercard[\s-]*betaling\b', text, re.I))
    headers, evidence = [], []
    def clean(s):
        return re.sub(r'\s', '', s).upper().replace('−', '-')
    for index, line in enumerate(lines):
        values, currencies = list(AMOUNT.finditer(line)), list(BANK_EUR.finditer(line))
        if not values and not currencies:
            continue
        if len(values) != 1 or len(currencies) != 1:
            return None, None
        m, currency = values[0], currencies[0]
        before, after = clean(line[:m.start()]), clean(line[m.end():])
        value = amount_value(m.group())
        if value is None:
            return None, None
        sign = next((s for s in ('-', '+', '') if
                     (before in (f'EUR{s}', f'€{s}', f'{s}EUR', f'{s}€') and not after) or
                     (before == s and after in ('EUR', '€'))), None)
        if sign is not None:
            headers.append((value, sign, index))
            continue
        tail = line[currency.end():].lstrip()
        next_line = lines[index+1].lstrip() if index+1 < len(lines) else ''
        if (not booked or detail_start < 0 or index <= detail_start or currency.group().upper() != 'EUR'
                or currency.start() < m.end() or line[m.end():currency.start()].strip()
                or re.search(r'[-−+(]$', line[:m.start()].rstrip())
                or not (re.match(r'KAART\b', tail, re.I) or
                        (not tail and re.match(r'KAART\b', next_line, re.I)))):
            return None, None
        evidence.append(value)
    if len(headers) != 1:
        return None, None
    value, sign, index = headers[0]
    if any(v != value for v in evidence) or (evidence and index >= detail_start):
        return None, None
    return value, sign

def parse_bank_transaction(text):
    """A bank screenshot is a proposal, never a receipt or approved expense."""
    compact = re.sub(r'[^a-z0-9]', '', text.lower())
    if sum(marker in compact for marker in BANK_UI_MARKERS) < 2:
        return None
    pending = bool(re.search(r'\b(in\s*behandeling|pending|gereserveerd)\b', text, re.I))
    value, sign = bank_money(text)
    incoming = (sign == '+' or bool(CREDIT.search(text))
                or any(marker in compact for marker in BANK_INCOMING_MARKERS))
    purchase = any(marker in compact for marker in BANK_PURCHASE_MARKERS)
    blocked = (bool(FOREIGN_CURRENCY.search(text))
               or any(marker in compact for marker in BANK_BLOCKED_MARKERS))
    amount = value if sign == '-' and purchase and not incoming and not blocked else None
    base_date = bank_date(text)
    receipt_date, booking_date = (booked_purchase_date(text, base_date)
                                  if purchase and not incoming and not any(marker in compact for marker in BANK_BLOCKED_MARKERS)
                                  else (base_date, None))
    warnings = ['Bu görüntü bir banka işlem ekranı. Kaydetmeden önce tutarı ve tarihi doğrulayın.']
    if pending:
        warnings.append('Görüntüde işlem beklemede görünüyor; nihai tutarı bankanızdan kontrol edin.')
    if incoming:
        warnings.append('Gelen ödeme veya iade, masraf tutarı olarak otomatik alınmadı.')
    if amount is not None:
        warnings.append('Kart ödemesindeki eksi tutar, pozitif masraf tutarı önerisine çevrildi.')
    else:
        warnings.append('Banka işleminin masraf tutarı güvenle belirlenemedi; tutarı elle kontrol edin.')
    if booking_date is not None:
        warnings.append('Alışveriş tarihi esas alındı. Bankaya işlenme tarihi: ' + date.fromisoformat(booking_date).strftime('%d.%m.%Y') + '.')
    if receipt_date is None:
        warnings.append('İşlem tarihini kontrol edin.')
    return {'amount': amount, 'receiptDate': receipt_date, 'needsReview': True,
            'bankTransaction': True, 'bankPending': pending, 'bankIncoming': incoming,
            'ocrText': text[:30000], 'warnings': warnings}

def parse_receipt(text: str):
    bank = parse_bank_transaction(text)
    if bank is not None:
        # A recognized bank screen must never fall back to receipt TOTAL labels.
        return bank
    candidates=[]
    negative_total=bool(CREDIT.search(text))
    lines=text.splitlines()
    for i,line in enumerate(lines):
        if TOTAL.search(line) and not EXCLUDE.search(line) and (not TAX.search(line) or GROSS.search(line)):
            value_line = line
            # At most the next two physical lines: optionally EUR, then one price.
            # Never scan through unrelated text to find a plausible amount.
            if not AMOUNT.search(line) and not re.search(r'\d', line) and i+1 < len(lines):
                next_index = i+1
                if CURRENCY_LINE.fullmatch(lines[next_index]):
                    next_index += 1
                if next_index < len(lines) and money_only(lines[next_index]):
                    value_line = lines[next_index]
            if negative_money(value_line):
                negative_total=True
                continue
            values = [amount_value(m.group()) for m in AMOUNT.finditer(value_line)
                      if not re.match(r'\s*%', value_line[m.end():])]
            for value in values:
                if value is not None:
                    candidates.append(value)
    amounts=set(candidates)
    amount=next(iter(amounts)) if len(amounts)==1 and not negative_total else None
    # Do not silently interpret another currency as EUR.
    if FOREIGN_CURRENCY.search(text):
        amount=None
    dates=set()
    for m in DATE_RE.finditer(text):
        try:
            if m.group(4):
                d=date(int(m.group(4)),int(m.group(5)),int(m.group(6)))
            else:
                year=int(m.group(3)); year=2000+year if year<100 else year
                d=date(year,int(m.group(2)),int(m.group(1)))
            if 2000 <= d.year <= 2100:
                dates.add(d.isoformat())
        except ValueError:
            pass
    return {'amount':amount, 'receiptDate': next(iter(dates)) if len(dates)==1 else None,
            'needsReview':True, 'ocrText':text[:30000],
            'bankTransaction':False, 'bankPending':False, 'bankIncoming':False,
            'warnings': [x for x in [('Tutarı kontrol edin.' if amount is None else ''),
                                      ('Fiş tarihini kontrol edin.' if len(dates)!=1 else '')] if x]}

def recognize_image(source: Path, target: Path):
    try:
        with Image.open(source) as image:
            if image.format not in ('JPEG','PNG','WEBP') or image.width*image.height>MAX_PIXELS:
                raise ValueError('Fotoğraf JPEG, PNG veya WEBP olmalı ve 16 megapikseli aşmamalı.')
            image.load()
            converted=ImageOps.exif_transpose(image).convert('RGB')
            converted.thumbnail((2400,2400))
            converted.save(target,'JPEG',quality=92)
    except (OSError, Image.DecompressionBombError) as exc:
        raise ValueError('Fotoğraf okunamadı.') from exc
    if not shutil.which('tesseract'):
        return {'amount':None,'receiptDate':None,'needsReview':True,'ocrText':'',
                'warnings':['OCR servisi kurulu değil; fotoğraf saklandı. Tutar ve tarihi kontrol edin.']}
    try:
        result=subprocess.run(['tesseract',str(target),'stdout','-l','eng','--psm','6'],capture_output=True,timeout=25,check=False)
        if result.returncode:
            raise ValueError('OCR işlemi tamamlanamadı.')
        return parse_receipt(result.stdout.decode('utf-8',errors='replace'))
    except (subprocess.TimeoutExpired, ValueError):
        return {'amount':None,'receiptDate':None,'needsReview':True,'ocrText':'',
                'warnings':['Fotoğraftaki yazı okunamadı. Tutar ve tarihi kontrol edin.']}
