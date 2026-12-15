-- Provisionamento manual no pgAdmin, em casa_das_molduras, como proprietário.
-- Preserva solicitações existentes: a chave permanece nula nos registros legados.
BEGIN;
ALTER TABLE public.quotes ADD COLUMN idempotency_key uuid;
ALTER TABLE public.quotes ADD CONSTRAINT quotes_user_idempotency_key UNIQUE (user_id, idempotency_key);
GRANT SELECT ON TABLE public.quotes TO ecommerce_app;
GRANT INSERT (user_id, product_type, width_cm, height_cm, measurement_reference, desired_finish, requires_printing, notes, idempotency_key)
    ON TABLE public.quotes TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.quotes_id_seq TO ecommerce_app;
COMMIT;
