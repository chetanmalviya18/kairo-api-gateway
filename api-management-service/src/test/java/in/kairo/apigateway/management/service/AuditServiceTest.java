package in.kairo.apigateway.management.service;

import in.kairo.apigateway.management.entity.ControlPlaneAuditRecord;
import in.kairo.apigateway.management.entity.Organization;
import in.kairo.apigateway.management.repository.ControlPlaneAuditRecordRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static in.kairo.apigateway.management.util.TestDataFactory.activeOrg;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class AuditServiceTest {
    @Mock
    private ControlPlaneAuditRecordRepository auditRecordRepository;

    @Mock
    private HttpServletRequest httpServletRequest;

    private AuditService auditService;

    private Organization testOrg;

    @BeforeEach
    void setUp() {
        auditService = new AuditService(auditRecordRepository);
        testOrg = activeOrg(10L, "Kairo", "kairo");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void record_success_withAuthenticationAndCorrelationId() {
        // Given: Authenticated user and HTTP Request with X-Correlation-ID header
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin@kairo", "pass")
        );
        when(httpServletRequest.getHeader("X-Correlation-ID")).thenReturn("corr-12345");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpServletRequest));
        long startedAt = System.nanoTime() - 25_000_000L;
        // When
        auditService.record(testOrg, "CREATE_ROUTE", "API_ROUTE", "route-1", startedAt,
                "Route created");
        // Then
        ArgumentCaptor<ControlPlaneAuditRecord> captor = ArgumentCaptor.forClass(ControlPlaneAuditRecord.class);
        verify(auditRecordRepository).save(captor.capture());
        ControlPlaneAuditRecord saved = captor.getValue();
        assertThat(saved.getOrganization()).isEqualTo(testOrg);
        assertThat(saved.getActor()).isEqualTo("admin@kairo");
        assertThat(saved.getAction()).isEqualTo("CREATE_ROUTE");
        assertThat(saved.getResourceType()).isEqualTo("API_ROUTE");
        assertThat(saved.getResourceId()).isEqualTo("route-1");
        assertThat(saved.getCorrelationId()).isEqualTo("corr-12345");
        assertThat(saved.getResult()).isEqualTo("SUCCESS");
        assertThat(saved.getDetails()).isEqualTo("Route created");
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getDurationMs()).isBetween(25L, 5_000L);
    }

    @Test
    void record_defaultsActorToSystem_whenAuthenticationIsNull() {
        // Given: No authentication in SecurityContext
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        long startedAt = System.nanoTime();
        // When
        auditService.record(testOrg, "UPDATE_ORGANIZATION", "ORGANIZATION", "10", startedAt,
                "Organization updated");
        // Then
        ArgumentCaptor<ControlPlaneAuditRecord> captor = ArgumentCaptor.forClass(ControlPlaneAuditRecord.class);
        verify(auditRecordRepository).save(captor.capture());
        ControlPlaneAuditRecord saved = captor.getValue();
        assertThat(saved.getActor()).isEqualTo("system");
        assertThat(saved.getCorrelationId()).isNull();
    }
    @Test
    void record_hasNullCorrelationId_whenRequestAttributesAreNotServletRequestAttributes() {
        // Given: Authenticated user, but RequestContextHolder has no attributes
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("user@kairo", "pass")
        );
        RequestContextHolder.resetRequestAttributes();
        long startedAt = System.nanoTime();
        // When
        auditService.record(testOrg, "DELETE_ROUTE", "API_ROUTE", "route-1", startedAt,
                "Route deleted");
        // Then
        ArgumentCaptor<ControlPlaneAuditRecord> captor = ArgumentCaptor.forClass(ControlPlaneAuditRecord.class);
        verify(auditRecordRepository).save(captor.capture());
        ControlPlaneAuditRecord saved = captor.getValue();
        assertThat(saved.getActor()).isEqualTo("user@kairo");
        assertThat(saved.getCorrelationId()).isNull();
    }

    @Test
    void record_hasNullCorrelationId_whenHeaderNotPresentInRequest() {
        // Given: ServletRequestAttributes present, but header is missing
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin@kairo", "pass")
        );
        when(httpServletRequest.getHeader("X-Correlation-ID")).thenReturn(null);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpServletRequest));
        long startedAt = System.nanoTime();
        // When
        auditService.record(testOrg, "ACTIVATE_ROUTE", "API_ROUTE", "route-1", startedAt,
                "Route activated");
        // Then
        ArgumentCaptor<ControlPlaneAuditRecord> captor = ArgumentCaptor.forClass(ControlPlaneAuditRecord.class);
        verify(auditRecordRepository).save(captor.capture());
        ControlPlaneAuditRecord saved = captor.getValue();
        assertThat(saved.getCorrelationId()).isNull();
    }
}
