package com.api.supermercado.service;

import com.api.supermercado.dto.request.ActualizarProductoRequest;
import com.api.supermercado.dto.request.CrearProductoRequest;
import com.api.supermercado.dto.response.CategoriaResponse;
import com.api.supermercado.dto.response.ProductoResponse;
import com.api.supermercado.exception.RecursoNoEncontradoException;
import com.api.supermercado.model.CategoriaEntity;
import com.api.supermercado.model.ProductoEntity;
import com.api.supermercado.repository.CategoriaRepository;
import com.api.supermercado.repository.ProductoRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class ProductoService {

    private final ProductoRepository productoRepository;
    private final CategoriaRepository categoriaRepository;

    public ProductoService(ProductoRepository productoRepository,
                           CategoriaRepository categoriaRepository) {
        this.productoRepository = productoRepository;
        this.categoriaRepository = categoriaRepository;
    }

    public ProductoResponse toResponse(ProductoEntity p) {
        int stock = p.getLotes().stream()
                .mapToInt(l -> l.getCantidad())
                .sum();
        return new ProductoResponse(
                p.getId(), p.getNombre(), p.getPrecio(),
                new CategoriaResponse(p.getCategoria().getId(), p.getCategoria().getNombre()),
                stock);
    }

    /**
     * Lista con filtrado dinámico por categoría, precio mínimo/máximo
     * y ordenamiento por campo ('precio', 'nombre', 'vencimiento').
     */
    public List<ProductoResponse> listar(Long categoriaId,
                                         BigDecimal precioMin,
                                         BigDecimal precioMax,
                                         String ordenarPor) {
        Specification<ProductoEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (categoriaId != null) {
                predicates.add(cb.equal(root.get("categoria").get("id"), categoriaId));
            }
            if (precioMin != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("precio"), precioMin));
            }
            if (precioMax != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("precio"), precioMax));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Sort sort = switch (ordenarPor == null ? "" : ordenarPor.toLowerCase()) {
            case "precio"  -> Sort.by("precio");
            case "preciodesc" -> Sort.by(Sort.Direction.DESC, "precio");
            default        -> Sort.by("nombre");
        };

        // eager-load categoría y lotes para calcular stock sin N+1
        return productoRepository.findAll(spec, sort).stream()
                .map(this::toResponse)
                .toList();
    }

    public ProductoResponse obtenerPorId(Long id) {
        return productoRepository.findById(id)
                .map(this::toResponse)
                .orElseThrow(() -> new RecursoNoEncontradoException("Producto no encontrado: " + id));
    }

    @Transactional
    public ProductoResponse crear(CrearProductoRequest req) {
        CategoriaEntity cat = categoriaRepository.findById(req.categoriaId())
                .orElseThrow(() -> new RecursoNoEncontradoException("Categoría no encontrada: " + req.categoriaId()));
        ProductoEntity p = ProductoEntity.builder()
                .nombre(req.nombre())
                .precio(req.precio())
                .categoria(cat)
                .build();
        return toResponse(productoRepository.save(p));
    }

    @Transactional
    public ProductoResponse actualizar(Long id, ActualizarProductoRequest req) {
        ProductoEntity p = productoRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("Producto no encontrado: " + id));
        p.setNombre(req.nombre());
        p.setPrecio(req.precio());
        if (req.categoriaId() != null) {
            CategoriaEntity cat = categoriaRepository.findById(req.categoriaId())
                    .orElseThrow(() -> new RecursoNoEncontradoException("Categoría no encontrada: " + req.categoriaId()));
            p.setCategoria(cat);
        }
        return toResponse(p);
    }

    @Transactional
    public void eliminar(Long id) {
        if (!productoRepository.existsById(id)) {
            throw new RecursoNoEncontradoException("Producto no encontrado: " + id);
        }
        productoRepository.deleteById(id);
    }
}
