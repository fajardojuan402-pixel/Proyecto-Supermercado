package com.api.supermercado.model;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Línea del comprobante de venta.
 * precio_cobrado guarda el precio vigente al momento de la venta,
 * desacoplándolo de cambios futuros en el catálogo de productos.
 */
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @Builder
@Entity
@Table(name = "lineas_venta")
public class LineaVentaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "venta_id", nullable = false)
    private VentaEntity venta;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "lote_id", nullable = false)
    private LoteEntity lote;

    @Column(name = "cantidad", nullable = false)
    private Integer cantidad;

    /** Precio cobrado al cliente — inmutable aunque el catálogo cambie después. */
    @Column(name = "precio_cobrado", nullable = false, precision = 12, scale = 2)
    private BigDecimal precioCobrado;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        LineaVentaEntity that = (LineaVentaEntity) o;
        return id != null && Objects.equals(id, that.id);
    }

    @Override public int hashCode() { return getClass().hashCode(); }
}
