ALTER TABLE organizations
    ADD COLUMN jwks_url VARCHAR(1000),
    ADD COLUMN jwt_issuer VARCHAR(500),
    ADD COLUMN jwt_public_key TEXT,
    ADD COLUMN jwt_secret VARCHAR(500);

ALTER TABLE api_routes
    ADD COLUMN auth_required BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE route_allowed_roles (
    route_pk BIGINT NOT NULL,
    role_name VARCHAR(100) NOT NULL,
    CONSTRAINT pk_route_allowed_roles PRIMARY KEY (route_pk, role_name),
    CONSTRAINT fk_route_allowed_roles_route FOREIGN KEY (route_pk) REFERENCES api_routes (id) ON DELETE CASCADE
);
