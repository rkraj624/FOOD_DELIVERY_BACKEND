package delivery.service.websocket;

import delivery.service.entity.Delivery;
import delivery.service.entity.Driver;
import delivery.service.repository.DeliveryRepository;
import delivery.service.repository.DriverRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

@Component
@RequiredArgsConstructor
public class OrderTrackingWebSocketHandler extends TextWebSocketHandler {

    private final DeliveryRepository deliveryRepository;
    private final DriverRepository driverRepository;
    private final Map<String, Set<WebSocketSession>> sessionsByOrder = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        String orderIdText = extractOrderId(session);
        if (orderIdText == null) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }
        if (!isAuthorized(session, orderIdText)) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        sessionsByOrder.computeIfAbsent(orderIdText, k -> new CopyOnWriteArraySet<>()).add(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String orderId = extractOrderId(session);
        if (orderId != null) {
            Set<WebSocketSession> sessions = sessionsByOrder.get(orderId);
            if (sessions != null) {
                sessions.remove(session);
                if (sessions.isEmpty()) {
                    sessionsByOrder.remove(orderId);
                }
            }
        }
    }

    public void broadcast(String orderId, String jsonPayload) {
        Set<WebSocketSession> sessions = sessionsByOrder.get(orderId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        TextMessage message = new TextMessage(jsonPayload);
        for (WebSocketSession session : sessions) {
            if (session.isOpen()) {
                try {
                    session.sendMessage(message);
                } catch (IOException ignored) {
                    // closed concurrently
                }
            }
        }
    }

    private boolean isAuthorized(WebSocketSession session, String orderIdText) {
        if (!(session.getPrincipal() instanceof JwtAuthenticationToken jwtAuth)) {
            return false;
        }
        List<String> roles = jwtAuth.getToken().getClaimAsStringList("roles");
        if (roles != null && roles.contains("ADMIN")) {
            return true;
        }
        String rawUserId = jwtAuth.getToken().getClaimAsString("userId");
        if (rawUserId == null || rawUserId.isBlank()) {
            rawUserId = jwtAuth.getName();
        }
        UUID callerId;
        UUID orderId;
        try {
            callerId = UUID.fromString(rawUserId.trim());
            orderId = UUID.fromString(orderIdText);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        Delivery delivery = deliveryRepository.findByOrderId(orderId).orElse(null);
        if (delivery == null) {
            return false;
        }
        if (callerId.equals(delivery.getUserId())) {
            return true;
        }
        if (delivery.getDriverId() != null) {
            Driver driver = driverRepository.findById(delivery.getDriverId()).orElse(null);
            return driver != null && callerId.equals(driver.getUserId());
        }
        return false;
    }

    private String extractOrderId(WebSocketSession session) {
        if (session.getUri() == null) {
            return null;
        }
        String[] parts = session.getUri().getPath().split("/");
        // /v1/orders/{orderId}/track
        if (parts.length >= 4) {
            return parts[3];
        }
        return null;
    }
}
