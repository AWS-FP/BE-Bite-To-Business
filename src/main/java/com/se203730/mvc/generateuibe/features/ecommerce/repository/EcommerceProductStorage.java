package com.se203730.mvc.generateuibe.features.ecommerce.repository;

/**
 * Cột bảo quản (kèm dòng "Hạn sử dụng: …" do kho nhập) cho danh sách sản phẩm của E-commerce. Dùng subquery
 * thay vì join để không đụng alias của câu tìm kiếm và câu đếm.
 */
public final class EcommerceProductStorage {
    public static final String COLUMNS = "(select sd.technical_content_vi from public.product_details sd where sd.product_id=p.id) as technical_vi,"
            + "(select sd.technical_content_en from public.product_details sd where sd.product_id=p.id) as technical_en,"
            + "(select sd.kitchen_storage_content_vi from public.product_details sd "
        + "where sd.product_id=p.id) as storage_vi,"
        + "(select sd.kitchen_storage_content_en from public.product_details sd "
        + "where sd.product_id=p.id) as storage_en";

    private EcommerceProductStorage() {
    }
}
