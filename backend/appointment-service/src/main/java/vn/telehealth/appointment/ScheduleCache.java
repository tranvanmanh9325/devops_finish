package vn.telehealth.appointment;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * A doctor's free slots, kept in Redis. Only what is shown: booking always asks the database, so a stale
 * entry costs a "just taken" answer, never a double booking. Without Redis every read hits the database.
 */
@Component
class ScheduleCache {

    private static final Logger log = LoggerFactory.getLogger(ScheduleCache.class);
    private static final Duration TTL = Duration.ofSeconds(30);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    ScheduleCache(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    List<DoctorController.Slot> free(String doctorId, Supplier<List<DoctorController.Slot>> load) {
        var key = key(doctorId);
        try {
            var cached = redis.opsForValue().get(key);
            if (cached != null) {
                var now = OffsetDateTime.now();
                return json.readValue(cached, new TypeReference<List<DoctorController.Slot>>() {}).stream()
                        .filter(slot -> slot.startAt().isAfter(now)).toList();
            }
            var slots = load.get();
            redis.opsForValue().set(key, json.writeValueAsString(slots), TTL);
            return slots;
        } catch (DataAccessException e) {
            log.warn("Redis unavailable, reading the schedule from the database");
            return load.get();
        }
    }

    /** Drops the entry once the change is committed. */
    void changed(String doctorId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            delete(doctorId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                delete(doctorId);
            }
        });
    }

    private void delete(String doctorId) {
        try {
            redis.delete(key(doctorId));
        } catch (DataAccessException e) {
            log.warn("Redis unavailable, the cached schedule expires by itself");
        }
    }

    private static String key(String doctorId) {
        return "schedule:" + doctorId;
    }
}
