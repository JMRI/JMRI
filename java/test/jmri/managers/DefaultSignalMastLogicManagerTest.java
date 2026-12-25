package jmri.managers;

import jmri.InstanceManager;
import jmri.jmrix.internal.InternalSystemConnectionMemo;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class DefaultSignalMastLogicManagerTest extends AbstractManagerTestBase<jmri.SignalMastLogicManager,jmri.SignalMastLogic> {

    @Test
    public void testCTor() {
        Assertions.assertNotNull( l, "exists" );
    }

    /** Off unless chosen, when it asks nothing of the holders of Blocks; kept with the user's preferences. */
    @Test
    public void testTrainMayBeInOccupied() {
        Assertions.assertFalse(l.isTrainMayBeInOccupied(), "off unless chosen");
        Assertions.assertFalse(InstanceManager.containsDefault(jmri.BlockHolders.class), "nothing listened to");
        l.setTrainMayBeInOccupied(true);
        Assertions.assertTrue(l.isTrainMayBeInOccupied());

        jmri.SignalMastLogicManager next = new DefaultSignalMastLogicManager(
                InstanceManager.getDefault(InternalSystemConnectionMemo.class));
        Assertions.assertTrue(next.isTrainMayBeInOccupied(), "kept");
        next.setTrainMayBeInOccupied(false);
        Assertions.assertFalse(next.isTrainMayBeInOccupied());
        next.dispose();
    }

    @Test
    @Override
    @Disabled("makeSystemName is not currently supported")
    public void testMakeSystemName() {
    }

    @Disabled("This managers doesn't support auto system names")
    @Test
    @Override
    public void testAutoSystemNames() {
    }
    
    @Disabled("This manager doesn't support auto system names")
    @Test
    @Override
    public void testMakeSystemNameWithPrefix() {
    }
    
    @Test
    @Override
    @Disabled("No manager-specific system name validation at present")
    public void testMakeSystemNameWithNoPrefixNotASystemName() {}
    
    @Test
    @Override
    @Disabled("No manager-specific system name validation at present")
    public void testMakeSystemNameWithPrefixNotASystemName() {}

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        l = new DefaultSignalMastLogicManager(InstanceManager.getDefault(InternalSystemConnectionMemo.class));
    }

    @AfterEach
    public void tearDown() {
        l.dispose();
        l = null;
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(DefaultSignalMastLogicManagerTest.class);

}
