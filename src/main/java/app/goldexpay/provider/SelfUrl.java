package app.goldexpay.provider;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Works out the address this service is reachable at. */
@Component
public class SelfUrl {

    private final String publicUrl;
    private final Environment environment;

    public SelfUrl(@Value("${goldexpay.public-url:}") String publicUrl, Environment environment) {
        this.publicUrl = publicUrl == null ? "" : publicUrl.trim().replaceAll("/+$", "");
        this.environment = environment;
    }

    public String base() {
        if (!publicUrl.isEmpty()) {
            return publicUrl;
        }
        // "local.server.port" is the port actually bound, which matters when the port is chosen at random.
        String port = environment.getProperty("local.server.port", environment.getProperty("server.port", "8080"));
        return "http://localhost:" + port;
    }

    public String webhook() {
        return base() + "/api/webhooks/mobile-money";
    }
}
