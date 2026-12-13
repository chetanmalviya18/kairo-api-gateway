package in.kairo.demo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class DemoTargetsTest {

    private DemoTargetLauncher launcher;
    private HttpClient httpClient;

    @BeforeEach
    void setUp() throws Exception {
        launcher = new DemoTargetLauncher(0, 0, 0);
        launcher.start();
        httpClient = HttpClient.newHttpClient();
    }

    @AfterEach
    void tearDown() {
        if (launcher != null) {
            launcher.stop();
        }
    }

    @Test
    void catalogServer_echoesGatewayHeadersAndSupportsSlowEndpoint() throws Exception {
        int port = launcher.getCatalogServer().getPort();
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/catalog/items?page=2"))
                .header("X-Correlation-Id", "corr-demo-1")
                .header("X-Tenant-Id", "10")
                .header("X-Authenticated-Subject", "alice")
                .GET()
                .build();

        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"service\":\"demo-catalog\"");
        assertThat(res.body()).contains("\"x-correlation-id\":\"corr-demo-1\"");
        assertThat(res.body()).contains("\"x-tenant-id\":\"10\"");
        assertThat(res.body()).contains("\"x-authenticated-subject\":\"alice\"");

        HttpRequest slowReq = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/catalog/slow?delayMs=50"))
                .GET()
                .build();
        HttpResponse<String> slowRes = httpClient.send(slowReq, HttpResponse.BodyHandlers.ofString());
        assertThat(slowRes.statusCode()).isEqualTo(200);
        assertThat(slowRes.body()).contains("\"delayedMs\":50");
    }

    @Test
    void orderServer_incrementsOrderSequenceOnPost() throws Exception {
        int port = launcher.getOrderServer().getPort();
        HttpRequest post = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + "/orders"))
                .POST(HttpRequest.BodyPublishers.ofString("{\"sku\":\"SKU-1\"}"))
                .build();

        HttpResponse<String> first = httpClient.send(post, HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> second = httpClient.send(post, HttpResponse.BodyHandlers.ofString());

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(first.body()).contains("\"orderId\":\"ORD-0001\"");
        assertThat(second.statusCode()).isEqualTo(201);
        assertThat(second.body()).contains("\"orderId\":\"ORD-0002\"");
        assertThat(launcher.getOrderServer().getCreatedCount()).isEqualTo(2L);
    }

    @Test
    void jwksServer_servesJwkSetAndIssuesVerifiableRs256Jwt() throws Exception {
        int port = launcher.getJwksAuthServer().getPort();

        HttpResponse<String> jwks = httpClient.send(
                HttpRequest.newBuilder()
                        .uri(URI.create("http://127.0.0.1:" + port + "/.well-known/jwks.json"))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(jwks.statusCode()).isEqualTo(200);
        assertThat(jwks.body()).contains("\"kty\":\"RSA\"").contains("\"kid\":\"kairo-demo-rsa-1\"");

        HttpResponse<String> tokenResp = httpClient.send(
                HttpRequest.newBuilder()
                        .uri(URI.create("http://127.0.0.1:" + port + "/token?sub=alice&roles=BUYER,USER"))
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(tokenResp.statusCode()).isEqualTo(200);

        String jwt = launcher.getJwksAuthServer().issueToken(
                "alice", java.util.List.of("BUYER", "USER"), DemoJwksAuthServer.DEFAULT_ISSUER, 300);
        String[] parts = jwt.split("\\.");
        assertThat(parts).hasSize(3);

        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(launcher.getJwksAuthServer().getPublicKey());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
        assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
    }
}
