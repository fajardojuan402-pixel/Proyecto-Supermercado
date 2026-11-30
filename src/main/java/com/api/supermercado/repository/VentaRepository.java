package com.api.supermercado.repository;

import com.api.supermercado.model.VentaEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface VentaRepository extends JpaRepository<VentaEntity, Long> {

    @EntityGraph(attributePaths = {"lineas", "lineas.lote", "lineas.lote.producto",
                                   "lineas.lote.producto.categoria"})
    Optional<VentaEntity> findWithLineasById(Long id);

    /** Paginación por IDs en SQL para evitar HHH90003004 (paginación en memoria con @OneToMany). */
    @Query("SELECT v.id FROM VentaEntity v ORDER BY v.fechaVenta DESC, v.id DESC")
    Page<Long> findIdsPaginados(Pageable pageable);

    @EntityGraph(attributePaths = {"lineas", "lineas.lote", "lineas.lote.producto",
                                   "lineas.lote.producto.categoria"})
    List<VentaEntity> findByIdInOrderByFechaVentaDescIdDesc(List<Long> ids);

    /** Total de ventas en un rango de fechas (para conciliación). */
    @Query("""
           SELECT COALESCE(SUM(v.total), 0)
           FROM VentaEntity v
           WHERE v.fechaVenta >= :desde AND v.fechaVenta < :hasta
           """)
    BigDecimal sumTotalEnRango(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta);

    /** Comprobantes de un rango horario con sus líneas para conciliación del cierre diario. */
    @EntityGraph(attributePaths = {"lineas"})
    @Query("""
           SELECT v FROM VentaEntity v
           WHERE v.fechaVenta >= :desde AND v.fechaVenta < :hasta
           ORDER BY v.fechaVenta DESC, v.id DESC
           """)
    List<VentaEntity> findEnRangoConLineas(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta);
}
