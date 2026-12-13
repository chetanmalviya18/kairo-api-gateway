package in.kairo.apigateway.analytics.service;

import in.kairo.apigateway.analytics.document.AccessEventDocument;
import in.kairo.apigateway.analytics.dto.AccessEventResponse;
import in.kairo.apigateway.analytics.dto.AnalyticsSummaryResponse;
import in.kairo.apigateway.analytics.dto.PagedResponse;
import in.kairo.apigateway.analytics.dto.RouteMetricsResponse;
import in.kairo.apigateway.analytics.repository.AccessEventRepository;
import in.kairo.apigateway.analytics.service.AnalyticsService.OutcomeCount;
import in.kairo.apigateway.analytics.service.AnalyticsService.RouteMetricsAccumulator;
import in.kairo.apigateway.analytics.service.AnalyticsService.SummaryAccumulator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnalyticsServiceTest {

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private AccessEventRepository accessEventRepository;

    private AnalyticsService analyticsService;

    @BeforeEach
    void setUp() {
        analyticsService = new AnalyticsService(mongoTemplate, accessEventRepository);
    }

    @Test
    @SuppressWarnings("unchecked")
    void getSummary_returnsZeroesWhenNoEventsMatch() {
        AggregationResults<SummaryAccumulator> emptySummary = mock(AggregationResults.class);
        when(emptySummary.getUniqueMappedResult()).thenReturn(null);
        AggregationResults<OutcomeCount> emptyOutcomes = mock(AggregationResults.class);
        when(emptyOutcomes.getMappedResults()).thenReturn(List.of());

        when(mongoTemplate.aggregate(any(Aggregation.class), eq("gateway_access_events"), eq(SummaryAccumulator.class)))
                .thenReturn(emptySummary);
        when(mongoTemplate.aggregate(any(Aggregation.class), eq("gateway_access_events"), eq(OutcomeCount.class)))
                .thenReturn(emptyOutcomes);

        AnalyticsSummaryResponse summary = analyticsService.getSummary(10L, null, null);

        assertThat(summary.getTotalRequests()).isZero();
        assertThat(summary.getAverageLatencyMs()).isZero();
        assertThat(summary.getOutcomeBreakdown()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void getSummary_aggregatesCountsLatencyAndOutcomes() {
        SummaryAccumulator acc = new SummaryAccumulator();
        acc.setTotalRequests(25L);
        acc.setAverageLatencyMs(18.456);
        acc.setMaxLatencyMs(210L);
        acc.setRateLimitViolations(3L);
        acc.setIdempotencyReplays(4L);

        OutcomeCount ok = new OutcomeCount();
        ok.setId("SUCCESS");
        ok.setCount(20L);
        OutcomeCount limited = new OutcomeCount();
        limited.setId("RATE_LIMIT_EXCEEDED");
        limited.setCount(3L);

        AggregationResults<SummaryAccumulator> summaryResults = mock(AggregationResults.class);
        when(summaryResults.getUniqueMappedResult()).thenReturn(acc);
        AggregationResults<OutcomeCount> outcomeResults = mock(AggregationResults.class);
        when(outcomeResults.getMappedResults()).thenReturn(List.of(ok, limited));

        when(mongoTemplate.aggregate(any(Aggregation.class), eq("gateway_access_events"), eq(SummaryAccumulator.class)))
                .thenReturn(summaryResults);
        when(mongoTemplate.aggregate(any(Aggregation.class), eq("gateway_access_events"), eq(OutcomeCount.class)))
                .thenReturn(outcomeResults);

        AnalyticsSummaryResponse summary = analyticsService.getSummary(10L, Instant.now().minusSeconds(3600), Instant.now());

        assertThat(summary.getTotalRequests()).isEqualTo(25L);
        assertThat(summary.getAverageLatencyMs()).isEqualTo(18.46);
        assertThat(summary.getMaxLatencyMs()).isEqualTo(210L);
        assertThat(summary.getRateLimitViolations()).isEqualTo(3L);
        assertThat(summary.getIdempotencyReplays()).isEqualTo(4L);
        assertThat(summary.getOutcomeBreakdown()).containsEntry("SUCCESS", 20L).containsEntry("RATE_LIMIT_EXCEEDED", 3L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void getRouteMetrics_returnsPaginatedMetrics() {
        RouteMetricsAccumulator routeAcc = new RouteMetricsAccumulator();
        routeAcc.setRouteId("orders-route");
        routeAcc.setOrganizationId(10L);
        routeAcc.setTotalRequests(12L);
        routeAcc.setAverageLatencyMs(42.129);
        routeAcc.setMaxLatencyMs(150L);
        routeAcc.setErrorCount(2L);
        routeAcc.setRateLimitViolations(1L);
        routeAcc.setIdempotencyReplays(3L);

        AggregationResults<RouteMetricsAccumulator> results = mock(AggregationResults.class);
        when(results.getMappedResults()).thenReturn(List.of(routeAcc));

        when(mongoTemplate.aggregate(any(Aggregation.class), eq("gateway_access_events"), eq(RouteMetricsAccumulator.class)))
                .thenReturn(results);

        PagedResponse<RouteMetricsResponse> page = analyticsService.getRouteMetrics(10L, null, null, "latency", 0, 10);

        assertThat(page.getTotalElements()).isEqualTo(1L);
        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).getRouteId()).isEqualTo("orders-route");
        assertThat(page.getContent().get(0).getAverageLatencyMs()).isEqualTo(42.13);
    }

    @Test
    void getEvents_returnsPagedEvents() {
        AccessEventDocument doc = new AccessEventDocument(
                "mongo-1", "evt-1", "corr-1", 10L, "orders-route",
                "POST", "/kairo/orders", 201, "SUCCESS", 15L, false, false, Instant.now());

        when(mongoTemplate.count(any(Query.class), eq(AccessEventDocument.class))).thenReturn(1L);
        when(mongoTemplate.find(any(Query.class), eq(AccessEventDocument.class))).thenReturn(List.of(doc));

        PagedResponse<AccessEventResponse> page = analyticsService.getEvents(10L, "orders-route", "SUCCESS", null, null, 0, 20);

        assertThat(page.getTotalElements()).isEqualTo(1L);
        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).getEventId()).isEqualTo("evt-1");
    }

    @Test
    void getTrace_scopesByOrganizationIdWhenProvided() {
        AccessEventDocument doc = new AccessEventDocument(
                "mongo-1", "evt-1", "corr-99", 10L, "orders-route",
                "GET", "/kairo/orders", 200, "SUCCESS", 8L, false, false, Instant.now());
        when(accessEventRepository.findByOrganizationIdAndCorrelationIdOrderByOccurredAtDesc(
                eq(10L), eq("corr-99"), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(doc), PageRequest.of(0, 20), 1));

        PagedResponse<AccessEventResponse> page = analyticsService.getTrace(10L, " corr-99 ", 0, 20);

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).getCorrelationId()).isEqualTo("corr-99");
        verify(accessEventRepository).findByOrganizationIdAndCorrelationIdOrderByOccurredAtDesc(
                eq(10L), eq("corr-99"), any(PageRequest.class));
    }

    @Test
    void getTrace_rejectsBlankCorrelationId() {
        assertThatThrownBy(() -> analyticsService.getTrace(null, "  ", 0, 20))
                .isInstanceOf(ResponseStatusException.class);
    }
}
