package in.kairo.apigateway.smart_gateway_service.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class GatewayRoute {
    private Long id;
    private Long organizationId;
    private String routeId;
    private String name;
    private String pathPattern;
    private String targetBaseUrl;
    private String targetPathPrefix;
    private Integer requestsPerMinute;
    private Integer responseTimeoutMs;
    private boolean idempotencyEnabled;
    private boolean authRequired;
    private boolean active;
    private Long configurationVersion;
    private Set<String> allowedMethods;
    private Set<String> allowedRoles;
    private List<HeaderRule> headerRules;
    private JwtConfig jwtConfig;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class JwtConfig {
        private String jwksUrl;
        private String jwtIssuer;
        private String jwtPublicKey;
        private String jwtSecret;
    }
}
