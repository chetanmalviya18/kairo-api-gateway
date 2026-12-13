package in.kairo.apigateway.analytics.repository;

import in.kairo.apigateway.analytics.document.AccessEventDocument;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface AccessEventRepository extends MongoRepository<AccessEventDocument, String> {

    Page<AccessEventDocument> findByCorrelationIdOrderByOccurredAtDesc(String correlationId, Pageable pageable);

    Page<AccessEventDocument> findByOrganizationIdAndCorrelationIdOrderByOccurredAtDesc(
            Long organizationId, String correlationId, Pageable pageable);

    Page<AccessEventDocument> findByOrderByOccurredAtDesc(Pageable pageable);

    Page<AccessEventDocument> findByOrganizationIdOrderByOccurredAtDesc(Long organizationId, Pageable pageable);
}
