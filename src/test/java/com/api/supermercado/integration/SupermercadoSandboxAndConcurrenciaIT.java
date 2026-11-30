package com.api.supermercado.integration;

import com.api.supermercado.dto.request.ActualizarLoteRequest;
import com.api.supermercado.dto.request.ActualizarProductoRequest;
import com.api.supermercado.dto.request.CrearCategoriaRequest;
import com.api.supermercado.dto.request.CrearLoteRequest;
import com.api.supermercado.dto.request.CrearProductoRequest;
import com.api.supermercado.dto.request.CrearVentaRequest;
import com.api.supermercado.dto.request.VentaLineaRequest;
import com.api.supermercado.dto.response.CategoriaResponse;
import com.api.supermercado.dto.response.CierreJornadaResponse;
import com.api.supermercado.dto.response.ErrorResponse;
import com.api.supermercado.dto.response.LoteResponse;
import com.api.supermercado.dto.response.ProductoResponse;
import com.api.supermercado.dto.response.VentaResponse;
import com.api.supermercado.exception.StockInsuficienteException;
import com.api.supermercado.model.LoteEntity;
import com.api.supermercado.repository.LoteRepository;
import com.api.supermercado.repository.VentaRepository;
import com.api.supermercado.service.VentaService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pruebas de integración reales contra PostgreSQL + Flyway:
 *  1. Escenario completo del sandbox (5 yogures, 4 panes, 2 jugos -> venta -> cierre -> vencimientos).
 *  2. Rollback atómico ante fallo de una línea.
 *  3. Preservación histórica de precio_cobrado al cambiar precio en catálogo.
 *  4. Concurrencia real sobre última unidad: Estrategia A (SELECT FOR UPDATE) vs Estrategia B (UPDATE condicional).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SupermercadoSandboxAndConcurrenciaIT {

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private VentaService ventaService;
    @Autowired private LoteRepository loteRepository;
    @Autowired private VentaRepository ventaRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private DataSource dataSource;

    @Value("${app.security.admin.username}") private String adminUser;
    @Value("${app.security.admin.password}") private String adminPass;
    @Value("${app.security.cajero.username}") private String cajeroUser;
    @Value("${app.security.cajero.password}") private String cajeroPass;

    private void reiniciarInventarioSandbox() throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource("scripts/cargar_inventario_prueba.sql"));
        }
    }

    @Test
    @Order(1)
    @DisplayName("Sandbox E2E sobre Flyway: 5 yogures, 4 panes, 2 jugos -> venta 3+1 -> cierre $11.000 y vencimiento 7 días = 2")
    void sandboxCompleto_sobreFlywayInicial() {
        Integer migracionesAplicadas = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        assertEquals(2, migracionesAplicadas, "Flyway debe haber aplicado V1 y V2");

        // Verificar inventario inicial limpio del sandbox
        assertEquals(5, loteRepository.findById(1L).orElseThrow().getCantidad());
        assertEquals(4, loteRepository.findById(2L).orElseThrow().getCantidad());
        assertEquals(2, loteRepository.findById(3L).orElseThrow().getCantidad());
        assertEquals(0L, ventaRepository.count());

        // Registrar venta de 3 yogures (lote 1) y 1 pan (lote 2) como CAJERO
        CrearVentaRequest ventaReq = new CrearVentaRequest("CAJA-01", List.of(
                new VentaLineaRequest(1L, 3),
                new VentaLineaRequest(2L, 1)
        ));
        ResponseEntity<VentaResponse> ventaResp = restTemplate
                .withBasicAuth(cajeroUser, cajeroPass)
                .postForEntity("/api/v1/ventas", ventaReq, VentaResponse.class);

        assertEquals(HttpStatus.CREATED, ventaResp.getStatusCode());
        assertNotNull(ventaResp.getBody());
        assertEquals(0, new BigDecimal("11000.00").compareTo(ventaResp.getBody().total()));

        // Consultar cierre del día como ADMIN
        String hoy = LocalDate.now().toString();
        ResponseEntity<CierreJornadaResponse> cierreResp = restTemplate
                .withBasicAuth(adminUser, adminPass)
                .getForEntity("/api/v1/cierre?fecha=" + hoy, CierreJornadaResponse.class);

        assertEquals(HttpStatus.OK, cierreResp.getStatusCode());
        CierreJornadaResponse cierre = cierreResp.getBody();
        assertNotNull(cierre);
        assertEquals(0, new BigDecimal("11000.00").compareTo(cierre.totalPesos()));
        assertEquals(0, new BigDecimal("11000.00").compareTo(cierre.totalConciliadoPorLineas()));
        assertEquals(4L, cierre.totalUnidades());
        assertEquals(1, cierre.comprobantes().size());

        // Validar categorías: Lácteos $9.000, Panadería $2.000, Bebidas $0
        assertEquals(0, new BigDecimal("9000.00").compareTo(
                cierre.ventasPorCategoria().stream()
                        .filter(c -> c.categoria().equals("Lácteos"))
                        .findFirst().orElseThrow().valor()));
        assertEquals(0, new BigDecimal("2000.00").compareTo(
                cierre.ventasPorCategoria().stream()
                        .filter(c -> c.categoria().equals("Panadería"))
                        .findFirst().orElseThrow().valor()));

        // Ranking: 1° Yogur (3), 2° Pan (1), 3° Jugo (0)
        assertEquals("Yogur Natural 200g", cierre.rankingProductos().get(0).nombre());
        assertEquals(3L, cierre.rankingProductos().get(0).unidadesVendidas());
        assertEquals("Jugo de Naranja 1L", cierre.rankingProductos().get(2).nombre());
        assertEquals(0L, cierre.rankingProductos().get(2).unidadesVendidas());

        // Próximos a vencer en 7 días: Yogur vence mañana -> quedan 2 unidades
        ResponseEntity<LoteResponse[]> vencResp = restTemplate
                .withBasicAuth(adminUser, adminPass)
                .getForEntity("/api/v1/lotes/proximos-vencer?dias=7", LoteResponse[].class);

        assertEquals(HttpStatus.OK, vencResp.getStatusCode());
        assertNotNull(vencResp.getBody());
        assertEquals(1, vencResp.getBody().length);
        assertEquals("Yogur Natural 200g", vencResp.getBody()[0].nombreProducto());
        assertEquals(2, vencResp.getBody()[0].cantidad());
    }

    @Test
    @Order(2)
    @DisplayName("Si falla una línea de la compra, hace rollback total: 0 comprobantes y stock intacto")
    void rollbackTotal_siFallaSegundaLinea() throws Exception {
        reiniciarInventarioSandbox();

        CrearVentaRequest ventaInvalida = new CrearVentaRequest("CAJA-01", List.of(
                new VentaLineaRequest(2L, 2),   // Pan: hay 4 (válido)
                new VentaLineaRequest(3L, 10)   // Jugo: solo hay 2 (falla)
        ));

        ResponseEntity<ErrorResponse> resp = restTemplate
                .withBasicAuth(cajeroUser, cajeroPass)
                .postForEntity("/api/v1/ventas", ventaInvalida, ErrorResponse.class);

        assertEquals(HttpStatus.CONFLICT, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertTrue(resp.getBody().detalle().contains("Jugo de Naranja 1L"));
        assertTrue(resp.getBody().detalle().contains("2"));

        // Ninguna línea descontada y ningún comprobante creado
        assertEquals(4, loteRepository.findById(2L).orElseThrow().getCantidad());
        assertEquals(2, loteRepository.findById(3L).orElseThrow().getCantidad());
        assertEquals(0L, ventaRepository.count());
    }

    @Test
    @Order(3)
    @DisplayName("Cambio de precio en catálogo conserva precio_cobrado en comprobantes anteriores")
    void cambioPrecioCatalogo_conservaHistorico() throws Exception {
        reiniciarInventarioSandbox();

        // Venta 1 a precio original ($3.000)
        ResponseEntity<VentaResponse> v1 = restTemplate
                .withBasicAuth(cajeroUser, cajeroPass)
                .postForEntity("/api/v1/ventas",
                        new CrearVentaRequest("CAJA-01", List.of(new VentaLineaRequest(1L, 1))),
                        VentaResponse.class);
        assertEquals(HttpStatus.CREATED, v1.getStatusCode());
        Long ventaId = v1.getBody().id();

        // Admin actualiza precio de Yogur a $4.500
        restTemplate.withBasicAuth(adminUser, adminPass).exchange(
                "/api/v1/productos/1",
                HttpMethod.PUT,
                new HttpEntity<>(new ActualizarProductoRequest("Yogur Natural 200g", new BigDecimal("4500.00"), 1L)),
                Void.class);

        // El comprobante anterior conserva $3.000
        ResponseEntity<VentaResponse> recuperada = restTemplate
                .withBasicAuth(cajeroUser, cajeroPass)
                .getForEntity("/api/v1/ventas/" + ventaId, VentaResponse.class);

        assertEquals(HttpStatus.OK, recuperada.getStatusCode());
        assertEquals(0, new BigDecimal("3000.00").compareTo(recuperada.getBody().lineas().get(0).precioCobrado()));
        assertEquals(0, new BigDecimal("3000.00").compareTo(recuperada.getBody().total()));
    }

    @Test
    @Order(4)
    @DisplayName("Concurrencia Estrategia A (SELECT FOR UPDATE): 2 cajas por la última unidad -> 1 HTTP 201, 1 HTTP 409, saldo 0")
    void concurrenciaUltimaUnidad_bloqueoPesimista() throws Exception {
        reiniciarInventarioSandbox();

        // Dejar lote 3 (Jugo) con exactamente 1 unidad
        LoteEntity lote = loteRepository.findById(3L).orElseThrow();
        lote.setCantidad(1);
        loteRepository.saveAndFlush(lote);

        CountDownLatch listo = new CountDownLatch(2);
        CountDownLatch disparar = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> statusCodes = Collections.synchronizedList(new ArrayList<>());

        long inicioNs = System.nanoTime();
        List<Future<?>> futures = new ArrayList<>();
        for (String caja : List.of("CAJA-01", "CAJA-02")) {
            futures.add(pool.submit(() -> {
                listo.countDown();
                disparar.await();
                CrearVentaRequest req = new CrearVentaRequest(caja, List.of(new VentaLineaRequest(3L, 1)));
                ResponseEntity<String> r = restTemplate
                        .withBasicAuth(cajeroUser, cajeroPass)
                        .postForEntity("/api/v1/ventas", req, String.class);
                statusCodes.add(r.getStatusCode().value());
                return null;
            }));
        }
        listo.await();
        disparar.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        long duracionMs = (System.nanoTime() - inicioNs) / 1_000_000;
        pool.shutdown();

        long exitosas = statusCodes.stream().filter(s -> s == 201).count();
        long rechazadas = statusCodes.stream().filter(s -> s == 409).count();

        System.out.printf("[BENCH-ESTRATEGIA-A] SELECT FOR UPDATE: status=%s, duracion=%d ms%n", statusCodes, duracionMs);

        assertEquals(1L, exitosas, "Exactamente una caja debe confirmar la venta");
        assertEquals(1L, rechazadas, "La segunda caja debe recibir HTTP 409 Conflict");
        assertEquals(0, loteRepository.findById(3L).orElseThrow().getCantidad());
        assertEquals(1L, ventaRepository.count());
    }

    @Test
    @Order(5)
    @DisplayName("Concurrencia Estrategia B (UPDATE condicional WHERE cantidad >= n): 2 hilos por última unidad -> 1 éxito, 1 rechazo, saldo 0")
    void concurrenciaUltimaUnidad_actualizacionCondicional() throws Exception {
        reiniciarInventarioSandbox();

        LoteEntity lote = loteRepository.findById(3L).orElseThrow();
        lote.setCantidad(1);
        loteRepository.saveAndFlush(lote);

        CountDownLatch listo = new CountDownLatch(2);
        CountDownLatch disparar = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<String> resultados = Collections.synchronizedList(new ArrayList<>());

        long inicioNs = System.nanoTime();
        List<Future<?>> futures = new ArrayList<>();
        for (String caja : List.of("CAJA-01", "CAJA-02")) {
            futures.add(pool.submit(() -> {
                listo.countDown();
                disparar.await();
                try {
                    ventaService.crearVentaConActualizacionCondicional(
                            new CrearVentaRequest(caja, List.of(new VentaLineaRequest(3L, 1))));
                    resultados.add("OK");
                } catch (StockInsuficienteException ex) {
                    resultados.add("CONFLICT");
                }
                return null;
            }));
        }
        listo.await();
        disparar.countDown();
        for (Future<?> f : futures) {
            f.get();
        }
        long duracionMs = (System.nanoTime() - inicioNs) / 1_000_000;
        pool.shutdown();

        long exitosas = resultados.stream().filter("OK"::equals).count();
        long rechazadas = resultados.stream().filter("CONFLICT"::equals).count();

        System.out.printf("[BENCH-ESTRATEGIA-B] UPDATE CONDICIONAL: resultados=%s, duracion=%d ms%n", resultados, duracionMs);

        assertEquals(1L, exitosas);
        assertEquals(1L, rechazadas);
        assertEquals(0, loteRepository.findById(3L).orElseThrow().getCantidad());
        assertEquals(1L, ventaRepository.count());
    }

    @Test
    @Order(6)
    @DisplayName("Admin edita lotes y productos, crea categorías y protege borrado con ventas (409)")
    void adminEditaLoteYProducto_yProtegeIntegridad() throws Exception {
        reiniciarInventarioSandbox();

        // CAJERO no puede editar ni eliminar lotes
        ActualizarLoteRequest editLoteReq = new ActualizarLoteRequest(
                1L, "LOT-YOG-EDIT", 8, LocalDate.now().plusDays(15));
        ResponseEntity<String> cajeroPut = restTemplate
                .withBasicAuth(cajeroUser, cajeroPass)
                .exchange("/api/v1/lotes/1", HttpMethod.PUT, new HttpEntity<>(editLoteReq), String.class);
        assertEquals(HttpStatus.FORBIDDEN, cajeroPut.getStatusCode());

        // ADMIN edita lote 1
        ResponseEntity<LoteResponse> editLoteResp = restTemplate
                .withBasicAuth(adminUser, adminPass)
                .exchange("/api/v1/lotes/1", HttpMethod.PUT, new HttpEntity<>(editLoteReq), LoteResponse.class);
        assertEquals(HttpStatus.OK, editLoteResp.getStatusCode());
        assertNotNull(editLoteResp.getBody());
        assertEquals("LOT-YOG-EDIT", editLoteResp.getBody().codigo());
        assertEquals(8, editLoteResp.getBody().cantidad());

        // Registrar una venta sobre lote 1 y verificar que DELETE devuelve 409 Conflict
        ResponseEntity<VentaResponse> venta = restTemplate
                .withBasicAuth(cajeroUser, cajeroPass)
                .postForEntity("/api/v1/ventas",
                        new CrearVentaRequest("CAJA-01", List.of(new VentaLineaRequest(1L, 1))),
                        VentaResponse.class);
        assertEquals(HttpStatus.CREATED, venta.getStatusCode());

        ResponseEntity<ErrorResponse> deleteConVenta = restTemplate
                .withBasicAuth(adminUser, adminPass)
                .exchange("/api/v1/lotes/1", HttpMethod.DELETE, HttpEntity.EMPTY, ErrorResponse.class);
        assertEquals(HttpStatus.CONFLICT, deleteConVenta.getStatusCode());

        // Crear categoría + producto + lote nuevo sin ventas, editar producto y eliminar ambos
        ResponseEntity<CategoriaResponse> catResp = restTemplate
                .withBasicAuth(adminUser, adminPass)
                .postForEntity("/api/v1/categorias", new CrearCategoriaRequest("Aseo"), CategoriaResponse.class);
        assertEquals(HttpStatus.CREATED, catResp.getStatusCode());
        Long catId = catResp.getBody().id();

        ResponseEntity<ProductoResponse> prodResp = restTemplate
                .withBasicAuth(adminUser, adminPass)
                .postForEntity("/api/v1/productos",
                        new CrearProductoRequest("Jabón Líquido", new BigDecimal("5000.00"), catId),
                        ProductoResponse.class);
        assertEquals(HttpStatus.CREATED, prodResp.getStatusCode());
        Long prodId = prodResp.getBody().id();

        ResponseEntity<LoteResponse> loteNuevoResp = restTemplate
                .withBasicAuth(adminUser, adminPass)
                .postForEntity("/api/v1/lotes",
                        new CrearLoteRequest(prodId, "LOT-ASEO-1", 10, LocalDate.now().plusDays(90)),
                        LoteResponse.class);
        assertEquals(HttpStatus.CREATED, loteNuevoResp.getStatusCode());
        Long loteNuevoId = loteNuevoResp.getBody().id();

        ResponseEntity<Void> delLoteOk = restTemplate
                .withBasicAuth(adminUser, adminPass)
                .exchange("/api/v1/lotes/" + loteNuevoId, HttpMethod.DELETE, HttpEntity.EMPTY, Void.class);
        assertEquals(HttpStatus.NO_CONTENT, delLoteOk.getStatusCode());

        ResponseEntity<Void> delProdOk = restTemplate
                .withBasicAuth(adminUser, adminPass)
                .exchange("/api/v1/productos/" + prodId, HttpMethod.DELETE, HttpEntity.EMPTY, Void.class);
        assertEquals(HttpStatus.NO_CONTENT, delProdOk.getStatusCode());
    }
}
