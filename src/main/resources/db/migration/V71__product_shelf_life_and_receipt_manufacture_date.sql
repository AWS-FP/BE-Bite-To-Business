-- Hạn sử dụng theo nhãn dạng có cấu trúc: N ngày/tháng/năm kể từ ngày sản xuất. Dòng chữ
-- "Hạn sử dụng: …" trong kitchen_storage_content_* vẫn được giữ để hiển thị cho khách.
ALTER TABLE public.product_details
    ADD COLUMN shelf_life_value INTEGER,
    ADD COLUMN shelf_life_unit VARCHAR(10);

ALTER TABLE public.product_details
    ADD CONSTRAINT ck_product_details_shelf_life CHECK (
        (shelf_life_value IS NULL AND shelf_life_unit IS NULL)
        OR (shelf_life_value BETWEEN 1 AND 3650 AND shelf_life_unit IN ('DAY', 'MONTH', 'YEAR'))
    );

-- Ngày sản xuất của lô hàng, nhập khi Logistics ghi nhận nhập kho (chỉ cho RECEIVE).
-- Hạn của lô = manufactured_on + hạn sử dụng của sản phẩm.
ALTER TABLE public.inventory_movements
    ADD COLUMN manufactured_on DATE;

ALTER TABLE public.inventory_movements
    ADD CONSTRAINT ck_inventory_movements_manufactured_on CHECK (
        manufactured_on IS NULL OR movement_type = 'RECEIVE'
    );

CREATE INDEX ix_inventory_movements_receipts
    ON public.inventory_movements (product_id, created_at DESC)
    WHERE movement_type = 'RECEIVE';
