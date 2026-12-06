package jmri.jmrit.dispatcher;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;
import org.junit.Assert;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class ActiveTrainTest {

    @Test
    public void testCTor() {
        jmri.Transit transit = new jmri.implementation.DefaultTransit("TT1");
        ActiveTrain t = new ActiveTrain(transit,"Train",ActiveTrain.USER);
        Assert.assertNotNull("exists",t);
    }

    @Test
    public void testNoTrainType() {
        ActiveTrain t = new ActiveTrain(new jmri.implementation.DefaultTransit("TT1"), "Train", ActiveTrain.USER);
        // a train given no type, as in the Activate New Train window, has none, and nothing is shown for it
        t.setTrainType(ActiveTrain.getNoTrainTypeText());
        Assertions.assertEquals(ActiveTrain.NONE, t.getTrainType());
        Assertions.assertEquals("", t.getTrainTypeText());
        // a stored type that names no type, as in an older train file, leaves it as it was
        ActiveTrain old = new ActiveTrain(new jmri.implementation.DefaultTransit("TT2"), "Old", ActiveTrain.USER);
        old.setTrainType("");
        Assertions.assertEquals(ActiveTrain.LOCAL_FREIGHT, old.getTrainType());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(ActiveTrainTest.class);

}
