package in.kairo.apigateway.smart_gateway_service.service;

import com.sun.net.httpserver.HttpServer;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GatewayProxyServiceTest {

    private HttpServer mockUpstream;
    private int port;
    private GatewayProxyService proxyService;

    @BeforeEach
    void setUp() throws IOException {
        mockUpstream = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        port = mockUpstream.getAddress().getPort();
        proxyService = new GatewayProxyService(1000, 1000, 2048L);
    }

    @AfterEach
    void tearDown() {
        if (mockUpstream != null) {
            mockUpstream.stop(0);
        }
    }

    @Test
    void forward_relaysMethodHeadersAndBodyAndReturnsUpstreamResponse() {
        AtomicReference<String> receivedMethod = new AtomicReference<>();
        AtomicReference<String> receivedHeader = new AtomicReference<>();
        AtomicReference<String> receivedBody = new AtomicReference<>();

        mockUpstream.createContext("/orders", exchange -> {
            receivedMethod.set(exchange.getRequestMethod());
            receivedHeader.set(exchange.getRequestHeaders().getFirst("X-Tenant-Id"));
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = "{\"created\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", MediaType.APPLICATION_JSON_VALUE);
            exchange.getResponseHeaders().add("X-Upstream", "order-svc");
            exchange.sendResponseHeaders(201, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockUpstream.start();

        HttpHeaders headers = new HttpHeaders();
        headers.set("Content-Type", MediaType.APPLICATION_JSON_VALUE);
        headers.set("X-Tenant-Id", "10");

        ResponseEntity<byte[]> response = proxyService.forward(
                routeWithTimeout(2000),
                URI.create("http://127.0.0.1:" + port + "/orders"),
                "POST",
                headers,
                "{\"sku\":\"A1\"}".getBytes(StandardCharsets.UTF_8)
        );

        assertThat(receivedMethod.get()).isEqualTo("POST");
        assertThat(receivedHeader.get()).isEqualTo("10");
        assertThat(receivedBody.get()).isEqualTo("{\"sku\":\"A1\"}");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getHeaders().getFirst("X-Upstream")).isEqualTo("order-svc");
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"created\":true}");
    }

    @Test
    void forward_passesThroughDownstreamErrorStatusWithoutThrowing() {
        mockUpstream.createContext("/missing", exchange -> {
            byte[] resp = "{\"error\":\"not found\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(404, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockUpstream.start();

        ResponseEntity<byte[]> response = proxyService.forward(
                routeWithTimeout(2000),
                URI.create("http://127.0.0.1:" + port + "/missing"),
                "GET",
                new HttpHeaders(),
                new byte[0]
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo("{\"error\":\"not found\"}");
    }

    @Test
    void forward_mapsReadTimeoutTo504GatewayTimeout() {
        mockUpstream.createContext("/slow", exchange -> {
            try {
                Thread.sleep(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] resp = "late".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        mockUpstream.start();

        assertThatThrownBy(() -> proxyService.forward(
                routeWithTimeout(120),
                URI.create("http://127.0.0.1:" + port + "/slow"),
                "GET",
                new HttpHeaders(),
                new byte[0]
        ))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
                    assertThat(gpe.getOutcome()).isEqualTo("TARGET_TIMEOUT");
                });
    }

    @Test
    void forward_mapsUnreachableUpstreamTo502BadGateway() throws IOException {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            unusedPort = socket.getLocalPort();
        }

        assertThatThrownBy(() -> proxyService.forward(
                routeWithTimeout(500),
                URI.create("http://127.0.0.1:" + unusedPort + "/down"),
                "GET",
                new HttpHeaders(),
                new byte[0]
        ))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(gpe.getOutcome()).isEqualTo("TARGET_ERROR");
                });
    }

    @Test
    void forward_rejectsOversizedDownstreamResponseWith502() {
        mockUpstream.createContext("/huge", exchange -> {
            byte[] huge = new byte[4096];
            exchange.sendResponseHeaders(200, huge.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(huge);
            }
        });
        mockUpstream.start();

        assertThatThrownBy(() -> proxyService.forward(
                routeWithTimeout(2000),
                URI.create("http://127.0.0.1:" + port + "/huge"),
                "GET",
                new HttpHeaders(),
                new byte[0]
        ))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(gpe.getOutcome()).isEqualTo("TARGET_ERROR");
                });
    }

    private GatewayRoute routeWithTimeout(Integer timeoutMs) {
        return new GatewayRoute(
                1L,
                10L,
                "proxy-route",
                "Proxy Route",
                "/kairo/orders/**",
                "http://127.0.0.1:" + port,
                "/orders",
                100,
                timeoutMs,
                false,
                false,
                true,
                1L,
                Set.of("GET", "POST"),
                Collections.emptySet(),
                Collections.emptyList(),
                null,
                LocalDateTime.now(),
                LocalDateTime.now()
        );
    }
}
