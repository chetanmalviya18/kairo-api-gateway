package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.CompiledRoute;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import org.springframework.stereotype.Service;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class RouteRegistry {

    private final PathPatternParser parser  = new PathPatternParser();

    private final AtomicReference<List<CompiledRoute>> routes =
            new AtomicReference<>(Collections.emptyList());

    public void replaceAll(List<GatewayRoute> gatewayRoutes) {
        List<CompiledRoute> compiledRoutes = new ArrayList<>();

        if(gatewayRoutes != null){
            for (GatewayRoute route : gatewayRoutes) {
                PathPattern pathPattern = parser.parse(route.getPathPattern());

                compiledRoutes.add(new CompiledRoute(route, pathPattern,
                        sourcePrefix(route.getPathPattern())));
            }
        }

        Collections.sort(compiledRoutes, new Comparator<CompiledRoute>() {
            @Override
            public int compare(CompiledRoute first, CompiledRoute second) {
                return PathPattern.SPECIFICITY_COMPARATOR.compare(
                        first.getPathPattern(), second.getPathPattern()
                );
            }
        });

        routes.set(Collections.unmodifiableList(compiledRoutes));
    }

    private String  sourcePrefix(String sourcePathPrefix) {
        if(sourcePathPrefix.endsWith("/**")) {
            return sourcePathPrefix.substring(0, sourcePathPrefix.length() - 3);
        }
        return sourcePathPrefix;
    }


}
