-- Dọn ràng buộc trạng thái của product_requests sau V75.
-- Bản V75 chạy lần đầu (12/12/2026) bị lỗi cú pháp nên tạo ràng buộc 3 trạng thái dưới tên sai
-- ck_product_requests_single_pending, còn ck_product_requests_status cũ vẫn cho phép REVIEWING.
-- File V75 sau đó được sửa lại và đã chạy flyway repair; migration này đưa DB về đúng như V75 mô tả.
-- Viết theo kiểu chạy lại an toàn: DB mới (chạy V75 bản sạch) cũng ra cùng kết quả.

-- Phòng hờ: không còn dòng nào ở trạng thái đã bỏ.
UPDATE public.product_requests SET status = 'PENDING' WHERE status = 'REVIEWING';

ALTER TABLE public.product_requests DROP CONSTRAINT IF EXISTS ck_product_requests_single_pending;
ALTER TABLE public.product_requests DROP CONSTRAINT IF EXISTS ck_product_requests_status;
ALTER TABLE public.product_requests ADD CONSTRAINT ck_product_requests_status
    CHECK (status IN ('PENDING', 'ADDED', 'REJECTED'));
