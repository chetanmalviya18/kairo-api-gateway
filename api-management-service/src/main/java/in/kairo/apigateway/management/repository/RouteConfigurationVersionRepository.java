package in.kairo.apigateway.management.repository;

import in.kairo.apigateway.management.entity.Organization;
import in.kairo.apigateway.management.entity.RouteConfigurationVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RouteConfigurationVersionRepository extends JpaRepository<RouteConfigurationVersion, Long> {
    List<RouteConfigurationVersion>
    findAllByOrganizationIdAndRouteIdOrderByVersionNumberDesc(Long organizationId, String routeId);

    Optional<RouteConfigurationVersion>
    findByOrganizationIdAndRouteIdAndVersionNumber(Long organizationId, String routeId, Long versionNumber);
}
