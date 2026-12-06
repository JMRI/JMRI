package jmri.jmrix.nce.simulator;

import org.junit.Assert;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jmri.util.JUnitUtil;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class SimulatorAdapterTest {
        
    private SimulatorAdapter adapter;

    @Test
    public void testCTor() {
        Assert.assertNotNull("exists",adapter);
    }

    @Test
    public void testOpenPort() {
        Assert.assertFalse("status before open",adapter.status());
        Assert.assertNull("InputStream Before Open",adapter.getInputStream());
        jmri.util.JUnitAppender.assertErrorMessage("getInputStream called before load(), stream not available");
        Assert.assertNull("OutputStream Before Open",adapter.getOutputStream());
        jmri.util.JUnitAppender.assertErrorMessage("getOutputStream called before load(), stream not available");
        Assert.assertNull("port opens",adapter.openPort("test","test"));
        Assert.assertTrue("status after open",adapter.status());
        Assert.assertNotNull("InputStream After Open",adapter.getInputStream());
        Assert.assertNotNull("OutputStream After Open",adapter.getOutputStream());
    }

    @Test
    public void testBaudRates(){
       Assert.assertArrayEquals("empty baud rates array for simulator", new String[]{}, adapter.validBaudRates());
       Assert.assertEquals("no currentbaudrate set for simulator","", adapter.getCurrentBaudRate());
    }

    @Test
    public void testDisposeEndsTheSimulatorThread() {
        JUnitUtil.resetProfileManager();
        java.util.Set<Thread> before = simulatorThreads();
        adapter.openPort("(None Selected)", "JMRI test");
        jmri.util.ThreadingUtil.runOnLayout(adapter::configure);
        java.util.Set<Thread> started = simulatorThreads();
        started.removeAll(before);
        Assert.assertEquals("the simulator's thread started", 1, started.size());
        Thread simulator = started.iterator().next();
        adapter.getSystemConnectionMemo().getNceTrafficController().terminateThreads();
        adapter.dispose();
        JUnitUtil.waitThreadTerminated(simulator);
    }

    private static java.util.Set<Thread> simulatorThreads() {
        java.util.Set<Thread> found = new java.util.HashSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if ("Nce Simulator".equals(t.getName()) && t.isAlive()) {
                found.add(t);
            }
        }
        return found;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        adapter = new SimulatorAdapter();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
        adapter.dispose();
        adapter = null;
    }

    // private static final Logger log = LoggerFactory.getLogger(SimulatorAdapterTest.class);

}
