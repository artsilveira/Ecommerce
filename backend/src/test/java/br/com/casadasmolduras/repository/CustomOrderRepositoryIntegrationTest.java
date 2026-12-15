package br.com.casadasmolduras.repository;
import br.com.casadasmolduras.config.*;
import br.com.casadasmolduras.exception.CheckoutException;
import br.com.casadasmolduras.model.*;
import org.junit.jupiter.api.*;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CustomOrderRepositoryIntegrationTest{
    static final String URL="jdbc:postgresql://127.0.0.1:55443/postgres";
    static final CheckoutSettings FEES=new CheckoutSettings(new BigDecimal("15.00"),new BigDecimal("25.00"));
    static final CustomOrderRepository orders=repository(FEES);
    static final ProposalRepository proposals=new ProposalRepository(new ProposalSettings(7,new BigDecimal("50.00"))){@Override protected Connection open()throws SQLException{return app();}};
    static final QuoteRepository quotes=new QuoteRepository(){@Override protected Connection open()throws SQLException{return app();}};
    static long customer,other,actor;
    static Connection app()throws SQLException{return DriverManager.getConnection(URL,"ecommerce_app","");}
    static Connection owner()throws SQLException{return DriverManager.getConnection(URL,"custom_order_test_owner","");}
    static CustomOrderRepository repository(CheckoutSettings settings){return new CustomOrderRepository(settings){@Override protected Connection open()throws SQLException{return app();}};}
    @BeforeAll static void isolatedOnly()throws Exception{
        assumeTrue("isolated".equals(System.getenv("CUSTOM_ORDER_TEST_ALLOW_WRITES")),"Disposable custom order fixture not enabled");
        try(var c=owner();var s=c.createStatement();var r=s.executeQuery("SELECT current_user,inet_server_port()")){
            r.next();assertEquals("custom_order_test_owner",r.getString(1));assertEquals(55443,r.getInt(2));
        }
        customer=number("INSERT INTO users(name,email) VALUES ('Bruno','bruno@exemplo.test') RETURNING id");
        other=number("INSERT INTO users(name,email) VALUES ('Outra cliente','outra@exemplo.test') RETURNING id");
        actor=number("INSERT INTO users(name,email) VALUES ('Operador','operador@exemplo.test') RETURNING id");
    }
    static long number(String sql,Object...args)throws SQLException{
        try(var c=owner();var s=c.prepareStatement(sql)){
            for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]);
            try(var r=s.executeQuery()){r.next();return r.getLong(1);}
        }
    }
    static void sql(String sql)throws SQLException{try(var c=owner();var s=c.createStatement()){s.execute(sql);}}
    static long quote(long user)throws SQLException{return quotes.create(user,UUID.randomUUID(),new QuoteRequest("MIRROR",new BigDecimal("50"),new BigDecimal("70"),"INTERNAL","Dourado",false,"Espelho para sala.")).quote().id();}
    static void publish(long quote,int expected,String amount)throws SQLException{
        proposals.publish(actor,quote,new ProposalRequest(expected,"Espelho dourado 50 x 70 cm.",List.of(new ProposalRequest.Component("Peça",new BigDecimal(amount))),10));
    }
    static long proposed(String amount)throws SQLException{long id=quote(customer);publish(id,0,amount);return id;}
    static ApprovalRequest pickup(int revision){return new ApprovalRequest(revision,"PICKUP","Bruno",null,null);}
    static ApprovalRequest delivery(int revision,String zone){return new ApprovalRequest(revision,"DELIVERY","Bruno",zone,"Rua das Flores, 10");}
    static CustomOrderRepository.Approval approve(long quote,ApprovalRequest request,UUID key)throws SQLException{
        return orders.approve(customer,quote,request,orders.review(customer,quote,request).reviewHash(),key);
    }
    interface Action{void run()throws Exception;}
    static void business(String code,Action action){var error=assertThrows(CheckoutException.class,action::run);assertEquals(code,error.code());}

    @Test void approvalCreatesOneOrderWithDepositBalanceAndHistory()throws Exception{
        long id=proposed("206.50");
        var review=orders.review(customer,id,pickup(1));
        assertEquals(new BigDecimal("206.50"),review.total());assertEquals(new BigDecimal("103.25"),review.depositAmount());assertEquals(new BigDecimal("103.25"),review.balanceAmount());
        assertEquals("RESPONDED",quotes.find(customer,id).status(),"Review does not write");
        UUID key=UUID.randomUUID();
        var created=orders.approve(customer,id,pickup(1),review.reviewHash(),key);
        assertFalse(created.replayed());var order=created.order();
        assertEquals("AWAITING_DEPOSIT",order.status());assertEquals(1,order.revisionNumber());assertEquals(10,order.productionDays());
        assertEquals(new BigDecimal("0.00"),order.shippingFee());assertEquals(new BigDecimal("103.25"),order.depositAmount());assertEquals("MIRROR",order.productType());
        assertEquals(1,order.history().size());assertNull(order.history().getFirst().previousStatus());assertNull(order.customer());
        assertEquals("APPROVED",quotes.find(customer,id).status());
        var replay=orders.approve(customer,id,pickup(1),review.reviewHash(),key);assertTrue(replay.replayed());assertEquals(order.id(),replay.order().id());
        business("IDEMPOTENCY_CONFLICT",()->orders.approve(customer,id,new ApprovalRequest(1,"PICKUP","Outro nome",null,null),review.reviewHash(),key));
        business("QUOTE_ALREADY_APPROVED",()->orders.approve(customer,id,pickup(1),review.reviewHash(),UUID.randomUUID()));
        business("QUOTE_ALREADY_APPROVED",()->orders.review(customer,id,pickup(1)));
        assertEquals(1,number("SELECT count(*) FROM custom_orders WHERE quote_id=?",id));
        assertEquals(order.id(),orders.findByKey(customer,key).id());assertEquals(order.id(),orders.findByQuote(customer,id).id());
        assertEquals("Bruno",orders.find(null,order.id()).customer().name());
    }
    @Test void deliveryFeeIsPartOfTotalBeforeDeposit()throws Exception{
        long id=proposed("73.21");
        var order=approve(id,delivery(1,"CENTRAL"),UUID.randomUUID()).order();
        assertEquals(new BigDecimal("15.00"),order.shippingFee());assertEquals(new BigDecimal("88.21"),order.total());
        assertEquals(new BigDecimal("44.11"),order.depositAmount());assertEquals(new BigDecimal("44.10"),order.balanceAmount());
        assertEquals("Rua das Flores, 10",order.deliveryAddress());
        long neighborhoods=proposed("206.50");
        var far=approve(neighborhoods,delivery(1,"NEIGHBORHOODS"),UUID.randomUUID()).order();
        assertEquals(new BigDecimal("231.50"),far.total());assertEquals(new BigDecimal("115.75"),far.depositAmount());
    }
    @Test void concurrentApprovalsCreateOnlyOneOrder()throws Exception{
        long id=proposed("73.20");var start=new CountDownLatch(1);String hash=orders.review(customer,id,pickup(1)).reviewHash();
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            List<Future<String>> futures=new ArrayList<>();
            for(int i=0;i<6;i++)futures.add(pool.submit(()->{start.await();try{orders.approve(customer,id,pickup(1),hash,UUID.randomUUID());return "CREATED";}catch(CheckoutException e){return e.code();}}));
            start.countDown();List<String> results=new ArrayList<>();for(var future:futures)results.add(future.get());
            assertEquals(1,Collections.frequency(results,"CREATED"));assertEquals(5,Collections.frequency(results,"QUOTE_ALREADY_APPROVED"));
        }
        assertEquals(1,number("SELECT count(*) FROM custom_orders WHERE quote_id=?",id));
        long same=proposed("73.20");var key=UUID.randomUUID();var go=new CountDownLatch(1);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            List<Future<CustomOrderRepository.Approval>> futures=new ArrayList<>();
            for(int i=0;i<4;i++)futures.add(pool.submit(()->{go.await();return approve(same,pickup(1),key);}));
            go.countDown();Set<Long> ids=new HashSet<>();int created=0;
            for(var future:futures){var result=future.get();ids.add(result.order().id());if(!result.replayed())created++;}
            assertEquals(1,created);assertEquals(1,ids.size());
        }
    }
    @Test void outdatedExpiredAndForeignProposalsAreRejected()throws Exception{
        long id=proposed("73.20");publish(id,1,"80.00");
        business("PROPOSAL_REVISION_CHANGED",()->orders.review(customer,id,pickup(1)));
        assertEquals(new BigDecimal("80.00"),orders.review(customer,id,pickup(2)).total());
        business("QUOTE_NOT_FOUND",()->orders.review(other,id,pickup(2)));
        sql("UPDATE quote_revisions SET created_at=statement_timestamp()-interval '8 days',valid_until=statement_timestamp()-interval '1 second' WHERE quote_id="+id);
        business("PROPOSAL_EXPIRED",()->orders.review(customer,id,pickup(2)));
        proposals.expire();assertEquals("EXPIRED",quotes.find(customer,id).status());
        business("PROPOSAL_EXPIRED",()->approve(id,pickup(2),UUID.randomUUID()));
        long received=quote(customer);business("QUOTE_NOT_APPROVABLE",()->orders.review(customer,received,pickup(1)));
        long cancelled=proposed("10.00");sql("UPDATE quotes SET status='CANCELLED',cancellation_reason='Desistência' WHERE id="+cancelled);
        business("QUOTE_NOT_APPROVABLE",()->orders.review(customer,cancelled,pickup(1)));
        assertEquals(0,number("SELECT count(*) FROM custom_orders WHERE quote_id IN (?,?,?)",id,received,cancelled));
    }
    @Test void changedTermsBetweenReviewAndApprovalAreRejected()throws Exception{
        long id=proposed("73.20");String hash=orders.review(customer,id,delivery(1,"CENTRAL")).reviewHash();
        var newFees=repository(new CheckoutSettings(new BigDecimal("18.00"),new BigDecimal("25.00")));
        business("APPROVAL_CHANGED",()->newFees.approve(customer,id,delivery(1,"CENTRAL"),hash,UUID.randomUUID()));
        business("APPROVAL_CHANGED",()->orders.approve(customer,id,pickup(1),hash,UUID.randomUUID()));
        assertEquals("RESPONDED",quotes.find(customer,id).status());
    }
    @Test void orderAndQuoteApprovalRollBackTogether()throws Exception{
        long id=proposed("73.20");
        sql("CREATE FUNCTION reject_quote_approval() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.id="+id+" AND NEW.status='APPROVED' THEN RAISE EXCEPTION 'INJECTED_APPROVAL_FAILURE'; END IF; RETURN NEW; END $$; CREATE TRIGGER reject_quote_approval BEFORE UPDATE ON public.quotes FOR EACH ROW EXECUTE FUNCTION reject_quote_approval()");
        try{
            var error=assertThrows(SQLException.class,()->approve(id,pickup(1),UUID.randomUUID()));assertEquals("P0001",error.getSQLState());
            assertEquals(0,number("SELECT count(*) FROM custom_orders WHERE quote_id=?",id));
            assertEquals("RESPONDED",quotes.find(customer,id).status());
        }finally{sql("DROP TRIGGER reject_quote_approval ON public.quotes; DROP FUNCTION reject_quote_approval()");}
        assertEquals("AWAITING_DEPOSIT",approve(id,pickup(1),UUID.randomUUID()).order().status());
    }
    @Test void listingsAreScopedAndRuntimeRoleCannotRewriteOrders()throws Exception{
        long foreign=quote(other);publish(foreign,0,"50.00");
        var request=pickup(1);var foreignOrder=orders.approve(other,foreign,new ApprovalRequest(1,"PICKUP","Outra",null,null),orders.review(other,foreign,new ApprovalRequest(1,"PICKUP","Outra",null,null)).reviewHash(),UUID.randomUUID()).order();
        long mine=proposed("60.00");var own=approve(mine,request,UUID.randomUUID()).order();
        var customerPage=orders.list(customer,null,1);
        assertTrue(customerPage.items().stream().noneMatch(item->item.id()==foreignOrder.id()));assertTrue(customerPage.items().stream().anyMatch(item->item.id()==own.id()));
        business("CUSTOM_ORDER_NOT_FOUND",()->orders.find(customer,foreignOrder.id()));
        business("CUSTOM_ORDER_NOT_FOUND",()->orders.findByQuote(customer,foreign));
        var admin=orders.list(null,"AWAITING_DEPOSIT",1);
        assertTrue(admin.items().stream().anyMatch(item->item.id()==foreignOrder.id()));assertNotNull(admin.items().getFirst().customer());
        assertTrue(orders.list(null,"COMPLETED",1).items().isEmpty());
        for(String privilege:List.of("UPDATE","DELETE"))
            assertEquals(0,number("SELECT CASE WHEN has_table_privilege('ecommerce_app','public.custom_orders','"+privilege+"') THEN 1 ELSE 0 END"));
        assertEquals(0,number("SELECT CASE WHEN has_column_privilege('ecommerce_app','public.custom_orders','status','INSERT') THEN 1 ELSE 0 END"));
        assertEquals(0,number("SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_name IN ('product_variants','stock_movements')"));
    }
}
