package in.kairo.apigateway.management.dto.responseDto;

import in.kairo.apigateway.management.entity.ApiRoute;
import in.kairo.apigateway.management.entity.Organization;
import in.kairo.apigateway.management.entity.RouteHeaderRule;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class GatewayRouteConfigResponse {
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
    private List<HeaderRuleResponse> headerRules;
    private GatewayJwtConfig jwtConfig;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GatewayJwtConfig {
        private String jwksUrl;
        private String jwtIssuer;
        private String jwtPublicKey;
        private String jwtSecret;

        public static GatewayJwtConfig from(Organization organization) {
            if (organization == null) {
                return null;
            }
            return new GatewayJwtConfig(
                    organization.getJwksUrl(),
                    organization.getJwtIssuer(),
                    organization.getJwtPublicKey(),
                    organization.getJwtSecret()
            );
        }
    }

    public static GatewayRouteConfigResponse from(ApiRoute apiRoute) {
        List<HeaderRuleResponse> rules = new ArrayList<>();
        for (RouteHeaderRule rule : apiRoute.getRouteHeaderRules()) {
            rules.add(HeaderRuleResponse.from(rule));
        }
        return new GatewayRouteConfigResponse(
                apiRoute.getId(),
                apiRoute.getOrganization().getId(),
                apiRoute.getRouteId(),
                apiRoute.getName(),
                apiRoute.getPathPattern(),
                apiRoute.getTargetBaseUrl(),
                apiRoute.getTargetPathPrefix(),
                apiRoute.getRequestPerMinute(),
                apiRoute.getResponseTimeoutMs(),
                apiRoute.isIdempotencyEnabled(),
                apiRoute.isAuthRequired(),
                apiRoute.isActive(),
                apiRoute.getConfigurationVersion(),
                apiRoute.getAllowedMethods(),
                apiRoute.getAllowedRoles(),
                rules,
                GatewayJwtConfig.from(apiRoute.getOrganization()),
                apiRoute.getCreatedAt(),
                apiRoute.getUpdatedAt()
        );
    }
}
