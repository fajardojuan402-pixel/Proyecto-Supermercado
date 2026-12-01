# Plan de Pruebas y Evidencias — Proyecto Supermercado

Versión evaluada: `0.0.1-SNAPSHOT`
Alcance: ventas, inventario por lotes, cierre diario y control de concurrencia.

En cada prueba ponemos qué queremos revisar, los datos que usamos, el resultado que esperábamos y lo que salió. También dejamos el nombre del archivo donde está el test.

- Pruebas unitarias e integración: `mvn test` (unitarias) y `mvn verify` (integración con PostgreSQL + Flyway).
- Prueba de escalamiento: `load/escalamiento.py` (ver [INFORME-ESCALAMIENTO.md](INFORME-ESCALAMIENTO.md)).

---

## 1. Pruebas unitarias

En las pruebas unitarias revisamos las reglas por separado y usamos pocos datos para poder revisar mejor los resultados. Archivos: `src/test/java/.../service/VentaServiceTest.java` y `CierreServiceTest.java`.

| Caso (test) | Requisito | Datos de entrada | Resultado esperado | Resultado obtenido |
|---|---|---|---|---|
| `sandbox_ventaYogurYPan` | Importe de cada línea y total del comprobante | 3 yogures (@ $3.000) + 1 pan (@ $2.000) | Total = $11.000; stock yogur 5→2, pan 4→3 | OK (coincide) |
| `stockInsuficiente_informaDisponible` (caso límite) | Regla que impide vender más de lo disponible | Pedir 10 yogures habiendo 5 | Excepción de stock; informa producto y disponible = 5; stock sin cambios | OK (coincide) |
| `rollback_siLineasFallan` (caso límite) | Atomicidad del comprobante multi-línea | Línea 1 válida (yogur) + línea 2 inválida (pan, 99 uds) | Falla toda la venta; no se persiste nada | OK (coincide) |
| `loteNoExiste_lanzaExcepcion` (caso límite) | Validación de recurso inexistente | Venta sobre lote inexistente (id 99) | Excepción "recurso no encontrado"; sin persistir | OK (coincide) |
| `ultimaUnidad_soloUnaCajaGana` (caso límite) | No sobreventa de la última unidad | Lote con 1 unidad; CAJA-01 y luego CAJA-02 | CAJA-01 vende (total $4.000, stock→0); CAJA-02 recibe excepción de stock | OK (coincide) |
| `ordenaBloqueosPorLoteId_yConsolidaDuplicados` | Orden de bloqueo (anti-deadlock) y consolidación de líneas | Líneas en orden inverso y duplicadas (2L, 1L, 1L) | Bloqueo en orden ascendente de loteId; líneas consolidadas; total $11.000 | OK (coincide) |
| `cerrarJornada_conciliaComprobantesYLimites` | Conciliación del cierre y ranking (incluye ceros) | Ventas del día por categoría y producto | Total $11.000; conciliado $11.000; 4 unidades; ranking con producto de 0 ventas | OK (coincide) |

Evidencia: código de prueba en el repositorio + salida del ejecutor (`mvn test`) con el nombre de cada caso, su resultado y la versión de Git evaluada.

---

## 2. Pruebas de integración

Las pruebas de integración se hacen contra la API y usan una base preparada con Flyway. La V1 crea el esquema y la V2 carga los datos iniciales. Antes de cada prueba se preparan los datos (recarga de `scripts/cargar_inventario_prueba.sql`) y se repite con base limpia para comprobar el mismo resultado. Archivo: `src/test/java/.../integration/SupermercadoSandboxAndConcurrenciaIT.java`.

| Caso (test) | Requisito | Datos de entrada | Resultado esperado | Resultado obtenido |
|---|---|---|---|---|
| `sandboxCompleto_sobreFlywayInicial` | Caso de la ficha E2E | Inventario 5/4/2; venta 3 yogures + 1 pan | Venta HTTP 201 total $11.000; cierre $11.000; vencimiento 7 días = 2 uds de yogur | OK (coincide) |
| `concurrenciaUltimaUnidad_bloqueoPesimista` | **Caso de integración de la ficha**: 2 compras simultáneas de la última unidad | Lote con 1 unidad; 2 cajas en paralelo (`SELECT FOR UPDATE`) | Una sola venta HTTP 201, la otra HTTP 409; saldo final = 0; 1 venta en BD | OK (coincide) |
| `concurrenciaUltimaUnidad_actualizacionCondicional` | Alternativa de concurrencia (comparativa del ADR) | Lote con 1 unidad; 2 hilos (`UPDATE ... WHERE cantidad >= n`) | 1 éxito, 1 conflicto; saldo final = 0; 1 venta en BD | OK (coincide) |
| `rollbackTotal_siFallaSegundaLinea` | Rollback atómico en API real | Línea 1 válida + línea 2 sin stock | HTTP 409; 0 comprobantes; stock intacto | OK (coincide) |
| `cambioPrecioCatalogo_conservaHistorico` | Inmutabilidad del precio cobrado | Venta a $3.000; luego cambio de precio a $4.500 | El comprobante anterior conserva $3.000 | OK (coincide) |
| `adminEditaLoteYProducto_yProtegeIntegridad` | Reglas de rol e integridad referencial | CAJERO y ADMIN sobre lotes/productos; borrado con ventas | CAJERO 403; ADMIN edita; DELETE con ventas → 409; alta/baja sin ventas OK | OK (coincide) |

Evidencia: script con datos de entrada (los DTOs del test y `cargar_inventario_prueba.sql`), respuestas HTTP y valores verificados contra el estado guardado en PostgreSQL.

---

## 3. Prueba de escalamiento (AWS Academy)

Con esta prueba simulamos varias cajas trabajando al mismo tiempo. Algunas intentan vender del mismo lote. Revisamos cuántas ventas se hacen, cuánto se demoran y si el stock descontado coincide con lo que se vendió. Script: `load/escalamiento.py`. Detalle completo y tablas en [INFORME-ESCALAMIENTO.md](INFORME-ESCALAMIENTO.md).

| Dimensión | Requisito | Datos de entrada | Resultado esperado | Resultado obtenido |
|---|---|---|---|---|
| Objetivo medible | Fijar meta de servicio | p95 de la venta | p95 < 800 ms | Nivel bajo: cumple (622–794 ms). Nivel alto: no cumple (~2850 ms) |
| Dos niveles de demanda | Variar carga | 10 y 50 cajas, 60 s, 50 % escrituras | Throughput y latencia por nivel | Registrados (ver informe) |
| Variar un recurso | Modificar capacidad | 1 réplica vs 2 réplicas | Comparar capacidad | Throughput casi igual (18–20 ops/s); 2 réplicas más estables |
| Ventas/segundo | Medir throughput | Carga concurrente | Ops/s por configuración | 18.33 / 19.47 / 18.71 / 19.77 |
| Rechazos por stock aparte | Registrar 409 por separado | Mismo lote en contención | 409 contados aparte de errores | Registrados (0 con stock alto) |
| Conciliación | Comprobantes vs saldos | Ventas confirmadas vs stock descontado | descontado == vendido; sin saldo negativo | OK en las 4 corridas (0 sobreventas) |
| CPU por réplica | Medir recurso modificado | `docker stats` durante el ensayo | % CPU de api-a y api-b | 2 rép: ~94–100 % c/u; 1 rép: api-a 186–197 % |
| Ambas réplicas atienden | Verificar balanceo | Config 2 réplicas | api-a y api-b con tráfico | Confirmado (CPU y NET I/O en ambas) |

Evidencia: script (`load/escalamiento.py`), comandos y configuración (sección 2 del informe), salida de las 4 ejecuciones y la tabla comparativa con conclusión.
