package app.goldexpay;

import org.springframework.boot.SpringApplication;

/**
 * Runs GoldeXpay on your own machine with nothing to set up:
 *
 * <pre>
 *   ./mvnw spring-boot:test-run
 * </pre>
 *
 * It starts a throwaway PostgreSQL alongside the service, so every run begins
 * with empty books. Open http://localhost:8080 for the control screen.
 */
public class DevServer {

    public static void main(String[] args) {
        SpringApplication.from(GoldeXpayApplication::main).with(TestDatabase.class).run(args);
    }
}
