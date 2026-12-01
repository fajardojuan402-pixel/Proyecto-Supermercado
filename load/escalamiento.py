#!/usr/bin/env python3
# -*- coding: utf-8 -*-
# ============================================================================
#  escalamiento.py — Generador de carga para el Proyecto Supermercado
# ----------------------------------------------------------------------------
#  Simula la operación simultánea de varias "cajas" contra la API REST y mide:
#    - Operaciones completadas por segundo (throughput).
#    - Latencia (promedio, p50, p95, p99, máx).
#    - Ventas confirmadas (HTTP 201) y rechazos por falta de stock (HTTP 409),
#      registrados POR SEPARADO (lo exige la rúbrica de escalamiento).
#    - Conciliación final: ventas confirmadas sobre un lote == unidades
#      descontadas de ese lote (comprueba que NO hubo sobreventa bajo carga).
#
#  Diseño:
#    - SOLO librería estándar de Python 3 (urllib, concurrent.futures,
#      statistics, argparse). No requiere 'pip install' en la EC2.
#    - Mezcla configurable de escrituras (ventas) y lecturas (inventario).
#    - Varias cajas pueden comprar sobre EL MISMO lote para forzar contención.
#
#  Autenticación:
#    - HTTP Basic. Las credenciales se leen de variables de entorno
#      (CAJERO_USERNAME/CAJERO_PASSWORD y ADMIN_USERNAME/ADMIN_PASSWORD),
#      NUNCA se escriben en el código. Carga opcional desde un archivo .env.
#
#  Uso típico (desde la raíz del repo, en la EC2):
#    export $(grep -v '^#' env | xargs)        # cargar credenciales del 'env'
#    python3 load/escalamiento.py --base-url http://localhost:8080 \
#        --cajas 10 --duracion 60 --ratio-escritura 0.5 \
#        --lotes-objetivo 1,2,3 --salida resultados/nivel1_1replica.json
#
#  Ver todas las opciones:  python3 load/escalamiento.py --help
# ============================================================================

import argparse
import base64
import json
import os
import random
import statistics
import sys
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass, field, asdict
from datetime import datetime, timezone


# ─────────────────────────────────────────────────────────────────────────────
#  Utilidades de credenciales
# ─────────────────────────────────────────────────────────────────────────────
def cargar_env_si_existe(ruta: str) -> None:
    """Carga variables de un archivo tipo .env al entorno del proceso.

    No sobrescribe variables que ya existan en el entorno. Es opcional:
    si el archivo no existe simplemente no hace nada.
    """
    if not ruta or not os.path.isfile(ruta):
        return
    with open(ruta, "r", encoding="utf-8") as fh:
        for linea in fh:
            linea = linea.strip()
            if not linea or linea.startswith("#") or "=" not in linea:
                continue
            clave, _, valor = linea.partition("=")
            clave, valor = clave.strip(), valor.strip()
            if clave and clave not in os.environ:
                os.environ[clave] = valor


def cabecera_basic(usuario: str, clave: str) -> str:
    token = base64.b64encode(f"{usuario}:{clave}".encode("utf-8")).decode("ascii")
    return f"Basic {token}"


# ─────────────────────────────────────────────────────────────────────────────
#  Acumulador de métricas (seguro para hilos)
# ─────────────────────────────────────────────────────────────────────────────
@dataclass
class Metricas:
    ventas_confirmadas: int = 0          # HTTP 201
    rechazos_sin_stock: int = 0          # HTTP 409
    lecturas_ok: int = 0                 # GET 200
    otros_2xx: int = 0
    errores_cliente: int = 0             # 4xx distintos de 409
    errores_servidor: int = 0            # 5xx
    errores_red: int = 0                 # timeouts / conexión
    latencias_ms: list = field(default_factory=list)
    unidades_vendidas_por_lote: dict = field(default_factory=dict)
    _lock: threading.Lock = field(default_factory=threading.Lock, repr=False)

    def registrar(self, categoria: str, latencia_ms: float,
                  lote_id=None, unidades: int = 0) -> None:
        with self._lock:
            self.latencias_ms.append(latencia_ms)
            if categoria == "venta_ok":
                self.ventas_confirmadas += 1
                if lote_id is not None:
                    self.unidades_vendidas_por_lote[lote_id] = (
                        self.unidades_vendidas_por_lote.get(lote_id, 0) + unidades)
            elif categoria == "sin_stock":
                self.rechazos_sin_stock += 1
            elif categoria == "lectura_ok":
                self.lecturas_ok += 1
            elif categoria == "otro_2xx":
                self.otros_2xx += 1
            elif categoria == "error_cliente":
                self.errores_cliente += 1
            elif categoria == "error_servidor":
                self.errores_servidor += 1
            elif categoria == "error_red":
                self.errores_red += 1

    @property
    def total_peticiones(self) -> int:
        return (self.ventas_confirmadas + self.rechazos_sin_stock
                + self.lecturas_ok + self.otros_2xx + self.errores_cliente
                + self.errores_servidor + self.errores_red)


# ─────────────────────────────────────────────────────────────────────────────
#  Cliente HTTP mínimo sobre urllib
# ─────────────────────────────────────────────────────────────────────────────
def peticion(metodo: str, url: str, auth: str, cuerpo: dict = None,
             timeout: float = 15.0):
    """Ejecuta una petición HTTP. Devuelve (status, latencia_ms, json_o_None)."""
    datos = None
    headers = {"Authorization": auth, "Accept": "application/json"}
    if cuerpo is not None:
        datos = json.dumps(cuerpo).encode("utf-8")
        headers["Content-Type"] = "application/json"

    req = urllib.request.Request(url, data=datos, headers=headers, method=metodo)
    inicio = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            lat = (time.perf_counter() - inicio) * 1000.0
            texto = resp.read().decode("utf-8", errors="replace")
            cuerpo_json = _parse_json(texto)
            return resp.status, lat, cuerpo_json
    except urllib.error.HTTPError as e:
        lat = (time.perf_counter() - inicio) * 1000.0
        return e.code, lat, None
    except (urllib.error.URLError, TimeoutError, OSError):
        lat = (time.perf_counter() - inicio) * 1000.0
        return None, lat, None


def _parse_json(texto: str):
    try:
        return json.loads(texto)
    except (json.JSONDecodeError, ValueError):
        return None


# ─────────────────────────────────────────────────────────────────────────────
#  Trabajo de una caja (un hilo)
# ─────────────────────────────────────────────────────────────────────────────
def trabajo_caja(nombre_caja: str, cfg, auth_cajero: str, auth_admin: str,
                 metricas: Metricas, parar_en: float, barrera: threading.Barrier):
    """Bucle de una caja: lanza ventas y lecturas hasta que se agota el tiempo."""
    rnd = random.Random(hash(nombre_caja) & 0xFFFFFFFF)
    url_ventas = f"{cfg.base_url}/api/v1/ventas"
    url_lotes = f"{cfg.base_url}/api/v1/lotes"

    # Esperar a que todas las cajas estén listas: arranque sincronizado.
    try:
        barrera.wait(timeout=30)
    except threading.BrokenBarrierError:
        pass

    while time.perf_counter() < parar_en:
        es_escritura = rnd.random() < cfg.ratio_escritura
        if es_escritura:
            lote = rnd.choice(cfg.lotes_objetivo)
            cuerpo = {"caja": nombre_caja,
                      "lineas": [{"loteId": lote, "cantidad": cfg.cantidad_por_venta}]}
            status, lat, _ = peticion("POST", url_ventas, auth_cajero, cuerpo,
                                      timeout=cfg.timeout)
            _clasificar_venta(status, lat, lote, cfg.cantidad_por_venta, metricas)
        else:
            status, lat, _ = peticion("GET", url_lotes, auth_admin, None,
                                      timeout=cfg.timeout)
            _clasificar_lectura(status, lat, metricas)

        if cfg.pausa_ms > 0:
            time.sleep(cfg.pausa_ms / 1000.0)


def _clasificar_venta(status, lat, lote, unidades, metricas):
    if status == 201:
        metricas.registrar("venta_ok", lat, lote_id=lote, unidades=unidades)
    elif status == 409:
        metricas.registrar("sin_stock", lat)
    elif status is None:
        metricas.registrar("error_red", lat)
    elif 500 <= status < 600:
        metricas.registrar("error_servidor", lat)
    else:
        metricas.registrar("error_cliente", lat)


def _clasificar_lectura(status, lat, metricas):
    if status == 200:
        metricas.registrar("lectura_ok", lat)
    elif status is None:
        metricas.registrar("error_red", lat)
    elif status is not None and 200 <= status < 300:
        metricas.registrar("otro_2xx", lat)
    elif 500 <= status < 600:
        metricas.registrar("error_servidor", lat)
    else:
        metricas.registrar("error_cliente", lat)


# ─────────────────────────────────────────────────────────────────────────────
#  Conciliación de saldos (post-carga)
# ─────────────────────────────────────────────────────────────────────────────
def leer_saldos_lotes(cfg, auth_admin: str) -> dict:
    """Devuelve {loteId: cantidad} para los lotes objetivo leyendo la API."""
    url = f"{cfg.base_url}/api/v1/lotes"
    _, _, cuerpo = peticion("GET", url, auth_admin, None, timeout=cfg.timeout)
    saldos = {}
    if isinstance(cuerpo, list):
        for lote in cuerpo:
            if isinstance(lote, dict) and lote.get("id") in cfg.lotes_objetivo:
                saldos[lote["id"]] = lote.get("cantidad")
    return saldos


def conciliar(saldos_antes: dict, saldos_despues: dict,
              vendidas: dict) -> list:
    """Compara: unidades descontadas del lote == ventas confirmadas * cantidad.

    Devuelve una lista de filas de conciliación por lote.
    """
    filas = []
    lotes = sorted(set(saldos_antes) | set(saldos_despues) | set(vendidas))
    for lote in lotes:
        antes = saldos_antes.get(lote)
        despues = saldos_despues.get(lote)
        vendido = vendidas.get(lote, 0)
        descontado = (antes - despues) if (antes is not None
                                           and despues is not None) else None
        coincide = (descontado == vendido) if descontado is not None else None
        filas.append({
            "lote_id": lote,
            "saldo_antes": antes,
            "saldo_despues": despues,
            "unidades_descontadas": descontado,
            "ventas_confirmadas_unidades": vendido,
            "concilia": coincide,
            "saldo_negativo": (despues is not None and despues < 0),
        })
    return filas


# ─────────────────────────────────────────────────────────────────────────────
#  Cálculo de percentiles
# ─────────────────────────────────────────────────────────────────────────────
def percentil(valores: list, pct: float) -> float:
    if not valores:
        return 0.0
    ordenados = sorted(valores)
    k = (len(ordenados) - 1) * (pct / 100.0)
    f = int(k)
    c = min(f + 1, len(ordenados) - 1)
    if f == c:
        return ordenados[f]
    return ordenados[f] + (ordenados[c] - ordenados[f]) * (k - f)


# ─────────────────────────────────────────────────────────────────────────────
#  Configuración desde CLI
# ─────────────────────────────────────────────────────────────────────────────
@dataclass
class Config:
    base_url: str
    cajas: int
    duracion: float
    ratio_escritura: float
    lotes_objetivo: list
    cantidad_por_venta: int
    pausa_ms: int
    timeout: float
    etiqueta: str
    salida: str


def parsear_args(argv) -> Config:
    p = argparse.ArgumentParser(
        description="Generador de carga concurrente para el Proyecto Supermercado.")
    p.add_argument("--base-url", default=os.environ.get("BASE_URL", "http://localhost:8080"),
                   help="URL base de la API (def: http://localhost:8080)")
    p.add_argument("--cajas", type=int, default=10,
                   help="Número de cajas simultáneas / hilos (def: 10)")
    p.add_argument("--duracion", type=float, default=60.0,
                   help="Duración del ensayo en segundos (def: 60)")
    p.add_argument("--ratio-escritura", type=float, default=0.5,
                   help="Proporción de ventas vs lecturas, 0..1 (def: 0.5)")
    p.add_argument("--lotes-objetivo", default="1,2,3",
                   help="IDs de lote sobre los que operar, separados por coma (def: 1,2,3)")
    p.add_argument("--cantidad-por-venta", type=int, default=1,
                   help="Unidades por línea de venta (def: 1)")
    p.add_argument("--pausa-ms", type=int, default=0,
                   help="Pausa entre peticiones por caja, en ms (def: 0)")
    p.add_argument("--timeout", type=float, default=15.0,
                   help="Timeout por petición en segundos (def: 15)")
    p.add_argument("--etiqueta", default="ensayo",
                   help="Nombre de la corrida para el reporte (def: ensayo)")
    p.add_argument("--salida", default="",
                   help="Ruta de archivo JSON para volcar resultados (opcional)")
    p.add_argument("--env-file", default="env",
                   help="Archivo .env con credenciales (def: ./env)")
    a = p.parse_args(argv)

    cargar_env_si_existe(a.env_file)

    if not (0.0 <= a.ratio_escritura <= 1.0):
        p.error("--ratio-escritura debe estar entre 0 y 1")
    lotes = [int(x) for x in str(a.lotes_objetivo).split(",") if x.strip()]
    if not lotes:
        p.error("--lotes-objetivo no puede estar vacío")

    return Config(
        base_url=a.base_url.rstrip("/"),
        cajas=a.cajas,
        duracion=a.duracion,
        ratio_escritura=a.ratio_escritura,
        lotes_objetivo=lotes,
        cantidad_por_venta=a.cantidad_por_venta,
        pausa_ms=a.pausa_ms,
        timeout=a.timeout,
        etiqueta=a.etiqueta,
        salida=a.salida,
    )


# ─────────────────────────────────────────────────────────────────────────────
#  Orquestación del ensayo
# ─────────────────────────────────────────────────────────────────────────────
def obtener_credenciales():
    cajero_u = os.environ.get("CAJERO_USERNAME", "cajero")
    cajero_p = os.environ.get("CAJERO_PASSWORD")
    admin_u = os.environ.get("ADMIN_USERNAME", "admin")
    admin_p = os.environ.get("ADMIN_PASSWORD")
    if not cajero_p or not admin_p:
        sys.exit("ERROR: faltan CAJERO_PASSWORD y/o ADMIN_PASSWORD en el entorno "
                 "o en el archivo --env-file. No se continúa sin credenciales.")
    return (cabecera_basic(cajero_u, cajero_p),
            cabecera_basic(admin_u, admin_p))


def ejecutar(cfg: Config) -> dict:
    auth_cajero, auth_admin = obtener_credenciales()
    metricas = Metricas()

    # Saldos iniciales para conciliar al final.
    saldos_antes = leer_saldos_lotes(cfg, auth_admin)

    barrera = threading.Barrier(cfg.cajas + 1)
    inicio_absoluto = time.perf_counter()
    parar_en = inicio_absoluto + cfg.duracion  # se ajusta tras liberar barrera

    print(f">> Ensayo '{cfg.etiqueta}': {cfg.cajas} cajas, {cfg.duracion:.0f}s, "
          f"ratio_escritura={cfg.ratio_escritura}, lotes={cfg.lotes_objetivo}")

    with ThreadPoolExecutor(max_workers=cfg.cajas) as pool:
        futuros = []
        for i in range(cfg.cajas):
            nombre = f"CAJA-{i + 1:02d}"
            futuros.append(pool.submit(
                trabajo_caja, nombre, cfg, auth_cajero, auth_admin,
                metricas, parar_en, barrera))
        # Sincronizar arranque y fijar el reloj real de corte.
        try:
            barrera.wait(timeout=30)
        except threading.BrokenBarrierError:
            pass
        t0 = time.perf_counter()
        # Recalcular corte desde el arranque real de las cajas.
        nuevo_corte = t0 + cfg.duracion
        for f in as_completed(futuros):
            f.result()
        t1 = time.perf_counter()

    duracion_real = max(t1 - t0, 1e-9)
    saldos_despues = leer_saldos_lotes(cfg, auth_admin)
    filas_conciliacion = conciliar(saldos_antes, saldos_despues,
                                   metricas.unidades_vendidas_por_lote)

    lat = metricas.latencias_ms
    resumen = {
        "etiqueta": cfg.etiqueta,
        "timestamp_utc": datetime.now(timezone.utc).isoformat(),
        "config": {
            "base_url": cfg.base_url,
            "cajas": cfg.cajas,
            "duracion_s": cfg.duracion,
            "ratio_escritura": cfg.ratio_escritura,
            "lotes_objetivo": cfg.lotes_objetivo,
            "cantidad_por_venta": cfg.cantidad_por_venta,
        },
        "duracion_real_s": round(duracion_real, 3),
        "total_peticiones": metricas.total_peticiones,
        "ops_por_segundo": round(metricas.total_peticiones / duracion_real, 2),
        "ventas_confirmadas_201": metricas.ventas_confirmadas,
        "rechazos_sin_stock_409": metricas.rechazos_sin_stock,
        "lecturas_ok_200": metricas.lecturas_ok,
        "errores": {
            "cliente_4xx": metricas.errores_cliente,
            "servidor_5xx": metricas.errores_servidor,
            "red": metricas.errores_red,
        },
        "tasa_error": round(
            (metricas.errores_cliente + metricas.errores_servidor
             + metricas.errores_red) / max(metricas.total_peticiones, 1), 4),
        "latencia_ms": {
            "promedio": round(statistics.fmean(lat), 2) if lat else 0.0,
            "p50": round(percentil(lat, 50), 2),
            "p95": round(percentil(lat, 95), 2),
            "p99": round(percentil(lat, 99), 2),
            "max": round(max(lat), 2) if lat else 0.0,
        },
        "conciliacion_por_lote": filas_conciliacion,
        "conciliacion_global_ok": all(
            f["concilia"] for f in filas_conciliacion
            if f["concilia"] is not None) and not any(
            f["saldo_negativo"] for f in filas_conciliacion),
    }
    return resumen


def imprimir_resumen(r: dict) -> None:
    print("\n" + "=" * 68)
    print(f" RESULTADO — {r['etiqueta']}")
    print("=" * 68)
    print(f" Duración real:            {r['duracion_real_s']} s")
    print(f" Peticiones totales:       {r['total_peticiones']}")
    print(f" Throughput:               {r['ops_por_segundo']} ops/s")
    print(f" Ventas confirmadas (201): {r['ventas_confirmadas_201']}")
    print(f" Rechazos sin stock (409): {r['rechazos_sin_stock_409']}")
    print(f" Lecturas OK (200):        {r['lecturas_ok_200']}")
    print(f" Errores:                  {r['errores']}  (tasa {r['tasa_error']})")
    lat = r["latencia_ms"]
    print(f" Latencia p50/p95/p99/max: "
          f"{lat['p50']}/{lat['p95']}/{lat['p99']}/{lat['max']} ms")
    print(" Conciliación por lote:")
    for f in r["conciliacion_por_lote"]:
        marca = "OK" if f["concilia"] else ("—" if f["concilia"] is None else "FALLA")
        print(f"   lote {f['lote_id']}: antes={f['saldo_antes']} "
              f"después={f['saldo_despues']} descontado={f['unidades_descontadas']} "
              f"vendido={f['ventas_confirmadas_unidades']}  [{marca}]")
    print(f" Conciliación global OK:   {r['conciliacion_global_ok']}")
    print("=" * 68 + "\n")


def main(argv=None) -> int:
    cfg = parsear_args(argv if argv is not None else sys.argv[1:])
    resultado = ejecutar(cfg)
    imprimir_resumen(resultado)
    if cfg.salida:
        os.makedirs(os.path.dirname(cfg.salida) or ".", exist_ok=True)
        with open(cfg.salida, "w", encoding="utf-8") as fh:
            json.dump(resultado, fh, ensure_ascii=False, indent=2)
        print(f">> Resultados guardados en: {cfg.salida}")
    # Código de salida distinto de 0 si la conciliación falló (útil para CI).
    return 0 if resultado["conciliacion_global_ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
