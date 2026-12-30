-- Cada ítem de un pedido se anota en pesos o en dólares. Son dos cuentas: no se convierte entre monedas.
-- Los ítems y pedidos ya cargados quedan en pesos.
ALTER TABLE repuesto_pedido_item ADD COLUMN moneda VARCHAR(3) NOT NULL DEFAULT 'ARS';
ALTER TABLE repuesto_pedido_item ADD CONSTRAINT ck_repuesto_pedido_item_moneda CHECK (moneda IN ('ARS', 'USD'));
ALTER TABLE repuesto_pedido ADD COLUMN total_usd NUMERIC(14, 2) NOT NULL DEFAULT 0;
ALTER TABLE pago DROP CONSTRAINT ck_pago_repuesto_en_pesos;
