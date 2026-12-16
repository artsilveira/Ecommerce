BEGIN;

ALTER TABLE public.payment_attempts
    ADD COLUMN provider character varying(20) DEFAULT 'SIMULATED' NOT NULL,
    ADD COLUMN provider_payment_id character varying(40);

ALTER TABLE public.payment_attempts
    ADD CONSTRAINT payment_attempts_provider_check
        CHECK (((provider)::text = ANY ((ARRAY['SIMULATED'::character varying, 'MERCADO_PAGO'::character varying])::text[]))),
    ADD CONSTRAINT payment_attempts_provider_reference_check
        CHECK ((((provider)::text = 'SIMULATED'::text) = (provider_payment_id IS NULL))),
    ADD CONSTRAINT payment_attempts_provider_payment UNIQUE (provider, provider_payment_id);

ALTER TABLE public.payment_attempts DROP CONSTRAINT payment_attempts_payment_method_check;
ALTER TABLE public.payment_attempts
    ADD CONSTRAINT payment_attempts_payment_method_check
        CHECK (((payment_method)::text = ANY ((ARRAY['PIX'::character varying, 'CARD'::character varying, 'WALLET'::character varying])::text[])));

GRANT INSERT(provider), INSERT(provider_payment_id) ON TABLE public.payment_attempts TO ecommerce_app;

INSERT INTO public.schema_version (version, description) VALUES (4, 'pagamento mercado pago');

COMMIT;
