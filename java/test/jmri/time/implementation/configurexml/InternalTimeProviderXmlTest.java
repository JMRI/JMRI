package jmri.time.implementation.configurexml;

import jmri.InstanceManager;
import jmri.configurexml.JmriConfigureXmlException;
import jmri.time.RateSetter;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for InternalTimeProviderXml. */
public class InternalTimeProviderXmlTest {

    private InternalTimeProvider timeProvider;

    // store the time provider, then change the rate to the given text, as a hand-edited file can have
    private Element storedWithRate(String rate) {
        // without the start rate option, the time provider keeps the stored rate
        timeProvider.setSetStartRate(false);
        Element element = new InternalTimeProviderXml().store(timeProvider);
        element.getChild("rate").setText(rate);
        return element;
    }

    @Test
    public void testStoreKeepsRunningAndRateButNotTime() {
        Element element = new InternalTimeProviderXml().store(timeProvider);
        assertNotNull(element.getChild("isRunning"), "isRunning");
        assertNotNull(element.getChild("rate"), "rate");
        assertNull(element.getChild("zonedDateTime"), "zonedDateTime");
    }

    @Test
    public void testSecondTimeProviderKeepsItsRateAndRunningState() throws Exception {
        // without the start options, another time provider keeps its own values
        timeProvider.setSetStartRun(false);
        timeProvider.setSetStartRate(false);
        timeProvider.stop();
        ((RateSetter) timeProvider.getRate()).setRate(3.0);
        Element element = new InternalTimeProviderXml().store(timeProvider);
        element.getChild("systemName").setText("IUBreakClock");
        new InternalTimeProviderXml().load(element, null);
        TimeProvider loaded = InstanceManager.getDefault(TimeProviderManager.class).getBySystemName("IUBreakClock");
        assertNotNull(loaded, "time provider made by the load");
        assertFalse(loaded.isRunning(), "stopped");
        assertEquals(3.0, loaded.getRate().getRate(), 0.0001, "rate");
    }

    @Test
    public void testTimeProviderMadeByLoadRuns() throws JmriConfigureXmlException {
        Element element = new InternalTimeProviderXml().store(timeProvider);
        element.getChild("systemName").setText("IUSecondClock");
        new InternalTimeProviderXml().load(element, null);
        TimeProvider loaded = InstanceManager.getDefault(TimeProviderManager.class).getBySystemName("IUSecondClock");
        assertNotNull(loaded, "time provider made");
        assertTrue(loaded.isRunning(), "running");
    }

    @Test
    public void testLoadsStoredRate() throws JmriConfigureXmlException {
        new InternalTimeProviderXml().load(storedWithRate("4.0"), null);
        assertEquals(4.0, timeProvider.getRate().getRate(), "rate");
    }

    @Test
    public void testOutOfRangeRateIsSkipped() throws JmriConfigureXmlException {
        new InternalTimeProviderXml().load(storedWithRate("0"), null);
        JUnitAppender.assertErrorMessageStartsWith("Stored rate 0.0 is outside");
        assertEquals(1.0, timeProvider.getRate().getRate(), "rate unchanged");
    }

    @Test
    public void testNotANumberRateIsSkipped() throws JmriConfigureXmlException {
        new InternalTimeProviderXml().load(storedWithRate("NaN"), null);
        JUnitAppender.assertErrorMessageStartsWith("Stored rate NaN is outside");
        assertEquals(1.0, timeProvider.getRate().getRate(), "rate unchanged");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initTimeProviderManager();
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getCurrentTimeProvider();
        timeProvider = (InternalTimeProvider) tp;
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
