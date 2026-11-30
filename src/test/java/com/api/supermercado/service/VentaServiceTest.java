package com.api.supermercado.service;

import com.api.supermercado.dto.request.CrearVentaRequest;
import com.api.supermercado.dto.request.VentaLineaRequest;
import com.api.supermercado.dto.response.VentaResponse;
import com.api.supermercado.exception.RecursoNoEncontradoException;
import com.api.supermercado.exception.StockInsuficienteException;
import com.api.supermercado.model.*;
import com.api.supermercado.repository.LoteRepository;
import com.api.supermercado.repository.VentaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VentaServiceTest {

    @Mock private VentaRepository ventaRepository;
    @Mock private LoteRepository  loteRepository;

    @InjectMocks private VentaService ventaService;

    // Objetos del sandbox: Lácteos, Panadería, Bebidas
    private CategoriaEntity lacteos, panaderia, bebidas;
    private ProductoEntity  yogur, pan, jugo;
    private LoteEntity      loteYogur, lotePan, loteJugo;

    @BeforeEach
    void setUp() {
        lacteos   = CategoriaEntity.builder().id(1L).nombre("Lácteos").build();
        panaderia = CategoriaEntity.builder().id(2L).nombre("Panadería").build();
        bebidas   = CategoriaEntity.builder().id(3L).nombre("Bebidas").build();

        yogur = ProductoEntity.builder().id(1L).nombre("Yogur Natural 200g")
                .precio(new BigDecimal("3000.00")).categoria(lacteos).build();
        pan   = ProductoEntity.builder().id(2L).nombre("Pan Tajado 500g")
                .precio(new BigDecimal("2000.00")).categoria(panaderia).build();
        jugo  = ProductoEntity.builder().id(3L).nombre("Jugo de Naranja 1L")
                .precio(new BigDecimal("4000.00")).categoria(bebidas).build();

        loteYogur = LoteEntity.builder().id(1L).codigo("LOT-YOG-001")
                .producto(yogur).cantidad(5)
                .fechaVencimiento(LocalDate.now().plusDays(1)).version(0L).build();
        lotePan   = LoteEntity.builder().id(2L).codigo("LOT-PAN-001")
                .producto(pan).cantidad(4)
                .fechaVencimiento(LocalDate.now().plusDays(10)).version(0L).build();
        loteJugo  = LoteEntity.builder().id(3L).codigo("LOT-JUG-001")
                .producto(jugo).cantidad(2)
                .fechaVencimiento(LocalDate.now().plusDays(30)).version(0L).build();
    }

    // ── 1. Escenario del sandbox: 3 yogures + 1 pan = $11.000 ────────────

    @Test
    @DisplayName("Sandbox: venta de 3 yogures + 1 pan → total $11.000 y stock descontado")
    void sandbox_ventaYogurYPan() {
        when(loteRepository.findByIdWithLock(1L)).thenReturn(Optional.of(loteYogur));
        when(loteRepository.findByIdWithLock(2L)).thenReturn(Optional.of(lotePan));
        when(ventaRepository.save(any())).thenAnswer(inv -> {
            VentaEntity v = inv.getArgument(0);
            v.setId(1L);
            return v;
        });

        CrearVentaRequest req = new CrearVentaRequest("CAJA-01", List.of(
                new VentaLineaRequest(1L, 3),   // 3 yogures
                new VentaLineaRequest(2L, 1)    // 1 pan
        ));

        VentaResponse resp = ventaService.crearVenta(req);

        // Total = 3×3000 + 1×2000 = 11.000
        assertEquals(new BigDecimal("11000.00"), resp.total());
        assertEquals(2, loteYogur.getCantidad());  // 5 - 3
        assertEquals(3, lotePan.getCantidad());    // 4 - 1
        assertEquals(2, resp.lineas().size());
        verify(ventaRepository, times(1)).save(any());
    }

    // ── 2. Stock insuficiente informa producto y cantidad disponible ───────

    @Test
    @DisplayName("Debe rechazar la venta e informar disponible cuando no hay stock")
    void stockInsuficiente_informaDisponible() {
        when(loteRepository.findByIdWithLock(1L)).thenReturn(Optional.of(loteYogur));

        CrearVentaRequest req = new CrearVentaRequest("CAJA-02", List.of(
                new VentaLineaRequest(1L, 10)   // pide 10, solo hay 5
        ));

        StockInsuficienteException ex = assertThrows(StockInsuficienteException.class,
                () -> ventaService.crearVenta(req));

        // El mensaje debe mencionar el producto y el stock disponible
        assertTrue(ex.getMessage().contains("Yogur Natural 200g"));
        assertTrue(ex.getMessage().contains("5"));

        // Stock no modificado
        assertEquals(5, loteYogur.getCantidad());
        verify(ventaRepository, never()).save(any());
    }

    // ── 3. Si falla una línea, ninguna línea se persiste (rollback) ───────

    @Test
    @DisplayName("Si la segunda línea falla, la primera tampoco se persiste")
    void rollback_siLineasFallan() {
        // Línea 1 OK (yogur), línea 2 KO (pan insuficiente)
        when(loteRepository.findByIdWithLock(1L)).thenReturn(Optional.of(loteYogur));
        when(loteRepository.findByIdWithLock(2L)).thenReturn(Optional.of(lotePan));

        CrearVentaRequest req = new CrearVentaRequest("CAJA-03", List.of(
                new VentaLineaRequest(1L, 2),   // yogur OK
                new VentaLineaRequest(2L, 99)   // pan → insuficiente
        ));

        assertThrows(StockInsuficienteException.class, () -> ventaService.crearVenta(req));

        // La transacción entera falla: save nunca se llama
        verify(ventaRepository, never()).save(any());
    }

    // ── 4. Lote inexistente lanza RecursoNoEncontradoException ────────────

    @Test
    @DisplayName("Lote no encontrado lanza RecursoNoEncontradoException")
    void loteNoExiste_lanzaExcepcion() {
        when(loteRepository.findByIdWithLock(99L)).thenReturn(Optional.empty());

        CrearVentaRequest req = new CrearVentaRequest("CAJA-04", List.of(
                new VentaLineaRequest(99L, 1)
        ));

        assertThrows(RecursoNoEncontradoException.class, () -> ventaService.crearVenta(req));
        verify(ventaRepository, never()).save(any());
    }

    // ── 5. Última unidad: dos cajas simultáneas, solo una gana ────────────

    @Test
    @DisplayName("Última unidad: CAJA-01 compra, CAJA-02 recibe stock insuficiente")
    void ultimaUnidad_soloUnaCajaGana() {
        // Lote con exactamente 1 unidad (jugo)
        LoteEntity loteUnico = LoteEntity.builder().id(3L).codigo("LOT-JUG-001")
                .producto(jugo).cantidad(1)
                .fechaVencimiento(LocalDate.now().plusDays(30)).version(0L).build();

        // CAJA-01 adquiere el lock y ve cantidad = 1
        when(loteRepository.findByIdWithLock(3L)).thenReturn(Optional.of(loteUnico));
        when(ventaRepository.save(any())).thenAnswer(inv -> {
            VentaEntity v = inv.getArgument(0);
            v.setId(10L);
            return v;
        });

        CrearVentaRequest reqCaja1 = new CrearVentaRequest("CAJA-01", List.of(
                new VentaLineaRequest(3L, 1)
        ));
        VentaResponse resp = ventaService.crearVenta(reqCaja1);
        assertEquals(new BigDecimal("4000.00"), resp.total());
        assertEquals(0, loteUnico.getCantidad());  // agotado

        // Ahora el mismo lote tiene cantidad = 0 (como si CAJA-02 lo lee post-commit)
        // El mock ya devuelve el mismo objeto con cantidad=0
        reset(ventaRepository);  // ya no debe guardarse nada más

        CrearVentaRequest reqCaja2 = new CrearVentaRequest("CAJA-02", List.of(
                new VentaLineaRequest(3L, 1)
        ));
        assertThrows(StockInsuficienteException.class, () -> ventaService.crearVenta(reqCaja2));

        // CAJA-01: 1 venta guardada; CAJA-02: 0 ventas guardadas
        verify(ventaRepository, never()).save(any());
    }

    // ── 6. Prevención de deadlock y consolidación de líneas repetidas ────

    @Test
    @DisplayName("Ordena bloqueos por loteId ascendente y consolida líneas duplicadas")
    void ordenaBloqueosPorLoteId_yConsolidaDuplicados() {
        when(loteRepository.findByIdWithLock(1L)).thenReturn(Optional.of(loteYogur));
        when(loteRepository.findByIdWithLock(2L)).thenReturn(Optional.of(lotePan));
        when(ventaRepository.save(any())).thenAnswer(inv -> {
            VentaEntity v = inv.getArgument(0);
            v.setId(20L);
            return v;
        });

        // Solicitud llega en orden inverso (2L primero, 1L después y 1L repetido)
        CrearVentaRequest req = new CrearVentaRequest("CAJA-01", List.of(
                new VentaLineaRequest(2L, 1),
                new VentaLineaRequest(1L, 2),
                new VentaLineaRequest(1L, 1)
        ));

        VentaResponse resp = ventaService.crearVenta(req);

        InOrder inOrder = inOrder(loteRepository);
        inOrder.verify(loteRepository).findByIdWithLock(1L);
        inOrder.verify(loteRepository).findByIdWithLock(2L);

        assertEquals(2, loteYogur.getCantidad()); // 5 - (2+1)
        assertEquals(3, lotePan.getCantidad());   // 4 - 1
        assertEquals(new BigDecimal("11000.00"), resp.total());
        assertEquals(2, resp.lineas().size());
    }
}
