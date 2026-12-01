# Constancia de Uso de IA

Versión evaluada: `0.0.1-SNAPSHOT`
Autorización: el uso de una herramienta de asistencia de IA fue autorizado por el docente.

En este documento contamos en qué partes usamos IA como apoyo, qué revisamos nosotros y cómo probamos los archivos que se generaron. También se explica cómo manejamos las credenciales y las licencias.

---

## 1. Alcance: qué hizo la IA y qué hizo el equipo

Usamos IA para ayudarnos con algunos scripts y configuraciones. Igual, antes de dejarlos en el proyecto los revisamos y los ejecutamos para ver si funcionaban. El código principal de la aplicación, como los controladores, servicios, entidades, repositorios y las reglas de negocio, lo hicimos nosotros como equipo.

| Artefacto | Generado con IA | Verificado por el equipo |
|---|---|---|
| `load/escalamiento.py` (generador de carga) | Sí | Sí — ejecutado en la EC2, produce métricas coherentes |
| `scripts/bootstrap-ec2.sh` (aprovisionamiento) | Sí | Sí — instala Docker/Python en la instancia |
| `.github/workflows/ci.yml` (pipeline CI) | Sí | Sí — ejecución en verde en GitHub Actions |
| Plugin CycloneDX en `pom.xml` (SBOM) | Sí | Sí — genera `bom.json` con 77 componentes |
| **Código de la aplicación (`src/`)** | **No** | Autoría del equipo |
| **Migraciones y datos de prueba (`db/migration`, `scripts/*.sql`)** | **No** | Autoría del equipo |

> Los documentos de apoyo en `docs/` (informe de escalamiento, plan de pruebas, operación y seguridad) recogen resultados y procedimientos redactados a partir de las ejecuciones reales realizadas por el equipo.

---

## 2. Registro de tareas asistidas por IA

| # | Tarea | Resultado |
|---|---|---|
| 1 | Script de carga concurrente para el ensayo de escalamiento | `load/escalamiento.py` (solo librería estándar de Python) |
| 2 | Script de aprovisionamiento de la EC2 | `scripts/bootstrap-ec2.sh` (Docker + Python; Java/Maven opcionales) |
| 3 | Pipeline de integración continua | `.github/workflows/ci.yml` (pruebas + SBOM + build de imagen) |
| 4 | Configuración de generación del SBOM | plugin `cyclonedx-maven-plugin` en `pom.xml` |

---

## 3. Revisión realizada por el equipo

Antes de ejecutar esos archivos hicimos estas revisiones:

1. **Leyó el código** antes de ejecutarlo, comprobando que no realiza acciones destructivas ni expone credenciales.
2. **Confirmó que las credenciales no se escriben en el código:** `escalamiento.py` las lee del entorno / archivo `env` (ignorado por Git); el `ci.yml` usa credenciales de prueba throwaway, nunca las reales.
3. **Ejecutó el script** en el entorno objetivo (EC2 / GitHub Actions) y contrastó la salida con el resultado esperado.

---

## 4. Prueba de verificación (evidencia de que funciona)

| Artefacto | Prueba de verificación | Resultado observado |
|---|---|---|
| `load/escalamiento.py` | Ejecución de 4 ensayos en la EC2 (1 y 2 réplicas × 2 niveles) | Métricas de throughput, p95 y conciliación exacta (0 sobreventas) |
| `.github/workflows/ci.yml` | Ejecución del pipeline tras `push` | **Status: Success**, 2 jobs en verde, 3 artefactos (SBOM, reportes, build) |
| Plugin CycloneDX | `mvn cyclonedx:makeAggregateBom` | `bom.json` válido (CycloneDX 1.5) con 77 componentes |
| `scripts/bootstrap-ec2.sh` | Ejecución en la instancia Ubuntu del sandbox | Docker, Compose y Python operativos |

No dejamos los archivos simplemente porque los hubiera generado la IA. Los ejecutamos y miramos si daban el resultado que necesitábamos.

---