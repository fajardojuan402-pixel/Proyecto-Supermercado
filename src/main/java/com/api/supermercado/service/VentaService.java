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
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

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

    // ── Crear venta (transaccional con bloqueo pesimista por lote) ────────

    @Transactional
    public VentaResponse crearVenta(CrearVentaRequest request) {

        VentaEntity venta = VentaEntity.builder()
                .fechaVenta(LocalDateTime.now())
                .caja(request.caja())
                .total(BigDecimal.ZERO)
                .build();

        for (VentaLineaRequest linea : request.lineas()) {

            // Bloqueo pesimista: SELECT … FOR UPDATE sobre el lote
            LoteEntity lote = loteRepository.findByIdWithLock(linea.loteId())
                    .orElseThrow(() -> new RecursoNoEncontradoException(
                            "Lote no encontrado con ID: " + linea.loteId()));

            if (lote.getCantidad() < linea.cantidad()) {
                throw new StockInsuficienteException(
                        "Stock insuficiente en lote '" + lote.getCodigo() +
                        "' del producto '" + lote.getProducto().getNombre() +
                        "'. Disponible: " + lote.getCantidad() +
                        ", Solicitado: " + linea.cantidad());
            }

            // Descontar stock y registrar precio cobrado (histórico)
            lote.setCantidad(lote.getCantidad() - linea.cantidad());

            BigDecimal precioCobrado = lote.getProducto().getPrecio();
            venta.agregarLinea(lote, linea.cantidad(), precioCobrado);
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
        Pageable pageable = PageRequest.of(p, s, Sort.by(Sort.Direction.DESC, "fechaVenta"));
        Page<VentaEntity> pg = ventaRepository.findAll(pageable);
        return new VentaPageResponse(
                pg.getContent().stream().map(this::toResponse).toList(),
                pg.getNumber(), pg.getSize(), pg.getTotalPages(),
                pg.getTotalElements(), pg.isFirst(), pg.isLast());
    }
}
