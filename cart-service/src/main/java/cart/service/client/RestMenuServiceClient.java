package cart.service.client;

import cart.service.client.dto.MenuItemSnapshot;
import cart.service.config.AppProperties;
import cart.service.exception.UpstreamServiceException;
import lombok.RequiredArgsConstructor;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class RestMenuServiceClient implements MenuServiceClient {

    private static final ParameterizedTypeReference<List<MenuItemSnapshot>> LIST_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient menuServiceRestClient;
    private final AppProperties appProperties;

    @Override
    public Map<UUID, MenuItemSnapshot> lookupItems(Collection<UUID> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            List<MenuItemSnapshot> items = menuServiceRestClient.post()
                    .uri(appProperties.getMenuService().getLookupPath())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new LookupRequest(List.copyOf(itemIds)))
                    .retrieve()
                    .body(LIST_TYPE);
            if (items == null) {
                throw new UpstreamServiceException("MenuService returned an empty lookup response", null);
            }
            return items.stream()
                    .collect(Collectors.toMap(MenuItemSnapshot::itemId, Function.identity(), (a, b) -> a));
        } catch (RestClientException ex) {
            throw new UpstreamServiceException("Unable to reach MenuService for item validation", ex);
        }
    }

    private record LookupRequest(List<UUID> itemIds) {
    }
}
