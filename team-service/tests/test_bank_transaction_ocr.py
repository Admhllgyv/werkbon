"""Sanitized bank-screen regressions: no account/card/person/reference data."""
import unittest

from ocr import parse_receipt


UI = 'Bedrag splitsen\nIk herken deze verrichting niet\nDetails van de verrichting'


def screen(amount='€ -16,17', when='3 december 2026',
           description='BETALING DEBIT MASTERCARD', extra='', ui=UI):
    return f'TESTWINKEL\n{when}\n{amount}\n{ui}\n{description}\n{extra}'


class BankTransactionOCR(unittest.TestCase):
    def test_pending_debit_mastercard_example(self):
        result = parse_receipt(screen(extra='In behandeling'))
        self.assertEqual(result['amount'], 16.17)
        self.assertEqual(result['receiptDate'], '2026-12-03')
        self.assertTrue(result['bankTransaction'])
        self.assertTrue(result['bankPending'])
        self.assertFalse(result['bankIncoming'])
        self.assertTrue(result['needsReview'])
        self.assertTrue(any('beklemede görünüyor' in w for w in result['warnings']))
        self.assertTrue(any('pozitif masraf tutarı önerisine' in w for w in result['warnings']))

    def test_booked_debit_mastercard_detail_repeats_header_amount(self):
        for description in ('DEBITMASTERCARD-BETALING VIA Google Pay 04/12',
                            'DEBITMASTERCARD-BETALING 04/12', 'DEBIT MASTERCARD - BETALING'):
            for extra in ('SYNTHETIC STORE NL 18,37 EUR KAART NR 0000',
                          'SYNTHETIC STORE NL 18, 37 EUR\nKAART NR 0000'):
                with self.subTest(description=description, extra=extra):
                    result = parse_receipt(screen('€ -18,37', '5 december 2026', description, extra))
                    self.assertEqual(result['amount'], 18.37)
                    self.assertEqual(result['receiptDate'], '2026-12-04' if '04/12' in description else '2026-12-05')
                    self.assertFalse(result['bankPending'])
                    self.assertTrue(result['needsReview'])

    def test_booked_purchase_date_takes_priority_and_resolves_year_boundary(self):
        for when, description, expected in (
            ('9 december 2026', 'DEBITMASTERCARD-BETALING VIA Google Pay 07/12', '2026-12-07'),
            ('2 januari 2027', 'DEBITMASTERCARD-BETALING 31/12', '2026-12-31'),
            ('2 maart 2027', 'DEBIT MASTERCARD - BETALING VIA Apple Pay\n28 / 02', '2027-02-28'),
            ('1 maart 2024', 'DEBITMASTERCARD-BETALING 29/02', '2024-02-29')):
            with self.subTest(when=when, description=description):
                result = parse_receipt(screen('€ -18,37', when, description,
                    'SYNTHETIC STORE 18,37 EUR KAART NR 0000\nREF TEST VAL. 05-12'))
                self.assertEqual(result['receiptDate'], expected)
                self.assertEqual(result['amount'], 18.37)
                self.assertTrue(any('Bankaya işlenme tarihi' in w for w in result['warnings']))

    def test_booked_purchase_date_requires_clear_evidence(self):
        booked = 'DEBITMASTERCARD-BETALING'
        for detail in ('31/02', '06/12', '01/10', '07/13', '04/12\n' + booked + ' 03/12'):
            with self.subTest(detail=detail):
                self.assertIsNone(parse_receipt(screen(when='5 december 2026',
                    description=booked + ' ' + detail))['receiptDate'])
        self.assertIsNone(parse_receipt(screen(when='', description=booked + ' 04/12'))['receiptDate'])
        self.assertIsNone(parse_receipt(screen(when='5 december 2026', description=booked + ' 04/12',
                                              extra='03/12/2026'))['receiptDate'])
        self.assertEqual(parse_receipt(screen(when='5 december 2026', description=booked,
                                              extra='REF TEST VAL. 03-12'))['receiptDate'], '2026-12-05')
        self.assertEqual(parse_receipt(screen(when='5 december 2026', extra='In behandeling'))['receiptDate'], '2026-12-05')

    def test_booked_detail_disagreement_or_missing_sign_stays_unresolved(self):
        for extra in ('STORE 18,38 EUR KAART', 'STORE 18 EUR KAART', 'STORE +18,37 EUR KAART',
                      'STORE -18,37 EUR KAART', 'STORE 18,37 EUR KOSTEN',
                      'STORE 18,37 EUR KAART\nKOSTEN 1,00', 'STORE 18,37 EUR KAART\nUSD 18,37',
                      'STORE 18,37 EUR KAART\nREFUND'):
            with self.subTest(extra=extra):
                self.assertIsNone(parse_receipt(screen('€ -18,37',
                    description='DEBITMASTERCARD-BETALING', extra=extra))['amount'])
        self.assertIsNone(parse_receipt(screen('€ 18,37', description='DEBITMASTERCARD-BETALING',
                                            extra='STORE 18,37 EUR KAART'))['amount'])

    def test_bancontact_example_with_matching_numeric_date(self):
        result = parse_receipt(screen('€ -49,00', '2 december 2026',
                                      'BANCONTACT-AANKOOP', '02/12/26'))
        self.assertEqual(result['amount'], 49.0)
        self.assertEqual(result['receiptDate'], '2026-12-02')
        self.assertTrue(result['bankTransaction'])
        self.assertFalse(result['bankPending'])
        self.assertFalse(result['bankIncoming'])

    def test_compact_pending_debit_example(self):
        result = parse_receipt(screen('€-23,21', '4 december2026',
                                      'BETALINGDEBITMASTERCARD', 'Inbehandeling'))
        self.assertEqual(result['amount'], 23.21)
        self.assertEqual(result['receiptDate'], '2026-12-04')
        self.assertTrue(result['bankPending'])

    def test_eur_spelling_unicode_minus_and_spaced_decimal(self):
        for value in ('EUR -16,17', 'EUR−16,17', '-EUR16,17', '-16,17 EUR', '€ -16, 17'):
            with self.subTest(value=value):
                self.assertEqual(parse_receipt(screen(value))['amount'], 16.17)

    def test_any_two_different_ui_markers_recognize_bank_context(self):
        labels = UI.splitlines()
        for ui in ('\n'.join(labels[:2]), '\n'.join(labels[1:]), '\n'.join(labels[::2])):
            with self.subTest(ui=ui):
                result = parse_receipt(screen(ui=ui))
                self.assertTrue(result['bankTransaction'])
                self.assertEqual(result['amount'], 16.17)

    def test_line_wrapped_or_compact_ui_markers(self):
        result = parse_receipt(screen(ui='Bedragsplitsen\nIk herken deze\nverrichting niet'))
        self.assertTrue(result['bankTransaction'])
        self.assertEqual(result['amount'], 16.17)

    def test_one_ui_marker_or_repeated_same_marker_is_not_bank_context(self):
        for ui in ('Bedrag splitsen', 'Bedrag splitsen\nBedrag splitsen', ''):
            with self.subTest(ui=ui):
                result = parse_receipt(screen(ui=ui))
                self.assertFalse(result['bankTransaction'])
                self.assertIsNone(result['amount'])

    def test_explicit_card_purchase_required(self):
        for description in ('', 'BETALING', 'MASTERCARD', 'CARD', 'Automatische incasso'):
            with self.subTest(description=description):
                result = parse_receipt(screen(description=description))
                self.assertTrue(result['bankTransaction'])
                self.assertIsNone(result['amount'])

    def test_unsigned_positive_amount_is_not_assumed_expense_or_incoming(self):
        result = parse_receipt(screen('EUR16,17'))
        self.assertIsNone(result['amount'])
        self.assertFalse(result['bankIncoming'])

    def test_explicit_positive_amount_is_incoming(self):
        for value in ('EUR +16,17', '+16,17 EUR', '+€16,17'):
            with self.subTest(value=value):
                result = parse_receipt(screen(value))
                self.assertIsNone(result['amount'])
                self.assertTrue(result['bankIncoming'])
                self.assertTrue(any('Gelen ödeme veya iade' in w for w in result['warnings']))

    def test_refund_and_incoming_labels_block_expense_even_with_minus(self):
        for label in ('TERUGBETALING', 'REFUND', 'CREDITNOTA', 'BIJSCHRIJVING', 'INKOMEND', 'TERUGSTORTING'):
            with self.subTest(label=label):
                result = parse_receipt(screen(extra=label))
                self.assertIsNone(result['amount'])
                self.assertTrue(result['bankIncoming'])

    def test_restitutie_and_ontvangen_are_incoming_bank_labels(self):
        for label in ('RESTITUTIE', 'ONTVANGEN'):
            with self.subTest(label=label):
                result = parse_receipt(screen(extra=label))
                self.assertTrue(result['bankTransaction'])
                self.assertTrue(result['bankIncoming'])
                self.assertIsNone(result['amount'])

    def test_foreign_or_missing_currency_is_not_expense(self):
        for value in ('USD -16.17', 'CHF -16,17', '£-16.17', 'TRY-16,17', '-16,17', '-16,17TL'):
            with self.subTest(value=value):
                self.assertIsNone(parse_receipt(screen(value))['amount'])

    def test_mixed_currency_is_not_expense(self):
        self.assertIsNone(parse_receipt(screen(extra='CONVERSION USD 17.50'))['amount'])
        self.assertIsNone(parse_receipt(screen(extra='Valuta USD'))['amount'])

    def test_multiple_amounts_even_identical_are_not_automatically_selected(self):
        for extra in ('€ 42,80', '16,17', '€ -16,17', '€ 100'):
            with self.subTest(extra=extra):
                self.assertIsNone(parse_receipt(screen(extra=extra))['amount'])

    def test_statements_balances_and_transfers_are_blocked(self):
        for label in ('Rekeningafschrift', 'Transactieoverzicht', 'SALDO', 'BALANCE',
                      'OVERSCHRIJVING', 'OVERBOEKING', 'TRANSFER', 'SEPA'):
            with self.subTest(label=label):
                self.assertIsNone(parse_receipt(screen(extra=label))['amount'])

    def test_bankafschrift_and_geldopname_block_card_purchase_proposal(self):
        for label in ('BANKAFSCHRIFT', 'GELDOPNAME'):
            with self.subTest(label=label):
                result = parse_receipt(screen(extra=label))
                self.assertTrue(result['bankTransaction'])
                self.assertFalse(result['bankIncoming'])
                self.assertIsNone(result['amount'])

    def test_bank_context_never_falls_back_to_total_label(self):
        for text in (
            f'{UI}\nTOTAL EUR42,80\n3 december 2026',
            screen(description='', extra='TOTAL 42,80'),
            screen('EUR +16,17', extra='TOTAL 42,80'),
            screen(extra='REFUND\nTOTAL 42,80'),
        ):
            with self.subTest(text=text):
                result = parse_receipt(text)
                self.assertTrue(result['bankTransaction'])
                self.assertIsNone(result['amount'])

    def test_pending_is_only_evidence_from_image(self):
        for label in ('In behandeling', 'pending', 'Gereserveerd'):
            with self.subTest(label=label):
                result = parse_receipt(screen(extra=label))
                self.assertTrue(result['bankPending'])
                self.assertEqual(result['amount'], 16.17)
                self.assertTrue(any('Görüntüde' in w and 'beklemede' in w for w in result['warnings']))

    def test_multiple_matching_bank_dates_form_one_date(self):
        result = parse_receipt(screen(when='3 DECEMBER 2026', extra='03/12/26\n03-12-2026'))
        self.assertEqual(result['receiptDate'], '2026-12-03')

    def test_conflicting_bank_dates_are_unknown(self):
        for extra in ('04/12/26', '4 december 2026', '03/12/2025'):
            with self.subTest(extra=extra):
                result = parse_receipt(screen(extra=extra))
                self.assertIsNone(result['receiptDate'])
                self.assertTrue(any('İşlem tarihini' in w for w in result['warnings']))

    def test_invalid_or_missing_bank_dates_are_unknown(self):
        for when in ('31 november 2026', '29 februari 2025', '', '3 december 1900'):
            with self.subTest(when=when):
                self.assertIsNone(parse_receipt(screen(when=when))['receiptDate'])

    def test_dutch_month_names(self):
        months = ('januari', 'februari', 'maart', 'april', 'mei', 'juni',
                  'juli', 'augustus', 'september', 'oktober', 'november', 'december')
        for number, name in enumerate(months, 1):
            with self.subTest(month=name):
                self.assertEqual(parse_receipt(screen(when=f'4 {name} 2026'))['receiptDate'],
                                 f'2026-{number:02d}-04')

    def test_bank_numeric_date_without_month_date(self):
        self.assertEqual(parse_receipt(screen(when='04/12/26'))['receiptDate'], '2026-12-04')

    def test_parentheses_and_double_signs_are_not_interpreted_as_debits(self):
        for value in ('(€16,17)', '(€-16,17)', 'EUR --16,17', 'EUR +-16,17', '€16,17-'):
            with self.subTest(value=value):
                self.assertIsNone(parse_receipt(screen(value))['amount'])

    def test_money_line_cannot_contain_unrelated_text(self):
        self.assertIsNone(parse_receipt(screen('OTHER 16,17 EUR'))['amount'])

    def test_zero_and_out_of_range_bank_values_remain_unknown(self):
        for value in ('EUR -0,00', 'EUR -1000001,00'):
            with self.subTest(value=value):
                self.assertIsNone(parse_receipt(screen(value))['amount'])

    def test_ordinary_receipt_dates_and_negative_guards_are_unchanged(self):
        for text in ('TOTAAL -16,17', 'CREDITNOTA\nTOTAL 16,17', 'TOTAL (16,17)', 'TOTAL 16,17-'):
            with self.subTest(text=text):
                result = parse_receipt(text)
                self.assertIsNone(result['amount'])
                self.assertFalse(result['bankTransaction'])
                self.assertFalse(result['bankPending'])
                self.assertFalse(result['bankIncoming'])
        self.assertIsNone(parse_receipt('TOTAAL 16,17\n3 december 2026')['receiptDate'])
        self.assertEqual(parse_receipt('TOTAAL 16,17\n03/12/26')['receiptDate'], '2026-12-03')

    def test_bank_result_remains_reviewable_and_retains_source_text(self):
        text = screen()
        result = parse_receipt(text)
        self.assertTrue(result['needsReview'])
        self.assertEqual(result['ocrText'], text)
        self.assertTrue(any('banka işlem ekranı' in w for w in result['warnings']))


if __name__ == '__main__':
    unittest.main()
