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

    /**
     * Every list of speed names (Dispatcher's Options, the Block, OBlock and
     * Turnout tables) shows them in the order SignalSpeedMap holds them, so
     * that must be the order of the Speed Names table: as changed in the
     * preferences window, and as read back from the preferences file.
     */
    @Test
    public void testSpeedNamesKeepTheirOrder(@org.junit.jupiter.api.io.TempDir java.io.File dir) {
        java.util.List<String> names = java.util.List.of("Cab", "Maximum", "Normal", "Sixty", "Fifty", "Limited",
                "Medium", "Slow", "Restricted", "RestrictedSlow", "Stop", "Shunt");
        java.util.ArrayList<WarrantPreferencesPanel.DataPair<String, Float>> table = new java.util.ArrayList<>();
        float speed = 120;
        for (String name : names) {
            table.add(new WarrantPreferencesPanel.DataPair<>(name, speed));
            speed -= 10;
        }
        jmri.implementation.SignalSpeedMap map = jmri.InstanceManager.getDefault(jmri.implementation.SignalSpeedMap.class);

        WarrantPreferences t = new WarrantPreferences();
        jmri.InstanceManager.setDefault(WarrantPreferences.class, t);
        t.openFile(new java.io.File(dir, "WarrantPreferences.xml").getPath()); // not there yet
        t.setSpeedNames(table);
        Assertions.assertEquals(names, new java.util.ArrayList<>(t.getSpeedNames().keySet()));
        Assertions.assertEquals(names, new java.util.ArrayList<>(map.getValidSpeedNames()),
                "as changed in the preferences window");

        t.save();
        map.setAspects(new java.util.HashMap<>(), jmri.implementation.SignalSpeedMap.PERCENT_NORMAL);
        new WarrantPreferences().openFile(new java.io.File(dir, "WarrantPreferences.xml").getPath());
        Assertions.assertEquals(names, new java.util.ArrayList<>(map.getValidSpeedNames()),
                "as read from the preferences file");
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
