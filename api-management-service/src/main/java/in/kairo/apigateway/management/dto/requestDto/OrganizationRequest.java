package in.kairo.apigateway.management.dto.requestDto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class OrganizationRequest {

    @NotBlank
    @Size(max = 150)
    private String name;

    @NotBlank
    @Size(max = 100)
    @Pattern(regexp = "^[a-z0-9]+(?:-[a-z0-9]+)*$",
    message = "slug must contain lowercase letters, numbers and single hyphens only.")
    private String slug;

    @Size(max = 1000)
    private String jwksUrl;

    @Size(max = 500)
    private String jwtIssuer;

    @Size(max = 10000)
    private String jwtPublicKey;

    @Size(max = 500)
    private String jwtSecret;

    private boolean clearJwtSecret;
}
