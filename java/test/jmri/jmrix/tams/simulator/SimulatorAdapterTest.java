package jmri.jmrix.tams.simulator;

import jmri.util.JUnitUtil;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class SimulatorAdapterTest {

    @Test
    public void testCTor() {
        SimulatorAdapter t = new SimulatorAdapter();
        Assert.assertNotNull("exists",t);
    }

    @Test
    public void testAnswersBinaryCommandsAsP50XbDoes() throws jmri.JmriException {
        // JMRI reads a binary reply by its length: a reply with a text prompt
        // added was read as a second, unexpected reply, and logged as an error
        SimulatorAdapter a = new SimulatorAdapter();
        a.openPort("", "");
        a.configure();
        jmri.PowerManager pm = a.getSystemConnectionMemo().get(jmri.PowerManager.class);
        JUnitUtil.waitFor(() -> pm.getPower() == jmri.PowerManager.ON, "XStatus answered: power on");
        pm.setPower(jmri.PowerManager.OFF);
        JUnitUtil.waitFor(() -> pm.getPower() == jmri.PowerManager.OFF, "XPwrOff, then XStatus answered: power off");
        a.getSystemConnectionMemo().getTrafficController().terminateThreads();
        a.dispose();
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(SimulatorAdapterTest.class);

}
