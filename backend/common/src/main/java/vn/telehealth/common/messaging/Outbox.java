package vn.telehealth.common.messaging;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/** Stores an event in the caller's transaction, so it exists only if the change does. */
public class Outbox {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    Outbox(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void add(String type, DomainEvent event) {
        jdbc.sql("insert into outbox(id, type, payload) values (?, ?, ?)")
                .params(UUID.randomUUID(), type, json.writeValueAsString(event))
                .update();
    }
}
