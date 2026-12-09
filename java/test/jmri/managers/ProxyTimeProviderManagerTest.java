package jmri.managers;

import jmri.InstanceManager;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for ProxyTimeProviderManager.
 */
public class ProxyTimeProviderManagerTest {

    @Test
    public void testInternalTimeProviderWhenInternalManagerAlreadyExists() {
        InstanceManager.getDefault(TimeProviderManager.class);

        // A new proxy, but the internal connection still has its manager.
        // This occurs if InstanceManager is cleared while another thread
        // makes the proxy.
        InstanceManager.reset(TimeProviderManager.class);
        TimeProviderManager proxy = InstanceManager.getDefault(TimeProviderManager.class);

        Assertions.assertInstanceOf(ProxyTimeProviderManager.class, proxy);
        TimeProvider internal = proxy.getBySystemName("IU" + InternalTimeProvider.DEFAULT_NAME);
        Assertions.assertNotNull(internal);
        Assertions.assertSame(internal, proxy.getCurrentTimeProvider());
        Assertions.assertNotNull(proxy.getBySystemName("IUSystemClock"));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
