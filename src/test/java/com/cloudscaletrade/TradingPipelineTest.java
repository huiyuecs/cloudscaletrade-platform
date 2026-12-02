package com.cloudscaletrade;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.springframework.jdbc.core.JdbcTemplate;
class TradingPipelineTest {
    JdbcTemplate db=mock(JdbcTemplate.class);
    EventStore events=mock(EventStore.class);
    TradingPipeline pipeline=new TradingPipeline(db,events,new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
    UUID account=UUID.randomUUID(),order=UUID.randomUUID(),id=UUID.randomUUID();
    @BeforeEach void setup() { when(events.parse("event")).thenReturn(new EventStore.Event(id,account,order,"SUBMITTED",1)); }
    @Test void duplicateEventNeverTouchesBalances() {
        when(db.update("INSERT INTO inbox(consumer_name,event_id) VALUES (?,?) ON CONFLICT DO NOTHING","validation",id)).thenReturn(0);
        pipeline.process("validation","event",account.toString());
        verify(db).update("INSERT INTO inbox(consumer_name,event_id) VALUES (?,?) ON CONFLICT DO NOTHING","validation",id);
        verifyNoMoreInteractions(db);
    }
    @Test void mismatchedPartitionKeyIsRejectedBeforeDatabaseWrite() {
        assertThatThrownBy(()->pipeline.process("validation","event",UUID.randomUUID().toString())).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(db);
    }
    @Test void wrongStageIsRejectedBeforeDatabaseWrite() {
        assertThatThrownBy(()->pipeline.process("portfolio","event",account.toString())).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(db);
    }
}
