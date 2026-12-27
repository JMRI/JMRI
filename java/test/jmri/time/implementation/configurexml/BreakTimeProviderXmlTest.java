package jmri.time.implementation.configurexml;

import java.beans.PropertyVetoException;

import jmri.InstanceManager;
import jmri.Manager;
import jmri.jmrix.internal.configurexml.InternalTimeProviderManagerXml;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.BreakTimeProvider;
import jmri.time.implementation.InternalTimeProvider;
import jmri.time.implementation.SelectTimeProvider;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for BreakTimeProviderXml.
 */
public class BreakTimeProviderXmlTest {

    private TimeProviderManager manager;
    private InternalTimeProvider internal;
    private TimeProvider computer;
    private BreakTimeProvider breakProvider;

    @Test
    public void testStoreAndLoad() throws PropertyVetoException {
        breakProvider.setStopOld(true);
        breakProvider.setBreakMessage("Dinner break");
        breakProvider.setBreakActive(true);
        BreakTimeProvider loaded = storeAndLoad();
        assertSame(internal, loaded.getNormalTimeProvider());
        assertSame(computer, loaded.getBreakTimeProvider());
        assertTrue(loaded.isStopOld(), "option");
        assertEquals("Dinner break", loaded.getBreakMessage());
        assertTrue(loaded.isBreakActive(), "break");
        assertSame(computer, loaded.getFollowedTimeProvider());
    }

    @Test
    public void testNullLinkHasNoElement() throws PropertyVetoException {
        breakProvider.setNormalTimeProvider(null);
        Element element = new BreakTimeProviderXml().store(breakProvider);
        assertNull(element.getChild("normal"));
        assertNull(element.getChild("breakMessage"));
        BreakTimeProvider loaded = storeAndLoad();
        assertNull(loaded.getNormalTimeProvider());
        assertSame(manager.getTimeProvider(), loaded.getFollowedTimeProvider());
        assertFalse(loaded.isBreakActive(), "no break");
    }

    @Test
    public void testLoadStopsNothing() throws PropertyVetoException {
        breakProvider.setBreakActive(true);
        breakProvider.setStopOld(true);
        internal.start();
        storeAndLoad();
        assertTrue(internal.isRunning(), "still runs");
    }

    @Test
    public void testSecondFileWithoutLoop() {
        SelectTimeProvider main = (SelectTimeProvider) manager.getTimeProvider();
        // the second file: main follows the computer, and the break time provider follows main
        breakProvider.setNormalTimeProvider(null);
        main.setFollowedTimeProvider(computer);
        Element timeProviders = new Element("timeProviders");
        timeProviders.addContent(new BreakTimeProviderXml().store(breakProvider));
        timeProviders.addContent(new SelectTimeProviderXml().store(main));

        // now they follow each other the other way around
        breakProvider.setNormalTimeProvider(internal);
        main.setFollowedTimeProvider(breakProvider);

        new InternalTimeProviderManagerXml().loadTimeProviders(timeProviders);
        assertSame(computer, main.getFollowedTimeProvider());
        assertNull(breakProvider.getNormalTimeProvider());
        assertSame(main, breakProvider.getFollowedTimeProvider());
        JUnitAppender.verifyNoBacklog();
    }

    // store the time provider, delete it, and load it again
    private BreakTimeProvider storeAndLoad() throws PropertyVetoException {
        Element timeProviders = new Element("timeProviders");
        timeProviders.addContent(new BreakTimeProviderXml().store(breakProvider));
        manager.deleteBean(breakProvider, Manager.PROPERTY_DO_DELETE);
        new InternalTimeProviderManagerXml().loadTimeProviders(timeProviders);
        BreakTimeProvider loaded = (BreakTimeProvider) manager.getBySystemName("IUBreak");
        assertNotSame(breakProvider, loaded);
        return loaded;
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initDefaultUserMessagePreferences();
        JUnitUtil.initTimeProviderManager();
        manager = InstanceManager.getDefault(TimeProviderManager.class);
        internal = JUnitUtil.getInternalTimeProvider();
        computer = manager.getBySystemName(manager.makeSystemName("SystemClock"));
        breakProvider = new BreakTimeProvider("IUBreak", internal, computer).init();
        manager.register(breakProvider);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
