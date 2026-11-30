package com.api.supermercado.repository;

import com.api.supermercado.model.LoteEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.lang.Nullable;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface LoteRepository
        extends JpaRepository<LoteEntity, Long>,
                JpaSpecificationExecutor<LoteEntity> {

    @Override
    @EntityGraph(attributePaths = {"producto", "producto.categoria"})
    List<LoteEntity> findAll(@Nullable Specification<LoteEntity> spec, Sort sort);

    /**
     * Bloqueo pesimista (SELECT … FOR UPDATE).
     * Garantiza exclusividad durante la venta de la última unidad.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM LoteEntity l WHERE l.id = :id")
    Optional<LoteEntity> findByIdWithLock(@Param("id") Long id);

    /**
     * Alternativa B (comparativa ADR): actualización condicional atómica.
     * Descuenta unidades solo si el saldo es suficiente en una sola sentencia UPDATE.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
           UPDATE LoteEntity l
           SET l.cantidad = l.cantidad - :cantidad,
               l.version = l.version + 1
           WHERE l.id = :id
             AND l.cantidad >= :cantidad
           """)
    int descontarSiHayStock(@Param("id") Long id, @Param("cantidad") int cantidad);

    /**
     * Lotes con existencias que vencen dentro de los próximos 'dias' días.
     * Solo lotes con cantidad > 0.
     */
    @Query("""
           SELECT l FROM LoteEntity l
           JOIN FETCH l.producto p
           JOIN FETCH p.categoria
           WHERE l.cantidad > 0
             AND l.fechaVencimiento <= :limite
           ORDER BY l.fechaVencimiento ASC
           """)
    List<LoteEntity> findProximosAVencer(@Param("limite") LocalDate limite);

    /**
     * Todos los lotes de un producto ordenados por vencimiento (FEFO).
     */
    @Query("""
           SELECT l FROM LoteEntity l
           WHERE l.producto.id = :productoId
             AND l.cantidad > 0
           ORDER BY l.fechaVencimiento ASC
           """)
    List<LoteEntity> findDisponiblesByProducto(@Param("productoId") Long productoId);
}
