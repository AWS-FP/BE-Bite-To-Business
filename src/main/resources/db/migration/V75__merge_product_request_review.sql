-- Preserve request history and contact information.
UPDATE public.product_requests SET status='PENDING' WHERE status='REVIEWING';
UPDATE public.product_requests r
SET contact_email = u.email
FROM public.users u
WHERE u.id = r.customer_id AND r.contact_email IS NULL
  AND u.email ~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$';

ALTER TABLE public.product_requests DROP CONSTRAINT IF EXISTS ck_product_requests_status;
ALTER TABLE public.product_requests ADD CONSTRAINT ck_product_requests_status
    CHECK (status IN ('PENDING','ADDED','REJECTED'));
