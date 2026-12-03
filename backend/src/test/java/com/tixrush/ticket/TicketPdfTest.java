package com.tixrush.ticket;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The PDF tickets: right pages, right words, and a QR that a scanner reads back to the signed payload. */
class TicketPdfTest {

    private static final UUID ORDER = UUID.fromString("3f2a9c1b-0000-4000-8000-000000000001");
    private static final Instant SHOW = Instant.parse("2027-01-30T12:00:00Z"); // 8:00 PM in Kuala Lumpur

    @Test
    void onePagePerTicket_withTheShowSeatAndOrder() throws Exception {
        byte[] pdf = TicketPdf.render(List.of(page(1, "Row A, Seat 2", "TIX1.7.codeOne.sig1"),
                page(2, "Row A, Seat 3", "TIX1.7.codeTwo.sig2")));

        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertThat(doc.getNumberOfPages()).isEqualTo(2);
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(2);
            stripper.setEndPage(2);
            String page2 = stripper.getText(doc);
            assertThat(page2).contains("Neon Monsoon", "Axiata Arena", "Sat 30 Jan 2027, 8:00 PM", "CAT 1",
                    "Row A, Seat 3", "2 / 2", "codeTwo", ORDER.toString());
        }
    }

    @Test
    void theQrScansBackToTheSignedPayload() throws Exception {
        String payload = "TIX1.7.Zm9vYmFyYmF6cXV4MTIz.c2lnbmF0dXJlLXNpZ25hdHVyZS1zaWduYXR1cmUtc2lnbmF0dXJlLXNpZ25hdHVyZS1zaWdu";
        byte[] pdf = TicketPdf.render(List.of(page(1, null, payload)));

        try (PDDocument doc = Loader.loadPDF(pdf)) {
            BufferedImage image = new PDFRenderer(doc).renderImageWithDPI(0, 150);
            int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(
                    new RGBLuminanceSource(image.getWidth(), image.getHeight(), pixels)));
            String read = new QRCodeReader().decode(bitmap, Map.of(DecodeHintType.TRY_HARDER, true)).getText();
            assertThat(read).isEqualTo(payload);
        }
    }

    @Test
    void charactersTheFontLacks_becomeQuestionMarks_insteadOfFailing() throws Exception {
        TicketPdf.Page p = new TicketPdf.Page("周杰伦 Live 🎤 Café", "Bukit Jalil", SHOW, null, null, 1, 1,
                "code", "TIX1.1.code.sig", ORDER);

        try (PDDocument doc = Loader.loadPDF(TicketPdf.render(List.of(p)))) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("??? Live ? Café", "General admission");
        }
        assertThat(TicketPdf.safe(new PDType1Font(Standard14Fonts.FontName.HELVETICA), "a→b")).isEqualTo("a?b");
    }

    @Test
    void longNames_wrapOverAtMostThreeLines() throws Exception {
        var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        String name = "The Extraordinarily Long Farewell World Tour Of A Band With Far Too Many Words In Its Name Live";

        List<String> lines = TicketPdf.wrap(font, 26, name, 300);

        assertThat(lines).hasSize(3);
        assertThat(lines.get(2)).endsWith("...");
        for (String line : lines.subList(0, 2)) {
            assertThat(font.getStringWidth(line) / 1000 * 26).isLessThanOrEqualTo(300);
        }
    }

    private static TicketPdf.Page page(int seq, String seat, String qr) {
        String code = qr.split("\\.")[2];
        return new TicketPdf.Page("Neon Monsoon", "Axiata Arena", SHOW, "CAT 1", seat, seq, 2, code, qr, ORDER);
    }
}
