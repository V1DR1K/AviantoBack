ALTER TABLE ficha_trabajo
  ADD COLUMN descuento_porcentaje NUMERIC(5, 2) NOT NULL DEFAULT 0;

UPDATE ficha_trabajo
SET descuento_porcentaje = LEAST(
  100,
  GREATEST(
    0,
    ROUND(
      COALESCE(descuento_origen, descuento, 0) * 100
      / NULLIF(COALESCE(precio_origen, precio_aplicado, 0), 0),
      2
    )
  )
)
WHERE COALESCE(precio_origen, precio_aplicado, 0) > 0;
