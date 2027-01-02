package jmri.time.implementation.configurexml;

import java.beans.PropertyVetoException;

import jmri.InstanceManager;
import jmri.Manager;
import jmri.jmrix.internal.configurexml.InternalTimeProviderManagerXml;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.ToggleTimeProvider;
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
 * Tests for ToggleTimeProviderXml.
 */
public class ToggleTimeProviderXmlTest {

    private TimeProviderManager manager;
    private InternalTimeProvider internal;
    private TimeProvider computer;
    private ToggleTimeProvider toggle;

    @Test
    public void testStoreAndLoad() throws PropertyVetoException {
        toggle.setStopOld(true);
        toggle.setRestartStopped(true);
        toggle.setAlternateMessage("Dinner break");
        toggle.setAlternateActive(true);
        ToggleTimeProvider loaded = storeAndLoad();
        assertSame(internal, loaded.getDefaultTimeProvider());
        assertSame(computer, loaded.getAlternateTimeProvider());
        assertTrue(loaded.isStopOld(), "option");
        assertTrue(loaded.isRestartStopped(), "option");
        assertEquals("Dinner break", loaded.getAlternateMessage());
        assertTrue(loaded.isAlternateActive(), "alternate");
        assertSame(computer, loaded.getFollowedTimeProvider());
    }

    @Test
    public void testNullLinkHasNoElement() throws PropertyVetoException {
        toggle.setDefaultTimeProvider(null);
        Element element = new ToggleTimeProviderXml().store(toggle);
        assertNull(element.getChild("default"));
        assertNull(element.getChild("alternateMessage"));
        ToggleTimeProvider loaded = storeAndLoad();
        assertNull(loaded.getDefaultTimeProvider());
        assertSame(manager.getTimeProvider(), loaded.getFollowedTimeProvider());
        assertFalse(loaded.isAlternateActive(), "alternate not active");
    }

    @Test
    public void testLoadStopsNothing() throws PropertyVetoException {
        toggle.setAlternateActive(true);
        toggle.setStopOld(true);
        internal.start();
        storeAndLoad();
        assertTrue(internal.isRunning(), "still runs");
    }

    @Test
    public void testSecondFileWithoutLoop() {
        SelectTimeProvider main = (SelectTimeProvider) manager.getTimeProvider();
        // the second file: main follows the computer, and the toggle follows main
        toggle.setDefaultTimeProvider(null);
        main.setFollowedTimeProvider(computer);
        Element timeProviders = new Element("timeProviders");
        timeProviders.addContent(new ToggleTimeProviderXml().store(toggle));
        timeProviders.addContent(new SelectTimeProviderXml().store(main));

        // now they follow each other the other way around
        toggle.setDefaultTimeProvider(internal);
        main.setFollowedTimeProvider(toggle);

        new InternalTimeProviderManagerXml().loadTimeProviders(timeProviders);
        assertSame(computer, main.getFollowedTimeProvider());
        assertNull(toggle.getDefaultTimeProvider());
        assertSame(main, toggle.getFollowedTimeProvider());
        JUnitAppender.verifyNoBacklog();
    }

    // store the time provider, delete it, and load it again
    private ToggleTimeProvider storeAndLoad() throws PropertyVetoException {
        Element timeProviders = new Element("timeProviders");
        timeProviders.addContent(new ToggleTimeProviderXml().store(toggle));
        manager.deleteBean(toggle, Manager.PROPERTY_DO_DELETE);
        new InternalTimeProviderManagerXml().loadTimeProviders(timeProviders);
        ToggleTimeProvider loaded = (ToggleTimeProvider) manager.getBySystemName("IUToggle");
        assertNotSame(toggle, loaded);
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
        toggle = new ToggleTimeProvider("IUToggle", internal, computer).init();
        manager.register(toggle);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
