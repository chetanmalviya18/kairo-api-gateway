package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class GatewayProxyService {

    private final HttpClient sharedHttpClient;
    private final int defaultTimeoutMs;
    private final long maxPayloadBytes;
    private final Map<Integer, RestClient> clientsByTimeoutMs = new ConcurrentHashMap<>();

    public GatewayProxyService() {
        this(3000, 5000, 2L * 1024 * 1024);
    }

    @Autowired
    public GatewayProxyService(
            @Value("${gateway.proxy.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${gateway.proxy.default-timeout-ms:5000}") int defaultTimeoutMs,
            @Value("${gateway.proxy.max-payload-bytes:2097152}") long maxPayloadBytes) {
        this.sharedHttpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(100, connectTimeoutMs)))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.defaultTimeoutMs = Math.max(100, defaultTimeoutMs);
        this.maxPayloadBytes = Math.max(1024L, maxPayloadBytes);
    }

    public ResponseEntity<byte[]> forward(
            GatewayRoute route,
            URI targetUri,
            String method,
            HttpHeaders outboundHeaders,
            byte[] requestBody) {
        int timeoutMs = resolveTimeoutMs(route);
        RestClient client = clientsByTimeoutMs.computeIfAbsent(timeoutMs, this::createClientForTimeout);
        HttpMethod httpMethod = HttpMethod.valueOf(method.toUpperCase(Locale.ROOT));

        try {
            RestClient.RequestBodySpec requestSpec = client
                    .method(httpMethod)
                    .uri(targetUri)
                    .headers(headers -> {
                        if (outboundHeaders != null) {
                            headers.addAll(outboundHeaders);
                        }
                    });

            if (requestBody != null && requestBody.length > 0 && allowsBody(httpMethod)) {
                requestSpec.body(requestBody);
            }

            return requestSpec.exchange((req, res) -> {
                HttpHeaders responseHeaders = new HttpHeaders();
                res.getHeaders().forEach((name, values) -> {
                    if (name != null && !name.startsWith(":") && values != null) {
                        responseHeaders.put(name, values);
                    }
                });
                byte[] body = readBoundedBody(res.getBody());
                return ResponseEntity.status(res.getStatusCode())
                        .headers(responseHeaders)
                        .body(body);
            });
        } catch (GatewayPolicyException exception) {
            throw exception;
        } catch (Exception exception) {
            if (isTimeout(exception)) {
                log.warn("Downstream timeout after {} ms for route {} -> {}", timeoutMs, route.getRouteId(), targetUri);
                throw new GatewayPolicyException(
                        HttpStatus.GATEWAY_TIMEOUT,
                        "Downstream service timed out after " + timeoutMs + " ms",
                        "TARGET_TIMEOUT");
            }
            log.warn("Downstream request failed for route {} -> {}: {}",
                    route.getRouteId(), targetUri, exception.getMessage());
            throw new GatewayPolicyException(
                    HttpStatus.BAD_GATEWAY,
                    "Downstream service is unreachable or returned an invalid response",
                    "TARGET_ERROR");
        }
    }

    private RestClient createClientForTimeout(int timeoutMs) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(sharedHttpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(timeoutMs));
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    private int resolveTimeoutMs(GatewayRoute route) {
        Integer configured = route != null ? route.getResponseTimeoutMs() : null;
        if (configured == null || configured <= 0) {
            return defaultTimeoutMs;
        }
        return configured;
    }

    private boolean allowsBody(HttpMethod method) {
        return method != HttpMethod.GET
                && method != HttpMethod.HEAD
                && method != HttpMethod.OPTIONS
                && method != HttpMethod.TRACE;
    }

    private byte[] readBoundedBody(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            return new byte[0];
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        long total = 0;
        int read;
        while ((read = inputStream.read(chunk)) != -1) {
            total += read;
            if (total > maxPayloadBytes) {
                throw new GatewayPolicyException(
                        HttpStatus.BAD_GATEWAY,
                        "Downstream response payload exceeds maximum allowed size",
                        "TARGET_ERROR");
            }
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private boolean isTimeout(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
