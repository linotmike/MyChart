# Swagger / OpenAPI for MyChart

This project uses springdoc-openapi to provide OpenAPI docs and the Swagger UI.

Where to access
- Swagger routes are currently denied by the security filter chain while
  clinical authorization is being implemented. Login does not grant access.
  Do not disable security to expose the documentation or prototype APIs.
- Once a future authorization milestone explicitly permits documentation access,
  the configured Swagger UI routes are:
  - http://localhost:8080/swagger-ui.html
  - or http://localhost:8080/swagger-ui/index.html

Notes
- The `springdoc-openapi-starter-webmvc-ui` dependency is already added to `pom.xml`.
- An `OpenApiConfig` class is provided under `com.MyChart.config` that sets API metadata.

If you want the Swagger UI disabled in production, set `springdoc.api-docs.enabled=false` and `springdoc.swagger-ui.enabled=false` in the respective `application-*.yml` profiles.

