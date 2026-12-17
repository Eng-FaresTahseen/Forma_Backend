package com.ft.forma;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Smoke-test Spring wiring against an isolated in-memory database.
 *
 * This test intentionally must not depend on DATABASE_URL, a local .env file,
 * network access, or the production PostgreSQL database. PostgreSQL-specific
 * repository SQL is covered separately by focused tests/integration checks.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:forma_context;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.sql.init.mode=never"
})
class FormaApplicationTests {

    @Test
    void contextLoads() {
    }

}
