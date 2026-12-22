package vn.telehealth.common.messaging;

import java.util.UUID;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;

/** Sends stored events. A crash after sending resends, which the inbox absorbs. */
public class OutboxRelay {

    private record Row(UUID id, String type, String payload) {}

    private final JdbcClient jdbc;
    private final RabbitTemplate rabbit;

    OutboxRelay(JdbcClient jdbc, RabbitTemplate rabbit) {
        this.jdbc = jdbc;
        this.rabbit = rabbit;
    }

    @Scheduled(fixedDelayString = "${app.outbox.delay:500ms}")
    void relay() {
        var rows = jdbc.sql("select id, type, payload from outbox where sent_at is null order by seq limit 100")
                .query(Row.class).list();
        for (var row : rows) {
            var message = MessageBuilder.withBody(row.payload().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    .setContentType("application/json")
                    .setMessageId(row.id().toString())
                    .setType(row.type())
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .build();
            rabbit.invoke(operations -> {
                operations.send(MessagingAutoConfiguration.EXCHANGE, row.type(), message);
                operations.waitForConfirmsOrDie(5000);
                return null;
            });
            jdbc.sql("update outbox set sent_at = now() where id = ?").param(row.id()).update();
        }
    }
}
