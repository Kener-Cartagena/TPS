package io.github.kenercartagena.tps;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Starts a real PostgreSQL container for tests and wires it into Spring via
 * {@link ServiceConnection}, so tests never depend on a locally installed database.
 *
 * <p>The image version must stay aligned with {@code docker-compose.yml}.
 *
 * <p>The container is a bean, so each Spring test context gets its own database. Spring
 * caches contexts and reuses one for every test class configured the same way: an
 * integration test uses exactly
 * <pre>{@code
 * @SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
 * @AutoConfigureRestTestClient
 * @Import(TestcontainersConfiguration.class)
 * }</pre>
 * and shares the one context (and database) of all the others. Anything else (other
 * properties, a {@code @MockitoSpyBean}, another imported configuration) starts a new
 * context and a new database: do it only when the test needs it, and say why
 * (docs/testing.md, "Spring contexts").
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:18-alpine");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
    }
}
