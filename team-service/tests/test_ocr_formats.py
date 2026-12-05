"""Receipt-format regressions; synthetic text does not measure photo accuracy."""
import unittest

from ocr import parse_receipt


class ReceiptFormats(unittest.TestCase):
    def assert_amounts(self, texts, expected):
        for text in texts:
            with self.subTest(text=text):
                result = parse_receipt(text)
                self.assertEqual(result['amount'], expected)
                self.assertTrue(result['needsReview'])

    def test_explicit_tax_included_totals(self):
        self.assert_amounts([
            'TOTAAL INCL BTW EUR 42,80',
            'TOTAAL INCL. BTW 42,80',
            'TOTAAL INCLUSIEF BTW 42,80',
            'TOTAAL BTW INBEGREPEN 42,80',
            'TOTAL INCLUDING VAT 42.80',
            'TOTAL TTC 42,80',
            'TOPLAM KDV DAHIL 42,80',
        ], 42.8)

    def test_spaced_decimal_separator(self):
        self.assert_amounts([
            'TOTAAL EUR 42, 80', 'TOTAL 42. 80',
            'TOTAAL EUR 42,\t80', 'TOTAAL 42,\u00a080',
        ], 42.8)

    def test_attached_euro_currency(self):
        self.assert_amounts([
            'TOTAAL EUR12,34', 'TOTAAL 12,34EUR', 'TOTAAL €12,34',
        ], 12.34)

    def test_tax_excluded_total_does_not_compete_with_gross(self):
        self.assert_amounts([
            'TOTAAL EXCL. BTW 35,37\nBTW 7,43\nTOTAAL INCL. BTW 42,80',
            'TOTAAL EXCLBTW 35,37\nTOTAAL INCLBTW 42,80',
            'TOTAL EXCLUDING VAT 35.37\nTOTAL INCLUDING VAT 42.80',
        ], 42.8)

    def test_currency_only_bridge_line(self):
        self.assert_amounts([
            'TOTAAL\nEUR\n42,80', 'TOTAAL\n€\n42,80',
            'TOTAAL\nEUR:\n42, 80',
        ], 42.8)

    def test_immediate_money_only_line(self):
        self.assert_amounts([
            'TOTAAL\n42,80', 'TOTAAL\nEUR42,80', 'TOTAAL EUR\n42,80',
        ], 42.8)

    def test_following_product_tax_payment_rows_are_not_totals(self):
        self.assert_amounts([
            'TOTAL\nPRODUCT 42,80', 'TOTAL\nBTW 42,80',
            'TOTAL\nCASH 42,80', 'TOTAL\nSUBTOTAL 42,80',
            'TOTAL\nEUR\nVAT 42,80', 'TOTAL\nEUR\n42,80 42,80',
        ], None)

    def test_lookup_is_bounded_and_does_not_skip_text(self):
        self.assert_amounts([
            'TOTAL\nEUR\nEUR\n42,80', 'TOTAL\nTHANK YOU\n42,80',
            'TOTAL\n\n42,80', 'TOTAL\nEUR\n\n42,80',
            'TOTAL 42,8\n42,80',
        ], None)

    def test_prefix_negative_totals_block_positive_fallback(self):
        self.assert_amounts([
            'TOTAL -42,80\nTOTAL 42,80', 'TOTAL −42,80',
            'TOTAL - EUR42,80', 'TOTAL €-42,80',
            'TOTAL\nEUR\n-42,80', 'TOTAL\n- EUR42,80',
        ], None)

    def test_trailing_negative_totals_block_positive_fallback(self):
        self.assert_amounts([
            'TOTAAL 42,80-', 'TOTAAL 42,80 −', 'TOTAL EUR42,80-',
            'TOTAL 42,80EUR-', 'TOTAL\nEUR\n42,80-',
            'TOTAL 42,80-\nTOTAL 42,80',
        ], None)

    def test_parenthesized_totals_are_not_positive_expenses(self):
        self.assert_amounts([
            'TOTAL (42,80)', 'TOTAL (€42,80)', 'TOTAL (EUR42,80)',
            'TOTAL (42,80 EUR)', 'TOTAL\nEUR\n(42,80)',
            'TOTAL (42,80)\nTOTAL 42,80',
        ], None)

    def test_credit_and_refund_documents_do_not_propose_positive_totals(self):
        self.assert_amounts([
            'CREDITNOTA\nTOTAAL 42,80', 'CREDIT NOTE\nTOTAL 42,80',
            'REFUND\nTOTAL 42,80', 'AVOIR\nTOTAL 42,80',
            'İADE\nTOPLAM 42,80', 'TERUGBETALING\nTOTAAL 42,80',
        ], None)

    def test_credit_card_is_not_a_credit_note(self):
        self.assert_amounts(['CREDIT CARD\nTOTAL 42,80'], 42.8)

    def test_foreign_currency_cannot_be_interpreted_as_eur(self):
        self.assert_amounts([
            'TOTAL USD42.80', 'TOTAL 42,80USD', 'TOTAL 42,80TL',
            'TOTAL TRY42,80', 'TOTAL CHF42.80', 'TOTAL GBP42.80',
            'TOTAL PLN42,80', 'TOTAL CZK42,80', 'TOTAL HUF42,80',
            'TOTAL ₺42,80', 'TOTAL $42.80', 'TOTAL £42.80',
            'TOTAL\nUSD\n42,80', 'TOTAL\nEUR\n42,80TL',
        ], None)

    def test_mixed_currency_document_remains_unresolved(self):
        self.assert_amounts(['TOTAL EUR42,80\nCONVERSION USD46.20'], None)

    def test_ambiguous_distinct_totals_remain_unresolved(self):
        self.assert_amounts([
            'TOTAL 42,80\nTOTAL 48,20', 'TOTAAL 42,80 48,20',
            'TOTAL 42,80\nGRAND TOTAL 48,20',
        ], None)

    def test_tax_subtotal_cash_and_change_are_not_total_candidates(self):
        self.assert_amounts([
            'TOTAAL BTW 42,80', 'TOTAL VAT 42,80',
            'SUB TOTAL 42,80', 'TOTAL CASH 42,80',
            'TOTAL CHANGE 42,80', 'TOTAL DISCOUNT 42,80',
        ], None)

    def test_malformed_or_fractional_values_are_not_partially_read(self):
        self.assert_amounts([
            'TOTAAL 42,8', 'TOTAAL 42,800', 'TOTAAL 1,234.56',
            'TOTAAL 1.234.56', 'TOTAAL 42, 800',
        ], None)

    def test_repeated_identical_totals_are_one_proposal(self):
        self.assert_amounts(['TOTAL 42,80\nTOTAL EUR42,80'], 42.8)

    def test_percentage_is_not_a_money_candidate(self):
        self.assert_amounts(['TOTAAL INCL BTW 21,00% EUR42,80'], 42.8)

    def test_european_thousands_and_spaces(self):
        self.assert_amounts([
            'TOTAL 1.234,56', 'TOTAL 1 234,56', 'TOTAL 1\u00a0234, 56',
        ], 1234.56)

    def test_date_output_and_original_text_remain_unchanged(self):
        text = '04/12/2026\nTOTAAL INCL BTW EUR42, 80'
        result = parse_receipt(text)
        self.assertEqual(result['receiptDate'], '2026-12-04')
        self.assertEqual(result['ocrText'], text)
        self.assertEqual(result['warnings'], [])
        self.assertTrue(result['needsReview'])
        self.assertIsNone(parse_receipt(text + '\n05/12/2026')['receiptDate'])


if __name__ == '__main__':
    unittest.main()
