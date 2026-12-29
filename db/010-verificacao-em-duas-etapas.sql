BEGIN;

ALTER TABLE public.users
    ADD COLUMN totp_secret character varying(32),
    ADD COLUMN totp_enabled_at timestamp with time zone,
    ADD COLUMN totp_last_step bigint;

ALTER TABLE public.users
    ADD CONSTRAINT users_totp_secret_check CHECK (((totp_secret IS NULL) OR ((totp_secret)::text ~ '^[A-Z2-7]{32}$'::text))),
    ADD CONSTRAINT users_totp_enabled_check CHECK (((totp_enabled_at IS NULL) OR (totp_secret IS NOT NULL)));

GRANT SELECT(totp_secret), UPDATE(totp_secret) ON TABLE public.users TO ecommerce_app;
GRANT SELECT(totp_enabled_at), UPDATE(totp_enabled_at) ON TABLE public.users TO ecommerce_app;
GRANT SELECT(totp_last_step), UPDATE(totp_last_step) ON TABLE public.users TO ecommerce_app;

INSERT INTO public.schema_version (version, description) VALUES (10, 'verificação em duas etapas');

COMMIT;
