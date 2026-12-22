package vn.telehealth.signaling;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Passes WebRTC offers, answers and candidates between the two people of a confirmed appointment.
 * Rooms live in memory: there is one instance of this service.
 */
@Component
class SignalingHandler extends TextWebSocketHandler {

    record Appointment(String patientId, String doctorId, String status, OffsetDateTime startAt,
            OffsetDateTime endAt) {}

    private record Member(String room, String userId, WebSocketSession session) {}

    private static final Logger log = LoggerFactory.getLogger(SignalingHandler.class);
    private static final Set<String> RELAYED = Set.of("offer", "answer", "ice");

    private final Map<String, Map<String, Member>> rooms = new ConcurrentHashMap<>();
    private final Map<String, Member> members = new ConcurrentHashMap<>();
    private final JwtDecoder decoder;
    private final Turn turn;
    private final ObjectMapper json;
    private final TaskScheduler scheduler;
    private final RestClient appointments;
    private final Duration joinEarly;
    private final Duration authTimeout;

    SignalingHandler(JwtDecoder decoder, Turn turn, ObjectMapper json, TaskScheduler scheduler,
            RestClient.Builder rest, @Value("${app.appointment-uri}") String appointmentUri,
            @Value("${app.join-early}") Duration joinEarly, @Value("${app.auth-timeout}") Duration authTimeout) {
        this.decoder = decoder;
        this.turn = turn;
        this.json = json;
        this.scheduler = scheduler;
        this.appointments = rest.baseUrl(appointmentUri).build();
        this.joinEarly = joinEarly;
        this.authTimeout = authTimeout;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        scheduler.schedule(() -> {
            if (!members.containsKey(session.getId())) close(session, CloseStatus.POLICY_VIOLATION);
        }, Instant.now().plus(authTimeout));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        try {
            var body = json.readTree(message.getPayload());
            var type = body.path("type").asString("");
            var member = members.get(session.getId());
            if (member == null) {
                if (type.equals("auth")) join(session, body);
                else close(session, CloseStatus.POLICY_VIOLATION);
            } else if (type.equals("ping")) {
                send(member.session(), Map.of("type", "pong"));
            } else if (RELAYED.contains(type)) {
                peersOf(member).forEach(peer -> send(peer.session(),
                        Map.of("type", type, "payload", body.path("payload"))));
            }
        } catch (RuntimeException e) {
            // Never log the message: it can carry a token.
            log.info("Refused a signaling message: {}", e.getClass().getSimpleName());
            close(session, CloseStatus.POLICY_VIOLATION);
        }
    }

    private void join(WebSocketSession raw, JsonNode body) {
        var token = body.path("token").asString("");
        var userId = decoder.decode(token).getSubject();
        var appointmentId = UUID.fromString(body.path("appointmentId").asString(""));
        // Asked with the caller's own token, so appointment-service applies its rules too.
        var appointment = appointments.get().uri("/api/appointments/{id}", appointmentId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve().body(Appointment.class);
        var now = OffsetDateTime.now();
        var participant = userId.equals(appointment.patientId()) || userId.equals(appointment.doctorId());
        var open = now.isAfter(appointment.startAt().minus(joinEarly))
                && now.isBefore(appointment.endAt().plusMinutes(30));
        if (!participant || !appointment.status().equals("CONFIRMED") || !open) {
            close(raw, CloseStatus.POLICY_VIOLATION);
            return;
        }
        var session = new ConcurrentWebSocketSessionDecorator(raw, 5000, 256 * 1024);
        var member = new Member(appointmentId.toString(), userId, session);
        // compute() holds the room while it changes and while both sides are told, so two people
        // arriving at once see each other, and "joined" always comes before "peer-joined".
        var iceServers = turn.serversFor(userId);
        var replaced = new Member[1];
        rooms.compute(member.room(), (key, existing) -> {
            var room = existing != null ? existing : new ConcurrentHashMap<String, Member>();
            replaced[0] = room.put(userId, member);
            members.put(raw.getId(), member);
            var peers = room.values().stream().filter(other -> !other.userId().equals(userId)).toList();
            send(session, Map.of("type", "joined", "peerPresent", !peers.isEmpty(), "iceServers", iceServers));
            peers.forEach(peer -> send(peer.session(), Map.of("type", "peer-joined")));
            return room;
        });
        // A reconnect replaces the old tab.
        if (replaced[0] != null) close(replaced[0].session(), CloseStatus.NORMAL);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        var member = members.remove(session.getId());
        if (member == null) return;
        rooms.computeIfPresent(member.room(), (key, room) -> {
            if (room.remove(member.userId(), member)) {
                room.values().forEach(peer -> send(peer.session(), Map.of("type", "peer-left")));
            }
            return room.isEmpty() ? null : room;
        });
    }

    private List<Member> peersOf(Member member) {
        return rooms.getOrDefault(member.room(), Map.of()).values().stream()
                .filter(other -> !other.userId().equals(member.userId()))
                .toList();
    }

    private void send(WebSocketSession session, Object body) {
        try {
            session.sendMessage(new TextMessage(json.writeValueAsString(body)));
        } catch (IOException | IllegalStateException e) {
            log.info("Could not deliver a signaling message");
        }
    }

    private static void close(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException e) {
            log.debug("Socket already gone");
        }
    }
}
