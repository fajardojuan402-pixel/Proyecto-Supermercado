package com.api.supermercado.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Resultado del cierre de jornada.
 * Incluye totales, ranking de productos y ventas por categoría.
 */
public record CierreJornadaResponse(
        LocalDate fecha,
        BigDecimal totalPesos,
        long totalUnidades,
        List<VentaCategoriaResponse> ventasPorCategoria,
        List<RankingProductoResponse> rankingProductos
) {
    public record VentaCategoriaResponse(
            String categoria,
            long unidades,
            BigDecimal valor
    ) {}

    public record RankingProductoResponse(
            Long productoId,
            String nombre,
            String categoria,
            long unidadesVendidas,
            BigDecimal valorVendido
    ) {}
}
