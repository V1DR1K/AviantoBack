-- Saldos separados en pesos y en dólares. Los pagos ya registrados quedan en pesos, tal como se cargaron.
ALTER TABLE pago ADD COLUMN moneda VARCHAR(3) NOT NULL DEFAULT 'ARS';
ALTER TABLE pago ADD CONSTRAINT ck_pago_moneda CHECK (moneda IN ('ARS', 'USD'));
-- Los pedidos de repuestos se presupuestan y se cobran en pesos.
ALTER TABLE pago ADD CONSTRAINT ck_pago_repuesto_en_pesos CHECK (moneda = 'ARS' OR ficha_id IS NOT NULL);

ALTER TABLE ficha ADD COLUMN total_usd NUMERIC(14, 2) NOT NULL DEFAULT 0;
-- Fichas anteriores cuyos pagos en pesos superan lo presupuestado en pesos: siguen con una sola cuenta.
ALTER TABLE ficha ADD COLUMN cobro_en_pesos BOOLEAN NOT NULL DEFAULT FALSE;

-- Fichas con trabajos en dólares: "total" pasa a ser solo lo presupuestado en pesos y "total_usd" lo de dólares,
-- con el mismo reparto proporcional del descuento global y el mismo IVA que usa la aplicación.
WITH base AS (
  SELECT f.id, f.iva, f.descuento_global, f.deleted_at,
         SUM(t.subtotal) AS convertido,
         SUM(CASE WHEN t.moneda_origen = 'USD' THEN 0 ELSE t.subtotal END) AS pesos,
         SUM(CASE WHEN t.moneda_origen = 'USD' THEN COALESCE(t.precio_origen, 0) - COALESCE(t.descuento_origen, 0) ELSE 0 END) AS dolares
  FROM ficha f
  JOIN ficha_trabajo t ON t.ficha_id = f.id AND t.estado_trabajo <> 'CANCELADO'
  GROUP BY f.id
  HAVING BOOL_OR(t.moneda_origen = 'USD')
), factor AS (
  SELECT id, deleted_at, pesos, dolares,
         CASE WHEN convertido > 0 THEN GREATEST(convertido - COALESCE(descuento_global, 0), 0) / convertido ELSE 1 END
           * CASE WHEN iva THEN 1.21 ELSE 1 END AS f
  FROM base
), cuentas AS (
  SELECT c.id, ROUND(c.pesos * c.f, 2) AS total, ROUND(c.dolares * c.f, 2) AS total_usd,
         -- Incluye los pagos anulados junto con la ficha: vuelven si se la recupera.
         COALESCE((SELECT SUM(p.monto) FROM pago p WHERE p.ficha_id = c.id AND (p.anulado_at IS NULL OR p.anulado_at = c.deleted_at)), 0) AS cobrado
  FROM factor c
)
UPDATE ficha f SET
  cobro_en_pesos = c.cobrado > c.total,
  total_usd = CASE WHEN c.cobrado > c.total THEN 0 ELSE c.total_usd END,
  estado_pago = CASE WHEN c.cobrado > c.total THEN f.estado_pago
                     WHEN NOT EXISTS (SELECT 1 FROM pago p WHERE p.ficha_id = f.id AND p.anulado_at IS NULL) THEN 'NO_PAGADO'
                     WHEN c.total_usd = 0 AND c.cobrado = c.total THEN 'PAGADO'
                     ELSE 'PARCIAL' END,
  total = CASE WHEN c.cobrado > c.total THEN f.total ELSE c.total END
FROM cuentas c
WHERE f.id = c.id;
