package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.AuthenticatedCaller;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TenantJwtValidationService {

    private final Map<String, JwtDecoder> decoderCache = new ConcurrentHashMap<>();

    public Optional<AuthenticatedCaller> validate(GatewayRoute route, HttpServletRequest request) {
        if (!route.isAuthRequired()) {
            return Optional.empty();
        }

        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ") || authHeader.substring(7).isBlank()) {
            throw new GatewayPolicyException(
                    HttpStatus.UNAUTHORIZED,
                    "Missing or invalid Bearer token",
                    "UNAUTHORIZED"
            );
        }

        String rawToken = authHeader.substring(7).trim();
        JwtDecoder decoder = resolveDecoder(route);

        Jwt jwt;
        try {
            jwt = decoder.decode(rawToken);
        } catch (JwtException ex) {
            throw new GatewayPolicyException(
                    HttpStatus.UNAUTHORIZED,
                    "Invalid or expired JWT token",
                    "UNAUTHORIZED"
            );
        }

        Set<String> callerRoles = extractRoles(jwt);
        Set<String> requiredRoles = route.getAllowedRoles();
        if (requiredRoles != null && !requiredRoles.isEmpty()) {
            boolean authorized = false;
            for (String required : requiredRoles) {
                String normalizedRequired = normalizeRole(required);
                if (callerRoles.contains(normalizedRequired)) {
                    authorized = true;
                    break;
                }
            }
            if (!authorized) {
                throw new GatewayPolicyException(
                        HttpStatus.FORBIDDEN,
                        "Insufficient role permissions for this route",
                        "FORBIDDEN"
                );
            }
        }

        return Optional.of(new AuthenticatedCaller(jwt.getSubject(), Collections.unmodifiableSet(callerRoles)));
    }

    private JwtDecoder resolveDecoder(GatewayRoute route) {
        GatewayRoute.JwtConfig jwtConfig = route.getJwtConfig();
        if (jwtConfig == null || (!hasText(jwtConfig.getJwksUrl())
                && !hasText(jwtConfig.getJwtPublicKey())
                && !hasText(jwtConfig.getJwtSecret()))) {
            throw new GatewayPolicyException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Tenant JWT verification is not configured",
                    "POLICY_UNAVAILABLE"
            );
        }

        String cacheKey = buildCacheKey(route.getOrganizationId(), jwtConfig);
        return decoderCache.computeIfAbsent(cacheKey, key -> buildDecoder(jwtConfig));
    }

    private JwtDecoder buildDecoder(GatewayRoute.JwtConfig jwtConfig) {
        NimbusJwtDecoder decoder;
        if (hasText(jwtConfig.getJwksUrl())) {
            decoder = NimbusJwtDecoder.withJwkSetUri(jwtConfig.getJwksUrl().trim()).build();
        } else if (hasText(jwtConfig.getJwtPublicKey())) {
            RSAPublicKey publicKey = parseRsaPublicKey(jwtConfig.getJwtPublicKey());
            decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
        } else {
            SecretKey secretKey = new SecretKeySpec(
                    jwtConfig.getJwtSecret().getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"
            );
            decoder = NimbusJwtDecoder.withSecretKey(secretKey)
                    .macAlgorithm(MacAlgorithm.HS256)
                    .build();
        }

        OAuth2TokenValidator<Jwt> validator = hasText(jwtConfig.getJwtIssuer())
                ? JwtValidators.createDefaultWithIssuer(jwtConfig.getJwtIssuer().trim())
                : JwtValidators.createDefault();
        decoder.setJwtValidator(validator);
        return decoder;
    }

    private RSAPublicKey parseRsaPublicKey(String pemOrBase64) {
        try {
            String normalized = pemOrBase64
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] decoded = Base64.getDecoder().decode(normalized);
            return (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(decoded));
        } catch (Exception ex) {
            throw new GatewayPolicyException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Invalid tenant RSA public key configuration",
                    "POLICY_UNAVAILABLE"
            );
        }
    }

    private Set<String> extractRoles(Jwt jwt) {
        Set<String> roles = new HashSet<>();
        addRoleClaim(roles, jwt.getClaim("role"));
        addRoleClaim(roles, jwt.getClaim("roles"));
        return roles;
    }

    private void addRoleClaim(Set<String> target, Object claimValue) {
        if (claimValue == null) {
            return;
        }
        if (claimValue instanceof String str) {
            for (String part : str.split(",")) {
                String normalized = normalizeRole(part);
                if (!normalized.isEmpty()) {
                    target.add(normalized);
                }
            }
        } else if (claimValue instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item != null) {
                    String normalized = normalizeRole(item.toString());
                    if (!normalized.isEmpty()) {
                        target.add(normalized);
                    }
                }
            }
        }
    }

    private String normalizeRole(String rawRole) {
        String trimmed = rawRole.trim().toUpperCase(Locale.ENGLISH);
        if (trimmed.startsWith("ROLE_")) {
            return trimmed.substring(5);
        }
        return trimmed;
    }

    private String buildCacheKey(Long organizationId, GatewayRoute.JwtConfig jwtConfig) {
        return organizationId + "|" +
                nullToEmpty(jwtConfig.getJwksUrl()) + "|" +
                nullToEmpty(jwtConfig.getJwtIssuer()) + "|" +
                nullToEmpty(jwtConfig.getJwtPublicKey()) + "|" +
                sha256(nullToEmpty(jwtConfig.getJwtSecret()));
    }

    private String sha256(String value) {
        if (value.isEmpty()) {
            return "";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (Exception ex) {
            return String.valueOf(value.hashCode());
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
