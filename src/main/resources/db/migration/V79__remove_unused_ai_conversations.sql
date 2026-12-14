-- AG-UI identifies requests by run_id/thread_id. Keep usage, model logs and interaction events.
-- Drop only the obsolete relationships, in dependency order. No CASCADE.
ALTER TABLE public.ai_model_requests DROP COLUMN session_id;
DROP TABLE public.ai_ui_results;
DROP TABLE public.ai_messages;
DROP TABLE public.ai_sessions;
