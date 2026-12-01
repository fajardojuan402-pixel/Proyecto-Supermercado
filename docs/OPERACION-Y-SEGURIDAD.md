# Operación y Seguridad — Proyecto Supermercado

Versión evaluada: `0.0.1-SNAPSHOT`
Entorno: AWS Academy — EC2 Ubuntu + Docker Compose (Postgres 17 + 2 réplicas Spring Boot + Caddy).

En este documento dejamos las pruebas que hicimos para operación y seguridad. Se habla de la meta del servicio, qué pasó cuando se detuvo un contenedor, el reinicio, una amenaza de seguridad y otras revisiones del proyecto.

> **Nota sobre el seguimiento de solicitudes:** la correlación de una solicitud se realiza mediante los logs de acceso de Caddy y los logs de la réplica que la atiende (§3).

---

## 1. Meta de servicio (SLO)

| Indicador | Meta | Medición |
|---|---|---|
| Latencia de la venta | **p95 < 800 ms** | `load/escalamiento.py` → ver [INFORME-ESCALAMIENTO.md](INFORME-ESCALAMIENTO.md) |
| Tasa de error | **< 1 %** de respuestas 5xx | Conteo del script de carga |
| Correctitud | **0 sobreventas** | Conciliación ventas vs saldos |

**Resultado medido:** la meta de p95 se cumple con carga baja (10 cajas: 622–794 ms) y se incumple con carga alta (50 cajas: ~2850 ms). La correctitud (0 sobreventas) se cumple en todos los escenarios.

---

## 2. Fallo controlado

En esta prueba se detiene un servicio a propósito para mirar qué hace el sistema cuando ocurre un fallo.

### 2.1 Caída de la base de datos

```bash
# Provocar el fallo:
sudo docker stop supermercado-postgres

# Intentar una venta mientras la BD está caída:
curl -s -o /dev/null -w "HTTP %{http_code}\n" -u "$CAJERO_USERNAME:$CAJERO_PASSWORD" \
  -X POST http://localhost:8080/api/v1/ventas -H "Content-Type: application/json" \
  -d '{"caja":"CAJA-01","lineas":[{"loteId":1,"cantidad":1}]}'

# Restaurar:
sudo docker start supermercado-postgres
```

Resultado esperado: la API devuelve un error 5xx porque no puede conectarse a la base de datos. No debe crear la venta ni descontar el stock. Cuando se inicia PostgreSQL otra vez, las ventas deben funcionar normalmente.

Evidencia obtenida (ejecución del 2026-12-01):

| Paso | Estado del sistema | Código HTTP |
|---|---|---|
| 1. Venta normal | BD arriba | **201** |
| 2. Detener `supermercado-postgres` | — | (detenido) |
| 3. Venta con BD caída | BD caída | **500** |
| 4. Reiniciar `supermercado-postgres` | — | (restaurado) |
| 5. Venta tras recuperación | BD arriba | **201** |

Cuando la base de datos estaba detenida, la API respondió 500 y la venta no quedó guardada a medias. Después se inició PostgreSQL y se pudo volver a vender. En los logs también se vio el error de conexión de Hikari y el rollback.

### 2.2 Caída de una réplica de la API

```bash
sudo docker stop supermercado-api-b      # queda solo api-a
# El tráfico sigue atendiéndose por api-a vía Caddy (round-robin con 1 nodo sano)
sudo docker start supermercado-api-b     # se restaura la redundancia
```

**Esperado:** el servicio continúa disponible con una sola réplica (verificado en el ensayo de escalamiento con 1 réplica: el sistema siguió atendiendo, con mayor uso de CPU en `api-a`).

---

## 3. Seguir una solicitud (registros)

Para hacer seguimiento a una solicitud revisamos dos logs:

1. **Log de acceso de Caddy** (proxy/balanceador): registra el método, la ruta y a qué réplica se enrutó.
2. **Log de la réplica** (`api-a` o `api-b`): registra el procesamiento de la petición.

```bash
# Seguir en vivo los logs de ambas réplicas y el balanceador:
sudo docker logs -f supermercado-caddy
sudo docker logs -f supermercado-api-a
sudo docker logs -f supermercado-api-b
```

Para encontrar la solicitud más fácil, se puede hacer una venta usando un nombre de caja que se reconozca, por ejemplo `CAJA-TRAZA-01`. Luego se busca en el log de Caddy y en el de la réplica que recibió la petición.

Evidencia obtenida (ejecución del 2026-12-01): el log de acceso de Caddy registró la petición `POST /api/v1/ventas` con `status: 201`, incluyendo la IP de origen, duración y, de forma destacable, la cabecera `Authorization` **enmascarada como `REDACTED`** (el balanceador no expone credenciales en los registros). Extracto representativo:

```json
2026/12/01 19:58:57  INFO  http.log.access  handled request
{ "request": { "method": "POST", "uri": "/api/v1/ventas",
    "headers": { "Authorization": ["REDACTED"], "User-Agent": ["curl/8.18.0"] } },
  "duration": 0.088636824, "status": 201, "resp_headers": {
    "X-Content-Type-Options": ["nosniff"], "X-Frame-Options": ["DENY"],
    "Referrer-Policy": ["no-referrer"], "Via": ["1.1 Caddy"] } }
```

En los logs de la réplica (`api-a`) se observa además el procesamiento de las peticiones y, durante la prueba de fallo (§2.1), el rollback de la transacción con BD caída. El log confirma que la petición fue atendida y que Caddy aplica cabeceras de seguridad (`X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`).

---

## 4. Reinicio: recuperación y persistencia de datos

También hicimos una prueba para revisar que los datos no se pierdan al reiniciar los contenedores. Esto se mantiene por el volumen Docker `supermercado_pg`.

```bash
# 1) Registrar una venta y anotar su id:
curl -s -u "$CAJERO_USERNAME:$CAJERO_PASSWORD" \
  -X POST http://localhost:8080/api/v1/ventas -H "Content-Type: application/json" \
  -d '{"caja":"CAJA-PERSIST","lineas":[{"loteId":1,"cantidad":1}]}'

# 2) Reiniciar la pila SIN borrar el volumen (forma verificada):
sudo docker restart supermercado-postgres supermercado-api-a supermercado-api-b supermercado-caddy
#   (alternativa con compose: sudo docker compose --env-file ./env restart — NUNCA con -v)

# 2b) Esperar a que la API vuelva a responder antes de consultar:
until curl -s -o /dev/null -u "$ADMIN_USERNAME:$ADMIN_PASSWORD" http://localhost:8080/api/v1/lotes; do
  echo "esperando a la API..."; sleep 3
done

# 3) Verificar que la venta sigue existiendo tras el reinicio:
curl -s -u "$ADMIN_USERNAME:$ADMIN_PASSWORD" "http://localhost:8080/api/v1/ventas?page=0&size=10"
```

Resultado esperado: la venta debe seguir apareciendo después del reinicio y la API debe volver a responder.

Evidencia obtenida (ejecución del 2026-12-01): se registró la venta `id=592` (caja `CAJA-PERSIST`, Yogur $3.000) y el total de ventas marcaba **592** antes del reinicio. Se reiniciaron **los cuatro contenedores** (`supermercado-postgres`, `api-a`, `api-b` y `caddy`) con `docker restart`; tras esperar a que la API volviera a responder, el total de ventas seguía siendo **592**. Los datos sobreviven a un reinicio completo gracias al volumen `supermercado_pg`.

```text
=== Venta antes del reinicio ===
{"id":592,"caja":"CAJA-PERSIST","total":3000.00, ...}
=== Total de ventas ANTES  === ventas: 592
=== Reinicio de los 4 contenedores (incluido PostgreSQL) ===
=== Total de ventas DESPUÉS === ventas: 592
```

Comando de reinicio real usado:
```bash
sudo docker restart supermercado-postgres supermercado-api-a supermercado-api-b supermercado-caddy
```

---

## 5. Amenaza documentada y control probado

### 5.1 Amenaza: acceso no autorizado a operaciones de administración (STRIDE: *Elevation of Privilege*)

Descripción: un usuario con rol `CAJERO` intenta ejecutar operaciones reservadas a `ADMIN` (cierre de jornada, gestión de catálogo, consulta de vencimientos, ajuste de stock).

Control: autorización por rol en `SecurityConfig.java` (Spring Security). Los endpoints de administración exigen `hasRole("ADMIN")`; las ventas y consultas de catálogo permiten `ADMIN` o `CAJERO`. La sesión es *stateless* (sin cookies de sesión) y la autenticación es HTTP Basic sobre credenciales con `BCryptPasswordEncoder`.

Prueba del control:
```bash
# Cajero intenta el cierre de jornada (operación de ADMIN):
curl -s -o /dev/null -w "HTTP %{http_code}\n" -u "$CAJERO_USERNAME:$CAJERO_PASSWORD" \
  "http://localhost:8080/api/v1/cierre?fecha=$(date +%F)"
# Esperado: HTTP 403 Forbidden

# Cajero intenta consultar próximos a vencer (operación de ADMIN):
curl -s -o /dev/null -w "HTTP %{http_code}\n" -u "$CAJERO_USERNAME:$CAJERO_PASSWORD" \
  "http://localhost:8080/api/v1/lotes/proximos-vencer?dias=7"
# Esperado: HTTP 403 Forbidden
```

Evidencia obtenida (ejecución del 2026-12-01):

| Intento | Rol | Endpoint | Código HTTP |
|---|---|---|---|
| Cierre de jornada | CAJERO | `GET /api/v1/cierre` | **403** (bloqueado) |
| Próximos a vencer | CAJERO | `GET /api/v1/lotes/proximos-vencer` | **403** (bloqueado) |
| Cierre de jornada (contraste) | ADMIN | `GET /api/v1/cierre` | **200** (permitido) |

En esta prueba pasó lo que se esperaba. El usuario `CAJERO` recibió 403 cuando intentó entrar a esas operaciones y el usuario `ADMIN` sí pudo entrar y recibió 200.

Este control está además cubierto por pruebas automatizadas en
`ControllerSecurityAndValidationTest` (`proximosVencer_soloAdmin`,
`editarYEliminarLote_reglasDeSeguridadYValidacion`), que verifican el 403 para `CAJERO`.

### 5.2 Otros controles relevantes

- **No fuga de información interna:** `GlobalExceptionHandler` mapea errores a respuestas limpias (sin stack traces ni SQL), verificado en `exceptionHandler_noFiltraInternos`.
- **Secretos fuera de la imagen y del repo:** credenciales en `env` (ignorado por Git), nunca en el código ni en la imagen Docker.
- **Puerto de BD cerrado:** PostgreSQL (5432) no se publica al exterior; solo accesible en la red interna de Docker.

---

## 6. Revisión de consultas parametrizadas e inventario de componentes (SBOM)

### 6.1 Consultas parametrizadas (prevención de inyección SQL)

Para consultar la base de datos usamos Spring Data JPA con parámetros (`@Param`). De esta forma no se meten directamente los valores que escribe el usuario dentro de la consulta. Los filtros dinámicos de inventario usan `JpaSpecificationExecutor` (Criteria API), que también parametriza los valores. Ejemplos reales:

- `LoteRepository.findByIdWithLock` → `WHERE l.id = :id` (bloqueo pesimista).
- `LoteRepository.descontarSiHayStock` → `WHERE l.id = :id AND l.cantidad >= :cantidad`.
- `LoteRepository.findProximosAVencer` → `WHERE l.fechaVencimiento <= :limite`.
- `LineaVentaRepository.rankingProductos` / `ventasPorCategoria` → rangos por `:desde` y `:hasta`.

Ningún método construye JPQL/SQL concatenando entrada del usuario, por lo que los valores se envían como parámetros vinculados y no como texto ejecutable.

Prueba (entrada maliciosa tratada como dato):
```bash
# Intento de inyección en un parámetro de consulta de inventario:
curl -s -o /dev/null -w "HTTP %{http_code}\n" -u "$ADMIN_USERNAME:$ADMIN_PASSWORD" \
  "http://localhost:8080/api/v1/lotes?orden=precio%27%3B+DROP+TABLE+lotes%3B--"
# Esperado: la cadena se trata como valor (orden inválido → ignorado),
# NO se ejecuta ningún DROP; las tablas permanecen intactas.
```

Evidencia obtenida (ejecución del 2026-12-01): el intento de inyección (`orden=precio'; DROP TABLE lotes;--`) devolvió **HTTP 200** (la cadena se trató como un valor de ordenamiento inválido y se ignoró, sin ejecutarse). La verificación posterior en la base de datos confirma que **la tabla `lotes` sigue existiendo con sus 3 registros intactos**:

```text
=== Intento de inyección (parámetro 'orden') ===  HTTP 200
=== Verificación en BD ===
 lotes_vivos
-------------
           3
```

Después de hacer la prueba la tabla seguía ahí con sus registros. Esto muestra que en este caso el parámetro no se ejecutó como una instrucción SQL.

### 6.2 Inventario de componentes (SBOM)

El SBOM se genera con el plugin **CycloneDX** configurado en `pom.xml` (formato CycloneDX 1.5):

```bash
# Genera target/bom.json y target/bom.xml:
./mvnw cyclonedx:makeAggregateBom
# o sin Maven local:
docker run --rm -v "$PWD:/app" -w /app maven:3.9-eclipse-temurin-21-alpine \
  mvn cyclonedx:makeAggregateBom
```

- Archivo entregado: [sbom/bom.json](sbom/bom.json) (y `sbom/bom.xml`).
- Componentes inventariados: 77 (dependencias directas + transitivas, con versión, hashes y licencia).
- Incluye el stack real empaquetado: Spring Boot 3.4.1, Hibernate, Tomcat embebido, driver PostgreSQL, Flyway, Jackson, etc.


```
