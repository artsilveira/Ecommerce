-- pgAdmin: executar em casa_das_molduras com conexão de proprietário.
-- Publicação de propostas e expiração; sem alteração da estrutura.
BEGIN;
GRANT SELECT ON TABLE public.quote_revisions TO ecommerce_app;
GRANT INSERT (quote_id, created_by, revision_number, specifications, cost_breakdown, production_price,
    production_days, deposit_percentage, created_at, valid_until)
    ON TABLE public.quote_revisions TO ecommerce_app;
GRANT USAGE ON SEQUENCE public.quote_revisions_id_seq TO ecommerce_app;
GRANT UPDATE (status) ON TABLE public.quotes TO ecommerce_app;
COMMIT;
