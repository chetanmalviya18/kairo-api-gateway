package in.kairo.apigateway.analytics.service;

import in.kairo.apigateway.analytics.document.AccessEventDocument;
import in.kairo.apigateway.analytics.dto.AccessEventResponse;
import in.kairo.apigateway.analytics.dto.AnalyticsSummaryResponse;
import in.kairo.apigateway.analytics.dto.PagedResponse;
import in.kairo.apigateway.analytics.dto.RouteMetricsResponse;
import in.kairo.apigateway.analytics.repository.AccessEventRepository;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.aggregation.ConditionalOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.data.mongodb.core.aggregation.Aggregation.group;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.limit;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.match;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.newAggregation;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.project;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.skip;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.sort;

@Service
public class AnalyticsService {

    private static final String COLLECTION = "gateway_access_events";
    private static final int MAX_PAGE_SIZE = 100;

    private final MongoTemplate mongoTemplate;
    private final AccessEventRepository accessEventRepository;

    public AnalyticsService(MongoTemplate mongoTemplate, AccessEventRepository accessEventRepository) {
        this.mongoTemplate = mongoTemplate;
        this.accessEventRepository = accessEventRepository;
    }

    public AnalyticsSummaryResponse getSummary(Long organizationId, Instant from, Instant to) {
        Criteria criteria = buildFilterCriteria(organizationId, null, null, from, to);

        Aggregation summaryAgg = newAggregation(
                match(criteria),
                group()
                        .count().as("totalRequests")
                        .avg("durationMs").as("averageLatencyMs")
                        .max("durationMs").as("maxLatencyMs")
                        .sum(ConditionalOperators.when(Criteria.where("rateLimitExceeded").is(true)).then(1).otherwise(0))
                        .as("rateLimitViolations")
                        .sum(ConditionalOperators.when(Criteria.where("idempotencyReplayed").is(true)).then(1).otherwise(0))
                        .as("idempotencyReplays")
        );

        SummaryAccumulator summary = mongoTemplate
                .aggregate(summaryAgg, COLLECTION, SummaryAccumulator.class)
                .getUniqueMappedResult();

        Aggregation outcomesAgg = newAggregation(
                match(criteria),
                group("outcome").count().as("count")
        );
        AggregationResults<OutcomeCount> outcomesResults =
                mongoTemplate.aggregate(outcomesAgg, COLLECTION, OutcomeCount.class);

        Map<String, Long> outcomeBreakdown = new LinkedHashMap<>();
        if (outcomesResults != null) {
            for (OutcomeCount item : outcomesResults.getMappedResults()) {
                if (item.getId() != null) {
                    outcomeBreakdown.put(item.getId(), item.getCount());
                }
            }
        }

        if (summary == null) {
            return new AnalyticsSummaryResponse(0L, 0.0, 0L, 0L, 0L, outcomeBreakdown);
        }
        return new AnalyticsSummaryResponse(
                summary.getTotalRequests(),
                roundTwoDecimals(summary.getAverageLatencyMs()),
                summary.getMaxLatencyMs(),
                summary.getRateLimitViolations(),
                summary.getIdempotencyReplays(),
                outcomeBreakdown
        );
    }

    public PagedResponse<RouteMetricsResponse> getRouteMetrics(
            Long organizationId,
            Instant from,
            Instant to,
            String sortBy,
            int page,
            int size) {
        Pageable pageable = boundedPageable(page, size);
        Criteria criteria = buildFilterCriteria(organizationId, null, null, from, to);
        criteria.and("routeId").ne(null);

        Aggregation countAgg = newAggregation(
                match(criteria),
                group("routeId", "organizationId")
        );
        List<RouteMetricsAccumulator> allRouteKeys = mongoTemplate
                .aggregate(countAgg, COLLECTION, RouteMetricsAccumulator.class)
                .getMappedResults();
        long total = allRouteKeys.size();

        String sortField = resolveRouteSortField(sortBy);
        Aggregation metricsAgg = newAggregation(
                match(criteria),
                group("routeId", "organizationId")
                        .count().as("totalRequests")
                        .avg("durationMs").as("averageLatencyMs")
                        .max("durationMs").as("maxLatencyMs")
                        .sum(ConditionalOperators.when(Criteria.where("statusCode").gte(400)).then(1).otherwise(0))
                        .as("errorCount")
                        .sum(ConditionalOperators.when(Criteria.where("rateLimitExceeded").is(true)).then(1).otherwise(0))
                        .as("rateLimitViolations")
                        .sum(ConditionalOperators.when(Criteria.where("idempotencyReplayed").is(true)).then(1).otherwise(0))
                        .as("idempotencyReplays"),
                project("totalRequests", "averageLatencyMs", "maxLatencyMs",
                        "errorCount", "rateLimitViolations", "idempotencyReplays")
                        .and("_id.routeId").as("routeId")
                        .and("_id.organizationId").as("organizationId"),
                sort(Sort.Direction.DESC, sortField, "totalRequests"),
                skip((long) pageable.getPageNumber() * pageable.getPageSize()),
                limit(pageable.getPageSize())
        );

        List<RouteMetricsResponse> content = mongoTemplate
                .aggregate(metricsAgg, COLLECTION, RouteMetricsAccumulator.class)
                .getMappedResults()
                .stream()
                .map(acc -> new RouteMetricsResponse(
                        acc.getRouteId(),
                        acc.getOrganizationId(),
                        acc.getTotalRequests(),
                        roundTwoDecimals(acc.getAverageLatencyMs()),
                        acc.getMaxLatencyMs(),
                        acc.getErrorCount(),
                        acc.getRateLimitViolations(),
                        acc.getIdempotencyReplays()
                ))
                .toList();

        return PagedResponse.from(new PageImpl<>(content, pageable, total));
    }

    public PagedResponse<AccessEventResponse> getEvents(
            Long organizationId,
            String routeId,
            String outcome,
            Instant from,
            Instant to,
            int page,
            int size) {
        Pageable pageable = PageRequest.of(
                Math.max(0, page),
                Math.min(MAX_PAGE_SIZE, Math.max(1, size)),
                Sort.by(Sort.Direction.DESC, "occurredAt")
        );
        Criteria criteria = buildFilterCriteria(organizationId, routeId, outcome, from, to);
        Query query = new Query(criteria).with(pageable);

        long total = mongoTemplate.count(Query.of(query).limit(-1).skip(-1), AccessEventDocument.class);
        List<AccessEventResponse> content = mongoTemplate.find(query, AccessEventDocument.class)
                .stream()
                .map(AccessEventResponse::from)
                .toList();

        return PagedResponse.from(new PageImpl<>(content, pageable, total));
    }

    public PagedResponse<AccessEventResponse> getTrace(
            Long organizationId,
            String correlationId,
            int page,
            int size) {
        if (!StringUtils.hasText(correlationId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "correlationId must not be blank");
        }
        Pageable pageable = boundedPageable(page, size);
        Page<AccessEventDocument> results = organizationId != null
                ? accessEventRepository.findByOrganizationIdAndCorrelationIdOrderByOccurredAtDesc(
                        organizationId, correlationId.trim(), pageable)
                : accessEventRepository.findByCorrelationIdOrderByOccurredAtDesc(
                        correlationId.trim(), pageable);

        return PagedResponse.from(results.map(AccessEventResponse::from));
    }

    private Criteria buildFilterCriteria(
            Long organizationId,
            String routeId,
            String outcome,
            Instant from,
            Instant to) {
        List<Criteria> filters = new ArrayList<>();
        if (organizationId != null) {
            filters.add(Criteria.where("organizationId").is(organizationId));
        }
        if (StringUtils.hasText(routeId)) {
            filters.add(Criteria.where("routeId").is(routeId.trim()));
        }
        if (StringUtils.hasText(outcome)) {
            filters.add(Criteria.where("outcome").is(outcome.trim().toUpperCase()));
        }
        if (from != null && to != null) {
            filters.add(Criteria.where("occurredAt").gte(from).lte(to));
        } else if (from != null) {
            filters.add(Criteria.where("occurredAt").gte(from));
        } else if (to != null) {
            filters.add(Criteria.where("occurredAt").lte(to));
        }
        if (filters.isEmpty()) {
            return new Criteria();
        }
        return new Criteria().andOperator(filters);
    }

    private Pageable boundedPageable(int page, int size) {
        return PageRequest.of(Math.max(0, page), Math.min(MAX_PAGE_SIZE, Math.max(1, size)));
    }

    private String resolveRouteSortField(String sortBy) {
        if (!StringUtils.hasText(sortBy)) {
            return "averageLatencyMs";
        }
        return switch (sortBy.trim().toLowerCase()) {
            case "requests" -> "totalRequests";
            case "errors" -> "errorCount";
            case "ratelimits", "rate_limits" -> "rateLimitViolations";
            default -> "averageLatencyMs";
        };
    }

    private double roundTwoDecimals(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    @Getter
    @Setter
    public static class SummaryAccumulator {
        private long totalRequests;
        private double averageLatencyMs;
        private long maxLatencyMs;
        private long rateLimitViolations;
        private long idempotencyReplays;
    }

    @Getter
    @Setter
    public static class OutcomeCount {
        private String id;
        private long count;
    }

    @Getter
    @Setter
    public static class RouteMetricsAccumulator {
        private String routeId;
        private Long organizationId;
        private long totalRequests;
        private double averageLatencyMs;
        private long maxLatencyMs;
        private long errorCount;
        private long rateLimitViolations;
        private long idempotencyReplays;
    }
}
