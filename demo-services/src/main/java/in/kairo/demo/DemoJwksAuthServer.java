package in.kairo.demo;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DemoJwksAuthServer {

    public static final String KEY_ID = "kairo-demo-rsa-1";
    public static final String DEFAULT_ISSUER = "https://demo-auth.kairo.local";

    private final HttpServer server;
    private final KeyPair keyPair;

    public DemoJwksAuthServer(int port) throws IOException, GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        this.keyPair = generator.generateKeyPair();

        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        this.server.createContext("/.well-known/jwks.json", this::handleJwks);
        this.server.createContext("/token", this::handleToken);
        this.server.createContext("/health", exchange ->
                JsonSupport.sendJson(exchange, 200, JsonSupport.mapToJson(Map.of("service", "demo-jwks-auth", "status", "UP"))));
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    public RSAPublicKey getPublicKey() {
        return (RSAPublicKey) keyPair.getPublic();
    }

    public String issueToken(String subject, List<String> roles, String issuer, long ttlSeconds)
            throws GeneralSecurityException {
        Instant now = Instant.now();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        header.put("kid", KEY_ID);

        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", subject);
        claims.put("iss", issuer);
        claims.put("roles", roles);
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plusSeconds(Math.max(10L, ttlSeconds)).getEpochSecond());

        Base64.Encoder urlEncoder = Base64.getUrlEncoder().withoutPadding();
        String encodedHeader = urlEncoder.encodeToString(JsonSupport.mapToJson(header).getBytes(StandardCharsets.UTF_8));
        String encodedPayload = urlEncoder.encodeToString(JsonSupport.mapToJson(claims).getBytes(StandardCharsets.UTF_8));
        String signingInput = encodedHeader + "." + encodedPayload;

        Signature signature = Signature.getInstance("SHA256withRSA");
        PrivateKey privateKey = keyPair.getPrivate();
        signature.initSign(privateKey);
        signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
        String encodedSig = urlEncoder.encodeToString(signature.sign());
        return signingInput + "." + encodedSig;
    }

    private void handleJwks(HttpExchange exchange) throws IOException {
        RSAPublicKey pub = getPublicKey();
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "RSA");
        jwk.put("use", "sig");
        jwk.put("alg", "RS256");
        jwk.put("kid", KEY_ID);
        jwk.put("n", toBase64UrlUnsigned(pub.getModulus()));
        jwk.put("e", toBase64UrlUnsigned(pub.getPublicExponent()));

        JsonSupport.sendJson(exchange, 200, JsonSupport.mapToJson(Map.of("keys", List.of(jwk))));
    }

    private void handleToken(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            JsonSupport.sendJson(exchange, 405, JsonSupport.mapToJson(Map.of("error", "Use POST /token")));
            return;
        }
        Map<String, String> query = JsonSupport.parseQuery(exchange.getRequestURI().getRawQuery());
        String sub = query.getOrDefault("sub", "demo-user");
        String issuer = query.getOrDefault("iss", DEFAULT_ISSUER);
        String rolesRaw = query.getOrDefault("roles", "USER");
        long ttl = Long.parseLong(query.getOrDefault("ttlSeconds", "3600"));
        List<String> roles = Arrays.stream(rolesRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        try {
            String jwt = issueToken(sub, roles, issuer, ttl);
            JsonSupport.sendJson(exchange, 200, JsonSupport.mapToJson(Map.of(
                    "token", jwt,
                    "issuer", issuer,
                    "subject", sub,
                    "roles", roles,
                    "jwksUrl", "http://127.0.0.1:" + getPort() + "/.well-known/jwks.json"
            )));
        } catch (GeneralSecurityException ex) {
            JsonSupport.sendJson(exchange, 500, JsonSupport.mapToJson(Map.of("error", ex.getMessage())));
        }
    }

    private String toBase64UrlUnsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
