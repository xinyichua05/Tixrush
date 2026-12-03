package com.tixrush.ticket;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.tixrush.common.MalaysiaTime;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The PDF tickets: one A4 page per ticket, with the show, the seat and a big QR code.
 *
 * The QR is drawn as vector squares (one per QR "module"), not a picture, so it stays razor sharp
 * at any zoom and on any printer. It holds exactly the same signed payload as the app's QR, so the
 * gate scanner accepts either.
 *
 * Fonts: PDF's built-in Helvetica/Courier (nothing to embed, tiny files). They only know Western
 * characters, so anything else (emoji, Chinese...) is printed as "?" instead of failing.
 */
public final class TicketPdf {

    /** Everything printed on one ticket page. seat may be null (no numbered seat). */
    public record Page(String eventName, String venue, Instant startsAt, String ticketType, String seat,
                       int seq, int of, String code, String qrPayload, UUID reservationId) {
    }

    private static final PDFont BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final PDFont REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDFont MONO = new PDType1Font(Standard14Fonts.FontName.COURIER);
    private static final Color PINK = new Color(0xFF, 0x2D, 0x75);
    private static final Color INK = new Color(0x15, 0x14, 0x1A);
    private static final Color MUTED = new Color(0x6B, 0x69, 0x75);
    private static final float MARGIN = 56;
    private static final float QR_SIZE = 230;

    private TicketPdf() {
    }

    public static byte[] render(List<Page> pages) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDDocumentInformation info = doc.getDocumentInformation();
            info.setTitle(pages.isEmpty() ? "TixRush tickets" : safe(REGULAR, pages.getFirst().eventName()) + " - TixRush tickets");
            info.setCreator("TixRush");
            for (Page p : pages) {
                drawPage(doc, p);
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not build the PDF tickets", e);
        }
    }

    private static void drawPage(PDDocument doc, Page p) throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        float width = page.getMediaBox().getWidth();
        float top = page.getMediaBox().getHeight();

        try (PDPageContentStream c = new PDPageContentStream(doc, page)) {
            // Pink header band: brand on the left, "Ticket 2 of 3" on the right.
            c.setNonStrokingColor(PINK);
            c.addRect(0, top - 84, width, 84);
            c.fill();
            text(c, BOLD, 24, Color.WHITE, MARGIN, top - 52, "TixRush");
            String counter = "E-TICKET  " + p.seq() + " / " + p.of();
            text(c, BOLD, 12, Color.WHITE, width - MARGIN - BOLD.getStringWidth(counter) / 1000 * 12, top - 48, counter);

            // The show.
            float y = top - 136;
            for (String line : wrap(BOLD, 26, safe(BOLD, p.eventName()), width - 2 * MARGIN)) {
                text(c, BOLD, 26, INK, MARGIN, y, line);
                y -= 32;
            }
            y -= 4;
            text(c, REGULAR, 14, INK, MARGIN, y, MalaysiaTime.dateTime(p.startsAt()) + " (Malaysia time)");
            y -= 20;
            text(c, REGULAR, 14, MUTED, MARGIN, y, p.venue());

            // Ticket details in two columns.
            y -= 44;
            label(c, MARGIN, y, "TICKET", p.ticketType() == null ? "General admission" : p.ticketType());
            label(c, width / 2, y, "SEAT", p.seat() == null ? "Free standing / unnumbered" : p.seat());

            // The QR, centred.
            float qrY = y - 64 - QR_SIZE;
            drawQr(c, p.qrPayload(), (width - QR_SIZE) / 2, qrY, QR_SIZE);
            String code = p.code();
            text(c, MONO, 11, MUTED, (width - MONO.getStringWidth(code) / 1000 * 11) / 2, qrY - 22, code);

            // Footer: how it works + order id.
            float fy = 112;
            c.setStrokingColor(new Color(0xE4, 0xE2, 0xEA));
            c.moveTo(MARGIN, fy + 30);
            c.lineTo(width - MARGIN, fy + 30);
            c.stroke();
            text(c, BOLD, 11, INK, MARGIN, fy, "Show this QR code at the gate. Each ticket lets one person in, once.");
            text(c, REGULAR, 10, MUTED, MARGIN, fy - 16,
                    "The code is digitally signed by TixRush: a copied or edited ticket is refused at the door.");
            text(c, REGULAR, 10, MUTED, MARGIN, fy - 30,
                    "If several copies exist (a screenshot, a printout), only the first one scanned gets in.");
            text(c, MONO, 9, MUTED, MARGIN, fy - 54, "Order " + p.reservationId());
        }
    }

    private static void label(PDPageContentStream c, float x, float y, String label, String value) throws IOException {
        text(c, BOLD, 9, MUTED, x, y, label);
        text(c, BOLD, 16, INK, x, y - 20, value);
    }

    /** The QR as filled squares. Error correction M: still readable with ~15% of it smudged or folded. */
    static void drawQr(PDPageContentStream c, String payload, float x, float y, float size) throws IOException {
        BitMatrix m;
        try {
            m = new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0,
                    Map.of(EncodeHintType.MARGIN, 0, EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M));
        } catch (WriterException e) {
            throw new IllegalStateException("Could not make a QR code", e);
        }
        float cell = size / m.getWidth();
        c.setNonStrokingColor(Color.BLACK);
        for (int row = 0; row < m.getHeight(); row++) {
            for (int col = 0; col < m.getWidth(); col++) {
                if (m.get(col, row)) {
                    // PDF's y axis points up, so row 0 is at the top of the square.
                    c.addRect(x + col * cell, y + size - (row + 1) * cell, cell, cell);
                }
            }
        }
        c.fill();
    }

    private static void text(PDPageContentStream c, PDFont font, float size, Color color, float x, float y, String s)
            throws IOException {
        c.beginText();
        c.setFont(font, size);
        c.setNonStrokingColor(color);
        c.newLineAtOffset(x, y);
        c.showText(safe(font, s));
        c.endText();
    }

    /** Keeps the characters the font can print; the rest become "?". */
    static String safe(PDFont font, String s) {
        if (s == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            String ch = new String(Character.toChars(cp));
            try {
                font.encode(ch);
                out.append(ch);
            } catch (IOException | IllegalArgumentException e) {
                out.append('?');
            }
        });
        return out.toString();
    }

    /** Splits a long event name over lines that fit `maxWidth` (at most 3 lines, then "..."). */
    static List<String> wrap(PDFont font, float size, String s, float maxWidth) throws IOException {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split("\\s+")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (font.getStringWidth(candidate) / 1000 * size <= maxWidth || line.isEmpty()) {
                line.setLength(0);
                line.append(candidate);
            } else {
                lines.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        if (!line.isEmpty()) {
            lines.add(line.toString());
        }
        if (lines.size() > 3) {
            lines = new ArrayList<>(lines.subList(0, 3));
            lines.set(2, lines.get(2) + "...");
        }
        return lines;
    }
}
