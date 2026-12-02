package com.cloudscaletrade;
import java.util.UUID;
import org.junit.jupiter.api.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;
class ApiTest {
    OrderService orders=mock(OrderService.class);
    MockMvc mvc=MockMvcBuilders.standaloneSetup(new TradingController(orders,mock(JdbcTemplate.class),mock(StringRedisTemplate.class),mock(TransactionTemplate.class),mock(AccountAccess.class)))
        .setControllerAdvice(new ApiErrors()).build();
    @Test void invalidQuantityAndSymbolReturnBadRequest() throws Exception {
        mvc.perform(post("/api/accounts/"+UUID.randomUUID()+"/orders").header("Idempotency-Key","test")
            .contentType("application/json").content("{\"symbol\":\"aapl\",\"side\":\"BUY\",\"quantity\":0}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("detail").exists());
        verifyNoInteractions(orders);
    }
    @Test void missingIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/accounts/"+UUID.randomUUID()+"/orders").contentType("application/json")
            .content("{\"symbol\":\"AAPL\",\"side\":\"BUY\",\"quantity\":1}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(orders);
    }
}
