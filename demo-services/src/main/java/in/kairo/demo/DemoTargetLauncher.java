package in.kairo.demo;

import java.io.IOException;
import java.security.GeneralSecurityException;

public final class DemoTargetLauncher {

    private final CatalogTargetServer catalogServer;
    private final OrderTargetServer orderServer;
    private final DemoJwksAuthServer jwksAuthServer;

    public DemoTargetLauncher(int catalogPort, int orderPort, int jwksPort)
            throws IOException, GeneralSecurityException {
        this.catalogServer = new CatalogTargetServer(catalogPort);
        this.orderServer = new OrderTargetServer(orderPort);
        this.jwksAuthServer = new DemoJwksAuthServer(jwksPort);
    }

    public void start() {
        catalogServer.start();
        orderServer.start();
        jwksAuthServer.start();
    }

    public void stop() {
        catalogServer.stop();
        orderServer.stop();
        jwksAuthServer.stop();
    }

    public CatalogTargetServer getCatalogServer() {
        return catalogServer;
    }

    public OrderTargetServer getOrderServer() {
        return orderServer;
    }

    public DemoJwksAuthServer getJwksAuthServer() {
        return jwksAuthServer;
    }

    public static void main(String[] args) throws Exception {
        int catalogPort = Integer.parseInt(System.getProperty("demo.catalog.port",
                System.getenv().getOrDefault("DEMO_CATALOG_PORT", "8085")));
        int orderPort = Integer.parseInt(System.getProperty("demo.order.port",
                System.getenv().getOrDefault("DEMO_ORDER_PORT", "8086")));
        int jwksPort = Integer.parseInt(System.getProperty("demo.jwks.port",
                System.getenv().getOrDefault("DEMO_JWKS_PORT", "8087")));

        DemoTargetLauncher launcher = new DemoTargetLauncher(catalogPort, orderPort, jwksPort);
        Runtime.getRuntime().addShutdownHook(new Thread(launcher::stop));
        launcher.start();

        System.out.printf(
                "Kairo Demo Targets (TESTING ONLY) started:%n" +
                        "  - Catalog : http://127.0.0.1:%d/catalog/items%n" +
                        "  - Orders  : http://127.0.0.1:%d/orders%n" +
                        "  - JWKS    : http://127.0.0.1:%d/.well-known/jwks.json%n",
                launcher.getCatalogServer().getPort(),
                launcher.getOrderServer().getPort(),
                launcher.getJwksAuthServer().getPort()
        );
    }
}
