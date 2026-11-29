package com.api.supermercado.repository;

import com.api.supermercado.model.LineaVentaEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface LineaVentaRepository extends JpaRepository<LineaVentaEntity, Long> {

    /**
     * Ranking de productos por unidades vendidas en un rango.
     * Incluye todos los productos con lotes, aunque no hayan tenido ventas (LEFT JOIN).
     */
    @Query("""
           SELECT p.id,
                  p.nombre,
                  c.nombre         AS categoria,
                  COALESCE(SUM(lv.cantidad), 0) AS totalUnidades,
                  COALESCE(SUM(lv.cantidad * lv.precioCobrado), 0) AS totalValor
           FROM   ProductoEntity p
           JOIN   p.categoria c
           LEFT JOIN p.lotes lo
           LEFT JOIN LineaVentaEntity lv ON lv.lote = lo
               AND lv.venta.fechaVenta >= :desde
               AND lv.venta.fechaVenta < :hasta
           GROUP BY p.id, p.nombre, c.nombre
           ORDER BY totalUnidades DESC, p.nombre ASC
           """)
    List<Object[]> rankingProductos(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta);

    /**
     * Ventas agrupadas por categoría en un rango.
     */
    @Query("""
           SELECT c.nombre,
                  COALESCE(SUM(lv.cantidad), 0)                      AS unidades,
                  COALESCE(SUM(lv.cantidad * lv.precioCobrado), 0)   AS valor
           FROM   CategoriaEntity c
           LEFT JOIN c.productos p
           LEFT JOIN p.lotes lo
           LEFT JOIN LineaVentaEntity lv ON lv.lote = lo
               AND lv.venta.fechaVenta >= :desde
               AND lv.venta.fechaVenta < :hasta
           GROUP BY c.id, c.nombre
           ORDER BY valor DESC
           """)
    List<Object[]> ventasPorCategoria(
            @Param("desde") LocalDateTime desde,
            @Param("hasta") LocalDateTime hasta);
}
