package jmri.managers;

import jmri.InstanceManager;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.time.implementation.SelectTimeProvider;
import jmri.util.JUnitAppender;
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
        Assertions.assertSame(internal, ((SelectTimeProvider) proxy.getTimeProvider()).getFollowedTimeProvider());
        Assertions.assertNotNull(proxy.getBySystemName("IUSystemClock"));
    }

    @Test
    public void testMainTimeProvider() {
        TimeProviderManager manager = InstanceManager.getDefault(TimeProviderManager.class);
        TimeProvider main = manager.getTimeProvider();
        Assertions.assertSame(main, manager.getTimeProvider(), "always the same object");
        Assertions.assertSame(main, manager.getBySystemName("IU" + SelectTimeProvider.MAIN_NAME));
        Assertions.assertSame(manager.getBySystemName("IU" + InternalTimeProvider.DEFAULT_NAME),
                ((SelectTimeProvider) main).getFollowedTimeProvider(), "follows the internal time provider");
        Assertions.assertTrue(main.isRunning(), "the internal time provider runs");
    }

    @Test
    public void testDisposeOrder() {
        TimeProviderManager manager = InstanceManager.getDefault(TimeProviderManager.class);
        manager.getBySystemName("IU" + InternalTimeProvider.DEFAULT_NAME).dispose();
        Assertions.assertDoesNotThrow(manager::dispose);
        JUnitAppender.verifyNoBacklog();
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
