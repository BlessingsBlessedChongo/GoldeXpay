package app.goldexpay.provider;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Talks to the mobile money network over HTTP, the way a real integration would.
 * The network on the other end is the simulator in this same application.
 */
@Component
public class HttpMobileMoneyProvider implements MobileMoneyProvider {

    private final SelfUrl selfUrl;
    private final RestClient http;

    public HttpMobileMoneyProvider(SelfUrl selfUrl) {
        this.selfUrl = selfUrl;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    private String url(String path) {
        return selfUrl.base() + "/simulator" + path;
    }

    @Override
    public Accepted requestCollection(CollectionRequest request) {
        try {
            return http.post().uri(url("/collections")).body(request).retrieve().body(Accepted.class);
        } catch (RestClientResponseException answered) {
            throw new ProviderRefusedException("The network refused the request (HTTP " + answered.getStatusCode().value() + ").");
        } catch (ResourceAccessException silent) {
            throw new ProviderUnreachableException("The network did not answer.", silent);
        }
    }

    @Override
    public Optional<ProviderCollection> find(String externalId) {
        try {
            return Optional.ofNullable(
                    http.get().uri(url("/collections/{id}"), externalId).retrieve().body(ProviderCollection.class));
        } catch (HttpClientErrorException.NotFound unknown) {
            return Optional.empty();
        } catch (RestClientResponseException | ResourceAccessException failed) {
            throw new ProviderUnreachableException("The network could not be asked.", failed);
        }
    }

    @Override
    public List<ProviderCollection> all() {
        try {
            ProviderCollection[] found = http.get().uri(url("/collections")).retrieve().body(ProviderCollection[].class);
            return found == null ? List.of() : Arrays.asList(found);
        } catch (RestClientResponseException | ResourceAccessException failed) {
            throw new ProviderUnreachableException("The network could not be asked.", failed);
        }
    }
}
