package in.kairo.apigateway.management.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Entity
@Table(name = "api_routes")
@Getter
@Setter
@NoArgsConstructor
public class ApiRoute {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    private String routeId;
    private String name;
    private String pathPattern;
    private String targetBaseUrl;
    private String targetPathPrefix;
    private Integer requestPerMinute;
    private Integer responseTimeoutMs;
    private boolean idempotencyEnabled;
    private boolean authRequired;
    private boolean active;
    private Long configurationVersion;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "route_allowed_methods", joinColumns = @JoinColumn(name = "route_pk"))
    @Column(name = "http_method")
    private Set<String> allowedMethods = new HashSet<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "route_allowed_roles", joinColumns = @JoinColumn(name = "route_pk"))
    @Column(name = "role_name")
    private Set<String> allowedRoles = new HashSet<>();

    @OneToMany(mappedBy = "apiRoute", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RouteHeaderRule> routeHeaderRules = new ArrayList<RouteHeaderRule>();
}
