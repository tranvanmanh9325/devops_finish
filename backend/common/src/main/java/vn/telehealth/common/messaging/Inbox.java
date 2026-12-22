package vn.telehealth.common.messaging;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.springframework.amqp.core.Message;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Applies each event once: the id is recorded in the same transaction as its effect. */
public class Inbox {

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    Inbox(JdbcClient jdbc, ObjectMapper json, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.json = json;
        this.tx = tx;
    }

    public void accept(Message message, BiConsumer<String, DomainEvent> handler) {
        var properties = message.getMessageProperties();
        var id = UUID.fromString(properties.getMessageId());
        var event = json.readValue(new String(message.getBody(), StandardCharsets.UTF_8), DomainEvent.class);
        tx.executeWithoutResult(status -> {
            var first = jdbc.sql("insert into inbox(event_id) values (?) on conflict do nothing").param(id).update();
            if (first == 1) handler.accept(properties.getReceivedRoutingKey(), event);
        });
    }
}
