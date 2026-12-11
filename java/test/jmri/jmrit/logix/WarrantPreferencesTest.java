package jmri.jmrit.logix;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class WarrantPreferencesTest {

    @Test
    public void testCTor() {
        WarrantPreferences t = new WarrantPreferences();
        Assertions.assertNotNull( t, "exists");
    }

    @Test
    public void testMomentumByDecoderStored() {
        WarrantPreferences t = new WarrantPreferences();
        Assertions.assertFalse(t.getMomentumByDecoder(), "off by default");

        org.jdom2.Element root = new org.jdom2.Element("warrantPreferences");
        t.store(root);
        org.jdom2.Element layout = root.getChild(WarrantPreferences.LAYOUT_PARAMS);
        Assertions.assertNull(layout.getChild(WarrantPreferences.MOMENTUM_BY_DECODER), "not written while off");

        t.setMomentumByDecoder(true);
        root = new org.jdom2.Element("warrantPreferences");
        t.store(root);
        WarrantPreferences read = new WarrantPreferences();
        read.loadLayoutParams(root.getChild(WarrantPreferences.LAYOUT_PARAMS));
        Assertions.assertTrue(read.getMomentumByDecoder(), "read back on");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(WarrantPreferencesTest.class);

}
