package com.cloudscaletrade;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.jdbc.core.JdbcTemplate;
class EventStoreTest {
    final EventStore events=new EventStore(mock(JdbcTemplate.class),new ObjectMapper());
    @Test void validEnvelopeRoundTrips() throws Exception {
        var event=new EventStore.Event(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"SUBMITTED",1);
        assertThat(events.parse(new ObjectMapper().writeValueAsString(event))).isEqualTo(event);
    }
    @Test void poisonMessagesAreRejected() {
        for(String raw:new String[]{"garbage","{}","null","{\"version\":2}"})
            assertThatThrownBy(()->events.parse(raw)).isInstanceOf(RuntimeException.class);
    }
}
