package com.cloudscaletrade;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class TradingScenarios {
    @Autowired org.springframework.boot.test.web.client.TestRestTemplate http;
    @Autowired OrderService orders;
    @Autowired TradingPipeline pipeline;
    @Autowired JdbcTemplate db;
    @Autowired KafkaTemplate<String,String> producer;
    @Autowired EventStore events;
    @Autowired AuthService auth;
    @Autowired OrderLifecycle lifecycle;
    @Autowired RecoveryWatchdog watchdog;
    @Autowired org.springframework.security.oauth2.jwt.JwtEncoder encoder;
    UUID account,userId;
    String email;
    static final String PASSWORD="Test-Trader-Strong-2026";
    @BeforeEach void account() {
        email=UUID.randomUUID()+"@example.test";
        var profile=auth.register(email,"Test Trader",PASSWORD);
        account=(UUID)profile.get("account_id"); userId=(UUID)profile.get("id");
        db.update("UPDATE accounts SET cash=1000 WHERE id=?",account);
        db.update("UPDATE cash_ledger SET cash_delta=1000,balance_after=1000 WHERE account_id=?",account);
    }
    OrderView buy(String key,long qty) { return orders.submit(account,key,new OrderRequest("AAPL",OrderRequest.Side.BUY,qty)); }
    void settled(UUID id) {
        await().atMost(Duration.ofSeconds(60)).untilAsserted(()->assertThat(orders.get(id).status()).isEqualTo("SETTLED"));
    }
    @Test void buySellAndDuplicateDeliverySettleExactlyOnce() throws Exception {
        var buy=buy("buy",2); settled(buy.id());
        var event=db.queryForObject("SELECT payload FROM outbox WHERE topic='orders.executed' AND account_id=?",String.class,account);
        for(int i=0;i<3;i++) pipeline.process("portfolio",event,account.toString());
        // Even a duplicate business transition with a fresh event ID is harmless.
        var fresh=new EventStore.Event(UUID.randomUUID(),account,buy.id(),"EXECUTED",1);
        pipeline.process("portfolio",new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(fresh),account.toString());
        assertThat(cash()).isEqualByComparingTo("600");
        assertThat(db.queryForObject("SELECT quantity FROM positions WHERE account_id=?",Long.class,account)).isEqualTo(2L);
        var sell=orders.submit(account,"sell",new OrderRequest("AAPL",OrderRequest.Side.SELL,1)); settled(sell.id());
        assertThat(cash()).isEqualByComparingTo("800");
        assertThat(db.queryForObject("SELECT reserved_cash FROM accounts WHERE id=?",BigDecimal.class,account)).isEqualByComparingTo("0");
        assertThat(db.queryForObject("SELECT quantity FROM positions WHERE account_id=?",Long.class,account)).isEqualTo(1L);
    }
    @Test void concurrentIdenticalRequestsCreateOneOrder() throws Exception {
        var pool=Executors.newFixedThreadPool(8);
        try {
            List<Callable<UUID>> calls=new ArrayList<>();
            for(int i=0;i<16;i++) calls.add(()->buy("same-key",1).id());
            var ids=new HashSet<UUID>();
            for(var f:pool.invokeAll(calls)) ids.add(f.get());
            assertThat(ids).hasSize(1); settled(ids.iterator().next());
            assertThat(cash()).isEqualByComparingTo("800");
            assertThatThrownBy(()->buy("same-key",2)).isInstanceOf(TradingException.class);
        } finally { pool.shutdownNow(); }
    }
    @Test void concurrentOrdersCannotOverspend() throws Exception {
        var pool=Executors.newFixedThreadPool(8);
        try {
            List<Callable<UUID>> calls=new ArrayList<>();
            for(int i=0;i<10;i++) { String key="order-"+i; calls.add(()->buy(key,1).id()); }
            var ids=new ArrayList<UUID>();
            for(var f:pool.invokeAll(calls)) ids.add(f.get());
            await().atMost(Duration.ofSeconds(60)).untilAsserted(()->{
                assertThat(ids.stream().map(orders::get).filter(o->o.status().equals("SETTLED")).count()).isEqualTo(5);
                assertThat(ids.stream().map(orders::get).filter(o->o.status().equals("REJECTED")).count()).isEqualTo(5);
            });
            assertThat(cash()).isEqualByComparingTo("0");
        } finally { pool.shutdownNow(); }
    }
    @Test void unsupportedSymbolAndNakedSellAreBusinessRejections() {
        var bad=orders.submit(account,"bad-symbol",new OrderRequest("UNKNOWN",OrderRequest.Side.BUY,1));
        var sell=orders.submit(account,"naked-sell",new OrderRequest("AAPL",OrderRequest.Side.SELL,1));
        await().atMost(Duration.ofSeconds(60)).untilAsserted(()->{
            assertThat(orders.get(bad.id()).status()).isEqualTo("REJECTED");
            assertThat(orders.get(sell.id()).status()).isEqualTo("REJECTED");
        });
        assertThat(cash()).isEqualByComparingTo("1000");
    }
    @Test void failedTransitionRollsBackInboxSoItCanRetry() throws Exception {
        UUID missing=UUID.randomUUID();
        var e=new EventStore.Event(UUID.randomUUID(),account,missing,"EXECUTED",1);
        String payload=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(e);
        assertThatThrownBy(()->pipeline.process("portfolio",payload,account.toString())).isInstanceOf(IllegalArgumentException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM inbox WHERE event_id=?",Long.class,e.eventId())).isZero();
    }
    @Test void poisonMessageIsRetriedThenAuditedInDlt() throws Exception {
        String poison="poison-"+UUID.randomUUID();
        producer.send("orders.submitted",account.toString(),poison).get(20,TimeUnit.SECONDS);
        await().atMost(Duration.ofSeconds(60)).untilAsserted(()->
            assertThat(db.queryForObject("SELECT count(*) FROM dead_letters WHERE payload=?",Long.class,poison)).isEqualTo(1));
    }
    @Test void failedSubmissionDoesNotLeaveOutbox() {
        long before=db.queryForObject("SELECT count(*) FROM outbox WHERE account_id=?",Long.class,account);
        assertThatThrownBy(()->orders.submit(UUID.randomUUID(),"test",new OrderRequest("AAPL",OrderRequest.Side.BUY,1)))
            .isInstanceOf(TradingException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox WHERE account_id=?",Long.class,account)).isEqualTo(before);
    }
    @Test void httpSubmissionAndRedisFallbackWorkEndToEnd() {
        var headers=session(userId,"TRADER");
        headers.set("Idempotency-Key","http-buy");
        var request=new org.springframework.http.HttpEntity<>(new OrderRequest("AAPL",OrderRequest.Side.BUY,1),headers);
        String path="/api/accounts/"+account+"/orders";
        var first=http.postForEntity(path,request,OrderView.class);
        assertThat(first.getStatusCode().value()).isEqualTo(202);
        assertThat(first.getHeaders().getLocation()).isNotNull();
        var again=http.postForEntity(path,request,OrderView.class);
        assertThat(again.getBody().id()).isEqualTo(first.getBody().id());
        settled(first.getBody().id());
        var quote=http.exchange("/api/quotes/AAPL",org.springframework.http.HttpMethod.GET,new org.springframework.http.HttpEntity<>(headers),java.util.Map.class);
        assertThat(quote.getStatusCode().value()).isEqualTo(200);
        assertThat(quote.getBody().get("simulated")).isEqualTo(true);
        assertThat(http.exchange("/api/accounts/"+account+"/portfolio",org.springframework.http.HttpMethod.GET,new org.springframework.http.HttpEntity<>(headers),java.util.Map.class).getStatusCode().value()).isEqualTo(200);
        assertThat(cash()).isEqualByComparingTo("800");
    }
    @Test void concurrentSellsCannotOversell() throws Exception {
        settled(buy("initial",2).id());
        var pool=Executors.newFixedThreadPool(6);
        try {
            List<Callable<UUID>> calls=new ArrayList<>();
            for(int i=0;i<8;i++) {
                String key="sell-"+i;
                calls.add(()->orders.submit(account,key,new OrderRequest("AAPL",OrderRequest.Side.SELL,1)).id());
            }
            var ids=new ArrayList<UUID>();
            for(var f:pool.invokeAll(calls)) ids.add(f.get());
            await().atMost(Duration.ofSeconds(60)).untilAsserted(()->{
                assertThat(ids.stream().map(orders::get).filter(o->o.status().equals("SETTLED")).count()).isEqualTo(2);
                assertThat(ids.stream().map(orders::get).filter(o->o.status().equals("REJECTED")).count()).isEqualTo(6);
            });
            assertThat(cash()).isEqualByComparingTo("1000");
            assertThat(db.queryForObject("SELECT quantity FROM positions WHERE account_id=?",Long.class,account)).isZero();
        } finally { pool.shutdownNow(); }
    }
    org.springframework.http.HttpHeaders session(UUID id,String role) {
        var csrf=http.getForEntity("/api/auth/csrf",java.util.Map.class);
        var headers=new org.springframework.http.HttpHeaders();
        headers.set("X-XSRF-TOKEN",csrf.getBody().get("token").toString());
        String cookie=csrf.getHeaders().getFirst("Set-Cookie").split(";",2)[0];
        var now=java.time.Instant.now();
        var claims=org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer("cloudscaletrade").subject(id.toString())
            .issuedAt(now).expiresAt(now.plusSeconds(3600)).claim("roles",List.of(role)).build();
        String token=encoder.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
            org.springframework.security.oauth2.jwt.JwsHeader.with(org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(),claims)).getTokenValue();
        headers.set("Cookie",cookie+"; CST_AUTH="+token);
        return headers;
    }
    @Test void anonymousAndCrossAccountAccessAreDenied() {
        assertThat(http.getForEntity("/api/accounts/"+account+"/portfolio",String.class).getStatusCode().value()).isEqualTo(401);
        var other=auth.register(UUID.randomUUID()+"@example.test","Other Trader",PASSWORD);
        var h=session((UUID)other.get("id"),"TRADER");
        var entity=new org.springframework.http.HttpEntity<>(h);
        assertThat(http.exchange("/api/accounts/"+account+"/portfolio",org.springframework.http.HttpMethod.GET,entity,String.class).getStatusCode().value()).isEqualTo(404);
        assertThat(http.exchange("/api/admin/failed-orders",org.springframework.http.HttpMethod.GET,entity,String.class).getStatusCode().value()).isEqualTo(403);
    }
    @Test void registrationLoginPasswordHashAndCsrfAreEnforced() {
        var body=Map.of("email",email,"password",PASSWORD);
        assertThat(http.postForEntity("/api/auth/login",body,String.class).getStatusCode().value()).isEqualTo(403);
        var h=session(userId,"TRADER");
        h.set("Cookie",h.getFirst("Cookie").split("; CST_AUTH=")[0]);
        var good=http.postForEntity("/api/auth/login",new org.springframework.http.HttpEntity<>(body,h),Map.class);
        assertThat(good.getStatusCode().value()).isEqualTo(200);
        assertThat(good.getHeaders().getFirst("Set-Cookie")).contains("HttpOnly","SameSite=Strict");
        assertThat(good.getBody()).doesNotContainKey("password_hash");
        assertThat(db.queryForObject("SELECT password_hash FROM app_users WHERE id=?",String.class,userId)).startsWith("$2a$12$").isNotEqualTo(PASSWORD);
        var bad=http.postForEntity("/api/auth/login",new org.springframework.http.HttpEntity<>(Map.of("email",email,"password","incorrect"),h),String.class);
        assertThat(bad.getStatusCode().value()).isEqualTo(401);
    }
    @Test void cancellationReleasesReservationAndIgnoresLateDelivery() {
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.support.JdbcTransactionManager(db.getDataSource()));
        UUID id=tx.execute(status->{
            db.queryForList("SELECT id FROM accounts WHERE id=? FOR UPDATE",account);
            var order=buy("cancel",1);
            var raw=db.queryForObject("SELECT payload FROM outbox WHERE account_id=? AND topic='orders.submitted'",String.class,account);
            pipeline.process("validation",raw,account.toString());
            assertThat(lifecycle.cancel(order.id(),userId).status()).isEqualTo("CANCELLED");
            return order.id();
        });
        assertThat(lifecycle.cancel(id,userId).status()).isEqualTo("CANCELLED");
        assertThat(db.queryForObject("SELECT reserved_cash FROM accounts WHERE id=?",BigDecimal.class,account)).isEqualByComparingTo("0");
        assertThat(cash()).isEqualByComparingTo("1000");
    }
    @Test void cookieAuthenticatedWritesStillRequireCsrf() {
        var headers=session(userId,"TRADER");headers.remove("X-XSRF-TOKEN");headers.set("Idempotency-Key","csrf-test");
        var response=http.postForEntity("/api/accounts/"+account+"/orders",new org.springframework.http.HttpEntity<>(new OrderRequest("AAPL",OrderRequest.Side.BUY,1),headers),String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
    }
    @Test void compensationIsAtomicAndCannotRunTwice() {
        UUID id=UUID.randomUUID();
        db.update("INSERT INTO orders(id,account_id,idempotency_key,symbol,side,quantity,status,execution_price) VALUES (?,?,'comp','AAPL','BUY',2,'VALIDATED',200)",id,account);
        db.update("UPDATE accounts SET reserved_cash=400 WHERE id=?",account);
        lifecycle.fail(id,"VALIDATED","injected execution failure");
        assertThat(lifecycle.recover(id,userId,"COMPENSATE","Dependency investigation complete").status()).isEqualTo("COMPENSATED");
        assertThatThrownBy(()->lifecycle.recover(id,userId,"COMPENSATE","Repeated request")).isInstanceOf(TradingException.class);
        assertThat(cash()).isEqualByComparingTo("1000");
        assertThat(db.queryForObject("SELECT reserved_cash FROM accounts WHERE id=?",BigDecimal.class,account)).isEqualByComparingTo("0");
        assertThat(db.queryForObject("SELECT count(*) FROM recovery_audit WHERE order_id=? AND action='COMPENSATE'",Long.class,id)).isEqualTo(1);
    }
    @Test void executedFailureMustReplaySettlementAndCreatesOneLedgerEntry() {
        UUID id=UUID.randomUUID();
        db.update("INSERT INTO orders(id,account_id,idempotency_key,symbol,side,quantity,status,execution_price) VALUES (?,?,'resume','AAPL','BUY',1,'EXECUTED',200)",id,account);
        db.update("INSERT INTO trades(id,order_id,price,quantity) VALUES (?,?,200,1)",UUID.randomUUID(),id);
        db.update("UPDATE accounts SET reserved_cash=200 WHERE id=?",account);
        lifecycle.fail(id,"EXECUTED","injected portfolio failure");
        assertThatThrownBy(()->lifecycle.recover(id,userId,"COMPENSATE","Must never reverse an executed fill")).isInstanceOf(TradingException.class);
        lifecycle.recover(id,userId,"REPLAY","Portfolio dependency restored"); settled(id);
        assertThat(cash()).isEqualByComparingTo("800");
        assertThat(db.queryForObject("SELECT count(*) FROM cash_ledger WHERE order_id=?",Long.class,id)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT cost_basis FROM positions WHERE account_id=?",BigDecimal.class,account)).isEqualByComparingTo("200");
    }
    @Test void watchdogQuarantinesStalledOrderButNotFreshProgress() {
        UUID old=UUID.randomUUID(),fresh=UUID.randomUUID();
        for(UUID id:List.of(old,fresh))db.update("INSERT INTO orders(id,account_id,idempotency_key,symbol,side,quantity,status) VALUES (?,?,?,'AAPL','BUY',1,'SUBMITTED')",id,account,id.toString());
        db.update("UPDATE orders SET updated_at=now()-interval '10 minutes' WHERE id=?",old);
        watchdog.scan();
        assertThat(orders.get(old).status()).isEqualTo("FAILED");
        assertThat(orders.get(fresh).status()).isEqualTo("SUBMITTED");
    }
    @Test void paginatedHistoryContainsOnlyOwnedDataAndValidatesBounds() {
        settled(buy("history",1).id());
        var entity=new org.springframework.http.HttpEntity<>(session(userId,"TRADER"));
        for(String path:List.of("orders","trades","ledger")) {
            var response=http.exchange("/api/accounts/"+account+"/"+path+"?size=1",org.springframework.http.HttpMethod.GET,entity,Map.class);
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat((List<?>)response.getBody().get("items")).hasSize(1);
        }
        assertThat(http.exchange("/api/accounts/"+account+"/orders?size=999",org.springframework.http.HttpMethod.GET,entity,String.class).getStatusCode().value()).isEqualTo(400);
    }
    @Test void administratorRecoveryApiValidatesReasonAndAuditsActor() {
        UUID id=UUID.randomUUID();
        db.update("UPDATE app_users SET role='ADMIN' WHERE id=?",userId);
        db.update("INSERT INTO orders(id,account_id,idempotency_key,symbol,side,quantity,status) VALUES (?,?,'admin-recovery','AAPL','BUY',1,'SUBMITTED')",id,account);
        lifecycle.fail(id,"SUBMITTED","Injected failure for recovery HTTP verification");
        var headers=session(userId,"ADMIN");
        String path="/api/admin/orders/"+id+"/recover";
        var invalid=http.postForEntity(path,new org.springframework.http.HttpEntity<>(Map.of("action","COMPENSATE","reason","bad"),headers),String.class);
        assertThat(invalid.getStatusCode().value()).isEqualTo(400);
        var good=http.postForEntity(path,new org.springframework.http.HttpEntity<>(Map.of("action","COMPENSATE","reason","Reviewed and confirmed unexecuted order"),headers),Map.class);
        assertThat(good.getStatusCode().value()).isEqualTo(200);
        assertThat(good.getBody().get("status")).isEqualTo("COMPENSATED");
        assertThat(db.queryForObject("SELECT actor_id FROM recovery_audit WHERE order_id=? AND action='COMPENSATE'",UUID.class,id)).isEqualTo(userId);
        assertThat(http.exchange("/api/admin/recovery-audit",org.springframework.http.HttpMethod.GET,new org.springframework.http.HttpEntity<>(headers),List.class).getStatusCode().value()).isEqualTo(200);
    }
    BigDecimal cash() { return db.queryForObject("SELECT cash FROM accounts WHERE id=?",BigDecimal.class,account); }
}
