package com.cloudscaletrade;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
@Component
public class EventStore {
    public record Event(UUID eventId, UUID accountId, UUID orderId, String type, int version) {}
    private final JdbcTemplate db;
    private final ObjectMapper json;
    public EventStore(JdbcTemplate db, ObjectMapper json) { this.db=db; this.json=json; }
    public void append(String topic, UUID account, UUID order, String type) {
        try {
            var event=new Event(UUID.randomUUID(),account,order,type,1);
            db.update("INSERT INTO outbox(event_id,account_id,topic,payload) VALUES (?,?,?,?)",
                event.eventId(),account,topic,json.writeValueAsString(event));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    public Event parse(String raw) {
        try {
            var e=json.readValue(raw,Event.class);
            if (e==null || e.eventId()==null || e.accountId()==null || e.orderId()==null || e.type()==null || e.version()!=1)
                throw new IllegalArgumentException("Invalid event envelope");
            return e;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalArgumentException("Malformed event",e); }
    }
}
