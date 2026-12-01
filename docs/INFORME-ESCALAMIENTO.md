# Informe de Escalamiento — Proyecto Supermercado

Versión evaluada: `0.0.1-SNAPSHOT`
Entorno: AWS Academy — EC2 Ubuntu (`ip-172-31-20-96`), 2 vCPU / 3.742 GiB RAM, Docker Compose.
Herramienta de carga: `load/escalamiento.py` (Python 3, solo librería estándar).
Operación evaluada: venta sobre lotes con control de concurrencia (`POST /api/v1/ventas`) mezclada con lecturas de inventario (`GET /api/v1/lotes`).

---

## 1. Objetivo medible (SLO)

> **El percentil 95 (p95) de latencia de la operación debe mantenerse por debajo de 800 ms, con una tasa de error menor al 1 % y cero sobreventas (conciliación exacta entre ventas confirmadas y unidades descontadas).**

Para revisar si se cumple este objetivo se hicieron las cuatro pruebas que se muestran más adelante.

---

## 2. Diseño del ensayo

### 2.1 Variable modificada (recurso)

En esta prueba cambiamos solamente la cantidad de réplicas de la API que están detrás de Caddy.

- **Configuración A — 2 réplicas:** `api-a` + `api-b` activas (estado por defecto del `docker-compose.yml`).
- **Configuración B — 1 réplica:** se detiene `api-b` (`docker stop supermercado-api-b`); solo `api-a` atiende.

Para que la comparación fuera más o menos justa, en las cuatro pruebas se dejó la misma versión del código y se usaron los mismos datos. Antes de cada una se ejecutó `scripts/cargar_inventario_prueba.sql` y se subió el stock a unos 9000 por lote.

### 2.2 Niveles de demanda

- **Nivel 1 (bajo):** 10 cajas simultáneas.
- **Nivel 2 (alto):** 50 cajas simultáneas.

Cada prueba se ejecutó durante 60 segundos. Se dejó mitad de escrituras y mitad de lecturas (`--ratio-escritura 0.5`). También se usaron los lotes 1, 2 y 3, para que varias cajas intentaran trabajar sobre los mismos lotes.

### 2.3 Matriz de ejecuciones (2 niveles × 2 configuraciones = 4)

| # | Configuración | Nivel | Cajas | Comando (etiqueta) |
|---|---|---|---|---|
| 1 | 2 réplicas | Bajo | 10 | `nivel1-2replicas` |
| 2 | 2 réplicas | Alto | 50 | `nivel2-2replicas` |
| 3 | 1 réplica  | Bajo | 10 | `nivel1-1replica` |
| 4 | 1 réplica  | Alto | 50 | `nivel2-1replica` |

### 2.4 Comando usado

```bash
# Antes de cada corrida: reiniciar inventario + inflar stock (delta +9000 por lote)
sudo docker exec -i supermercado-postgres \
  psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" < scripts/cargar_inventario_prueba.sql
for L in 1 2 3; do
  curl -s -u "$ADMIN_USERNAME:$ADMIN_PASSWORD" -X PATCH \
    http://localhost:8080/api/v1/lotes/$L/stock \
    -H "Content-Type: application/json" -d '{"cantidad": 9000}'
done

# Ensayo (ejemplo nivel 1, se repite con --cajas 50 y con api-b detenido):
python3 load/escalamiento.py --base-url http://localhost:8080 \
    --cajas 10 --duracion 60 --ratio-escritura 0.5 --lotes-objetivo 1,2,3 \
    --etiqueta "nivel1-2replicas" --salida resultados/n1_2rep.json

# Para la configuración de 1 réplica:
sudo docker stop supermercado-api-b    # ... correr los ensayos ...
sudo docker start supermercado-api-b   # restaurar 2 réplicas al terminar
```

---

## 3. Resultados de las cuatro ejecuciones

| # | Capacidad | Carga (cajas) | Ops/s | Ventas 201 | Rechazos 409 | Lecturas 200 | p95 (ms) | Errores 5xx | Tasa error | Conciliación |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | 2 réplicas | 10 | 18.33 | 554 | 0 | 551 | **794.01** | 0 | 0.0000 | OK |
| 2 | 2 réplicas | 50 | 19.47 | 591 | 0 | 604 | 2848.17 | 0 | 0.0000 | OK |
| 3 | 1 réplica  | 10 | 18.71 | 588 | 0 | 537 | **621.75** | 1 | 0.0009 | OK |
| 4 | 1 réplica  | 50 | 19.77 | 588 | 0 | 601 | 2857.21 | 21 | 0.0174 | OK |

> Latencias completas (p50 / p95 / p99 / máx, en ms):
> - #1: 546.31 / 794.01 / 864.53 / 933.33
> - #2: 2549.39 / 2848.17 / 2923.16 / 3066.69
> - #3: 535.75 / 621.75 / 651.10 / 702.61
> - #4: 2555.19 / 2857.21 / 2999.53 / 3176.61

### 3.1 Medición del recurso modificado (CPU por réplica)

Este dato se tomó con `docker stats --no-stream` mientras se ejecutaba cada prueba:

| Configuración | Nivel | `api-a` CPU % | `api-b` CPU % | Observación |
|---|---|---|---|---|
| 2 réplicas | 10 cajas | 94.08 % | 98.09 % | **Ambas réplicas atienden** tráfico |
| 2 réplicas | 50 cajas | 99.25 % | 100.48 % | Ambas saturadas (~1 vCPU c/u) |
| 1 réplica  | 10 cajas | 186.20 % | 0.00 % (detenida) | `api-a` usa ~2 vCPU |
| 1 réplica  | 50 cajas | 197.32 % | 0.00 % (detenida) | `api-a` al tope de 2 vCPU |

### 3.2 Comprobación de que ambas réplicas atienden

En la configuración de 2 réplicas, `docker stats` muestra consumo de CPU **simultáneo y comparable** en `api-a` (94–99 %) y `api-b` (98–100 %), además de tráfico de red (`NET I/O`) en ambas. Esto nos sirve para comprobar que Caddy sí está enviando solicitudes a las dos instancias y no solamente a una.

### 3.3 Comprobación funcional (no-sobreventa)

Al revisar los resultados de las cuatro pruebas, las unidades que se descontaron fueron las mismas que se vendieron (`descontado == vendido`). No quedaron saldos negativos. Por eso se puede decir que el bloqueo con `SELECT ... FOR UPDATE`, ordenado por `loteId`, ayudó a evitar la sobreventa incluso con 50 cajas trabajando al tiempo.

---

## 4. Conclusión

**¿Se cumplió el objetivo (p95 < 800 ms, error < 1 % y cero sobreventas)?**

- **Nivel bajo (10 cajas): sí se cumple.** Con 2 réplicas el p95 fue de 794 ms y con 1 réplica fue de 622 ms. Los dos valores están por debajo de 800 ms y la conciliación quedó correcta.
- **Nivel alto (50 cajas): no se cumple el p95.** En las dos configuraciones la latencia llegó a unos 2850 ms. Con 1 réplica también aparecieron errores 5xx (1,7 %), por encima del límite del 1 %.

**¿Qué efecto tuvo aumentar la capacidad (de 1 a 2 réplicas)?**

Los resultados de throughput fueron muy parecidos en las cuatro pruebas, quedaron entre 18 y 20 ops/s. Entonces, poner otra réplica no hizo que se procesaran muchas más ventas. Donde sí se notó una diferencia fue con la carga alta: con 2 réplicas no aparecieron errores 5xx, pero con 1 réplica salieron 21 errores (1,7 %). En esa prueba `api-a` llegó casi al límite de las 2 vCPU.

**Recurso limitante identificado.**

Según lo que salió en las pruebas, el problema no se soluciona agregando más réplicas de la API. Parece estar más relacionado con PostgreSQL y los bloqueos que se hacen cuando varias ventas quieren modificar los mismos lotes (`SELECT ... FOR UPDATE`). Esto se nota por lo siguiente:

1. Pasar de 1 a 2 réplicas no cambió el throughput → el límite no está en la capacidad de cómputo de la API.
2. Pasar de 10 a 50 cajas tampoco subió el throughput, solo la latencia (más cola) → el sistema ya estaba saturado en su recurso limitante con 10 cajas.
3. Las ventas sobre pocos lotes se serializan por el row-lock de PostgreSQL y por el pool de conexiones (`maximum-pool-size=10` por réplica contra una única instancia de BD).

**Recomendaciones (trabajo futuro).**

- Para mejorar las ventas tocaría revisar primero la base de datos, las conexiones y cómo se están repartiendo las ventas entre los lotes. Solo agregar réplicas no fue suficiente en esta prueba.
- De todas formas, dejar las 2 réplicas es útil porque el sistema se comportó mejor cuando hubo más carga, aunque el throughput no aumentara mucho.
