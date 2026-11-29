package com.api.supermercado.repository;

import com.api.supermercado.model.VentaEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface VentaRepository extends JpaRepository<VentaEntity, Long> {

    @EntityGraph(attributePaths = {"lineas", "lineas.lote", "lineas.lote.producto",
                                   "lineas.lote.producto.categoria"})
    Optional<VentaEntity> findWithLineasById(Long id);

    @EntityGraph(attributePaths = {"lineas", "lineas.lote", "lineas.lote.producto",
                                   "lineas.lote.producto.categoria"})
    Page<VentaEntity> findAll(Pageable pageable);

    /** Total de ventas en un rango de fechas (para conciliación). */
    @Query("""
           SELECT COALESCE(SUM(v.total), 0)
           FROM VentaEntity v
           WHERE v.fechaVenta >= :desde AND v.fechaVenta < :hasta
           """)
    java.math.BigDecimal sumTotalEnRango(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta);
}
