package jmri.jmrix;

import java.beans.PropertyChangeListener;
import java.util.concurrent.atomic.AtomicReference;

import jmri.DccThrottle;
import jmri.SystemConnectionMemo;
import jmri.ThrottleListener;
import jmri.jmrix.debugthrottle.DebugThrottleManager;
import jmri.jmrix.debugthrottle.DebugThrottle;
import jmri.util.JUnitUtil;
import jmri.DccLocoAddress;

import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.junit.jupiter.api.*;

/**
 * @author Paul Bender Copyright (C) 2017
 */
public class AbstractThrottleManagerTest extends jmri.managers.AbstractThrottleManagerTestBase {

    private SystemConnectionMemo memo;
    private DebugThrottle throttle;

    @BeforeEach
    @Override
    public void setUp() {
        JUnitUtil.setUp();
        memo = Mockito.mock(SystemConnectionMemo.class);
        Mockito.when(memo.getUserName()).thenReturn("Test");
        Mockito.when(memo.getSystemPrefix()).thenReturn("T");
        tm = new AbstractThrottleManager(memo) {
            @Override
            public void requestThrottleSetup(jmri.LocoAddress a, boolean control) {
                if (!(a instanceof DccLocoAddress)){
                    Assertions.fail("DebugThrottle needs a dcclocoaddress : " + a );
                    return;
                }
                throttle = new DebugThrottle((DccLocoAddress) a, adapterMemo);
                notifyThrottleKnown(throttle, a);
            }

            @Override
            public boolean addressTypeUnique() {
                return false;
            }

            @Override
            public boolean canBeShortAddress(int address) {
                return true;
            }

            @Override
            public boolean canBeLongAddress(int address) {
                return true;
            }
        };
    }

    /** A listener attached to an address still hears its throttle after an old throttle for it is let go. */
    @Test
    public void testOldThrottleReleasedLeavesTheOneListenedTo() {
        DccLocoAddress address = new DccLocoAddress(4321, true);
        Mockito.when(memo.get(jmri.ThrottleManager.class)).thenReturn(tm);
        DebugThrottle old = new DebugThrottle(address, memo);
        ThrottleListener oldUser = Mockito.mock(ThrottleListener.class);
        PropertyChangeListener listener = Mockito.mock(PropertyChangeListener.class);
        tm.attachListener(address, listener);
        DebugThrottle listenedTo = throttle;

        tm.releaseThrottle(old, oldUser);

        ThrottleListener user = Mockito.mock(ThrottleListener.class);
        Assertions.assertTrue(tm.requestThrottle(address, user, false));
        Mockito.verify(user).notifyThrottleFound(listenedTo);

        // and it goes once it has neither users nor listeners
        tm.releaseThrottle(listenedTo, user);
        Assertions.assertEquals(true, tm.getThrottleInfo(address, jmri.Throttle.ISFORWARD), "still listened to");
        tm.removeListener(address, listener);
        Assertions.assertNull(tm.getThrottleInfo(address, jmri.Throttle.ISFORWARD), "gone");
    }

    /** Two users share an address: an old throttle let go, by neither, leaves both, and it goes with the last. */
    @Test
    public void testOldThrottleReleasedLeavesTheOneShared() {
        DccLocoAddress address = new DccLocoAddress(4321, true);
        DebugThrottle old = new DebugThrottle(address, memo);
        ThrottleListener first = Mockito.mock(ThrottleListener.class);
        ThrottleListener second = Mockito.mock(ThrottleListener.class);
        Assertions.assertTrue(tm.requestThrottle(address, first, false));
        DebugThrottle shared = throttle;
        Assertions.assertTrue(tm.requestThrottle(address, second, false));
        Mockito.verify(second).notifyThrottleFound(shared);

        tm.releaseThrottle(old, Mockito.mock(ThrottleListener.class));
        Assertions.assertEquals(2, tm.getThrottleUsageCount(address));

        tm.releaseThrottle(shared, first);
        Assertions.assertEquals(1, tm.getThrottleUsageCount(address));
        tm.releaseThrottle(shared, second);
        Assertions.assertNull(tm.getThrottleInfo(address, jmri.Throttle.ISFORWARD), "gone");
    }

    /**
     * A throttle window answers a failed request with a dialog: the thread
     * that reported the failure waits until the GUI thread has shown it and
     * the user has pressed OK. Here another thread stands in for the GUI
     * thread, and needs the manager meanwhile, as it does when a reply for
     * another throttle request arrives.
     *
     * @throws InterruptedException if interrupted while waiting
     */
    @Test
    public void testFailedRequestListenerCalledOutsideTheLock() throws InterruptedException {
        AbstractThrottleManager pending = new AbstractThrottleManager(memo) {
            @Override
            public void requestThrottleSetup(jmri.LocoAddress a, boolean control) {
                // the request stays pending until it fails
            }

            @Override
            public boolean addressTypeUnique() {
                return false;
            }

            @Override
            public boolean canBeShortAddress(int address) {
                return true;
            }

            @Override
            public boolean canBeLongAddress(int address) {
                return true;
            }
        };
        DccLocoAddress address = new DccLocoAddress(1234, true);
        java.util.concurrent.atomic.AtomicBoolean otherThreadGotIn = new java.util.concurrent.atomic.AtomicBoolean();
        jmri.ThrottleListener listener = new jmri.ThrottleListener() {
            @Override
            public void notifyThrottleFound(jmri.DccThrottle t) {
            }

            @Override
            public void notifyFailedThrottleRequest(jmri.LocoAddress a, String reason) {
                Thread gui = new Thread(() -> pending.getThrottleUsageCount(address)); // a synchronized method
                gui.start();
                try {
                    gui.join(2000); // as the dialog waits for the GUI thread
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                otherThreadGotIn.set(!gui.isAlive());
            }

            @Override
            public void notifyDecisionRequired(jmri.LocoAddress a, DecisionType question) {
            }
        };
        Assertions.assertTrue(pending.requestThrottle(address, listener, false));
        Thread layout = new Thread(() -> pending.failedThrottleRequest(address, "refused"));
        layout.start();
        layout.join(5000);
        Assertions.assertTrue(otherThreadGotIn.get(),
                "the manager is not locked while the listener is told: a dialog there can't block the GUI thread");
        Assertions.assertEquals(0, pending.getThrottleUsageCount(address));
        pending.dispose();
    }

    @Test
    public void testThrottleAskedForAsItIsReleasedIsNotClosed() throws InterruptedException {
        DccLocoAddress address = new DccLocoAddress(42, false);
        ThrottleListener first = Mockito.mock(ThrottleListener.class);
        ThrottleListener second = Mockito.mock(ThrottleListener.class);
        AtomicReference<Thread> asks = new AtomicReference<>();
        DebugThrottleManager manager = new DebugThrottleManager(memo) {
            @Override
            public void requestThrottleSetup(jmri.LocoAddress a, boolean control) {
                notifyThrottleKnown(new DebugThrottle((DccLocoAddress) a, adapterMemo) {
                    @Override
                    public PropertyChangeListener[] getPropertyChangeListeners() {
                        PropertyChangeListener[] found = super.getPropertyChangeListeners();
                        if (asks.get() == null) { // as the manager looks whether anyone still uses it, another thread asks for the loco
                            asks.set(new Thread(() -> requestThrottle(address, second, false)));
                            asks.get().start();
                            try {
                                asks.get().join(500); // long enough unless it has to wait for the manager
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        }
                        return found;
                    }
                }, a);
            }
        };
        Assertions.assertTrue(manager.requestThrottle(address, first, false));
        ArgumentCaptor<DccThrottle> given = ArgumentCaptor.forClass(DccThrottle.class);
        Mockito.verify(first).notifyThrottleFound(given.capture());
        manager.releaseThrottle(given.getValue(), first);
        asks.get().join(5000);

        ArgumentCaptor<DccThrottle> givenToSecond = ArgumentCaptor.forClass(DccThrottle.class);
        Mockito.verify(second).notifyThrottleFound(givenToSecond.capture());
        Assertions.assertNotSame(given.getValue(), givenToSecond.getValue(), "not the one being closed");
        Assertions.assertEquals(1, manager.getThrottleUsageCount(address), "the manager knows of its user");
        manager.dispose();
    }

    @AfterEach
    public void tearDown() {
        memo = null;
        tm = null;
        JUnitUtil.tearDown();
    }

    // private static final Logger log =
    // LoggerFactory.getLogger(AbstractThrottleManagerTest.class);

}
