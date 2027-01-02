package cart.service.client;

import cart.service.client.dto.MenuItemSnapshot;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

public interface MenuServiceClient {

    Map<UUID, MenuItemSnapshot> lookupItems(Collection<UUID> itemIds);
}
