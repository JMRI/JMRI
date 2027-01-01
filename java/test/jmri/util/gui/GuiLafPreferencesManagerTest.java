package jmri.util.gui;

import java.util.Collections;
import java.util.List;

import javax.swing.LookAndFeel;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017 
 */
public class GuiLafPreferencesManagerTest {

    @Test
    public void testCTor() {
        GuiLafPreferencesManager t = new GuiLafPreferencesManager();
        Assertions.assertNotNull( t, "exists");
    }

    @Test
    public void testApplyFontSizeFlatLaf() throws UnsupportedLookAndFeelException {
        LookAndFeel original = UIManager.getLookAndFeel();
        try {
            UIManager.setLookAndFeel(new com.formdev.flatlaf.FlatLightLaf());
            GuiLafPreferencesManager t = new GuiLafPreferencesManager();
            t.setDefaultFontSize();
            int size = t.getDefaultFontSize() + 4;
            t.setFontSize(size);
            t.applyFontSize();
            for (String key : List.of("Label.font", "Table.font", "TextField.font", "ToolTip.font")) {
                Assertions.assertEquals( size, UIManager.getFont(key).getSize(), key);
            }
        } finally {
            // remove the fonts that applyFontSize set, because they stay after a look and feel change
            for (Object key : Collections.list(UIManager.getDefaults().keys())) {
                if (UIManager.get(key) instanceof java.awt.Font) {
                    UIManager.put(key, null);
                }
            }
            UIManager.setLookAndFeel(original);
        }
    }

    // The minimal setup for log4J
    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(GuiLafPreferencesManagerTest.class);

}
