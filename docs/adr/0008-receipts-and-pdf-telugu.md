# ADR-0008: Receipts and Telugu-capable PDFs

Status: Accepted — 2026-11-28 (M3)

## Context
Spec §2/§9: receipts only after verified capture or manual confirmation, unique tenant-scoped number, localized PDF, reversed
receipts clearly marked; Telugu shaping in PDFs must actually render correctly with licensed embedded fonts. PDFBox (Apache-2.0)
does not shape Telugu (conjuncts, vowel-sign reordering); iText's shaping add-on is commercial.

## Decision
* One `receipts` row per payment, issued in the same transaction as confirmation/capture, number `RCP-000001` from
  `document_sequences`. Status follows the payment: `ISSUED`, `PARTIALLY_REFUNDED`, `REVERSED`.
* The PDF is rendered **on demand** from database records (so status is always current); `storage_key` stays empty until object
  storage exists. Responses are `Cache-Control: no-store`; access is row-scoped (residents: own flats, else 404).
* Text is shaped by the JDK's OpenType engine (HarfBuzz) with **Noto Sans / Noto Sans Telugu (SIL OFL 1.1, bundled in
  `resources/fonts`)** and painted as vector glyph outlines in PDFBox; an invisible text layer with the same fonts embedded keeps
  the document searchable/copyable. `ReceiptPdfRendererTest` checks embedding and extracted text and writes PNG previews to
  `target/receipt-previews/` for the visual check (verified 2026-11-28: conjuncts render correctly).
* Receipt notifications go through the transactional outbox (`RECEIPT_ISSUED`, ids only) and are delivered by a scheduled
  dispatcher with backoff and DEAD status.

## Consequences
* Correct shaping in every viewer without a commercial library; Telugu text extraction may differ slightly from the visible
  shaping (search layer only). The Docker runtime needs fontconfig/freetype (present in `eclipse-temurin` images) and runs with
  `-Djava.awt.headless=true`.
* Telugu labels are drafts pending native-speaker review. The receipt is not a tax invoice (stated on the document).
