package app.goldexpay.api;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The heading of the generated API documentation at /swagger-ui.html. */
@Configuration
public class ApiDocs {

    @Bean
    OpenAPI goldeXpayApi() {
        return new OpenAPI().info(new Info()
                .title("GoldeXpay API")
                .version("0.1.0")
                .description("A payments service with a double-entry ledger. Amounts are whole ngwee: 150000 is K1,500.00."));
    }
}
