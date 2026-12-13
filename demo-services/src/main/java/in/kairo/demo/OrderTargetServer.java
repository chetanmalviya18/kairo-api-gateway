package in.kairo.demo;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

public final class OrderTargetServer {

    private final HttpServer server;
    private final AtomicLong sequence = new AtomicLong(0);
    private final List<Map<String, Object>> orders = new CopyOnWriteArrayList<>();

    public OrderTargetServer(int port) throws IOException {
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        this.server.createContext("/orders", this::handleOrders);
        this.server.createContext("/health", exchange ->
                JsonSupport.sendJson(exchange, 200, JsonSupport.mapToJson(Map.of("service", "demo-orders", "status", "UP"))));
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    public long getCreatedCount() {
        return sequence.get();
    }

    private void handleOrders(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        Map<String, String> receivedHeaders = JsonSupport.headersToSingleValueMap(exchange.getRequestHeaders());

        if ("GET".equalsIgnoreCase(method)) {
            JsonSupport.sendJson(exchange, 200, JsonSupport.mapToJson(Map.of(
                    "service", "demo-orders",
                    "totalCreatedOrders", sequence.get(),
                    "orders", orders
            )));
            return;
        }

        if ("POST".equalsIgnoreCase(method)) {
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            long orderNumber = sequence.incrementAndGet();
            String orderId = "ORD-" + String.format("%04d", orderNumber);
            Map<String, Object> record = Map.of(
                    "orderId", orderId,
                    "orderNumber", orderNumber,
                    "payload", requestBody,
                    "createdAt", Instant.now().toString(),
                    "receivedHeaders", receivedHeaders
            );
            orders.add(record);
            JsonSupport.sendJson(exchange, 201, JsonSupport.mapToJson(record));
            return;
        }

        JsonSupport.sendJson(exchange, 405, JsonSupport.mapToJson(Map.of("error", "Method Not Allowed")));
    }
}
