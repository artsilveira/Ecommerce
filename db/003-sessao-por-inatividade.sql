BEGIN;

ALTER TABLE public.sessions
    ADD COLUMN last_seen_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL;

GRANT SELECT(last_seen_at), UPDATE(last_seen_at) ON TABLE public.sessions TO ecommerce_app;

INSERT INTO public.schema_version (version, description) VALUES (3, 'sessao por inatividade');

COMMIT;
