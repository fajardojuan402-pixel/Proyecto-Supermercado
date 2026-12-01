#!/usr/bin/env bash
# ============================================================================
#  deploy.sh — Despliegue de una línea en una EC2 vacía (RA10: copia limpia)
# ----------------------------------------------------------------------------
#  En una instancia Ubuntu/Amazon Linux recién creada, este script hace TODO:
#    1. Aprovisiona Docker + Compose (reutiliza scripts/bootstrap-ec2.sh).
#    2. Clona el repositorio (o usa el actual si ya se ejecuta dentro de él).
#    3. Genera el archivo 'env' con contraseñas ALEATORIAS (nunca fijas).
#    4. Levanta la pila con 'docker compose up -d --build'.
#    5. Espera a que PostgreSQL esté healthy y a que la API responda.
#    6. Corre una prueba rápida: una venta de ejemplo (201) y el cierre diario.
#
#  USO (dos formas):
#
#   A) Desde una EC2 vacía, en una sola línea (descarga y ejecuta):
#        curl -fsSL https://raw.githubusercontent.com/fajardojuan402-pixel/Proyecto-Supermercado/main/scripts/deploy.sh | bash
#
#   B) Si ya clonaste el repo, desde su raíz:
#        chmod +x scripts/deploy.sh && ./scripts/deploy.sh
#
#  Variables opcionales (con valores por defecto sensatos):
#    REPO_URL   URL del repositorio a clonar (si el script corre fuera del repo)
#    REPO_DIR   carpeta destino del clon        (def: Proyecto-Supermercado)
#    BRANCH     rama a desplegar                (def: main)
#    HOST_PORT  puerto público de la API        (def: 8080)
# ============================================================================

set -euo pipefail

# ── Parámetros ───────────────────────────────────────────────────────────────
REPO_URL="${REPO_URL:-https://github.com/fajardojuan402-pixel/Proyecto-Supermercado.git}"
REPO_DIR="${REPO_DIR:-Proyecto-Supermercado}"
BRANCH="${BRANCH:-main}"
HOST_PORT="${HOST_PORT:-8080}"
BASE_URL="http://localhost:${HOST_PORT}"

# ── Salida con color ─────────────────────────────────────────────────────────
verde() { printf '\033[1;32m%s\033[0m\n' "$*"; }
azul()  { printf '\033[1;34m%s\033[0m\n' "$*"; }
rojo()  { printf '\033[1;31m%s\033[0m\n' "$*"; }
paso()  { azul ">> $*"; }

SUDO=""
if [[ "$(id -u)" -ne 0 ]] && command -v sudo >/dev/null 2>&1; then SUDO="sudo"; fi

# ── Selector de 'docker compose' vs 'docker-compose' ─────────────────────────
dc() {
  if docker compose version >/dev/null 2>&1; then
    $SUDO docker compose --env-file ./env "$@"
  else
    $SUDO docker-compose --env-file ./env "$@"
  fi
}

# ── Generador de contraseñas aleatorias ──────────────────────────────────────
gen_pass() {
  if command -v openssl >/dev/null 2>&1; then
    openssl rand -hex 16
  else
    head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n'
  fi
}

# ── 1. Ubicar el repositorio (clonar si hace falta) ──────────────────────────
ubicar_repo() {
  # ¿Ya estamos dentro del repo? (existe docker-compose.yml y scripts/)
  if [[ -f "docker-compose.yml" && -d "scripts" ]]; then
    verde "Ejecutando dentro del repositorio ya clonado: $(pwd)"
    return
  fi
  # ¿Existe la carpeta del clon?
  if [[ -d "$REPO_DIR/.git" ]]; then
    paso "Repositorio ya clonado; actualizando ($BRANCH)..."
    cd "$REPO_DIR"
    git fetch origin "$BRANCH"
    git checkout "$BRANCH"
    git pull --ff-only origin "$BRANCH" || true
  else
    paso "Clonando $REPO_URL ..."
    if ! command -v git >/dev/null 2>&1; then
      $SUDO sh -c 'command -v dnf >/dev/null 2>&1 && dnf -y install git || (apt-get update -y && apt-get install -y git)'
    fi
    git clone --branch "$BRANCH" "$REPO_URL" "$REPO_DIR"
    cd "$REPO_DIR"
  fi
}

# ── 2. Aprovisionar Docker (reutiliza bootstrap-ec2.sh) ──────────────────────
aprovisionar() {
  if docker --version >/dev/null 2>&1 && (docker compose version >/dev/null 2>&1 || docker-compose --version >/dev/null 2>&1); then
    verde "Docker y Compose ya están disponibles; se omite el aprovisionamiento."
    return
  fi
  if [[ -f "scripts/bootstrap-ec2.sh" ]]; then
    paso "Aprovisionando dependencias con scripts/bootstrap-ec2.sh ..."
    chmod +x scripts/bootstrap-ec2.sh
    ./scripts/bootstrap-ec2.sh
  else
    rojo "No se encontró scripts/bootstrap-ec2.sh y Docker no está instalado."
    exit 1
  fi
}

# ── 3. Generar 'env' con contraseñas aleatorias ──────────────────────────────
generar_env() {
  if [[ -f "env" ]]; then
    verde "Ya existe un archivo 'env'; se conserva (no se sobrescribe)."
    return
  fi
  paso "Generando 'env' con contraseñas aleatorias (no se versiona)..."
  PG_PASS="$(gen_pass)"
  ADM_PASS="$(gen_pass)"
  CAJ_PASS="$(gen_pass)"
  cat > env <<EOF
# Archivo generado por deploy.sh — contraseñas aleatorias. NO versionar.
POSTGRES_DB=supermercado
POSTGRES_USER=curso
POSTGRES_PASSWORD=${PG_PASS}

DB_URL=jdbc:postgresql://localhost:5432/supermercado
DB_USERNAME=curso
DB_PASSWORD=${PG_PASS}

SERVER_PORT=8080

ADMIN_USERNAME=admin
ADMIN_PASSWORD=${ADM_PASS}

CAJERO_USERNAME=cajero
CAJERO_PASSWORD=${CAJ_PASS}
EOF
  chmod 600 env
  verde "Archivo 'env' creado con permisos 600."
}

# ── 4. Levantar la pila ──────────────────────────────────────────────────────
levantar() {
  paso "Construyendo y levantando la pila (docker compose up -d --build)..."
  dc up -d --build
  dc ps
}

# ── 5. Esperar healthcheck de PostgreSQL y disponibilidad de la API ──────────
esperar_servicios() {
  # Cargar credenciales del 'env' en esta sesión para las pruebas.
  set -a; . ./env; set +a

  paso "Esperando a que PostgreSQL esté 'healthy'..."
  for i in $(seq 1 30); do
    estado="$($SUDO docker inspect -f '{{.State.Health.Status}}' supermercado-postgres 2>/dev/null || echo 'starting')"
    if [[ "$estado" == "healthy" ]]; then verde "PostgreSQL healthy."; break; fi
    sleep 3
    [[ "$i" == "30" ]] && { rojo "PostgreSQL no llegó a healthy a tiempo."; exit 1; }
  done

  paso "Esperando a que la API responda en ${BASE_URL} ..."
  for i in $(seq 1 40); do
    code="$(curl -s -o /dev/null -w '%{http_code}' -u "$CAJERO_USERNAME:$CAJERO_PASSWORD" "${BASE_URL}/api/v1/lotes" || echo 000)"
    if [[ "$code" == "200" ]]; then verde "API disponible (HTTP 200)."; return; fi
    sleep 3
    [[ "$i" == "40" ]] && { rojo "La API no respondió 200 a tiempo (último código: $code)."; exit 1; }
  done
}

# ── 6. Prueba rápida: venta de ejemplo + cierre diario ───────────────────────
prueba_rapida() {
  paso "Prueba rápida 1/2 — Venta de ejemplo (3 yogures + 1 pan, esperado \$11.000)..."
  venta="$(curl -s -u "$CAJERO_USERNAME:$CAJERO_PASSWORD" \
    -X POST "${BASE_URL}/api/v1/ventas" -H "Content-Type: application/json" \
    -d '{"caja":"DEPLOY-TEST","lineas":[{"loteId":1,"cantidad":3},{"loteId":2,"cantidad":1}]}')"
  echo "   Respuesta venta: ${venta}"
  if echo "$venta" | grep -q '"total":11000'; then
    verde "   OK — venta confirmada por \$11.000."
  else
    rojo "   AVISO — la venta no devolvió el total esperado (\$11.000). Revisa el inventario inicial."
  fi

  paso "Prueba rápida 2/2 — Cierre diario de hoy..."
  cierre="$(curl -s -u "$ADMIN_USERNAME:$ADMIN_PASSWORD" "${BASE_URL}/api/v1/cierre?fecha=$(date +%F)")"
  echo "   Respuesta cierre: ${cierre}"
  if echo "$cierre" | grep -q '"totalPesos"'; then
    verde "   OK — cierre diario generado."
  else
    rojo "   AVISO — el cierre no devolvió 'totalPesos'. Revisa los logs."
  fi
}

# ── Resumen final ─────────────────────────────────────────────────────────────
resumen() {
  echo
  verde "============================================================"
  verde " Despliegue completado."
  verde "============================================================"
  echo " - Interfaz web:   ${BASE_URL}/index.html"
  echo " - API lotes:      ${BASE_URL}/api/v1/lotes"
  echo " - Credenciales:   en el archivo 'env' (contraseñas aleatorias, permisos 600)"
  echo
  echo " Ver contenedores:   sudo docker compose --env-file ./env ps"
  echo " Ver logs API:       sudo docker logs -f supermercado-api-a"
  echo " Retirar todo:       sudo docker compose --env-file ./env down -v --rmi local"
  echo
}

# ── Orquestación ─────────────────────────────────────────────────────────────
main() {
  azul "=== deploy.sh — Despliegue limpio del Proyecto Supermercado ==="
  ubicar_repo
  aprovisionar
  generar_env
  levantar
  esperar_servicios
  prueba_rapida
  resumen
}

main "$@"
