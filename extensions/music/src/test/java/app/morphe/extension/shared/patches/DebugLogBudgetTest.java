package app.morphe.extension.shared.patches;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class DebugLogBudgetTest {
    @Test public void rendererBurstDoesNotBuildThousandsOfDiagnosticRecords() {
        DebugLogBudget.reset();
        int searching=0,filtered=0;
        for(int i=0;i<10000;i++) {
            long now=i*1225L/10000;
            if(DebugLogBudget.renderer(true,now)>=0)searching++;
            if(DebugLogBudget.renderer(false,now)>=0)filtered++;
        }
        assertEquals(3,searching);assertEquals(3,filtered);
    }
    @Test public void stackBudgetResetsAndKeepsBoundaries() {
        DebugLogBudget.reset();
        assertTrue(DebugLogBudget.stack(0));
        assertFalse(DebugLogBudget.stack(4999));
        assertTrue(DebugLogBudget.stack(5000));
        DebugLogBudget.reset();
        assertTrue(DebugLogBudget.stack(0));
    }
    @Test public void concurrentRenderersShareOneStackBudget() throws Exception {
        DebugLogBudget.reset();
        AtomicInteger emitted=new AtomicInteger();
        Thread[] threads=new Thread[16];
        for(int i=0;i<threads.length;i++)threads[i]=new Thread(()->{
            if(DebugLogBudget.stack(0))emitted.incrementAndGet();
        });
        for(Thread t:threads)t.start();for(Thread t:threads)t.join();
        assertEquals(1,emitted.get());
    }
}
