package jmri.managers;

import jmri.CabSignalManager;
import jmri.InstanceManager;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class DefaultInstanceInitializerTest {

    @Test
    public void testCTor() {
        DefaultInstanceInitializer t = new DefaultInstanceInitializer();
        Assertions.assertNotNull( t, "exists");
    }

    /** Whatever asks first gets it: it needs no cab signal window to have been opened. */
    @Test
    public void testCabSignalManagerIsMadeWhenAskedFor() {
        Assertions.assertFalse(InstanceManager.containsDefault(CabSignalManager.class), "none yet");
        CabSignalManager m = InstanceManager.getDefault(CabSignalManager.class);
        Assertions.assertInstanceOf(DefaultCabSignalManager.class, m);
        Assertions.assertSame(m, InstanceManager.getDefault(CabSignalManager.class), "the same one each time");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(DefaultInstanceInitializerTest.class);

}
