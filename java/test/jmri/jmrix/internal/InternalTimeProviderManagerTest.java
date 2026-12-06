package jmri.jmrix.internal;

import java.beans.PropertyVetoException;

import jmri.InstanceManager;
import jmri.Manager;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the InternalTimeProviderManager class.
 */
public class InternalTimeProviderManagerTest {

    private TimeProviderManager manager;
    private TimeProvider internal;

    @Test
    public void testInternalClockCannotBeDeleted() {
        for (String property : new String[]{Manager.PROPERTY_CAN_DELETE, Manager.PROPERTY_DO_DELETE}) {
            PropertyVetoException ex = assertThrows(PropertyVetoException.class,
                    () -> manager.deleteBean(internal, property), property);
            assertEquals(Manager.PROPERTY_DO_NOT_DELETE, ex.getPropertyChangeEvent().getPropertyName(), property);
        }
        assertSame(internal, manager.getBySystemName(internal.getSystemName()), "still registered");
    }

    @Test
    public void testInternalClockCannotBeDeregistered() {
        manager.deregister(internal);
        JUnitAppender.assertErrorMessage("The internal time provider can't be deregistered");
        assertSame(internal, manager.getBySystemName(internal.getSystemName()), "still registered");
    }

    @Test
    public void testOtherClockCanBeDeleted() throws PropertyVetoException {
        TimeProvider other = new InternalTimeProvider("IUTESTOTHER").init();
        manager.register(other);
        manager.deleteBean(other, Manager.PROPERTY_DO_DELETE);
        assertNull(manager.getBySystemName("IUTESTOTHER"), "deleted");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initTimeProviderManager();
        manager = InstanceManager.getDefault(TimeProviderManager.class);
        internal = manager.getBySystemName(manager.makeSystemName(InternalTimeProvider.DEFAULT_NAME));
        assertNotNull(internal);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
