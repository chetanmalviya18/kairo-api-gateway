package in.kairo.apigateway.smart_gateway_service.service;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.AuthenticatedCaller;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static in.kairo.apigateway.smart_gateway_service.util.TestDataFactory.activeRoute;
import static in.kairo.apigateway.smart_gateway_service.util.TestDataFactory.protectedRoute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenantJwtValidationServiceTest {

    private static final String HS256_SECRET = "foodfast-tenant-signing-secret-32chars!";

    @Mock
    private HttpServletRequest request;

    private TenantJwtValidationService validationService;

    @BeforeEach
    void setUp() {
        validationService = new TenantJwtValidationService();
    }

    private String signHs256Token(String secret, String issuer, String subject, Object roleClaim, Instant expiresAt) {
        SecretKeySpec key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));

        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .subject(subject)
                .issuedAt(expiresAt.minusSeconds(300))
                .expiresAt(expiresAt);
        if (issuer != null) {
            claims.issuer(issuer);
        }
        if (roleClaim != null) {
            claims.claim("role", roleClaim);
        }

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    @Test
    void validate_skipsValidation_whenAuthNotRequired() {
        GatewayRoute publicRoute = activeRoute("catalog", "/foodfast/catalog/**");

        Optional<AuthenticatedCaller> caller = validationService.validate(publicRoute, request);

        assertThat(caller).isEmpty();
        verifyNoInteractions(request);
    }

    @Test
    void validate_throws401_whenBearerHeaderMissing() {
        GatewayRoute route = protectedRoute(
                "orders", "/foodfast/orders/**", Set.of("CUSTOMER"),
                new GatewayRoute.JwtConfig(null, null, null, HS256_SECRET)
        );
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn(null);

        assertThatThrownBy(() -> validationService.validate(route, request))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Missing or invalid Bearer token")
                .satisfies(ex -> assertThat(((GatewayPolicyException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void validate_throws401_whenTokenExpiredOrSignedWithWrongSecret() {
        GatewayRoute route = protectedRoute(
                "orders", "/foodfast/orders/**", Set.of("CUSTOMER"),
                new GatewayRoute.JwtConfig(null, null, null, HS256_SECRET)
        );
        String expiredToken = signHs256Token(
                HS256_SECRET, null, "cust-1", "CUSTOMER", Instant.now().minusSeconds(120)
        );
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer " + expiredToken);

        assertThatThrownBy(() -> validationService.validate(route, request))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Invalid or expired JWT token")
                .satisfies(ex -> assertThat(((GatewayPolicyException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        String wrongSecretToken = signHs256Token(
                "another-completely-different-32-char-secret!",
                null, "cust-1", "CUSTOMER", Instant.now().plusSeconds(300)
        );
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer " + wrongSecretToken);

        assertThatThrownBy(() -> validationService.validate(route, request))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Invalid or expired JWT token");
    }

    @Test
    void validate_throws401_whenIssuerMismatch() {
        GatewayRoute route = protectedRoute(
                "orders", "/foodfast/orders/**", Set.of(),
                new GatewayRoute.JwtConfig(null, "https://auth.foodfast.com", null, HS256_SECRET)
        );
        String token = signHs256Token(
                HS256_SECRET, "https://evil.example.com", "cust-1", "CUSTOMER", Instant.now().plusSeconds(300)
        );
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer " + token);

        assertThatThrownBy(() -> validationService.validate(route, request))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Invalid or expired JWT token")
                .satisfies(ex -> assertThat(((GatewayPolicyException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void validate_throws403_whenRequiredRoleMissing() {
        GatewayRoute route = protectedRoute(
                "admin-orders", "/foodfast/admin/**", Set.of("ADMIN"),
                new GatewayRoute.JwtConfig(null, null, null, HS256_SECRET)
        );
        String token = signHs256Token(
                HS256_SECRET, null, "cust-1", "CUSTOMER", Instant.now().plusSeconds(300)
        );
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer " + token);

        assertThatThrownBy(() -> validationService.validate(route, request))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Insufficient role permissions for this route")
                .satisfies(ex -> assertThat(((GatewayPolicyException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void validate_succeeds_withHs256SecretAndRolePrefixNormalization() {
        GatewayRoute route = protectedRoute(
                "orders", "/foodfast/orders/**", Set.of("CUSTOMER"),
                new GatewayRoute.JwtConfig(null, "https://auth.foodfast.com", null, HS256_SECRET)
        );
        String token = signHs256Token(
                HS256_SECRET, "https://auth.foodfast.com", "cust-42", "ROLE_CUSTOMER", Instant.now().plusSeconds(300)
        );
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer " + token);

        Optional<AuthenticatedCaller> caller = validationService.validate(route, request);

        assertThat(caller).isPresent();
        assertThat(caller.get().subject()).isEqualTo("cust-42");
        assertThat(caller.get().roles()).containsExactly("CUSTOMER");
    }

    @Test
    void validate_succeeds_withTenantRsaPublicKeyAndRolesListClaim() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        RSAPrivateKey privateKey = (RSAPrivateKey) keyPair.getPrivate();

        String pem = "-----BEGIN PUBLIC KEY-----\n" +
                Base64.getEncoder().encodeToString(publicKey.getEncoded()) +
                "\n-----END PUBLIC KEY-----";

        RSAKey jwk = new RSAKey.Builder(publicKey).privateKey(privateKey).build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject("quickshop-user-7")
                .issuer("https://auth.quickshop.in")
                .issuedAt(Instant.now().minusSeconds(10))
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("roles", List.of("customer", "vip"))
                .build();
        String token = encoder.encode(
                JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)
        ).getTokenValue();

        GatewayRoute route = protectedRoute(
                "orders", "/quickshop/orders/**", Set.of("VIP"),
                new GatewayRoute.JwtConfig(null, "https://auth.quickshop.in", pem, null)
        );
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer " + token);

        Optional<AuthenticatedCaller> caller = validationService.validate(route, request);

        assertThat(caller).isPresent();
        assertThat(caller.get().subject()).isEqualTo("quickshop-user-7");
        assertThat(caller.get().roles()).containsExactlyInAnyOrder("CUSTOMER", "VIP");
    }

    @Test
    void validate_throws503_whenAuthRequiredButOrgHasNoJwtConfig() {
        GatewayRoute misconfigured = protectedRoute(
                "orders", "/foodfast/orders/**", Set.of("CUSTOMER"), null
        );
        when(request.getHeader(HttpHeaders.AUTHORIZATION)).thenReturn("Bearer some.jwt.token");

        assertThatThrownBy(() -> validationService.validate(misconfigured, request))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Tenant JWT verification is not configured")
                .satisfies(ex -> assertThat(((GatewayPolicyException) ex).getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
