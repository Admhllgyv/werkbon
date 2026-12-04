"""Local OCR; all extracted monetary values remain unconfirmed proposals."""
from __future__ import annotations
from datetime import date, datetime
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

def parse_receipt(text: str):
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
