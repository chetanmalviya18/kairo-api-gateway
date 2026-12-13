package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.dto.HeaderRule;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.AuthenticatedCaller;
import in.kairo.apigateway.smart_gateway_service.model.CompiledRoute;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

@Service
public class GatewayTransformService {

    public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";
    public static final String TENANT_ID_HEADER = "X-Tenant-Id";
    public static final String AUTHENTICATED_SUBJECT_HEADER = "X-Authenticated-Subject";
    public static final String AUTHENTICATED_ROLES_HEADER = "X-Authenticated-Roles";

    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
            "host",
            "connection",
            "keep-alive",
            "proxy-authenticate",
            "proxy-authorization",
            "te",
            "trailer",
            "transfer-encoding",
            "upgrade",
            "expect",
            "content-length"
    );

    private final long maxPayloadBytes;

    public GatewayTransformService() {
        this(2L * 1024 * 1024);
    }

    @Autowired
    public GatewayTransformService(
            @Value("${gateway.proxy.max-payload-bytes:2097152}") long maxPayloadBytes) {
        this.maxPayloadBytes = Math.max(1024L, maxPayloadBytes);
    }

    public URI resolveTargetUri(CompiledRoute compiledRoute, String requestUri, String queryString) {
        GatewayRoute route = compiledRoute.getGatewayRoute();
        String baseUrl = trimTrailingSlashes(route.getTargetBaseUrl());
        String sourcePrefix = compiledRoute.getSourcePathPrefix() == null
                ? ""
                : trimTrailingSlashes(compiledRoute.getSourcePathPrefix());
        String incomingPath = requestUri == null ? "/" : requestUri;

        String remainder;
        if (!sourcePrefix.isEmpty() && incomingPath.startsWith(sourcePrefix)) {
            remainder = incomingPath.substring(sourcePrefix.length());
        } else {
            remainder = incomingPath;
        }

        String targetPrefix = normalizePrefix(route.getTargetPathPrefix());
        StringBuilder pathBuilder = new StringBuilder();
        pathBuilder.append(baseUrl);
        if (!targetPrefix.isEmpty()) {
            pathBuilder.append(targetPrefix);
        }
        if (StringUtils.hasText(remainder)) {
            if (!remainder.startsWith("/")) {
                pathBuilder.append('/');
            }
            pathBuilder.append(remainder);
        } else if (targetPrefix.isEmpty()) {
            pathBuilder.append('/');
        }

        if (StringUtils.hasText(queryString)) {
            pathBuilder.append('?').append(queryString);
        }
        return URI.create(pathBuilder.toString());
    }

    public byte[] readAndValidateRequestBody(HttpServletRequest request) {
        long declaredLength = request.getContentLengthLong();
        if (declaredLength > maxPayloadBytes) {
            throw payloadTooLarge("Request payload exceeds maximum allowed size of " + maxPayloadBytes + " bytes");
        }

        try (InputStream inputStream = request.getInputStream()) {
            if (inputStream == null) {
                return new byte[0];
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            long totalRead = 0;
            int read;
            while ((read = inputStream.read(chunk)) != -1) {
                totalRead += read;
                if (totalRead > maxPayloadBytes) {
                    throw payloadTooLarge("Request payload exceeds maximum allowed size of " + maxPayloadBytes + " bytes");
                }
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        } catch (GatewayPolicyException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new GatewayPolicyException(
                    HttpStatus.BAD_REQUEST,
                    "Unable to read incoming request payload",
                    "BAD_REQUEST");
        }
    }

    public void validateResponsePayload(byte[] responseBody) {
        if (responseBody != null && responseBody.length > maxPayloadBytes) {
            throw new GatewayPolicyException(
                    HttpStatus.BAD_GATEWAY,
                    "Downstream response payload exceeds maximum allowed size",
                    "TARGET_ERROR");
        }
    }

    public HttpHeaders buildOutboundHeaders(
            HttpServletRequest request,
            GatewayRoute route,
            Optional<AuthenticatedCaller> caller,
            String correlationId) {
        HttpHeaders outbound = new HttpHeaders();
        Set<String> connectionListedHeaders = extractConnectionHeaders(request);

        Enumeration<String> headerNames = request.getHeaderNames();
        if (headerNames != null) {
            while (headerNames.hasMoreElements()) {
                String name = headerNames.nextElement();
                if (!StringUtils.hasText(name) || shouldStripInboundHeader(name, connectionListedHeaders)) {
                    continue;
                }
                Enumeration<String> values = request.getHeaders(name);
                if (values != null) {
                    outbound.put(name, Collections.list(values));
                }
            }
        }

        outbound.set(CORRELATION_ID_HEADER, correlationId);
        if (route.getOrganizationId() != null) {
            outbound.set(TENANT_ID_HEADER, String.valueOf(route.getOrganizationId()));
        }

        caller.ifPresent(c -> {
            if (StringUtils.hasText(c.subject())) {
                outbound.set(AUTHENTICATED_SUBJECT_HEADER, c.subject());
            }
            if (c.roles() != null && !c.roles().isEmpty()) {
                outbound.set(AUTHENTICATED_ROLES_HEADER,
                        String.join(",", c.roles().stream().sorted().toList()));
            }
        });

        applyHeaderRules(outbound, route.getHeaderRules(), "REQUEST");
        return outbound;
    }

    public HttpHeaders buildResponseHeaders(
            GatewayRoute route,
            HttpHeaders upstreamHeaders,
            HttpHeaders policyHeaders,
            String correlationId) {
        HttpHeaders response = new HttpHeaders();
        Set<String> connectionListedHeaders = extractConnectionHeaders(upstreamHeaders);

        if (upstreamHeaders != null) {
            upstreamHeaders.forEach((name, values) -> {
                if (StringUtils.hasText(name)
                        && !name.startsWith(":")
                        && !isHopByHop(name, connectionListedHeaders)
                        && values != null) {
                    response.put(name, List.copyOf(values));
                }
            });
        }

        applyHeaderRules(response, route.getHeaderRules(), "RESPONSE");

        if (policyHeaders != null) {
            policyHeaders.forEach((name, values) -> {
                if (values != null && !values.isEmpty()) {
                    response.put(name, List.copyOf(values));
                }
            });
        }
        response.set(CORRELATION_ID_HEADER, correlationId);
        return response;
    }

    private void applyHeaderRules(HttpHeaders headers, List<HeaderRule> rules, String targetDirection) {
        if (rules == null || rules.isEmpty()) {
            return;
        }
        for (HeaderRule rule : rules) {
            if (rule == null || !targetDirection.equalsIgnoreCase(rule.getDirection())) {
                continue;
            }
            if (!StringUtils.hasText(rule.getHeader_name())) {
                continue;
            }
            if ("REMOVE".equalsIgnoreCase(rule.getAction())) {
                headers.remove(rule.getHeader_name());
            } else if ("ADD".equalsIgnoreCase(rule.getAction())) {
                headers.set(rule.getHeader_name(), rule.getHeader_value() == null ? "" : rule.getHeader_value());
            }
        }
    }

    private boolean shouldStripInboundHeader(String name, Set<String> connectionListedHeaders) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith(":")
                || isHopByHop(lower, connectionListedHeaders)
                || lower.startsWith("x-authenticated-")
                || lower.startsWith("x-tenant-")
                || lower.equals("x-correlation-id");
    }

    private boolean isHopByHop(String name, Set<String> connectionListedHeaders) {
        String lower = name.toLowerCase(Locale.ROOT);
        return HOP_BY_HOP_HEADERS.contains(lower) || connectionListedHeaders.contains(lower);
    }

    private Set<String> extractConnectionHeaders(HttpServletRequest request) {
        Enumeration<String> values = request.getHeaders(HttpHeaders.CONNECTION);
        if (values == null) {
            return Collections.emptySet();
        }
        Set<String> result = new HashSet<>();
        while (values.hasMoreElements()) {
            parseConnectionHeaderTokens(values.nextElement(), result);
        }
        return result;
    }

    private Set<String> extractConnectionHeaders(HttpHeaders headers) {
        if (headers == null) {
            return Collections.emptySet();
        }
        List<String> values = headers.get(HttpHeaders.CONNECTION);
        if (values == null || values.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> result = new HashSet<>();
        for (String value : values) {
            parseConnectionHeaderTokens(value, result);
        }
        return result;
    }

    private void parseConnectionHeaderTokens(String headerValue, Set<String> target) {
        if (!StringUtils.hasText(headerValue)) {
            return;
        }
        for (String token : headerValue.split(",")) {
            String trimmed = token.trim().toLowerCase(Locale.ROOT);
            if (!trimmed.isEmpty()) {
                target.add(trimmed);
            }
        }
    }

    private String trimTrailingSlashes(String value) {
        if (value == null) {
            return "";
        }
        String result = value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private String normalizePrefix(String prefix) {
        if (!StringUtils.hasText(prefix)) {
            return "";
        }
        String normalized = trimTrailingSlashes(prefix);
        if (normalized.isEmpty()) {
            return "";
        }
        return normalized.startsWith("/") ? normalized : "/" + normalized;
    }

    private GatewayPolicyException payloadTooLarge(String message) {
        return new GatewayPolicyException(HttpStatus.valueOf(413), message, "PAYLOAD_TOO_LARGE");
    }
}
