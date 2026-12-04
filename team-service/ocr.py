"""Local OCR; all extracted monetary values remain unconfirmed proposals."""
from __future__ import annotations
from datetime import date, datetime
from decimal import Decimal, InvalidOperation
from pathlib import Path
import re, subprocess, shutil
from PIL import Image, ImageOps

MAX_PIXELS = 16_000_000
TOTAL = re.compile(r'\b(totaal|total|toplam|te\s*betalen|amount\s*due|grand\s*total|net\s*a\s*payer|a\s*payer)\b', re.I)
EXCLUDE = re.compile(r'\b(subtotaal|subtotal|sub\s*total|btw|vat|tax|tva|kdv|wisselgeld|change|cash|contant|paid|betaald|discount|korting)\b', re.I)
AMOUNT = re.compile(r'(?<!\d)(\d{1,3}(?:[ .]\d{3})*[,.]\d{2}|\d+[,.]\d{2})(?!\d)')
DATE_RE = re.compile(r'\b(\d{1,2})[./-](\d{1,2})[./-](\d{2}|\d{4})\b|\b(20\d{2})-(\d{2})-(\d{2})\b')

def amount_value(raw):
    cleaned = raw.replace(' ','')
    if ',' in cleaned:
        cleaned = cleaned.replace('.','').replace(',','.')
    try:
        value = Decimal(cleaned)
        return float(value) if Decimal('0') < value <= Decimal('1000000') else None
    except InvalidOperation:
        return None

def parse_receipt(text: str):
    candidates=[]
    negative_total=False
    lines=text.splitlines()
    for i,line in enumerate(lines):
        if TOTAL.search(line) and not EXCLUDE.search(line):
            if re.search(r'[-−]\s*\d',line):
                negative_total=True
                continue
            values = [amount_value(x) for x in AMOUNT.findall(line)]
            if not values and i+1 < len(lines) and not EXCLUDE.search(lines[i+1]):
                if re.search(r'[-−]\s*\d',lines[i+1]): negative_total=True
                else: values=[amount_value(x) for x in AMOUNT.findall(lines[i+1])]
            for value in values:
                if value is not None:
                    candidates.append(value)
    amounts=set(candidates)
    amount=next(iter(amounts)) if len(amounts)==1 and not negative_total else None
    # Do not silently interpret another currency as EUR.
    if re.search(r'\b(USD|GBP|CHF|TRY|PLN|RON)\b|[$£]',text,re.I):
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
