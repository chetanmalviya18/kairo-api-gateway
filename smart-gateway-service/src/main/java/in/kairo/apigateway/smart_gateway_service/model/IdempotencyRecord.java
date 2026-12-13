package in.kairo.apigateway.smart_gateway_service.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class IdempotencyRecord {

    private String state;
    private String requestHash;
    private int status;
    private Map<String, List<String>> headers;
    private String bodyBase64;
}
