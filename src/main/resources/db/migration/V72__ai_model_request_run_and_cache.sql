-- Gom các lần gọi model theo lượt hỏi và cuộc trò chuyện, biết bước nào gọi, và ghi token đọc/ghi cache prompt.
-- run_id/thread_id là ID AG-UI do FE tạo (không phải khóa ngoại); ai_sessions không được pipeline dùng.
-- Tất cả cột cho phép NULL nên code cũ vẫn ghi được.
ALTER TABLE public.ai_model_requests
    ADD COLUMN run_id VARCHAR(100),
    ADD COLUMN thread_id VARCHAR(100),
    ADD COLUMN stage VARCHAR(20),
    ADD COLUMN cache_read_input_tokens BIGINT,
    ADD COLUMN cache_write_input_tokens BIGINT,
    ADD CONSTRAINT ck_ai_model_requests_cache_read CHECK (cache_read_input_tokens IS NULL OR cache_read_input_tokens >= 0),
    ADD CONSTRAINT ck_ai_model_requests_cache_write CHECK (cache_write_input_tokens IS NULL OR cache_write_input_tokens >= 0);

CREATE INDEX ix_ai_model_requests_run ON public.ai_model_requests (run_id) WHERE run_id IS NOT NULL;
