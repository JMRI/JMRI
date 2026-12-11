package jmri.time.implementation.configurexml;

import jmri.InstanceManager;
import jmri.configurexml.JmriConfigureXmlException;
import jmri.time.TimeProvider;
import jmri.time.TimeProviderManager;
import jmri.time.implementation.InternalTimeProvider;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.jdom2.Element;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Tests for InternalTimeProviderXml. */
public class InternalTimeProviderXmlTest {

    private InternalTimeProvider clock;

    // store the clock, then change the stored rate to the given text
    private Element storedWithRate(String rate) {
        Element element = new InternalTimeProviderXml().store(clock);
        element.getChild("rate").setText(rate);
        return element;
    }

    @Test
    public void testLoadsStoredRate() throws JmriConfigureXmlException {
        new InternalTimeProviderXml().load(storedWithRate("4.0"), null);
        assertEquals(4.0, clock.getRate().getRate(), "rate");
    }

    @Test
    public void testOutOfRangeRateIsSkipped() throws JmriConfigureXmlException {
        new InternalTimeProviderXml().load(storedWithRate("0"), null);
        JUnitAppender.assertErrorMessageStartsWith("Stored rate 0.0 is outside");
        assertEquals(1.0, clock.getRate().getRate(), "rate unchanged");
    }

    @Test
    public void testNotANumberRateIsSkipped() throws JmriConfigureXmlException {
        new InternalTimeProviderXml().load(storedWithRate("NaN"), null);
        JUnitAppender.assertErrorMessageStartsWith("Stored rate NaN is outside");
        assertEquals(1.0, clock.getRate().getRate(), "rate unchanged");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.initTimeProviderManager();
        TimeProvider tp = InstanceManager.getDefault(TimeProviderManager.class).getCurrentTimeProvider();
        clock = (InternalTimeProvider) tp;
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

}
