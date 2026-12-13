package in.kairo.apigateway.management.dto.responseDto;

import in.kairo.apigateway.management.entity.Organization;
import in.kairo.apigateway.management.entity.OrganizationStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class OrganizationResponse {

    private Long id;
    private String name;
    private String slug;
    private OrganizationStatus status;
    private String jwksUrl;
    private String jwtIssuer;
    private String jwtPublicKey;
    private boolean jwtSecretConfigured;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static OrganizationResponse from(Organization organization) {
        return new OrganizationResponse(
                organization.getId(),
                organization.getName(),
                organization.getSlug(),
                organization.getStatus(),
                organization.getJwksUrl(),
                organization.getJwtIssuer(),
                organization.getJwtPublicKey(),
                organization.getJwtSecret() != null && !organization.getJwtSecret().isBlank(),
                organization.getCreatedAt(),
                organization.getUpdatedAt()
        );
    }
}
