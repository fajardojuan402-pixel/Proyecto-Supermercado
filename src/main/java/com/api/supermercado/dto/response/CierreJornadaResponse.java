package com.api.supermercado.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Resultado del cierre de jornada.
 * Incluye totales, conciliación por líneas/comprobantes, ranking de productos y ventas por categoría.
 */
public record CierreJornadaResponse(
        LocalDate fecha,
        BigDecimal totalPesos,
        long totalUnidades,
        List<VentaCategoriaResponse> ventasPorCategoria,
        List<RankingProductoResponse> rankingProductos,
        BigDecimal totalConciliadoPorLineas,
        List<ComprobanteCierreResponse> comprobantes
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

    public record ComprobanteCierreResponse(
            Long id,
            LocalDateTime fechaVenta,
            String caja,
            BigDecimal total,
            int cantidadLineas
    ) {}
}
