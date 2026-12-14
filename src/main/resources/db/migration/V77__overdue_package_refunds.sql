-- Kiện quá hạn giao: đã qua ngày giao mà chưa nhân viên nào nhận. Hệ thống hủy kiện và tự tạo một yêu cầu
-- hoàn tiền loại OVERDUE trong package_returns, để Admin xử lý cùng chỗ với trả hàng:
--   1. "Nhập lại kho": nhả phần hàng đang giữ cho kiện về tồn kho bán được.
--   2. Chuyển khoản hoàn toàn bộ tiền khách đã trả cho kiện (kể cả phí ship, không trừ phí) rồi bấm "Đã hoàn tiền".
-- Khách chưa có tài khoản nhận tiền lúc hệ thống tạo yêu cầu, nên 3 cột recipient_* được để trống với loại OVERDUE;
-- khách nhập sau ở trang đơn hàng.
ALTER TABLE public.package_returns
    ADD COLUMN kind VARCHAR(20) NOT NULL DEFAULT 'RETURN',
    ADD CONSTRAINT ck_package_returns_kind CHECK (kind IN ('RETURN', 'OVERDUE')),
    ALTER COLUMN recipient_bank DROP NOT NULL,
    ALTER COLUMN recipient_account DROP NOT NULL,
    ALTER COLUMN recipient_name DROP NOT NULL,
    ADD CONSTRAINT ck_package_returns_recipient CHECK (
        kind = 'OVERDUE'
        OR (recipient_bank IS NOT NULL AND recipient_account IS NOT NULL AND recipient_name IS NOT NULL)
    ),
    -- Chỉ ghi nhận đã hoàn tiền khi đã biết tài khoản nhận.
    ADD CONSTRAINT ck_package_returns_refund_account CHECK (refunded_at IS NULL OR recipient_account IS NOT NULL);

-- Đơn đã thanh toán nhưng còn kẹt ở CONFIRMED: webhook SePay lúc 22:10 ngày 24/11/2026 được một BE còn chạy code cũ
-- xử lý (chỉ ghi nhận thanh toán, chưa đổi trạng thái đơn), sau khi V52 đã chạy xong. Lúc viết migration này chỉ có
-- đúng một đơn như vậy (1e869149-9434-4500-b603-7b8cff5cdf74). Hoàn tất đơn vào đúng lúc khách thanh toán.
CREATE TEMP TABLE v77_fixed_orders ON COMMIT DROP AS
WITH fixed AS (
    UPDATE public.orders o
       SET status = 'COMPLETED',
           completed_at = p.paid_at,
           updated_at = NOW()
      FROM public.payments p
     WHERE p.order_id = o.id
       AND p.status = 'SUCCESS'
       AND p.paid_at IS NOT NULL
       AND o.status IN ('CONFIRMED', 'PROCESSING')
    RETURNING o.id, o.customer_id
)
SELECT * FROM fixed;

-- Các kiện của những đơn đó đều đã qua ngày giao mà chưa ai nhận: chuyển ngay sang quá hạn giao (giống job
-- PackageExpiryScheduler), để không phụ thuộc BE nào chạy job trước.
CREATE TEMP TABLE v77_overdue ON COMMIT DROP AS
SELECT p.id AS package_id, p.order_id, f.customer_id, p.package_name, p.delivery_date,
       p.merchandise_amount - p.product_coupon_discount_amount + p.vat_amount
           + COALESCE(p.shipping_fee, 0) - COALESCE(p.shipping_coupon_discount_amount, 0) AS amount
  FROM public.order_packages p
  JOIN v77_fixed_orders f ON f.id = p.order_id
 WHERE p.cancelled_at IS NULL
   AND p.delivery_date < (NOW() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
   AND NOT EXISTS (SELECT 1 FROM public.delivery_package_claims c WHERE c.package_id = p.id);

UPDATE public.order_packages p
   SET cancelled_at = NOW(), updated_at = NOW()
  FROM v77_overdue v
 WHERE p.id = v.package_id;

INSERT INTO public.package_returns
    (order_package_id, requested_by, kind, status, reason, created_at, updated_at,
     merchandise_amount, return_fee, refund_amount)
SELECT package_id, customer_id, 'OVERDUE', 'REQUESTED',
       'Quá hạn giao: chưa có nhân viên nhận giao trong ngày ' || to_char(delivery_date, 'DD/MM/YYYY') || '.',
       NOW(), NOW(), amount, 0, amount
  FROM v77_overdue
 WHERE amount IS NOT NULL;

-- Thông báo web xin lỗi khách (giống PackageExpiryService).
INSERT INTO public.notifications
    (recipient_id, notification_type, title_vi, title_en, content_vi, content_en, action_url)
SELECT customer_id, 'DELIVERY',
       'Xin lỗi, kiện hàng đã quá hạn giao', 'Sorry, your package is overdue',
       'Kiện "' || package_name || '" đã quá ngày giao mà chưa được giao. Bite to Business xin lỗi vì sự bất tiện. '
           || 'Bạn sẽ được hoàn toàn bộ tiền của kiện; vui lòng nhập tài khoản nhận hoàn tiền ở trang đơn hàng.',
       'Package "' || package_name || '" passed its delivery date without being delivered. We are sorry for the '
           || 'inconvenience. You will get a full refund; please enter your refund account on the order page.',
       '/orders/' || order_id
  FROM v77_overdue;

-- Email xin lỗi: Lambda btb-customer-notifier gửi từ sự kiện này (relay chỉ gửi khi app.outbox.enabled).
INSERT INTO public.outbox_events
    (event_type, aggregate_type, aggregate_id, payload, idempotency_key, destination, next_attempt_at)
SELECT 'package.cancelled_unclaimed', 'ORDER_PACKAGE', package_id,
       jsonb_build_object('orderId', order_id, 'customerId', customer_id, 'packageName', package_name,
                          'cancelledAt', NOW()),
       'package.cancelled_unclaimed:' || package_id, 'SQS', NOW()
  FROM v77_overdue
ON CONFLICT (idempotency_key) DO NOTHING;
