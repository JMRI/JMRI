package jmri.jmrix.internal;

import java.beans.PropertyVetoException;
import java.util.List;

import jmri.InstanceManager;
import jmri.Manager;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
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
        assertThrows(IllegalArgumentException.class, () -> manager.deregister(internal));
        assertSame(internal, manager.getBySystemName(internal.getSystemName()), "still registered");
    }

    @Test
    public void testOtherClockCanBeDeleted() throws PropertyVetoException {
        TimeProvider other = new InternalTimeProvider("IUTESTOTHER").init();
        manager.register(other);
        manager.deleteBean(other, Manager.PROPERTY_DO_DELETE);
        assertNull(manager.getBySystemName("IUTESTOTHER"), "deleted");
    }

    @Test
    public void testMainCannotBeDeleted() {
        assertCannotBeDeleted(manager.getTimeProvider());
    }

    @Test
    public void testDeleteMessage() {
        PropertyVetoException ex = assertThrows(PropertyVetoException.class,
                () -> manager.deleteBean(manager.getTimeProvider(), Manager.PROPERTY_CAN_DELETE));
        assertEquals("The main time provider can't be deleted", ex.getMessage());
    }

    @Test
    public void testFollowedCannotBeDeleted() {
        JUnitUtil.useComputerTimeProvider();
        TimeProvider main = manager.getTimeProvider();
        for (Exception ex : assertCannotBeDeleted(computer())) {
            assertTrue(ex.getMessage().contains(main.getDisplayName()), ex.getMessage());
        }
    }

    @Test
    public void testNotFollowedCanBeDeleted() throws PropertyVetoException {
        TimeProvider computer = computer();
        manager.deleteBean(computer, Manager.PROPERTY_DO_DELETE);
        assertNull(manager.getBySystemName(computer.getSystemName()), "deleted");
    }

    private TimeProvider computer() {
        return manager.getBySystemName(manager.makeSystemName("SystemClock"));
    }

    private List<Exception> assertCannotBeDeleted(TimeProvider tp) {
        PropertyVetoException veto = assertThrows(PropertyVetoException.class,
                () -> manager.deleteBean(tp, Manager.PROPERTY_CAN_DELETE));
        assertEquals(Manager.PROPERTY_DO_NOT_DELETE, veto.getPropertyChangeEvent().getPropertyName());
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> manager.deregister(tp));
        assertSame(tp, manager.getBySystemName(tp.getSystemName()), "still registered");
        return List.of(veto, refused);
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
