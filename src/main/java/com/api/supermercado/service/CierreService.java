package com.api.supermercado.service;

import com.api.supermercado.dto.response.CierreJornadaResponse;
import com.api.supermercado.dto.response.CierreJornadaResponse.ComprobanteCierreResponse;
import com.api.supermercado.dto.response.CierreJornadaResponse.RankingProductoResponse;
import com.api.supermercado.dto.response.CierreJornadaResponse.VentaCategoriaResponse;
import com.api.supermercado.repository.LineaVentaRepository;
import com.api.supermercado.repository.VentaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class CierreService {

    private final VentaRepository      ventaRepository;
    private final LineaVentaRepository lineaVentaRepository;

    public CierreService(VentaRepository ventaRepository,
                         LineaVentaRepository lineaVentaRepository) {
        this.ventaRepository      = ventaRepository;
        this.lineaVentaRepository = lineaVentaRepository;
    }

    /**
     * Cierre de jornada para una fecha dada (por defecto hoy).
     * Devuelve totales, conciliación de comprobantes, ventas por categoría y ranking de productos.
     */
    public CierreJornadaResponse cerrarJornada(LocalDate fecha) {
        LocalDateTime desde = fecha.atStartOfDay();
        LocalDateTime hasta = fecha.plusDays(1).atStartOfDay();

        // Total en pesos (cabecera de comprobantes)
        BigDecimal totalPesos = ventaRepository.sumTotalEnRango(desde, hasta);

        // Ventas por categoría
        List<Object[]> catRows = lineaVentaRepository.ventasPorCategoria(desde, hasta);
        List<VentaCategoriaResponse> ventasCat = catRows.stream()
                .map(r -> new VentaCategoriaResponse(
                        (String) r[0],
                        ((Number) r[1]).longValue(),
                        (BigDecimal) r[2]
                )).toList();

        // Total unidades y suma conciliada desde líneas de detalle
        long totalUnidades = ventasCat.stream().mapToLong(VentaCategoriaResponse::unidades).sum();
        BigDecimal totalConciliadoPorLineas = ventasCat.stream()
                .map(VentaCategoriaResponse::valor)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // Ranking de productos (todos, incluidos con 0 ventas)
        List<Object[]> prodRows = lineaVentaRepository.rankingProductos(desde, hasta);
        List<RankingProductoResponse> ranking = prodRows.stream()
                .map(r -> new RankingProductoResponse(
                        ((Number) r[0]).longValue(),
                        (String) r[1],
                        (String) r[2],
                        ((Number) r[3]).longValue(),
                        (BigDecimal) r[4]
                )).toList();

        // Comprobantes del día para conciliación directa por el administrador
        List<ComprobanteCierreResponse> comprobantes = ventaRepository.findEnRangoConLineas(desde, hasta)
                .stream()
                .map(v -> new ComprobanteCierreResponse(
                        v.getId(),
                        v.getFechaVenta(),
                        v.getCaja(),
                        v.getTotal(),
                        v.getLineas().size()))
                .toList();

        return new CierreJornadaResponse(
                fecha, totalPesos, totalUnidades, ventasCat, ranking,
                totalConciliadoPorLineas, comprobantes);
    }
}
