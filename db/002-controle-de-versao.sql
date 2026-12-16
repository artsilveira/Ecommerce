BEGIN;

CREATE TABLE public.schema_version (
    version integer PRIMARY KEY,
    description character varying(200) NOT NULL,
    applied_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);

INSERT INTO public.schema_version (version, description) VALUES
    (1, 'esquema inicial'),
    (2, 'controle de versao');

COMMIT;
