package vn.telehealth.common.messaging;

import static vn.telehealth.common.messaging.DomainEvent.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@AutoConfiguration(afterName = {
        "org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration",
        "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration"})
@ConditionalOnClass({RabbitTemplate.class, JdbcClient.class})
@EnableScheduling
public class MessagingAutoConfiguration {

    public static final String EXCHANGE = "telehealth";
    private static final String DEAD = "telehealth.dead";

    // Every service declares every queue, so nothing is dropped while a consumer is still starting.
    private static final Map<String, List<String>> QUEUES = Map.of(
            "appointment.q", List.of(PAID, PAYMENT_FAILED),
            "billing.q", List.of(HELD, RELEASED, REFUND_REQUESTED),
            "emr.q", List.of(CONFIRMED, RELEASED),
            "pharmacy.q", List.of(CONFIRMED, RELEASED));

    @Bean
    Declarables topology() {
        var exchange = new TopicExchange(EXCHANGE);
        var deadExchange = new FanoutExchange(DEAD);
        Queue dead = QueueBuilder.durable(DEAD).build();
        var all = new ArrayList<Declarable>(List.of(exchange, deadExchange, dead,
                BindingBuilder.bind(dead).to(deadExchange)));
        QUEUES.forEach((name, keys) -> {
            var queue = QueueBuilder.durable(name).deadLetterExchange(DEAD).build();
            all.add(queue);
            keys.forEach(key -> {
                Binding binding = BindingBuilder.bind(queue).to(exchange).with(key);
                all.add(binding);
            });
        });
        return new Declarables(all);
    }

    @Bean
    Outbox outbox(JdbcClient jdbc, ObjectMapper json) {
        return new Outbox(jdbc, json);
    }

    @Bean
    OutboxRelay outboxRelay(JdbcClient jdbc, RabbitTemplate rabbit) {
        return new OutboxRelay(jdbc, rabbit);
    }

    @Bean
    Inbox inbox(JdbcClient jdbc, ObjectMapper json, PlatformTransactionManager manager) {
        return new Inbox(jdbc, json, new TransactionTemplate(manager));
    }
}
