package com.api.supermercado.service;

import com.api.supermercado.dto.request.ActualizarLoteRequest;
import com.api.supermercado.dto.request.CrearLoteRequest;
import com.api.supermercado.dto.response.LoteResponse;
import com.api.supermercado.exception.RecursoNoEncontradoException;
import com.api.supermercado.exception.StockInsuficienteException;
import com.api.supermercado.model.LoteEntity;
import com.api.supermercado.model.ProductoEntity;
import com.api.supermercado.repository.LoteRepository;
import com.api.supermercado.repository.ProductoRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class LoteService {

    private final LoteRepository loteRepository;
    private final ProductoRepository productoRepository;

    public LoteService(LoteRepository loteRepository,
                       ProductoRepository productoRepository) {
        this.loteRepository = loteRepository;
        this.productoRepository = productoRepository;
    }

    public LoteResponse toResponse(LoteEntity l) {
        long dias = ChronoUnit.DAYS.between(LocalDate.now(), l.getFechaVencimiento());
        return new LoteResponse(
                l.getId(),
                l.getCodigo(),
                l.getProducto().getId(),
                l.getProducto().getNombre(),
                l.getProducto().getCategoria().getNombre(),
                l.getProducto().getPrecio(),
                l.getCantidad(),
                l.getFechaVencimiento(),
                dias
        );
    }

    @Transactional
    public LoteResponse crear(CrearLoteRequest req) {
        ProductoEntity p = productoRepository.findById(req.productoId())
                .orElseThrow(() -> new RecursoNoEncontradoException("Producto no encontrado: " + req.productoId()));
        LoteEntity lote = LoteEntity.builder()
                .codigo(req.codigo())
                .producto(p)
                .cantidad(req.cantidad())
                .fechaVencimiento(req.fechaVencimiento())
                .build();
        return toResponse(loteRepository.save(lote));
    }

    public List<LoteResponse> listarTodos(String orden) {
        return listarTodos(orden, null, null, null, null);
    }

    /**
     * Lista lotes con filtrado dinámico por categoría, rango de precio y fecha máxima de vencimiento,
     * más ordenamiento por precio, categoría o vencimiento.
     */
    public List<LoteResponse> listarTodos(String orden,
                                          Long categoriaId,
                                          BigDecimal precioMin,
                                          BigDecimal precioMax,
                                          LocalDate venceAntesDe) {
        Specification<LoteEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (categoriaId != null) {
                predicates.add(cb.equal(root.get("producto").get("categoria").get("id"), categoriaId));
            }
            if (precioMin != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("producto").get("precio"), precioMin));
            }
            if (precioMax != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("producto").get("precio"), precioMax));
            }
            if (venceAntesDe != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("fechaVencimiento"), venceAntesDe));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Sort sort = switch (orden != null ? orden.toLowerCase() : "") {
            case "precio"      -> Sort.by("producto.precio");
            case "preciodesc"  -> Sort.by(Sort.Direction.DESC, "producto.precio");
            case "categoria"   -> Sort.by("producto.categoria.nombre");
            case "vencimiento" -> Sort.by("fechaVencimiento");
            default            -> Sort.by("id");
        };
        return loteRepository.findAll(spec, sort).stream().map(this::toResponse).toList();
    }

    /**
     * Lotes con existencias que vencen en los próximos {@code dias} días.
     */
    public List<LoteResponse> proximosAVencer(int dias) {
        LocalDate limite = LocalDate.now().plusDays(dias);
        return loteRepository.findProximosAVencer(limite)
                .stream().map(this::toResponse).toList();
    }

    @Transactional
    public LoteResponse ajustarStock(Long id, int delta) {
        LoteEntity l = loteRepository.findByIdWithLock(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Lote no encontrado: " + id));
        int nuevo = l.getCantidad() + delta;
        if (nuevo < 0) {
            throw new StockInsuficienteException("La cantidad no puede ser menor a 0. Stock actual: " + l.getCantidad());
        }
        l.setCantidad(nuevo);
        return toResponse(l);
    }

    /**
     * Actualiza un lote adquiriendo bloqueo pesimista para evitar sobreescribir
     * descuentos concurrentes realizados desde caja.
     */
    @Transactional
    public LoteResponse actualizar(Long id, ActualizarLoteRequest req) {
        LoteEntity l = loteRepository.findByIdWithLock(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Lote no encontrado: " + id));
        ProductoEntity p = productoRepository.findById(req.productoId())
                .orElseThrow(() -> new RecursoNoEncontradoException("Producto no encontrado: " + req.productoId()));
        l.setProducto(p);
        l.setCodigo(req.codigo().trim());
        l.setCantidad(req.cantidad());
        l.setFechaVencimiento(req.fechaVencimiento());
        return toResponse(l);
    }

    @Transactional
    public void eliminar(Long id) {
        if (!loteRepository.existsById(id)) {
            throw new RecursoNoEncontradoException("Lote no encontrado: " + id);
        }
        loteRepository.deleteById(id);
    }
}
