package in.kairo.demo;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class CatalogTargetServer {

    private final HttpServer server;

    public CatalogTargetServer(int port) throws IOException {
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        this.server.createContext("/catalog/items", this::handleItems);
        this.server.createContext("/catalog/slow", this::handleSlow);
        this.server.createContext("/health", exchange ->
                JsonSupport.sendJson(exchange, 200, JsonSupport.mapToJson(Map.of("service", "demo-catalog", "status", "UP"))));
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

    private void handleItems(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            JsonSupport.sendJson(exchange, 405, JsonSupport.mapToJson(Map.of("error", "Method Not Allowed")));
            return;
        }
        String path = exchange.getRequestURI().getPath();
        Map<String, String> receivedHeaders = JsonSupport.headersToSingleValueMap(exchange.getRequestHeaders());

        if ("/catalog/items/missing".equals(path)) {
            JsonSupport.sendJson(exchange, 404, JsonSupport.mapToJson(Map.of(
                    "error", "Catalog item not found",
                    "path", path
            )));
            return;
        }

        if (path.startsWith("/catalog/items/") && path.length() > "/catalog/items/".length()) {
            String id = path.substring("/catalog/items/".length());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("sku", "SKU-" + id.toUpperCase());
            item.put("name", "Kairo Demo Product " + id);
            item.put("priceUsd", 49.99);
            item.put("receivedHeaders", receivedHeaders);
            JsonSupport.sendJson(exchange, 200, JsonSupport.mapToJson(item));
            return;
        }

        List<Map<String, Object>> items = List.of(
                Map.of("id", "1", "sku", "SKU-1", "name", "API Edge Router", "priceUsd", 199.0),
                Map.of("id", "2", "sku", "SKU-2", "name", "Rate Limiter Module", "priceUsd", 79.0)
        );
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("service", "demo-catalog");
        payload.put("path", path);
        payload.put("query", exchange.getRequestURI().getRawQuery());
        payload.put("items", items);
        payload.put("receivedHeaders", receivedHeaders);
        JsonSupport.sendJson(exchange, 200, JsonSupport.mapToJson(payload));
    }

    private void handleSlow(HttpExchange exchange) throws IOException {
        Map<String, String> query = JsonSupport.parseQuery(exchange.getRequestURI().getRawQuery());
        long delayMs = 3000L;
        if (query.containsKey("delayMs")) {
            try {
                delayMs = Math.min(30000L, Math.max(0L, Long.parseLong(query.get("delayMs"))));
            } catch (NumberFormatException ignored) {
                delayMs = 3000L;
            }
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        JsonSupport.sendJson(exchange, 200, JsonSupport.mapToJson(Map.of(
                "service", "demo-catalog",
                "delayedMs", delayMs
        )));
    }
}
