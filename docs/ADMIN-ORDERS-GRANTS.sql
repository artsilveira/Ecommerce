-- Executar no pgAdmin, no banco casa_das_molduras como proprietário.
-- Complementa as permissões de checkout/pagamentos; não permite alterar perfis.
GRANT SELECT ON TABLE public.order_history TO ecommerce_app;
