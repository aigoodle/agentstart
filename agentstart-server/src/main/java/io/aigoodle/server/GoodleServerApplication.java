package io.aigoodle.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.io.ClassPathResource;

/**
 * The standalone spring-agent-start server. Run this class to get a working REST +
 * SSE backend on {@code http://localhost:18090/agent-start/v1} without embedding any of the
 * modules into your own app.
 * <p>
 * All functional modules ship their own {@code @AutoConfiguration}, so just having
 * their jars on the classpath is enough — this class has no imports beyond {@code
 * @SpringBootApplication}. PostgreSQL is the default. Use {@code -Dagentstart.db=mysql}
 * at build time to include the MySQL store instead.
 */
@SpringBootApplication
public class GoodleServerApplication {

    public static void main(String[] args) {
        var application = new SpringApplication(GoodleServerApplication.class);
        // Only the standalone launcher selects a profile. Embedded hosts own their datasource.
        if (new ClassPathResource("db/mysql/agentstart.yml").exists()) {
            application.setAdditionalProfiles("mysql");
        }
        application.run(args);
    }
}
