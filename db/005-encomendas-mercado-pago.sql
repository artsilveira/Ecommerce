BEGIN;

ALTER TABLE public.custom_order_payments
    ADD COLUMN provider character varying(20) DEFAULT 'SIMULATED' NOT NULL,
    ADD COLUMN provider_payment_id character varying(40);

ALTER TABLE public.custom_order_payments
    ADD CONSTRAINT custom_order_payments_provider_check
        CHECK (((provider)::text = ANY ((ARRAY['SIMULATED'::character varying, 'MERCADO_PAGO'::character varying])::text[]))),
    ADD CONSTRAINT custom_order_payments_provider_reference_check
        CHECK ((((provider)::text = 'SIMULATED'::text) = (provider_payment_id IS NULL))),
    ADD CONSTRAINT custom_order_payments_provider_payment UNIQUE (provider, provider_payment_id);

ALTER TABLE public.custom_order_payments DROP CONSTRAINT custom_order_payments_payment_method_check;
ALTER TABLE public.custom_order_payments
    ADD CONSTRAINT custom_order_payments_payment_method_check
        CHECK (((payment_method)::text = ANY ((ARRAY['PIX'::character varying, 'CARD'::character varying, 'WALLET'::character varying])::text[])));

GRANT INSERT(provider), INSERT(provider_payment_id) ON TABLE public.custom_order_payments TO ecommerce_app;

INSERT INTO public.schema_version (version, description) VALUES (5, 'encomendas pelo mercado pago');

COMMIT;
