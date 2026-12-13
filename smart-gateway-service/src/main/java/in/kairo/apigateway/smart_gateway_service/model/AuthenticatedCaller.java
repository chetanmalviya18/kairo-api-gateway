package in.kairo.apigateway.smart_gateway_service.model;

import java.util.Set;

public record AuthenticatedCaller(String subject, Set<String> roles) {
}
