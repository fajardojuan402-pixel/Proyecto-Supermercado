# Supermercado — Sistema de Ventas, Inventario por Lotes y Cierre Diario

**Versión del código:** `0.0.1-SNAPSHOT` (Java 21 · Spring Boot 3.4.1 · PostgreSQL 17 · Flyway 10 · Caddy 2)

Sistema transaccional para punto de venta y administración de supermercado con control de lotes, fechas de vencimiento, conciliación diaria de comprobantes y control de concurrencia sobre la última unidad.

> 📐 **Decisiones de arquitectura, comparativa de concurrencia y diagramas C4 / UML:** ver [docs/ADR-001-arquitectura-y-concurrencia.md](docs/ADR-001-arquitectura-y-concurrencia.md).
>
> 🧪 **Plan de pruebas y evidencias:** ver [docs/PLAN-DE-PRUEBAS.md](docs/PLAN-DE-PRUEBAS.md).
>
> 📈 **Informe de escalamiento (AWS Academy):** ver [docs/INFORME-ESCALAMIENTO.md](docs/INFORME-ESCALAMIENTO.md).
>
> 🔐 **Operación y seguridad (SLO, fallo controlado, reinicio, amenaza, SBOM):** ver [docs/OPERACION-Y-SEGURIDAD.md](docs/OPERACION-Y-SEGURIDAD.md).
>
> 🤖 **Constancia de uso de IA (RA6):** ver [docs/USO-DE-IA.md](docs/USO-DE-IA.md).
>
> 🗺️ **Roadmap comercial (trabajo futuro post-entrega):** ver [docs/ROADMAP-producto-futuro.md](docs/ROADMAP-producto-futuro.md).

---

## 1. Justificación de Tecnologías

| Componente | Tecnología | Justificación técnica |
|---|---|---|
| **Backend API** | Spring Boot 3.4.1 + Java 21 | Ecosistema maduro para transacciones ACID (`@Transactional`), Spring Security por rol (`ADMIN`/`CAJERO`), Spring Data JPA con `@EntityGraph` y validación declarativa (`Bean Validation`). |
| **Base de datos** | PostgreSQL 17 (`postgres:17-alpine`) | Motor relacional ACID con bloqueos a nivel de fila (`SELECT ... FOR UPDATE`) y `CHECK` constraints que garantizan `cantidad >= 0` y consistencia entre réplicas `api-a` y `api-b`. |
| **Migraciones** | Flyway 10 (`flyway/flyway:10-alpine`) | Versionado reproducible de esquema ([V1__crear_tablas.sql](src/main/resources/db/migration/V1__crear_tablas.sql)) y seed inicial ([V2__datos_semilla.sql](src/main/resources/db/migration/V2__datos_semilla.sql)) ejecutados una única vez antes de levantar las 2 réplicas. |
| **Balanceador y Web** | Caddy 2 + HTML/Tailwind/JS | Proxy inverso ligero con balanceo *round-robin* hacia `api-a` y `api-b`, compresión gzip, cabeceras de seguridad y entrega directa de la interfaz por perfil (`/caja.html`, `/admin.html`). |
| **Empaquetado** | Docker Compose | Reproducibilidad local y en AWS Academy EC2 (patrón LibreReserva) con volumen persistente `supermercado_pg` y aislamiento de red para PostgreSQL. |

---

## 2. Arquitectura y Modelo de Datos

```text
categorias ──< productos ──< lotes ──< lineas_venta >── ventas
```

- `lineas_venta.precio_cobrado` almacena el precio vigente al instante de la venta, manteniéndose inmutable si `productos.precio` cambia después.
- Las credenciales no se versionan en Git: se configuran en `.env` (ignorado en `.gitignore`) a partir de [.env.example](.env.example).

---

## 3. Despliegue en Sandbox de AWS Academy (EC2 + Docker Compose)

### 3.1 Región, Permisos y Red Requeridos

| Parámetro | Valor recomendado en AWS Academy |
|---|---|
| **Región** | `us-east-1` (N. Virginia — región estándar habilitada en AWS Academy Learner Lab) |
| **Rol IAM** | `LabRole` (permisos de creación de EC2, EBS y VPC/Security Groups; no requiere crear roles IAM nuevos) |
| **Instancia EC2** | `t3.small` (2 vCPU, 2 GiB RAM) o `t3.medium` (4 GiB RAM) con Amazon Linux 2023 o Ubuntu 24.04 LTS y disco EBS **20 GB gp3** |
| **Security Group (Entrada)** | `8080/tcp` desde `0.0.0.0/0` (acceso web y API vía Caddy); `22/tcp` restringido a **Mi IP** (`x.x.x.x/32`) |
| **Puerto PostgreSQL (`5432/tcp`)** | **Cerrado al exterior** (no publicado en `docker-compose.yml` ni abierto en el Security Group; solo accesible dentro de la red Docker interna) |

### 3.2 Consumo Estimado de Recursos

| Contenedor | Imagen | CPU (pico / reposo) | RAM estimada | Persistencia |
|---|---|---|---|---|
| `supermercado-postgres` | `postgres:17-alpine` | `0.25 vCPU` / `0.05` | `~120 MB` | Volumen `supermercado_pg` |
| `supermercado-migracion` | `flyway/flyway:10-alpine` | Transitorio (~3 s) | `~80 MB` (se detiene al terminar) | `flyway_schema_history` en BD |
| `supermercado-api-a` | JRE 21 Alpine + Spring Boot | `0.50 vCPU` / `0.05` | `~320 MB` | Stateless |
| `supermercado-api-b` | JRE 21 Alpine + Spring Boot | `0.50 vCPU` / `0.05` | `~320 MB` | Stateless |
| `supermercado-caddy` | `caddy:2-alpine` | `0.10 vCPU` / `0.01` | `~25 MB` | Lectura de `Caddyfile` y `frontend/` |
| **Total en ejecución** | **4 contenedores activos** | **~1.35 vCPU pico** | **~785 MB RAM** | Cabe cómodamente en `t3.small` (2 GiB) |

---

## 4. Comandos de Inicio, Carga de Datos y Operación

### 4.0 Despliegue de una línea en EC2 limpia (RA10)

Para desplegar desde cero en una instancia EC2 **recién creada y vacía**, basta un comando.
El script `scripts/deploy.sh` instala Docker, clona el repositorio, genera el archivo `env`
con **contraseñas aleatorias**, levanta la pila, espera el healthcheck y corre una prueba
rápida (venta de ejemplo + cierre diario):

```bash
curl -fsSL https://raw.githubusercontent.com/fajardojuan402-pixel/Proyecto-Supermercado/main/scripts/deploy.sh | bash
```

O, si ya clonaste el repositorio, desde su raíz:

```bash
chmod +x scripts/deploy.sh && ./scripts/deploy.sh
```

Al terminar, el script informa la URL de la interfaz, deja las credenciales en `env`
(permisos `600`, nunca versionado) y confirma que la venta de ejemplo devolvió `$11.000`.
Para una configuración manual paso a paso, continúa con las secciones 4.1 y siguientes.

### 4.1 Configurar variables de entorno (sin credenciales en Git)

```bash
cp .env.example .env
# Editar .env y asignar contraseñas reales para POSTGRES_PASSWORD, ADMIN_PASSWORD y CAJERO_PASSWORD
```

### 4.2 Iniciar la solución completa

```bash
docker compose up -d --build
docker compose ps
```

Al iniciar, el contenedor `migracion` ejecuta automáticamente [V1__crear_tablas.sql](src/main/resources/db/migration/V1__crear_tablas.sql) y [V2__datos_semilla.sql](src/main/resources/db/migration/V2__datos_semilla.sql), cargando el inventario inicial limpio del sandbox:
- **5** unidades de `Yogur Natural 200g` a **$3.000** (`Lácteos`, vence mañana)
- **4** unidades de `Pan Tajado 500g` a **$2.000** (`Panadería`, vence en 10 días)
- **2** unidades de `Jugo de Naranja 1L` a **$4.000** (`Bebidas`, vence en 30 días)

### 4.3 Reiniciar / cargar manualmente el archivo de inventario de prueba

Si necesitas restablecer exactamente el estado inicial del sandbox antes de repetir la prueba:

```bash
docker compose exec -T postgres sh -c \
  'PGPASSWORD="$POSTGRES_PASSWORD" psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < scripts/cargar_inventario_prueba.sql
```

### 4.4 Acceso a la interfaz web por perfil

Abrir en el navegador (`localhost` en local o la IP pública de la EC2 en AWS):

- **Portal de inicio de sesión:** `http://<HOST>:8080/index.html`
- **Perfil Cajero (`CAJERO`):** `http://<HOST>:8080/caja.html` (punto de venta, selección de lotes y emisión de comprobante)
- **Perfil Administrador (`ADMIN`):** `http://<HOST>:8080/admin.html` (cierre diario con conciliación de comprobantes, inventario con filtros por categoría/precio/vencimiento y control de vencimientos)

---

## 5. Verificación del Sandbox y Concurrencia (`curl`)

Exporta primero en tu terminal las credenciales definidas en `.env` (`source .env`):

### 5.1 Venta del sandbox (3 yogures + 1 pan = $11.000)

```bash
curl -s -u "$CAJERO_USERNAME:$CAJERO_PASSWORD" \
  -X POST http://localhost:8080/api/v1/ventas \
  -H "Content-Type: application/json" \
  -d '{
    "caja": "CAJA-01",
    "lineas": [
      { "loteId": 1, "cantidad": 3 },
      { "loteId": 2, "cantidad": 1 }
    ]
  }'
```

### 5.2 Cierre diario y consulta de vencimientos a 7 días

```bash
curl -s -u "$ADMIN_USERNAME:$ADMIN_PASSWORD" \
  "http://localhost:8080/api/v1/cierre?fecha=$(date +%F)"

curl -s -u "$ADMIN_USERNAME:$ADMIN_PASSWORD" \
  "http://localhost:8080/api/v1/lotes/proximos-vencer?dias=7"
```

Resultados esperados:
- Cierre: `totalPesos = 11000.00`, `totalConciliadoPorLineas = 11000.00`, `Lácteos = 9000.00`, `Panadería = 2000.00`, `Bebidas = 0.00`, Yogur en 1.er lugar (`3` uds) y Jugo con `0` uds.
- Vencimientos (`dias=7`): muestra `Yogur Natural 200g` (`LOT-YOG-001`) con `cantidad = 2`.

### 5.3 Venta simultánea de la última unidad (2 cajas en paralelo)

```bash
# Dejar lote 3 (Jugo, 2 uds) con 1 unidad disponible:
curl -s -u "$ADMIN_USERNAME:$ADMIN_PASSWORD" \
  -X PATCH http://localhost:8080/api/v1/lotes/3/stock \
  -H "Content-Type: application/json" \
  -d '{ "cantidad": -1 }'

# Lanzar CAJA-01 y CAJA-02 exactamente en paralelo:
curl -s -w "\nCAJA-01 HTTP %{http_code}\n" -u "$CAJERO_USERNAME:$CAJERO_PASSWORD" \
  -X POST http://localhost:8080/api/v1/ventas -H "Content-Type: application/json" \
  -d '{ "caja": "CAJA-01", "lineas": [{ "loteId": 3, "cantidad": 1 }] }' &
curl -s -w "\nCAJA-02 HTTP %{http_code}\n" -u "$CAJERO_USERNAME:$CAJERO_PASSWORD" \
  -X POST http://localhost:8080/api/v1/ventas -H "Content-Type: application/json" \
  -d '{ "caja": "CAJA-02", "lineas": [{ "loteId": 3, "cantidad": 1 }] }' &
wait
```

Resultado esperado: **una sola caja recibe `HTTP 201`**, la otra recibe **`HTTP 409`** (`Stock insuficiente ... Disponible: 0, Solicitado: 1`) y el saldo final en BD es `0`.

---

## 6. Pruebas Automatizadas (Unitarias e Integración con PostgreSQL)

> 🧪 **Plan de pruebas y evidencias** (requisito → entrada → esperado vs obtenido, por caso): ver [docs/PLAN-DE-PRUEBAS.md](docs/PLAN-DE-PRUEBAS.md).
>
> 📈 **Informe de la prueba de escalamiento en AWS Academy** (objetivo p95, 4 ejecuciones, CPU por réplica y recurso limitante): ver [docs/INFORME-ESCALAMIENTO.md](docs/INFORME-ESCALAMIENTO.md).

```bash
# Pruebas unitarias (o con Java 21 local: ./mvnw test)
docker run --rm -v "$HOME/.m2:/root/.m2" -v "$PWD:/app" -w /app \
  maven:3.9-eclipse-temurin-21-alpine mvn test -B

# Pruebas de integración reales contra PostgreSQL + Flyway + concurrencia
# (requiere DB_URL, DB_USERNAME, DB_PASSWORD, ADMIN_PASSWORD y CAJERO_PASSWORD)
mvn verify
```

### 6.1 Prueba de escalamiento (varias cajas simultáneas)

El script `load/escalamiento.py` (Python 3, solo librería estándar) simula N cajas concurrentes
sobre los mismos lotes, separa ventas confirmadas (201) de rechazos por stock (409), mide ops/s
y latencia p95, y concilia las ventas con los saldos para comprobar que no hay sobreventa.

```bash
# Cargar credenciales en la sesión (archivo 'env', ignorado por Git):
set -a; . ./env; set +a

# Reiniciar inventario a estado conocido antes de cada corrida:
sudo docker exec -i supermercado-postgres \
  psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" < scripts/cargar_inventario_prueba.sql

# Ejecutar un ensayo (10 cajas, 60 s, 50% escrituras):
python3 load/escalamiento.py --base-url http://localhost:8080 \
    --cajas 10 --duracion 60 --ratio-escritura 0.5 --lotes-objetivo 1,2,3 \
    --etiqueta "nivel1-2replicas" --salida resultados/n1_2rep.json
```

Resultados de la versión evaluada y análisis del recurso limitante en
[docs/INFORME-ESCALAMIENTO.md](docs/INFORME-ESCALAMIENTO.md).

---

## 7. Retiro Completo de Recursos (AWS Academy y Local)

Al finalizar la evaluación, retira contenedores, volúmenes e instancia para evitar consumo de crédito:

1. **En la instancia EC2 (detener contenedores, borrar volumen de BD e imágenes construidas):**
   ```bash
   docker compose down -v --rmi local
   ```
2. **En la consola de AWS Academy (EC2):**
   - Seleccionar la instancia $\rightarrow$ **Instance state $\rightarrow$ Terminate (delete) instance**.
   - Verificar en **Elastic Block Store $\rightarrow$ Volumes** que no queden volúmenes huérfanos y en **Network & Security $\rightarrow$ Elastic IPs** que no haya IPs elásticas sin asociar.
