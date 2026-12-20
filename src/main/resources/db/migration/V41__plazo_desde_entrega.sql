ALTER TABLE ficha ALTER COLUMN fecha_cierre DROP NOT NULL;

-- Los cierres anteriores eran relativos al alta y no acreditan una entrega.
UPDATE ficha SET fecha_cierre = NULL;

WITH entregas AS (
  SELECT descripcion AS numero, max(fecha) AS instante
  FROM auditoria WHERE modulo = 'Fichas' AND accion = 'ENTREGAR'
  GROUP BY descripcion
)
UPDATE ficha f SET fecha_cierre = e.instante + INTERVAL '360 hours'
FROM entregas e WHERE f.estado = 'ENTREGADA' AND f.numero = e.numero;

-- Sin auditoría, usar el inicio del día local como límite conservador.
UPDATE ficha
SET fecha_cierre = (fecha_entrega_real::timestamp AT TIME ZONE 'America/Argentina/Buenos_Aires') + INTERVAL '360 hours'
WHERE estado = 'ENTREGADA' AND fecha_cierre IS NULL AND fecha_entrega_real IS NOT NULL;
