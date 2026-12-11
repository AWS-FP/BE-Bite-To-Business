package com.se203730.mvc.generateuibe.features.ecommerce.service;

import com.se203730.mvc.generateuibe.features.ecommerce.entity.Product;
import com.se203730.mvc.generateuibe.features.ecommerce.entity.ProductPriceTier;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

@Component
public class PriceListPdfRenderer {
    public byte[] render(List<PriceListService.Item> items) throws IOException {
        try (PDDocument doc = new PDDocument();
             InputStream input = new ClassPathResource("fonts/DejaVuSans.ttf").getInputStream();
             ByteArrayOutputStream result = new ByteArrayOutputStream()) {
            PDType0Font font = PDType0Font.load(doc, input, true);
            Writer w = new Writer(doc, font);
            w.title("BITE TO BUSINESS - BẢNG GIÁ SỈ");
            w.line("Cập nhật lúc: " + LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) + " (giờ Việt Nam)", 9);
            w.line("Giá niêm yết theo đơn vị bán. VAT hiển thị theo dữ liệu sản phẩm trong hệ thống.", 9);
            Map<String, List<PriceListService.Item>> groups = new TreeMap<>();
            for (PriceListService.Item item : items) {
                groups.computeIfAbsent(item.category(), ignored -> new java.util.ArrayList<>()).add(item);
            }
            for (var group : groups.entrySet()) {
                w.heading(group.getKey());
                for (var item : group.getValue()) {
                    Product product = item.product();
                    w.block(List.of(product.getSku() + " | " + product.getNameVi(),
                        "Giá: " + price(item) + " | Đơn vị: " + value(product.getUnitCode())
                        + " | Tối thiểu: " + number(product.getMinOrderQuantity())
                        + " | VAT: " + (product.getVatRate() == null ? "Chưa có thông tin" : number(product.getVatRate()) + "%")));
                }
            }
            w.newPage();
            w.title("PHỤ LỤC: GIÁ SỈ THEO SỐ LƯỢNG");
            w.line("Giá theo bậc lấy từ dữ liệu hệ thống; giá và số lượng tính theo đơn vị bán của sản phẩm.", 9);
            for (var group : groups.entrySet()) {
                w.heading(group.getKey());
                for (var item : group.getValue()) {
                    List<String> lines = new java.util.ArrayList<>();
                    lines.add(item.product().getSku() + " | " + item.product().getNameVi());
                    lines.add("Giá niêm yết: " + price(item) + " | Đơn vị: " + value(item.product().getUnitCode())
                        + " | Đặt tối thiểu: " + number(item.product().getMinOrderQuantity()));
                    if (item.tiers().isEmpty()) lines.add("Chưa có bậc giá sỉ.");
                    for (ProductPriceTier tier : item.tiers()) {
                        String range = tier.getMaxQuantity() == null ? "Từ " + number(tier.getMinQuantity())
                            : number(tier.getMinQuantity()) + " - " + number(tier.getMaxQuantity());
                        lines.add(range + ": " + money(tier.getUnitPrice()));
                    }
                    w.block(lines);
                }
            }
            if (items.isEmpty()) w.line("Hiện chưa có sản phẩm được công bố.", 10);
            w.close();
            doc.save(result);
            return result.toByteArray();
        }
    }

    private static String value(String v) { return v == null || v.isBlank() ? "Chưa có thông tin" : v; }
    private static String number(BigDecimal n) { return n == null ? "Chưa có thông tin" : n.stripTrailingZeros().toPlainString(); }
    private static String money(BigDecimal n) {
        return n == null ? "Chưa có thông tin" : NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")).format(n) + " VND";
    }
    private static String price(PriceListService.Item item) { return item.price() == null ? "Chưa có thông tin" : money(item.price().getListPrice()); }

    private static final class Writer implements AutoCloseable {
        private final PDDocument doc;
        private final PDType0Font font;
        private PDPageContentStream stream;
        private float y;
        private static final float LEFT = 42, RIGHT = 42, BOTTOM = 42;
        Writer(PDDocument doc, PDType0Font font) throws IOException { this.doc = doc; this.font = font; newPage(); }
        void newPage() throws IOException {
            if (stream != null) stream.close();
            PDPage page = new PDPage(PDRectangle.A4); doc.addPage(page);
            stream = new PDPageContentStream(doc, page); y = page.getMediaBox().getHeight() - 45;
        }
        void title(String text) throws IOException { line(text, 15); y -= 6; }
        void heading(String text) throws IOException { if (y < 95) newPage(); y -= 7; line(text, 11); }
        void block(List<String> lines) throws IOException {
            // Keep the product name and first detail together when possible.
            if (y < BOTTOM + 48) newPage();
            for (String text : lines) line(text, 9);
            y -= 5;
        }
        void line(String input, float size) throws IOException {
            String safe = safeText(input == null ? "" : input);
            float max = PDRectangle.A4.getWidth() - LEFT - RIGHT;
            StringBuilder line = new StringBuilder();
            for (int offset = 0; offset < safe.length();) {
                int cp = safe.codePointAt(offset); offset += Character.charCount(cp);
                String next = line.toString() + new String(Character.toChars(cp));
                if (font.getStringWidth(next) / 1000 * size > max && line.length() > 0) {
                    draw(line.toString(), size); line.setLength(0);
                }
                line.appendCodePoint(cp);
            }
            draw(line.toString(), size);
        }
        String safeText(String text) throws IOException {
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < text.length();) {
                int cp = text.codePointAt(i); i += Character.charCount(cp);
                if (Character.isISOControl(cp)) { result.append(' '); continue; }
                String ch = new String(Character.toChars(cp));
                try { font.getStringWidth(ch); result.append(ch); }
                catch (IllegalArgumentException e) { result.append('?'); }
            }
            return result.toString();
        }
        void draw(String text, float size) throws IOException {
            if (y < BOTTOM) newPage();
            stream.beginText(); stream.setFont(font, size); stream.newLineAtOffset(LEFT, y);
            stream.showText(text); stream.endText(); y -= size + 4;
        }
        @Override public void close() throws IOException { if (stream != null) { stream.close(); stream = null; } }
    }
}
