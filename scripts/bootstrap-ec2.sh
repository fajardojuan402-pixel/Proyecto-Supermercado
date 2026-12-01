#!/usr/bin/env bash
# ============================================================================
#  bootstrap-ec2.sh — Aprovisionamiento de la EC2 para el Proyecto Supermercado
# ----------------------------------------------------------------------------
#  Deja una instancia EC2 recién clonada lista para:
#    - Desplegar la pila completa con Docker Compose (Postgres + Flyway +
#      2 réplicas Spring Boot + Caddy).                       [SIEMPRE]
#    - Ejecutar los scripts de escalamiento en Python 3.      [SIEMPRE]
#    - Ejecutar pruebas fuera de Docker (./mvnw test / mvn verify) con
#      Java 21 + Maven.                                       [OPCIONAL]
#
#  Soporta Amazon Linux 2023 (dnf) y Ubuntu 22.04/24.04 (apt).
#
#  USO (desde la raíz del repo clonado, en la EC2):
#     chmod +x scripts/bootstrap-ec2.sh
#     ./scripts/bootstrap-ec2.sh                 # Docker + Python (lo mínimo)
#     INSTALAR_JAVA_MAVEN=1 ./scripts/bootstrap-ec2.sh   # + Java 21 y Maven
#
#  NOTA: NO requiere credenciales ni toca el archivo .env. Solo instala
#        herramientas del sistema.
# ============================================================================

set -euo pipefail

# ── Opciones ────────────────────────────────────────────────────────────────
# Java 21 + Maven solo son necesarios para correr las pruebas FUERA de Docker.
# El despliegue (docker compose) NO los necesita: el Dockerfile compila en un
# contenedor Maven. Por defecto NO se instalan para ahorrar recursos del sandbox.
INSTALAR_JAVA_MAVEN="${INSTALAR_JAVA_MAVEN:-0}"

JAVA_VERSION_ESPERADA=21

# ── Utilidades de salida ─────────────────────────────────────────────────────
rojo()  { printf '\033[1;31m%s\033[0m\n' "$*"; }
verde() { printf '\033[1;32m%s\033[0m\n' "$*"; }
azul()  { printf '\033[1;34m%s\033[0m\n' "$*"; }
paso()  { azul ">> $*"; }

requiere_root_o_sudo() {
  if [[ "$(id -u)" -eq 0 ]]; then
    SUDO=""
  elif command -v sudo >/dev/null 2>&1; then
    SUDO="sudo"
  else
    rojo "ERROR: no eres root y 'sudo' no está disponible. Ejecuta como root."
    exit 1
  fi
}

# ── Detección de distribución ────────────────────────────────────────────────
detectar_so() {
  if [[ ! -r /etc/os-release ]]; then
    rojo "ERROR: no se encontró /etc/os-release. Distribución no soportada."
    exit 1
  fi
  # shellcheck disable=SC1091
  . /etc/os-release
  SO_ID="${ID:-desconocido}"
  SO_FAMILIA="${ID_LIKE:-}"

  if [[ "$SO_ID" == "amzn" ]] || echo "$SO_FAMILIA" | grep -qiE 'rhel|fedora'; then
    GESTOR="dnf"
    command -v dnf >/dev/null 2>&1 || GESTOR="yum"
  elif [[ "$SO_ID" == "ubuntu" || "$SO_ID" == "debian" ]] || echo "$SO_FAMILIA" | grep -qi 'debian'; then
    GESTOR="apt"
  else
    rojo "ERROR: distribución '$SO_ID' no soportada. Usa Amazon Linux 2023 o Ubuntu."
    exit 1
  fi
  verde "Sistema detectado: ${PRETTY_NAME:-$SO_ID}  (gestor: $GESTOR)"
}

# ── Instalación de paquetes base (git, curl, tar, etc.) ──────────────────────
instalar_base() {
  paso "Instalando utilidades base (git, curl, tar, unzip)..."
  case "$GESTOR" in
    dnf|yum)
      $SUDO "$GESTOR" -y install git curl tar gzip unzip which >/dev/null
      ;;
    apt)
      $SUDO apt-get update -y >/dev/null
      $SUDO apt-get install -y git curl ca-certificates tar gzip unzip >/dev/null
      ;;
  esac
  verde "Utilidades base listas."
}

# ── Docker + plugin compose ──────────────────────────────────────────────────
instalar_docker() {
  if command -v docker >/dev/null 2>&1; then
    verde "Docker ya está instalado: $(docker --version)"
  else
    paso "Instalando Docker..."
    case "$GESTOR" in
      dnf|yum)
        # En Amazon Linux 2023 el paquete 'docker' viene en los repos oficiales.
        $SUDO "$GESTOR" -y install docker >/dev/null
        ;;
      apt)
        # Repositorio oficial de Docker para Ubuntu/Debian.
        $SUDO install -m 0755 -d /etc/apt/keyrings
        curl -fsSL https://download.docker.com/linux/ubuntu/gpg \
          | $SUDO gpg --dearmor -o /etc/apt/keyrings/docker.gpg
        $SUDO chmod a+r /etc/apt/keyrings/docker.gpg
        local arch codename
        arch="$(dpkg --print-architecture)"
        codename="$(. /etc/os-release && echo "${VERSION_CODENAME}")"
        echo "deb [arch=${arch} signed-by=/etc/apt/keyrings/docker.gpg] \
https://download.docker.com/linux/ubuntu ${codename} stable" \
          | $SUDO tee /etc/apt/sources.list.d/docker.list >/dev/null
        $SUDO apt-get update -y >/dev/null
        $SUDO apt-get install -y docker-ce docker-ce-cli containerd.io \
          docker-buildx-plugin docker-compose-plugin >/dev/null
        ;;
    esac
    verde "Docker instalado: $(docker --version 2>/dev/null || echo 'ver tras reiniciar sesión')"
  fi

  paso "Habilitando y arrancando el servicio Docker..."
  $SUDO systemctl enable --now docker >/dev/null 2>&1 || \
    rojo "Aviso: no se pudo habilitar docker con systemctl (¿entorno sin systemd?)."

  # Permitir usar docker sin sudo: añadir el usuario actual al grupo docker.
  local usuario="${SUDO_USER:-$USER}"
  if getent group docker >/dev/null 2>&1; then
    if id -nG "$usuario" | grep -qw docker; then
      verde "El usuario '$usuario' ya pertenece al grupo docker."
    else
      paso "Agregando '$usuario' al grupo docker (requiere reabrir sesión)..."
      $SUDO usermod -aG docker "$usuario"
      NECESITA_RELOGIN=1
    fi
  fi
}

instalar_compose_fallback() {
  # Verifica que 'docker compose' (plugin v2) esté disponible.
  if docker compose version >/dev/null 2>&1; then
    verde "Docker Compose v2 disponible: $(docker compose version | head -n1)"
    return
  fi
  # Amazon Linux a veces no trae el plugin; lo instalamos manualmente.
  paso "Plugin 'docker compose' no encontrado. Instalando plugin v2 manualmente..."
  local destino="/usr/libexec/docker/cli-plugins"
  $SUDO mkdir -p "$destino"
  local arch_uname
  arch_uname="$(uname -m)"
  local url="https://github.com/docker/compose/releases/latest/download/docker-compose-linux-${arch_uname}"
  $SUDO curl -fsSL "$url" -o "$destino/docker-compose"
  $SUDO chmod +x "$destino/docker-compose"
  if docker compose version >/dev/null 2>&1; then
    verde "Docker Compose v2 instalado: $(docker compose version | head -n1)"
  else
    rojo "ERROR: no se pudo habilitar 'docker compose'. Revisa manualmente."
    exit 1
  fi
}

# ── Python 3 + pip (para los scripts de escalamiento) ────────────────────────
instalar_python() {
  if command -v python3 >/dev/null 2>&1; then
    verde "Python ya está instalado: $(python3 --version)"
  else
    paso "Instalando Python 3..."
    case "$GESTOR" in
      dnf|yum) $SUDO "$GESTOR" -y install python3 python3-pip >/dev/null ;;
      apt)     $SUDO apt-get install -y python3 python3-pip python3-venv >/dev/null ;;
    esac
    verde "Python instalado: $(python3 --version)"
  fi

  # pip (por si python3 vino sin él).
  if ! command -v pip3 >/dev/null 2>&1 && ! python3 -m pip --version >/dev/null 2>&1; then
    paso "Instalando pip para Python 3..."
    case "$GESTOR" in
      dnf|yum) $SUDO "$GESTOR" -y install python3-pip >/dev/null ;;
      apt)     $SUDO apt-get install -y python3-pip >/dev/null ;;
    esac
  fi
  verde "pip disponible: $(python3 -m pip --version 2>/dev/null || echo 'no detectado')"
  # Los scripts de escalamiento usan solo la librería estándar de Python,
  # por lo que no se instalan dependencias externas con pip aquí.
}

# ── Java 21 + Maven (OPCIONAL: solo para pruebas fuera de Docker) ────────────
instalar_java_maven() {
  if [[ "$INSTALAR_JAVA_MAVEN" != "1" ]]; then
    azul "Java 21 y Maven OMITIDOS (no son necesarios para desplegar con Docker)."
    azul "Para instalarlos, reejecuta con:  INSTALAR_JAVA_MAVEN=1 ./scripts/bootstrap-ec2.sh"
    return
  fi

  paso "Instalando Java ${JAVA_VERSION_ESPERADA} (Temurin/OpenJDK) y Maven..."
  case "$GESTOR" in
    dnf|yum)
      # Amazon Linux 2023 tiene java-21-amazon-corretto en sus repos.
      if $SUDO "$GESTOR" -y install "java-${JAVA_VERSION_ESPERADA}-amazon-corretto-devel" >/dev/null 2>&1; then
        verde "Instalado Amazon Corretto ${JAVA_VERSION_ESPERADA}."
      else
        $SUDO "$GESTOR" -y install "java-${JAVA_VERSION_ESPERADA}-openjdk-devel" >/dev/null
        verde "Instalado OpenJDK ${JAVA_VERSION_ESPERADA}."
      fi
      $SUDO "$GESTOR" -y install maven >/dev/null 2>&1 || instalar_maven_manual
      ;;
    apt)
      $SUDO apt-get install -y "openjdk-${JAVA_VERSION_ESPERADA}-jdk" >/dev/null
      $SUDO apt-get install -y maven >/dev/null 2>&1 || instalar_maven_manual
      ;;
  esac
  verde "Java: $(java -version 2>&1 | head -n1)"
  verde "Maven: $(mvn -version 2>/dev/null | head -n1 || echo 'usar ./mvnw del repo')"
}

instalar_maven_manual() {
  azul "Maven no está en los repos; el proyecto incluye el wrapper './mvnw'."
  azul "Puedes usar './mvnw test' sin Maven de sistema."
}

# ── Verificación final ───────────────────────────────────────────────────────
verificar() {
  paso "Verificación de herramientas instaladas:"
  printf '  - %-16s %s\n' "docker:"  "$(docker --version 2>/dev/null || echo 'NO disponible')"
  printf '  - %-16s %s\n' "compose:" "$(docker compose version 2>/dev/null | head -n1 || echo 'NO disponible')"
  printf '  - %-16s %s\n' "python3:" "$(python3 --version 2>/dev/null || echo 'NO disponible')"
  printf '  - %-16s %s\n' "git:"     "$(git --version 2>/dev/null || echo 'NO disponible')"
  if [[ "$INSTALAR_JAVA_MAVEN" == "1" ]]; then
    printf '  - %-16s %s\n' "java:"  "$(java -version 2>&1 | head -n1 || echo 'NO disponible')"
    printf '  - %-16s %s\n' "maven:" "$(mvn -version 2>/dev/null | head -n1 || echo 'usar ./mvnw')"
  fi
}

# ── Resumen y siguientes pasos ───────────────────────────────────────────────
resumen() {
  echo
  verde "============================================================"
  verde " Aprovisionamiento completado."
  verde "============================================================"
  echo
  if [[ "${NECESITA_RELOGIN:-0}" == "1" ]]; then
    rojo "IMPORTANTE: tu usuario se añadió al grupo 'docker'."
    rojo "Cierra sesión y vuelve a entrar (o ejecuta 'newgrp docker')"
    rojo "para usar docker sin sudo."
    echo
  fi
  echo "Siguientes pasos para desplegar el proyecto:"
  echo "  1) cp .env.example .env    # y define contraseñas reales"
  echo "  2) docker compose up -d --build"
  echo "  3) docker compose ps"
  echo
  echo "Para los ensayos de escalamiento (cuando estén listos):"
  echo "  python3 load/escalamiento.py --help"
  echo
}

# ── Orquestación ─────────────────────────────────────────────────────────────
main() {
  azul "=== Bootstrap EC2 — Proyecto Supermercado ==="
  requiere_root_o_sudo
  detectar_so
  instalar_base
  instalar_docker
  instalar_compose_fallback
  instalar_python
  instalar_java_maven
  verificar
  resumen
}

main "$@"
