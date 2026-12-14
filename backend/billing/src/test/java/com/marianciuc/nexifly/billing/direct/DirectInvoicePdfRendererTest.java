package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.lowagie.text.pdf.PdfDictionary;
import com.lowagie.text.pdf.PdfName;
import com.lowagie.text.pdf.PdfObject;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.ksef.KsefProperties;
import com.marianciuc.nexifly.billing.ksef.KsefQr;
import org.junit.jupiter.api.Test;

/** PDF of the direct invoice kinds: headings, stored amounts, the KSeF block. Text is read back with PdfTextExtractor. */
class DirectInvoicePdfRendererTest {

    static final Instant ISSUED = Instant.parse("2026-12-07T10:00:00Z");
    static final String SELLER_NIP = "7122903451";
    static final String KSEF_NUMBER = "7122903451-20261207-0A1B2C3D4E5F-AB";
    static final String SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    final InvoiceRateTotals rateTotals = mock(InvoiceRateTotals.class);
    final InvoiceAdvanceRepository advances = mock(InvoiceAdvanceRepository.class);
    final InvoiceRepository invoices = mock(InvoiceRepository.class);
    final KsefQr qr = new KsefQr(new KsefProperties("off", false, null, null, "", null, 20));
    final DirectInvoicePdfRenderer renderer = new DirectInvoicePdfRenderer(rateTotals, advances, invoices, qr);

    static Invoice invoice(InvoiceKind kind, String faKind) {
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setNumber(switch (kind) {
            case PROFORMA -> "PRO/2026/12/00001";
            case ADVANCE -> "FZ/2026/12/00001";
            case DIRECT_CORRECTION -> "FK/2026/12/00001";
            default -> "FV/2026/12/00001";
        });
        inv.setKind(kind);
        inv.setFaKind(faKind);
        inv.setStatus(InvoiceStatus.ISSUED);
        inv.setIssuerName("Agro-Pol sp. z o.o.");
        inv.setIssuerNip(SELLER_NIP);
        inv.setIssuerStreet("ul. Zemborzycka 112");
        inv.setIssuerPostalCode("20-445");
        inv.setIssuerCity("Lublin");
        inv.setIssuerCountry("PL");
        inv.setBuyerName("Mega-Trade S.A.");
        inv.setBuyerNip("7781405674");
        inv.setBuyerStreet("ul. Głogowska 218");
        inv.setBuyerPostalCode("60-104");
        inv.setBuyerCity("Poznań");
        inv.setBuyerCountry("PL");
        inv.setIssuedAt(ISSUED);
        inv.setSaleDate(LocalDate.parse("2026-12-05"));
        inv.setSalesOrderNumber("ZS/2026/12/0007");
        inv.setNet(new BigDecimal("100.00"));
        inv.setVat(new BigDecimal("23.00"));
        inv.setGross(new BigDecimal("123.00"));
        inv.setKsefStatus(KsefStatus.NOT_APPLICABLE);
        return inv;
    }

    static InvoiceLine line(String name, String qty, String price, String net, String vatCode) {
        InvoiceLine l = new InvoiceLine();
        l.setId(UUID.randomUUID());
        l.setName(name);
        l.setQuantity(new BigDecimal(qty));
        l.setUnit("szt.");
        l.setUnitPriceNet(new BigDecimal(price));
        l.setVatCode(vatCode);
        l.setNet(new BigDecimal(net));
        l.setVat(BigDecimal.ZERO);
        l.setGross(new BigDecimal(net));
        return l;
    }

    static Invoice vat() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        inv.addLine(line("Środek czyszczący", "10", "10.0000", "100.00", "23"));
        return inv;
    }

    String text(Invoice inv) throws Exception {
        PdfReader reader = new PdfReader(renderer.render(inv));
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        StringBuilder all = new StringBuilder();
        for (int p = 1; p <= reader.getNumberOfPages(); p++) {
            all.append(extractor.getTextFromPage(p)).append('\n');
        }
        return all.toString();
    }

    int images(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(pdf);
        int n = 0;
        for (int p = 1; p <= reader.getNumberOfPages(); p++) {
            PdfDictionary resources = reader.getPageN(p).getAsDict(PdfName.RESOURCES);
            PdfDictionary xobjects = resources == null ? null : resources.getAsDict(PdfName.XOBJECT);
            if (xobjects == null) {
                continue;
            }
            for (PdfName key : xobjects.getKeys()) {
                PdfObject o = PdfReader.getPdfObject(xobjects.get(key));
                if (o instanceof com.lowagie.text.pdf.PRStream s && PdfName.IMAGE.equals(s.get(PdfName.SUBTYPE))) {
                    n++;
                }
            }
        }
        return n;
    }

    @Test
    void supportsExactlyTheDirectKinds() {
        for (InvoiceKind kind : InvoiceKind.values()) {
            Invoice inv = new Invoice();
            inv.setKind(kind);
            assertThat(renderer.supports(inv)).isEqualTo(kind.isDirect());
        }
    }

    @Test
    void headingPerKind() throws Exception {
        Invoice proforma = invoice(InvoiceKind.PROFORMA, null);
        proforma.addLine(line("Towar", "1", "100.0000", "100.00", "23"));
        assertThat(text(proforma)).contains("FAKTURA PRO FORMA", "PRO/2026/12/00001", "Dokument nie jest fakturą VAT")
                .contains("KSeF: nie dotyczy");

        Invoice advance = invoice(InvoiceKind.ADVANCE, "ZAL");
        advance.addLine(line("Zaliczka", "1", "100.0000", "100.00", "23"));
        advance.setAdvancePaidAt(LocalDate.parse("2026-12-06"));
        assertThat(text(advance)).contains("FAKTURA ZALICZKOWA", "FZ/2026/12/00001", "2026-12-06")
                .doesNotContain("Dokument nie jest fakturą VAT");

        String plain = text(vat());
        assertThat(plain).contains("FAKTURA VAT", "FV/2026/12/00001", "Do zapłaty: 123.00 PLN",
                "sto dwadzieścia trzy złote 00/100").doesNotContain("Rozliczenie zaliczek");

        Invoice correction = correction();
        // PdfTextExtractor decodes Ą, ż and ń of the Cp1250 Differences wrongly (a real reader shows them right), so
        // the assertions stay clear of those three letters
        assertThat(text(correction)).contains("FAKTURA KORYGUJ", "CA nr FK/2026/12/00001");
    }

    @Test
    void settlementShowsTheAdvancesItDeductedAndTheStoredFullValue() throws Exception {
        Invoice roz = invoice(InvoiceKind.DIRECT, "ROZ");
        roz.addLine(line("Środek czyszczący", "10", "100.0000", "1000.00", "23"));
        roz.setNet(new BigDecimal("243.90"));
        roz.setVat(new BigDecimal("56.10"));
        roz.setGross(new BigDecimal("300.00"));
        when(rateTotals.find(roz.getId())).thenReturn(List.of(
                new RateTotal("23", new BigDecimal("1000.00"), new BigDecimal("230.00"), new BigDecimal("1230.00"))));
        Invoice advance = invoice(InvoiceKind.ADVANCE, "ZAL");
        advance.setNumber("FZ/2026/11/00004");
        InvoiceAdvance deduction = new InvoiceAdvance();
        deduction.setInvoiceId(roz.getId());
        deduction.setAdvanceInvoiceId(advance.getId());
        deduction.setVatCode("23");
        deduction.setGross(new BigDecimal("930.00"));
        when(advances.findByInvoiceId(roz.getId())).thenReturn(List.of(deduction));
        when(invoices.findAllById(any())).thenReturn(List.of(advance));

        String text = text(roz);

        assertThat(text).contains("FAKTURA VAT", "Rozliczenie zaliczek", "FZ/2026/11/00004", "930.00",
                "1230.00", "1000.00", "230.00", "Do zapłaty: 300.00 PLN", "trzysta złotych 00/100");
    }

    @Test
    void settlementWithoutDeductionsStillPrintsAsASettlement() throws Exception {
        Invoice roz = invoice(InvoiceKind.DIRECT, "ROZ");
        roz.addLine(line("Towar", "1", "100.0000", "100.00", "23"));
        when(rateTotals.find(roz.getId())).thenReturn(List.of(
                new RateTotal("23", new BigDecimal("100.00"), new BigDecimal("23.00"), new BigDecimal("123.00"))));
        when(advances.findByInvoiceId(roz.getId())).thenReturn(List.of());

        assertThat(text(roz)).contains("Rozliczenie zaliczek", "brak odliczonych zaliczek", "Do zapłaty: 123.00 PLN");
    }

    @Test
    void invoiceWithoutStoredRateTotalsStillRendersFromItsLines() throws Exception {
        Invoice inv = vat();
        when(rateTotals.find(inv.getId())).thenReturn(List.of());

        assertThat(text(inv)).contains("23 %", "100.00", "23.00", "123.00", "Środek czyszczący");
    }

    @Test
    void unitPriceIsPrintedAsStoredNeverMultipliedByTheBaseQuantity() throws Exception {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        InvoiceLine l = line("Paleta", "2", "12.5000", "25.00", "23");
        l.setBaseQuantity(48);
        inv.addLine(l);

        assertThat(text(inv)).contains("12.5000").doesNotContain("600");
    }

    @Test
    void acceptedShowsKsefNumberAndQrImage() throws Exception {
        Invoice inv = vat();
        inv.setKsefStatus(KsefStatus.ACCEPTED);
        inv.setKsefNumber(KSEF_NUMBER);
        inv.setXmlSha256(SHA);

        assertThat(text(inv)).contains("Numer KSeF: " + KSEF_NUMBER);
        assertThat(images(renderer.render(inv))).isEqualTo(1);
        // the placed image, not a constant: its code body (without the 4-module quiet zone) is at least 25 mm
        float side = placedImageSide(renderer.render(inv));
        int modules = com.google.zxing.qrcode.encoder.Encoder.encode(
                qr.url(SELLER_NIP, LocalDate.of(2026, 12, 7), SHA), com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M)
                .getMatrix().getWidth();
        float bodyMm = side * modules / (modules + 2 * 4) / 72f * 25.4f;
        assertThat(bodyMm).isGreaterThanOrEqualTo(25f);
        assertThat(images(renderer.render(vat()))).isZero();
    }

    @Test
    void theQrCodeInThePdfDecodesAtItsPlacedSize() throws Exception {
        Invoice inv = vat();
        inv.setKsefStatus(KsefStatus.ACCEPTED);
        inv.setKsefNumber(KSEF_NUMBER);
        inv.setXmlSha256(SHA);
        byte[] pdf = renderer.render(inv);

        java.awt.image.BufferedImage embedded = embeddedImage(pdf);
        // what a printer or a screen at 150 dpi shows: the image area-averaged to its placed side
        int side = Math.round(placedImageSide(pdf) / 72f * 150f);
        java.awt.image.BufferedImage placed = new java.awt.image.BufferedImage(side, side,
                java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D g = placed.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(embedded.getScaledInstance(side, side, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null);
        g.dispose();
        int[] pixels = placed.getRGB(0, 0, side, side, null, 0, side);
        var bitmap = new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(
                new com.google.zxing.RGBLuminanceSource(side, side, pixels)));

        assertThat(new com.google.zxing.qrcode.QRCodeReader().decode(bitmap).getText())
                .isEqualTo(qr.url(SELLER_NIP, LocalDate.of(2026, 12, 7), SHA));
    }

    /** The one image of page 1, read back from its PDF stream (1 or 8 bits, gray or RGB). */
    static java.awt.image.BufferedImage embeddedImage(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(pdf);
        PdfDictionary xobjects = reader.getPageN(1).getAsDict(PdfName.RESOURCES).getAsDict(PdfName.XOBJECT);
        for (PdfName key : xobjects.getKeys()) {
            PdfObject o = PdfReader.getPdfObject(xobjects.get(key));
            if (o instanceof com.lowagie.text.pdf.PRStream s && PdfName.IMAGE.equals(s.get(PdfName.SUBTYPE))) {
                int w = ((com.lowagie.text.pdf.PdfNumber) PdfReader.getPdfObject(s.get(PdfName.WIDTH))).intValue();
                int h = ((com.lowagie.text.pdf.PdfNumber) PdfReader.getPdfObject(s.get(PdfName.HEIGHT))).intValue();
                int bpc = ((com.lowagie.text.pdf.PdfNumber) PdfReader.getPdfObject(s.get(PdfName.BITSPERCOMPONENT)))
                        .intValue();
                byte[] data = PdfReader.getStreamBytes(s);
                int rowBytes = data.length / h; // gray or RGB, 1 or 8 bits: the first component is the luminance
                int bytesPerPixel = bpc == 1 ? 0 : rowBytes / w;
                java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(w, h,
                        java.awt.image.BufferedImage.TYPE_INT_RGB);
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int v = bpc == 1 ? ((data[y * rowBytes + x / 8] >> (7 - x % 8)) & 1) * 255
                                : data[y * rowBytes + x * bytesPerPixel] & 0xFF;
                        image.setRGB(x, y, (v << 16) | (v << 8) | v);
                    }
                }
                return image;
            }
        }
        throw new AssertionError("no image on page 1");
    }

    @Test
    void acceptedWithoutAStoredHashPrintsNeitherNumberNorQr() throws Exception {
        Invoice inv = vat();
        inv.setKsefStatus(KsefStatus.ACCEPTED);
        inv.setKsefNumber(KSEF_NUMBER);

        assertThat(text(inv)).doesNotContain(KSEF_NUMBER).contains("KSeF: oczekuje na nadanie numeru");
        assertThat(images(renderer.render(inv))).isZero();
    }

    @Test
    void pendingRejectedAndNotApplicableShowTheirLine() throws Exception {
        Invoice pending = vat();
        pending.setKsefStatus(KsefStatus.PENDING);
        assertThat(text(pending)).contains("KSeF: oczekuje na nadanie numeru");
        pending.setKsefStatus(KsefStatus.SENT);
        assertThat(text(pending)).contains("KSeF: oczekuje na nadanie numeru");

        Invoice rejected = vat();
        rejected.setKsefStatus(KsefStatus.REJECTED);
        rejected.setKsefErrorCode("KSEF_21405");
        assertThat(text(rejected)).contains("KSeF: odrzucona (KSEF_21405)");

        Invoice off = vat();
        assertThat(text(off)).contains("KSeF: nie dotyczy (KSeF wyłączony)");

        Invoice noNip = vat();
        noNip.setBuyerNip(null);
        assertThat(text(noNip)).contains("KSeF: nie dotyczy (nabywca bez NIP)");

        Invoice proforma = invoice(InvoiceKind.PROFORMA, null);
        proforma.addLine(line("Towar", "1", "100.0000", "100.00", "23"));
        assertThat(text(proforma)).contains("KSeF: nie dotyczy (pro forma)");
    }

    @Test
    void buyerWithoutNipPrintsNoNipLine() throws Exception {
        Invoice inv = vat();
        inv.setBuyerNip(null);

        String text = text(inv);

        assertThat(text).contains("NIP: " + SELLER_NIP);
        assertThat(text.split("NIP:", -1)).hasSize(2);
        assertThat(text).contains("ul. Głogowska 218", "60-104 Pozna");
    }

    Invoice correction() {
        Invoice original = invoice(InvoiceKind.DIRECT, "VAT");
        original.setNumber("FV/2026/12/00009");
        original.setIssuedAt(Instant.parse("2026-12-01T09:00:00Z"));
        original.setKsefNumber("7122903451-20261201-AAAAAAAAAAAA-11");
        Invoice c = invoice(InvoiceKind.DIRECT_CORRECTION, "KOR");
        c.setCorrectsInvoiceId(original.getId());
        c.setReason("Zwrot towaru");
        c.setNet(new BigDecimal("-50.00"));
        c.setVat(new BigDecimal("-11.50"));
        c.setGross(new BigDecimal("-61.50"));
        InvoiceLine row = line("Środek czyszczący", "5", "10.0000", "50.00", "23");
        row.setBeforeQuantity(new BigDecimal("10"));
        row.setBeforeUnitPriceNet(new BigDecimal("10.0000"));
        row.setBeforeVatCode("23");
        row.setBeforeNet(new BigDecimal("100.00"));
        c.addLine(row);
        when(invoices.findById(original.getId())).thenReturn(Optional.of(original));
        when(rateTotals.find(c.getId())).thenReturn(List.of(
                new RateTotal("23", new BigDecimal("-50.00"), new BigDecimal("-11.50"), new BigDecimal("-61.50"))));
        return c;
    }

    @Test
    void correctionShowsBeforeAndAfterRows() throws Exception {
        String text = text(correction());

        assertThat(text).contains("Przed korektą", "Po korekcie", "100.00", "50.00",
                "Korekta faktury nr FV/2026/12/00009 z dnia 2026-12-01",
                "Numer KSeF faktury korygowanej: 7122903451-20261201-AAAAAAAAAAAA-11", "Przyczyna korekty: Zwrot towaru",
                "-50.00", "-11.50", "-61.50", "Kwota korekty (do zwrotu): -61.50 PLN", "minus sześćdziesiąt jeden");
    }

    @Test
    void paymentBlockAndSplitPaymentNote() throws Exception {
        Invoice inv = vat();
        inv.setDueAt(Instant.parse("2026-12-21T10:00:00Z"));
        inv.setPaymentMethod("PRZELEW");
        inv.setIssuerIban("PL27114020040000300201355387");
        inv.setSplitPayment(true);

        assertThat(text(inv)).contains("Termin płatności: 2026-12-21", "Forma płatności: przelew",
                "Rachunek bankowy: PL27114020040000300201355387", "Mechanizm podzielonej płatności");

        Invoice plain = vat();
        assertThat(text(plain)).doesNotContain("Mechanizm podzielonej płatności", "Rachunek bankowy");
    }

    @Test
    void zwLineShowsExemptionBasis() throws Exception {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        inv.addLine(line("Usługa medyczna", "1", "100.0000", "100.00", "ZW"));
        inv.setVat(BigDecimal.ZERO.setScale(2));
        inv.setGross(new BigDecimal("100.00"));
        inv.setExemptionBasisKind("USTAWA");
        inv.setExemptionBasisText("art. 43 ust. 1 pkt 18 ustawy o VAT");
        when(rateTotals.find(inv.getId())).thenReturn(List.of(
                new RateTotal("ZW", new BigDecimal("100.00"), new BigDecimal("0.00"), new BigDecimal("100.00"))));

        assertThat(text(inv)).contains("zw", "podstawa zwolnienia z VAT (przepis ustawy): art. 43 ust. 1 pkt 18 ustawy o VAT");
        assertThat(text(vat())).doesNotContain("podstawa zwolnienia");
    }

    @Test
    void pdfKeepsPolishLettersAmpersandAndAngleBrackets() throws Exception {
        Invoice inv = vat();
        inv.setBuyerName("Zakład „Żółć” & Syn <Kraków>");

        assertThat(text(inv)).contains("Zakład „Żółć” & Syn <Kraków>");
    }

    @Test
    void addressesFallBackToTheOneLineAddressAndForeignCountriesAreNamed() throws Exception {
        Invoice inv = vat();
        inv.setIssuerStreet(null);
        inv.setIssuerPostalCode(null);
        inv.setIssuerCity(null);
        inv.setIssuerAddress("ul. Stara 1, 20-001 Lublin"); // a profile from before V3
        inv.setBuyerCountry("de");
        inv.setBuyerStreet(null);
        inv.setBuyerPostalCode(null);
        inv.setBuyerCity(null);
        inv.setBuyerAddress(null);

        String text = text(inv);

        assertThat(text).contains("ul. Stara 1, 20-001 Lublin", "DE");
    }

    @Test
    void deliveryPeriodReplacesTheSaleDateAndOptionalPartsStayOut() throws Exception {
        Invoice inv = vat();
        inv.setSaleDateFrom(LocalDate.parse("2026-12-01"));
        inv.setSalesOrderNumber(null);
        inv.setKsefStatus(null);
        inv.setKsefErrorCode(null);

        assertThat(text(inv)).contains("Okres dostawy: 2026-12-01 – 2026-12-05", "KSeF: nie dotyczy")
                .doesNotContain("Data sprzedaży", "Zamówienie:", "Termin płatności");

        inv.setKsefStatus(KsefStatus.REJECTED);
        assertThat(text(inv)).contains("KSeF: odrzucona (—)");
    }

    @Test
    void acceptedInvoiceOfASellerWithoutNipStillShowsItsNumberButNoQr() throws Exception {
        Invoice inv = vat();
        inv.setIssuerNip(null);
        inv.setKsefStatus(KsefStatus.ACCEPTED);
        inv.setKsefNumber(KSEF_NUMBER);
        inv.setXmlSha256(SHA);

        assertThat(text(inv)).contains("Numer KSeF: " + KSEF_NUMBER);
        assertThat(images(renderer.render(inv))).isZero();
    }

    @Test
    void advanceWithoutPaymentDateAndUnknownPaymentMethodAndExemptionKind() throws Exception {
        Invoice inv = invoice(InvoiceKind.ADVANCE, "ZAL");
        inv.addLine(line("Zaliczka", "1", "100.0000", "100.00", "ZW"));
        inv.setPaymentMethod("BLIK");
        inv.setExemptionBasisKind("DYREKTYWA");
        inv.setExemptionBasisText("art. 132 dyrektywy");

        assertThat(text(inv)).contains("Kwota zaliczki: 123.00 PLN", "Forma płatności: BLIK",
                "podstawa zwolnienia z VAT (przepis dyrektywy 2006/112/WE): art. 132 dyrektywy")
                .doesNotContain("Data otrzymania zapłaty");

        inv.setPaymentMethod("GOTOWKA");
        inv.setExemptionBasisKind("INNA");
        assertThat(text(inv)).contains("Forma płatności: gotówka", "(inna podstawa)");
        inv.setPaymentMethod("KARTA");
        inv.setExemptionBasisKind("X");
        assertThat(text(inv)).contains("Forma płatności: karta", "zw – podstawa zwolnienia z VAT: art. 132");
        inv.setExemptionBasisKind(null);
        inv.setExemptionBasisText("  ");
        assertThat(text(inv)).doesNotContain("podstawa zwolnienia");
    }

    @Test
    void correctionIssuedBeforeStoredRateTotalsShowsNetsWithDashesWhereVatIsUnknown() throws Exception {
        Invoice c = correction();
        c.setGross(new BigDecimal("12.30"));
        c.setReason(null);
        InvoiceLine second = line("Płyn", "1", "5.0000", "5.00", "8");
        second.setBeforeVatCode("23");
        second.setBeforeNet(new BigDecimal("5.00"));
        second.setBeforeQuantity(BigDecimal.ONE);
        second.setBeforeUnitPriceNet(new BigDecimal("5.0000"));
        c.addLine(second);
        when(rateTotals.find(c.getId())).thenReturn(List.of());

        String text = text(c);

        assertThat(text).contains("Kwota korekty (do zapłaty): 12.30 PLN", "—").doesNotContain("Przyczyna korekty");
    }

    @Test
    void correctionWhoseOriginalIsGoneStillRenders() throws Exception {
        Invoice c = correction();
        when(invoices.findById(any())).thenReturn(Optional.empty());

        assertThat(text(c)).contains("FAKTURA KORYGUJ", "Przed korektą").doesNotContain("Korekta faktury nr");

        Invoice noKsef = correction();
        Invoice original = invoices.findById(noKsef.getCorrectsInvoiceId()).orElseThrow();
        original.setKsefNumber(" ");
        assertThat(text(noKsef)).contains("Korekta faktury nr").doesNotContain("Numer KSeF faktury korygowanej");

        Invoice unlinked = correction();
        unlinked.setCorrectsInvoiceId(null);
        assertThat(text(unlinked)).doesNotContain("Korekta faktury nr");
    }

    /** Side in points of the first image drawn on page 1, from its {@code cm} matrix in the content stream. */
    static float placedImageSide(byte[] pdf) throws Exception {
        String content = new String(new PdfReader(pdf).getPageContent(1), java.nio.charset.StandardCharsets.ISO_8859_1);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+(?:\\.\\d+)?) 0 0 (\\d+(?:\\.\\d+)?) [-\\d.]+ [-\\d.]+ cm\\s*/\\S+ Do").matcher(content);
        assertThat(m.find()).as("an image is placed on page 1").isTrue();
        assertThat(m.group(1)).isEqualTo(m.group(2));
        return Float.parseFloat(m.group(1));
    }

    /** The page content with the text strings joined (kerning between pieces removed), as Latin-1 bytes. */
    static String contentBytes(byte[] pdf) throws Exception {
        String content = new String(new PdfReader(pdf).getPageContent(1), java.nio.charset.StandardCharsets.ISO_8859_1);
        return content.replaceAll("\\)\\s*-?\\d+(?:\\.\\d+)?\\s*\\(", "");
    }

    @Test
    void polishLettersReachThePdfAsCp1250CodesWithTheRightGlyphNames() throws Exception {
        Invoice c = correction();
        c.setBuyerName("ĄżńŻ");
        byte[] pdf = renderer.render(c);

        String content = contentBytes(pdf);
        assertThat(content).contains("FAKTURA KORYGUJ\u00A5CA nr FK/2026/12/00001") // Ą = 0xA5 in Cp1250
                .contains("\u00A5\u00BF\u00F1\u00AF");                            // Ą ż ń Ż
        PdfReader reader = new PdfReader(pdf);
        PdfDictionary fonts = reader.getPageN(1).getAsDict(PdfName.RESOURCES).getAsDict(PdfName.FONT);
        StringBuilder differences = new StringBuilder();
        for (PdfName key : fonts.getKeys()) {
            PdfDictionary encoding = ((PdfDictionary) PdfReader.getPdfObject(fonts.get(key))).getAsDict(PdfName.ENCODING);
            if (encoding != null && encoding.get(PdfName.DIFFERENCES) != null) {
                differences.append(PdfReader.getPdfObject(encoding.get(PdfName.DIFFERENCES)));
            }
        }
        assertThat(differences.toString()).contains("/Aogonek", "/zdotaccent", "/nacute", "/Zdotaccent");
    }

    @Test
    void charactersOutsideCp1250BecomeAQuestionMarkEach() throws Exception {
        assertThat(DirectInvoicePdfRenderer.clean("Żółć Ж ą Ų 😀 x")).isEqualTo("Żółć ? ą ? ? x");
        assertThat(DirectInvoicePdfRenderer.clean(null)).isEmpty();
        // a decomposed "ó" (o + combining acute) and "ł"-like composed forms print as the letters, not "o?"
        assertThat(DirectInvoicePdfRenderer.clean("Go\u0301ra\u0328 Zo\u0301\u0142w")).isEqualTo("Górą Zółw");
        assertThat(DirectInvoicePdfRenderer.clean("e\u0301")).isEqualTo("\u00E9");
        Invoice inv = vat();
        inv.setBuyerName("Фирма Ųkis");
        inv.getLines().getFirst().setName("Товар");

        assertThat(text(inv)).contains("????? ?kis", "?????");
    }

    @Test
    void anUnusableStoredHashGivesTheNumberLineAndNoQrInsteadOfAnError() throws Exception {
        Invoice inv = vat();
        inv.setKsefStatus(KsefStatus.ACCEPTED);
        inv.setKsefNumber(KSEF_NUMBER);
        inv.setXmlSha256("not-a-hash");

        assertThat(text(inv)).contains("Numer KSeF: " + KSEF_NUMBER);
        assertThat(images(renderer.render(inv))).isZero();
    }

    @Test
    void freshnessFollowsTheKsefState() {
        Invoice inv = vat();
        String notApplicable = renderer.freshness(inv);
        inv.setKsefStatus(KsefStatus.PENDING);
        String pending = renderer.freshness(inv);
        inv.setKsefStatus(KsefStatus.REJECTED);
        inv.setKsefErrorCode("KSEF_450");
        String rejected = renderer.freshness(inv);
        inv.setKsefStatus(KsefStatus.ACCEPTED);
        inv.setKsefErrorCode(null);
        inv.setKsefNumber(KSEF_NUMBER);
        String accepted = renderer.freshness(inv);
        inv.setXmlSha256(SHA);
        String withHash = renderer.freshness(inv);

        assertThat(java.util.Set.of(notApplicable, pending, rejected, accepted, withHash)).hasSize(5);
        assertThat(renderer.freshness(inv)).isEqualTo(withHash);
        inv.setKsefStatus(null);
        inv.setKsefNumber(null);
        assertThat(renderer.freshness(inv)).isNotNull();
    }
}
