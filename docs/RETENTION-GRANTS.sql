BEGIN;
GRANT DELETE ON TABLE public.sessions, public.password_reset_tokens TO ecommerce_app;
COMMIT;
