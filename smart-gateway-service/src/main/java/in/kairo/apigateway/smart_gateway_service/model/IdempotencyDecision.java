package in.kairo.apigateway.smart_gateway_service.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.ResponseEntity;

@Getter
@AllArgsConstructor
public class IdempotencyDecision {

    private final boolean enabled;
    private final boolean replayed;
    private final String redisKey;
    private final String requestHash;
    private final ResponseEntity<byte[]> replayedResponse;

    public static IdempotencyDecision disabled() {
        return new IdempotencyDecision(false, false, null, null, null);
    }

    public static IdempotencyDecision acquired(String redisKey, String requestHash) {
        return new IdempotencyDecision(true, false, redisKey, requestHash, null);
    }

    public static IdempotencyDecision replay(String redisKey, String requestHash, ResponseEntity<byte[]> replayedResponse) {
        return new IdempotencyDecision(true, true, redisKey, requestHash, replayedResponse);
    }
}
