package jmri.jmrix;

import jmri.util.JUnitUtil;
import jmri.InstanceManager;
import jmri.NamedBean;
import jmri.SystemConnectionMemo;

import java.util.Comparator;

import org.junit.Assert;
import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class DefaultSystemConnectionMemoTest {

    private DefaultSystemConnectionMemo _memo = null;

    @Test
    public void testCTor() {
        Assert.assertNotNull("exists", _memo);
    }

    @Test
    public void testStoreAndDeregisterTellListeners() {
        java.util.List<String> heard = new java.util.ArrayList<>();
        _memo.addPropertyChangeListener(e -> {
            if (SystemConnectionMemo.STORE.equals(e.getPropertyName())
                    || SystemConnectionMemo.DEREGISTER.equals(e.getPropertyName())) {
                heard.add(e.getPropertyName());
            }
        });
        jmri.SensorManager sensors = new jmri.jmrix.internal.InternalSensorManager(
                new jmri.jmrix.internal.InternalSystemConnectionMemo("J", "Juliet"));
        _memo.store(sensors, jmri.SensorManager.class);
        Assert.assertEquals("stored", java.util.List.of(SystemConnectionMemo.STORE), heard);
        // the same object under another type is not new to the connection
        _memo.store(sensors, jmri.Manager.class);
        Assert.assertEquals(1, heard.size());
        _memo.deregister(sensors, jmri.Manager.class);
        Assert.assertEquals("still stored as a SensorManager", 1, heard.size());
        _memo.deregister(sensors, jmri.SensorManager.class);
        Assert.assertEquals(java.util.List.of(SystemConnectionMemo.STORE, SystemConnectionMemo.DEREGISTER), heard);
        sensors.dispose();
    }

    @Test
    public void testGetConsistManagerNull() {
        Assert.assertNull("null consist manager", _memo.get(jmri.ConsistManager.class));
    }

    @Test
    public void testProvidesConsistManagerNull() {
        Assert.assertFalse("null consist manager", _memo.provides(jmri.ConsistManager.class));
    }

    @Test
    public void testGetConsistManagerWithCS() {
        SystemConnectionMemo m = new DefaultSystemConnectionMemo("T", "Test") {
            @Override
            protected java.util.ResourceBundle getActionModelResourceBundle() {
                return null;
            }

            @Override
            public <B extends NamedBean> Comparator<B> getNamedBeanComparator(Class<B> type) {
                return null;
            }

            @Override
            public boolean provides(Class<?> c) {
                if (c.equals(jmri.CommandStation.class)) {
                    return true;
                }
                return super.provides(c);
            }

            @Override
            @SuppressWarnings("unchecked") // dynamic check
            public <T> T get(Class<T> T) {
                if (T.equals(jmri.CommandStation.class)) {
                    return InstanceManager.getDefault(T);
                }
                return super.get(T);
            }

        };
        Assert.assertNotNull("consist manager", m.get(jmri.ConsistManager.class));
    }

    @Test
    public void testProvidesConsistManagerWithCS() {
        SystemConnectionMemo t = new DefaultSystemConnectionMemo("T", "Test") {
            @Override
            protected java.util.ResourceBundle getActionModelResourceBundle() {
                return null;
            }

            @Override
            public <B extends NamedBean> Comparator<B> getNamedBeanComparator(Class<B> type) {
                return null;
            }

            @Override
            public boolean provides(Class<?> c) {
                if (c.equals(jmri.CommandStation.class)) {
                    return true;
                }
                return super.provides(c);
            }

            @Override
            @SuppressWarnings("unchecked") // dynamic check
            public <T> T get(Class<T> T) {
                if (T.equals(jmri.CommandStation.class)) {
                    return InstanceManager.getDefault(T);
                }
                return super.get(T);
            }
        };
        Assert.assertTrue("null consist manager", t.provides(jmri.ConsistManager.class));
    }

    @Test
    public void testGetConsistManagerWithAPM() {
        SystemConnectionMemo m = new DefaultSystemConnectionMemo("T", "Test") {
            @Override
            protected java.util.ResourceBundle getActionModelResourceBundle() {
                return null;
            }

            @Override
            public <B extends NamedBean> Comparator<B> getNamedBeanComparator(Class<B> type) {
                return null;
            }

            @Override
            public boolean provides(Class<?> c) {
                if (c.equals(jmri.AddressedProgrammerManager.class)) {
                    return true;
                }
                return super.provides(c);
            }

            @Override
            @SuppressWarnings("unchecked") // dynamic check
            public <T> T get(Class<T> T) {
                if (T.equals(jmri.AddressedProgrammerManager.class)) {
                    return InstanceManager.getDefault(T);
                }
                return super.get(T);
            }

        };
        Assert.assertNotNull("consist manager", m.get(jmri.ConsistManager.class));
    }

    @Test
    public void testProvidesConsistManagerWithAPM() {
        SystemConnectionMemo m = new DefaultSystemConnectionMemo("T", "Test") {
            @Override
            protected java.util.ResourceBundle getActionModelResourceBundle() {
                return null;
            }

            @Override
            public <B extends NamedBean> Comparator<B> getNamedBeanComparator(Class<B> type) {
                return null;
            }

            @Override
            public boolean provides(Class<?> c) {
                if (c.equals(jmri.AddressedProgrammerManager.class)) {
                    return true;
                }
                return super.provides(c);
            }

            @Override
            @SuppressWarnings("unchecked") // dynamic check
            public <T> T get(Class<T> T) {
                if (T.equals(jmri.AddressedProgrammerManager.class)) {
                    return InstanceManager.getDefault(T);
                }
                return super.get(T);
            }
        };
        Assert.assertTrue("null consist manager", m.provides(jmri.ConsistManager.class));
    }

    @Test
    public void testRestartRequired() {
        Assert.assertTrue("not dirty", _memo.isRestartRequired());
    }

    @Test
    public void testSetDisabled() {
        Assert.assertFalse("memo enabled", _memo.getDisabled());
        _memo.setDisabled(true);
        Assert.assertTrue("memo disabled", _memo.getDisabled());
    }

    @Test
    public void testSetGetOutputInterval() {
        Assert.assertEquals("default interval in memo", _memo.getOutputInterval(), 250);
        _memo.setOutputInterval(123);
        Assert.assertEquals("new interval set in memo", _memo.getOutputInterval(), 123);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initDebugCommandStation();
        JUnitUtil.initDebugProgrammerManager();
        _memo = new DefaultSystemConnectionMemo("T", "Test") {
            @Override
            protected java.util.ResourceBundle getActionModelResourceBundle() {
                return null;
            }

            @Override
            public <B extends NamedBean> Comparator<B> getNamedBeanComparator(Class<B> type) {
                return null;
            }
        };
    }

    @AfterEach
    public void tearDown() {
        _memo = null;
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(DefaultSystemConnectionMemoTest.class);

}
