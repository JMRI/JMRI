package jmri.jmrit.automat;

import jmri.*;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.Assert;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class SigletTest {

    @Test
    public void testBasics() throws JmriException {
        Siglet t = new Siglet() {
            @Override
            public void defineIO() {
                defined = true;
                setInputs(new NamedBean[]{is1, is2});
            }
            @Override
            public void setOutput() {
                output = true;
            }
        };
        Assert.assertNotNull("exists",t);

        t.setName("foo");
        Assert.assertEquals("foo", t.getName());

        Assert.assertFalse(defined);
        t.start();

        JUnitUtil.waitFor( ()->{ return defined; }, "defineIO run");
        Assert.assertTrue(output); // first cycle included

        output = false;
        is1.setState(Sensor.ACTIVE);

        JUnitUtil.waitFor( ()->{ return output; }, "setOutput run again");
        t.stop();
    }


    /**
     * Events that arrive while the output is being worked out are covered by
     * one more calculation, not one each.
     */
    @Test
    public void testWaitingEventsCoalesced() throws JmriException {
        java.util.concurrent.atomic.AtomicInteger calcs = new java.util.concurrent.atomic.AtomicInteger();
        Siglet t = new Siglet() {
            @Override
            public void defineIO() {
                setInputs(new NamedBean[]{is1, is2});
            }
            @Override
            public void setOutput() {
                calcs.incrementAndGet();
            }
        };
        t.setName("coalesce");
        t.start();
        Assert.assertEquals("first cycle", 1, calcs.get());
        // 20 changes, while the layout thread is busy and can't work out the
        // output: each sensor change is a raw and a known state event
        jmri.util.ThreadingUtil.runOnLayout(() -> {
            for (int i = 0; i < 20; i++) {
                try {
                    is1.setState(i % 2 == 0 ? Sensor.ACTIVE : Sensor.INACTIVE);
                } catch (JmriException e) {
                    throw new IllegalStateException(e);
                }
            }
        });
        JUnitUtil.waitFor(() -> calcs.get() > 1, "output worked out again");
        JUnitUtil.waitFor(300);
        jmri.util.ThreadingUtil.runOnLayout(() -> { }); // let a last calculation finish
        Assert.assertTrue("one or two more calculations, not one per event: " + calcs.get(), calcs.get() <= 3);
        t.stop();
    }

    @Test
    public void testNoInpuUnNamed() throws JmriException {
        Siglet t = new Siglet() {
            @Override
            public void defineIO() {
                defined = true;
            }
            @Override
            public void setOutput() {
                output = true;
            }
        };
        Assert.assertNotNull("exists",t);

        Assert.assertFalse(defined);
        try {
            t.start();
        } catch (IllegalArgumentException e) {
            jmri.util.JUnitAppender.assertErrorMessage("Siglet start invoked (without a name), but no inputs provided");
        }
        t.stop();
    }

    @Test
    public void testNoInputNamed() throws JmriException {
        Siglet t = new Siglet() {
            @Override
            public void defineIO() {
                defined = true;
            }
            @Override
            public void setOutput() {
                output = true;
            }
        };
        Assert.assertNotNull("exists",t);

        t.setName("foo");
        Assert.assertEquals("foo", t.getName());

        Assert.assertFalse(defined);
        try {
            t.start();
        } catch (IllegalArgumentException e) {
            jmri.util.JUnitAppender.assertErrorMessage("Siglet start invoked for \"foo\", but no inputs provided");
        }
        t.stop();
    }

    Sensor is1;
    Sensor is2;
    volatile boolean defined;
    volatile boolean output;

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();        JUnitUtil.initInternalSensorManager();
        is1 = InstanceManager.getDefault(SensorManager.class).provideSensor("IS1");
        is2 = InstanceManager.getDefault(SensorManager.class).provideSensor("IS2");
        defined = false;
        output = false;
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(SigletTest.class);

}
