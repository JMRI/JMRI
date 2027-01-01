package jmri.time.implementation.configurexml;

import jmri.InstanceManager;
import jmri.jmrix.internal.configurexml.InternalTimeProviderManagerXml;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.time.implementation.SelectTimeProvider;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Tests for SelectTimeProviderXml, and for the load of time providers that
 * follow each other.
 */
public class SelectTimeProviderXmlTest {

    private TimeProviderManager manager;
    private TimeProvider internal;
    private TimeProvider computer;
    private SelectTimeProvider select;

    @Test
    public void testStore() {
        select.setFollowedTimeProvider(computer);
        Element element = new SelectTimeProviderXml().store(select);
        assertEquals("IUSelect", element.getChildText("systemName"));
        assertEquals(computer.getSystemName(), element.getChildText("follows"));
    }

    @Test
    public void testLoadMakesTimeProvider() {
        load(selectElement("IUNew", computer.getSystemName()));
        SelectTimeProvider made = (SelectTimeProvider) manager.getBySystemName("IUNew");
        assertNotNull(made);
        assertSame(computer, made.getFollowedTimeProvider());
    }

    @Test
    public void testConsumerBeforeFollowed() {
        InternalTimeProvider second = new InternalTimeProvider("IUSecond").init();
        Element secondElement = new InternalTimeProviderXml().store(second);
        second.dispose();

        load(selectElement("IUSelect", "IUSecond"), secondElement);

        TimeProvider loaded = manager.getBySystemName("IUSecond");
        assertNotNull(loaded);
        assertSame(loaded, select.getFollowedTimeProvider());
    }

    @Test
    public void testUnknownName() {
        load(selectElement("IUSelect", "IUNone"));
        assertSame(internal, select.getFollowedTimeProvider(), "no change");
        JUnitAppender.assertErrorMessageStartsWith("No time provider IUNone");
    }

    @Test
    public void testNoNameIsMain() {
        Element element = selectElement("IUSelect", "");
        element.removeChild("follows");
        load(element);
        assertSame(manager.getTimeProvider(), select.getFollowedTimeProvider());
    }

    @Test
    public void testLoopInFile() {
        load(selectElement("IUSelect", "IUSelect"));
        assertSame(internal, select.getFollowedTimeProvider(), "no change");
        JUnitAppender.assertErrorMessageStartsWith("Cannot load what IUSelect follows");
    }

    private Element selectElement(String systemName, String follows) {
        Element element = new Element("SelectTimeProvider");
        element.setAttribute("class", SelectTimeProviderXml.class.getName());
        element.addContent(new Element("systemName").addContent(systemName));
        element.addContent(new Element("follows").addContent(follows));
        return element;
    }

    private void load(Element... elements) {
        Element timeProviders = new Element("timeProviders");
        for (Element element : elements) {
            timeProviders.addContent(element);
        }
        new InternalTimeProviderManagerXml().loadTimeProviders(timeProviders);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initDefaultUserMessagePreferences();
        JUnitUtil.initTimeProviderManager();
        manager = InstanceManager.getDefault(TimeProviderManager.class);
        internal = manager.getBySystemName(manager.makeSystemName(InternalTimeProvider.DEFAULT_NAME));
        computer = manager.getBySystemName(manager.makeSystemName("SystemClock"));
        select = new SelectTimeProvider("IUSelect", internal).init();
        manager.register(select);
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
