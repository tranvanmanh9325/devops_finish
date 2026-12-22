package vn.telehealth.signaling;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import vn.telehealth.common.test.TestTokens;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "app.turn.secret=test-turn-secret-0123456789", "app.turn.urls=turn:turn.test:3478",
        "app.allowed-origin=http://web.test", "app.auth-timeout=1s"})
@Import(TestTokens.class)
class SignalingTest {

    /** Stands in for appointment-service: the answer depends on the appointment id. */
    private static final Map<String, String> APPOINTMENTS = new ConcurrentHashMap<>();
    private static final HttpServer APPOINTMENT_SERVICE = start();

    private static HttpServer start() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/appointments/", exchange -> {
                var id = exchange.getRequestURI().getPath().replace("/api/appointments/", "");
                var body = APPOINTMENTS.get(id);
                var bytes = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(body == null ? 403 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void appointmentUri(DynamicPropertyRegistry registry) {
        registry.add("app.appointment-uri", () -> "http://127.0.0.1:" + APPOINTMENT_SERVICE.getAddress().getPort());
    }

    @LocalServerPort int port;
    private final ObjectMapper json = new ObjectMapper();

    private static String appointment(String patient, String doctor, String status, long startsInSeconds) {
        var id = java.util.UUID.randomUUID().toString();
        var start = Instant.now().plusSeconds(startsInSeconds);
        APPOINTMENTS.put(id, "{\"id\":\"" + id + "\",\"patientId\":\"" + patient + "\",\"doctorId\":\"" + doctor
                + "\",\"status\":\"" + status + "\",\"startAt\":\"" + start + "\",\"endAt\":\""
                + start.plusSeconds(1200) + "\"}");
        return id;
    }

    private class Client implements WebSocket.Listener {
        final LinkedBlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();
        final LinkedBlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        private final StringBuilder partial = new StringBuilder();
        WebSocket socket;

        Client(String origin) {
            socket = HttpClient.newHttpClient().newWebSocketBuilder().header("Origin", origin)
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws/signaling"), this).join();
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                inbox.add(json.readTree(partial.toString()));
                partial.setLength(0);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            closed.add(statusCode);
            return null;
        }

        Client send(String text) {
            socket.sendText(text, true).join();
            return this;
        }

        Client join(String user, String role, String appointment) {
            var token = TestTokens.as(user, role).substring(7);
            return send("{\"type\":\"auth\",\"token\":\"" + token + "\",\"appointmentId\":\"" + appointment + "\"}");
        }

        JsonNode next() throws InterruptedException {
            var message = inbox.poll(10, TimeUnit.SECONDS);
            assertThat(message).as("a message").isNotNull();
            return message;
        }

        int closeCode() throws InterruptedException {
            var code = closed.poll(10, TimeUnit.SECONDS);
            assertThat(code).as("connection closed").isNotNull();
            return code;
        }
    }

    @Test
    void theTwoParticipantsExchangeMessages() throws Exception {
        var id = appointment("p1", "d1", "CONFIRMED", 60);
        var patient = new Client("http://web.test").join("p1", "PATIENT", id);
        assertThat(patient.next().get("type").asString()).isEqualTo("joined");
        var doctor = new Client("http://web.test").join("d1", "DOCTOR", id);
        var joined = doctor.next();
        assertThat(joined.get("peerPresent").asBoolean()).isTrue();
        assertThat(patient.next().get("type").asString()).isEqualTo("peer-joined");

        patient.send("{\"type\":\"offer\",\"payload\":{\"sdp\":\"v=0\"}}");
        var offer = doctor.next();
        assertThat(offer.get("type").asString()).isEqualTo("offer");
        assertThat(offer.get("payload").get("sdp").asString()).isEqualTo("v=0");

        doctor.socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").join();
        assertThat(patient.next().get("type").asString()).isEqualTo("peer-left");
    }

    @Test
    void turnPasswordsAreShortLivedHmacsOfTheSharedSecret() throws Exception {
        var id = appointment("p2", "d2", "CONFIRMED", 60);
        var servers = new Client("http://web.test").join("p2", "PATIENT", id).next().get("iceServers");
        var turn = servers.get(0);
        var username = turn.get("username").asString();
        var mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec("test-turn-secret-0123456789".getBytes(), "HmacSHA1"));
        assertThat(turn.get("credential").asString())
                .isEqualTo(Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes())));
        var expiry = Long.parseLong(username.split(":")[0]);
        assertThat(expiry - Instant.now().getEpochSecond()).isBetween(60L, 7200L);
        assertThat(turn.get("urls").get(0).asString()).isEqualTo("turn:turn.test:3478");
    }

    @Test
    void refusesOutsidersUnpaidAndEarlyCalls() throws Exception {
        var mine = appointment("p3", "d3", "CONFIRMED", 60);
        var unpaid = appointment("p3", "d3", "PENDING_PAYMENT", 60);
        var early = appointment("p3", "d3", "CONFIRMED", 3600);
        // appointment-service lets a nurse read it, but a nurse is not in the call
        assertThat(new Client("http://web.test").join("n1", "NURSE", mine).closeCode()).isEqualTo(1008);
        assertThat(new Client("http://web.test").join("p3", "PATIENT", unpaid).closeCode()).isEqualTo(1008);
        assertThat(new Client("http://web.test").join("p3", "PATIENT", early).closeCode()).isEqualTo(1008);
        assertThat(new Client("http://web.test").join("p3", "PATIENT", "not-a-uuid").closeCode()).isEqualTo(1008);
    }

    @Test
    void nothingIsRelayedBeforeAuthenticationAndSilentSocketsAreDropped() throws Exception {
        assertThat(new Client("http://web.test").send("{\"type\":\"offer\",\"payload\":{}}").closeCode())
                .isEqualTo(1008);
        assertThat(new Client("http://web.test").closeCode()).isEqualTo(1008);
    }

    @Test
    void rejectsOtherWebsites() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new Client("http://evil.test"))
                .hasCauseInstanceOf(java.net.http.WebSocketHandshakeException.class);
    }

    @Test
    void answersHeartbeats() throws Exception {
        var id = appointment("p9", "d9", "CONFIRMED", 60);
        var patient = new Client("http://web.test").join("p9", "PATIENT", id);
        patient.next();
        patient.send("{\"type\":\"ping\"}");
        assertThat(patient.next().get("type").asString()).isEqualTo("pong");
    }

    @Test
    void peopleJoiningAtTheSameMomentAlwaysGetTurnServersFirst() throws Exception {
        for (int i = 0; i < 25; i++) {
            var id = appointment("pa", "da", "CONFIRMED", 60);
            var first = new Client("http://web.test");
            var second = new Client("http://web.test");
            var a = java.util.concurrent.CompletableFuture.runAsync(() -> first.join("pa", "PATIENT", id));
            var b = java.util.concurrent.CompletableFuture.runAsync(() -> second.join("da", "DOCTOR", id));
            a.join();
            b.join();
            var one = first.next();
            var two = second.next();
            assertThat(one.get("type").asString()).isEqualTo("joined");
            assertThat(two.get("type").asString()).isEqualTo("joined");
            // exactly one of the two was there first and is told to make the offer
            var told = one.get("peerPresent").asBoolean() ? second : first;
            assertThat(told.next().get("type").asString()).isEqualTo("peer-joined");
            first.socket.abort();
            second.socket.abort();
        }
    }
}
