package com.api.supermercado.service;

import com.api.supermercado.dto.request.CrearVentaRequest;
import com.api.supermercado.dto.request.VentaLineaRequest;
import com.api.supermercado.dto.response.LineaVentaResponse;
import com.api.supermercado.dto.response.VentaPageResponse;
import com.api.supermercado.dto.response.VentaResponse;
import com.api.supermercado.exception.RecursoNoEncontradoException;
import com.api.supermercado.exception.StockInsuficienteException;
import com.api.supermercado.model.LoteEntity;
import com.api.supermercado.model.VentaEntity;
import com.api.supermercado.repository.LoteRepository;
import com.api.supermercado.repository.VentaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class VentaService {

    private final VentaRepository ventaRepository;
    private final LoteRepository  loteRepository;

    public VentaService(VentaRepository ventaRepository, LoteRepository loteRepository) {
        this.ventaRepository = ventaRepository;
        this.loteRepository  = loteRepository;
    }

    // ── Mappers ───────────────────────────────────────────────────────────

    public VentaResponse toResponse(VentaEntity v) {
        List<LineaVentaResponse> lineas = v.getLineas().stream().map(l ->
                new LineaVentaResponse(
                        l.getLote().getId(),
                        l.getLote().getCodigo(),
                        l.getLote().getProducto().getId(),
                        l.getLote().getProducto().getNombre(),
                        l.getLote().getProducto().getCategoria().getNombre(),
                        l.getCantidad(),
                        l.getPrecioCobrado(),
                        l.getPrecioCobrado().multiply(BigDecimal.valueOf(l.getCantidad()))
                )).toList();

        return new VentaResponse(v.getId(), v.getFechaVenta(), v.getCaja(), lineas, v.getTotal());
    }

    // ── Crear venta (transaccional con bloqueo pesimista ordenado por loteId) ─

    @Transactional
    public VentaResponse crearVenta(CrearVentaRequest request) {

        // Consolidar líneas repetidas para el mismo lote preservando el orden del ticket
        Map<Long, Integer> cantidadesPorLote = new LinkedHashMap<>();
        for (VentaLineaRequest linea : request.lineas()) {
            cantidadesPorLote.merge(linea.loteId(), linea.cantidad(), Integer::sum);
        }

        // Adquirir los bloqueos SELECT ... FOR UPDATE siempre en orden ascendente de loteId
        // para prevenir deadlocks cuando dos cajas solicitan los mismos lotes en distinto orden.
        List<Long> loteIdsOrdenados = cantidadesPorLote.keySet().stream().sorted().toList();
        Map<Long, LoteEntity> lotesBloqueados = new HashMap<>(loteIdsOrdenados.size());
        for (Long loteId : loteIdsOrdenados) {
            LoteEntity lote = loteRepository.findByIdWithLock(loteId)
                    .orElseThrow(() -> new RecursoNoEncontradoException(
                            "Lote no encontrado con ID: " + loteId));
            lotesBloqueados.put(loteId, lote);
        }

        VentaEntity venta = VentaEntity.builder()
                .fechaVenta(LocalDateTime.now())
                .caja(request.caja())
                .total(BigDecimal.ZERO)
                .build();

        for (Map.Entry<Long, Integer> entry : cantidadesPorLote.entrySet()) {
            LoteEntity lote = lotesBloqueados.get(entry.getKey());
            int solicitada = entry.getValue();

            if (lote.getCantidad() < solicitada) {
                throw new StockInsuficienteException(
                        "Stock insuficiente en lote '" + lote.getCodigo() +
                        "' del producto '" + lote.getProducto().getNombre() +
                        "'. Disponible: " + lote.getCantidad() +
                        ", Solicitado: " + solicitada);
            }

            // Descontar stock y registrar precio cobrado (histórico)
            lote.setCantidad(lote.getCantidad() - solicitada);

            BigDecimal precioCobrado = lote.getProducto().getPrecio();
            venta.agregarLinea(lote, solicitada, precioCobrado);
        }

        venta.calcularTotal();
        VentaEntity guardada = ventaRepository.save(venta);
        return toResponse(guardada);
    }

    /**
     * Alternativa B (comparativa ADR): descuento atómico condicional
     * {@code UPDATE lotes SET cantidad = cantidad - :n WHERE id = :id AND cantidad >= :n}.
     * Si alguna línea no actualiza filas, verifica si el lote existe o no tiene stock y
     * la transacción hace rollback completo de toda la venta.
     */
    @Transactional
    public VentaResponse crearVentaConActualizacionCondicional(CrearVentaRequest request) {
        Map<Long, Integer> cantidadesPorLote = new LinkedHashMap<>();
        for (VentaLineaRequest linea : request.lineas()) {
            cantidadesPorLote.merge(linea.loteId(), linea.cantidad(), Integer::sum);
        }

        List<Long> loteIdsOrdenados = cantidadesPorLote.keySet().stream().sorted().toList();
        for (Long loteId : loteIdsOrdenados) {
            int solicitada = cantidadesPorLote.get(loteId);
            int actualizadas = loteRepository.descontarSiHayStock(loteId, solicitada);
            if (actualizadas == 0) {
                LoteEntity actual = loteRepository.findById(loteId)
                        .orElseThrow(() -> new RecursoNoEncontradoException(
                                "Lote no encontrado con ID: " + loteId));
                throw new StockInsuficienteException(
                        "Stock insuficiente en lote '" + actual.getCodigo() +
                        "' del producto '" + actual.getProducto().getNombre() +
                        "'. Disponible: " + actual.getCantidad() +
                        ", Solicitado: " + solicitada);
            }
        }

        VentaEntity venta = VentaEntity.builder()
                .fechaVenta(LocalDateTime.now())
                .caja(request.caja())
                .total(BigDecimal.ZERO)
                .build();

        for (Map.Entry<Long, Integer> entry : cantidadesPorLote.entrySet()) {
            LoteEntity lote = loteRepository.findById(entry.getKey())
                    .orElseThrow(() -> new RecursoNoEncontradoException(
                            "Lote no encontrado con ID: " + entry.getKey()));
            BigDecimal precioCobrado = lote.getProducto().getPrecio();
            venta.agregarLinea(lote, entry.getValue(), precioCobrado);
        }

        venta.calcularTotal();
        VentaEntity guardada = ventaRepository.save(venta);
        return toResponse(guardada);
    }

    // ── Consultas ─────────────────────────────────────────────────────────

    public VentaResponse obtenerPorId(Long id) {
        VentaEntity v = ventaRepository.findWithLineasById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Venta no encontrada: " + id));
        return toResponse(v);
    }

    public VentaPageResponse listar(int page, int size) {
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));
        Pageable pageable = PageRequest.of(p, s);
        Page<Long> pgIds = ventaRepository.findIdsPaginados(pageable);
        List<VentaEntity> ventas = pgIds.hasContent()
                ? ventaRepository.findByIdInOrderByFechaVentaDescIdDesc(pgIds.getContent())
                : List.of();
        return new VentaPageResponse(
                ventas.stream().map(this::toResponse).toList(),
                pgIds.getNumber(), pgIds.getSize(), pgIds.getTotalPages(),
                pgIds.getTotalElements(), pgIds.isFirst(), pgIds.isLast());
    }
}
